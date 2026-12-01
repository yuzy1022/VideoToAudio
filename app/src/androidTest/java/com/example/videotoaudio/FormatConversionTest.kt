package com.example.videotoaudio

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.videotoaudio.data.AudioTags
import com.example.videotoaudio.data.TagManager
import com.example.videotoaudio.media.ExportOptions
import com.example.videotoaudio.media.MediaProcessor
import com.example.videotoaudio.media.MediaProcessor.Companion.toJpeg
import com.example.videotoaudio.media.OutputFormat
import com.example.videotoaudio.media.Range
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** 형식(M4A/MP3/FLAC/WAV) × 비트레이트 × 입력(모노 44.1k / 스테레오 48k / 5.1) 변환 검증 */
@RunWith(AndroidJUnit4::class)
class FormatConversionTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val testCtx = InstrumentationRegistry.getInstrumentation().context
    private val dir = File(ctx.cacheDir, "format-test").apply { deleteRecursively(); mkdirs() }
    private val processor = MediaProcessor(ctx)

    private fun asset(name: String) = File(dir, name).also { f ->
        testCtx.assets.open(name).use { i -> f.outputStream().use { i.copyTo(it) } }
    }

    private companion object { const val FLAC_MIME = "flac" }

    private data class Probe(val mime: String, val rate: Int, val channels: Int, val durationMs: Long)

    private fun probe(f: File): Probe {
        val ex = MediaExtractor()
        ex.setDataSource(f.absolutePath)
        val fmt = ex.getTrackFormat(0)
        ex.release()
        val r = MediaMetadataRetriever()
        r.setDataSource(f.absolutePath)
        val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: -1
        r.release()
        return Probe(fmt.getString(MediaFormat.KEY_MIME)!!, fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE),
            fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT), d)
    }

    private fun check(src: File, opts: ExportOptions, range: Range?, expectMs: Long, expectMime: String, expectCh: Int) =
        runBlocking {
            val name = "${src.nameWithoutExtension}-${opts.format.ext}-${opts.bitrateKbps ?: "orig"}${if (range != null) "-clip" else ""}"
            val out = File(dir, "$name.${opts.format.ext}")
            processor.extractAudio(Uri.fromFile(src), out, listOfNotNull(range), opts) {}
            val p = probe(out)
            val kbps = out.length() * 8 / p.durationMs.coerceAtLeast(1)
            println("FMT $name: $p size=${out.length()} ~${kbps}kbps")
            if (expectMime == FLAC_MIME) {
                // 안드로이드 FLAC 추출기는 디코딩된 audio/raw 로 노출하므로 파일 시그니처로 확인
                assertEquals(name, "fLaC", out.inputStream().use { s -> ByteArray(4).also { s.read(it) }.toString(Charsets.ISO_8859_1) })
            } else {
                assertEquals(name, expectMime, p.mime)
            }
            assertEquals(name, expectCh, p.channels)
            assertTrue("$name duration ${p.durationMs} ≈ $expectMs", abs(p.durationMs - expectMs) < 300)
            opts.bitrateKbps?.let { want ->
                assertTrue("$name bitrate $kbps ≈ $want", abs(kbps - want) <= want * 0.15 + 8)
            }
            out
        }

    @Test
    fun allFormats() {
        val mono = asset("sample_video.mp4")       // AAC 모노 44.1k, 12초
        val stereo = asset("stereo48.mp4")         // AAC 스테레오 48k, 10초
        val surround = asset("surround51.mp4")     // AAC 5.1 48k, 6초

        for (kbps in listOf(96, 192, 320)) check(stereo, ExportOptions(OutputFormat.MP3, kbps), null, 10_000, "audio/mpeg", 2)
        check(mono, ExportOptions(OutputFormat.MP3, 128), null, 12_000, "audio/mpeg", 1)
        check(stereo, ExportOptions(OutputFormat.MP3, 192), Range(2_000, 5_500), 3_500, "audio/mpeg", 2)
        check(surround, ExportOptions(OutputFormat.MP3, 192), null, 6_000, "audio/mpeg", 2)

        for (kbps in listOf(96, 256)) check(stereo, ExportOptions(OutputFormat.M4A, kbps), null, 10_000, "audio/mp4a-latm", 2)

        val flac = check(stereo, ExportOptions(OutputFormat.FLAC, null), null, 10_000, FLAC_MIME, 2)
        check(mono, ExportOptions(OutputFormat.FLAC, null), Range(1_000, 4_000), 3_000, FLAC_MIME, 1)
        check(surround, ExportOptions(OutputFormat.FLAC, null), null, 6_000, FLAC_MIME, 2)

        val wav = check(stereo, ExportOptions(OutputFormat.WAV, null), null, 10_000, "audio/raw", 2)
        // 48kHz × 2ch × 16bit × 10초 + 헤더 44바이트 (±0.1초)
        assertTrue("WAV size ${wav.length()}", abs(wav.length() - (44 + 48_000L * 4 * 10)) < 48_000L * 4 / 10)
        check(surround, ExportOptions(OutputFormat.WAV, null), Range(1_000, 3_000), 2_000, "audio/raw", 2)

        // 각 형식에 태그 + 커버 저장/읽기
        val cover = MediaProcessor.frameAt(ctx, Uri.fromFile(stereo), 2_000)!!.toJpeg()
        val mp3 = File(dir, "stereo48-mp3-192.mp3")
        val m4a = File(dir, "stereo48-m4a-256.m4a")
        for (f in listOf(mp3, m4a, flac, wav)) {
            TagManager.write(f, AudioTags(title = "제목 ${f.extension}", artist = "아티스트", cover = cover, coverMime = "image/jpeg"))
            val back = TagManager.read(f)
            println("FMT tags ${f.name}: title=${back.title} cover=${back.cover?.size}")
            assertEquals("제목 ${f.extension}", back.title)
            assertArrayEquals("cover ${f.name}", cover, back.cover)
            assertTrue("${f.name} still decodes", probe(f).durationMs > 9_000)
        }
    }
}
