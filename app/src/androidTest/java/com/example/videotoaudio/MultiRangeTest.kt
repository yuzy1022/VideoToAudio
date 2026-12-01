package com.example.videotoaudio

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.videotoaudio.data.MediaFiles
import com.example.videotoaudio.media.ExportOptions
import com.example.videotoaudio.media.MediaProcessor
import com.example.videotoaudio.media.OutputFormat
import com.example.videotoaudio.media.Range
import com.example.videotoaudio.ui.formatPrecise
import com.example.videotoaudio.ui.parseTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** 여러 구간 추출, 자르기 형식 선택, 시간 입력 파싱, 기기 파일 덮어쓰기 검증 */
@RunWith(AndroidJUnit4::class)
class MultiRangeTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val testCtx = InstrumentationRegistry.getInstrumentation().context
    private val dir = File(ctx.cacheDir, "multi-test").apply { deleteRecursively(); mkdirs() }
    private val processor = MediaProcessor(ctx)

    private fun asset(name: String) = File(dir, name).also { f ->
        testCtx.assets.open(name).use { i -> f.outputStream().use { i.copyTo(it) } }
    }

    private fun durationMs(f: File): Long = MediaMetadataRetriever().run {
        setDataSource(f.absolutePath)
        val d = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        release()
        d
    }

    private fun assertDuration(f: File, expect: Long) {
        val d = durationMs(f)
        println("MULTI ${f.name}: ${d}ms (expect $expect) size=${f.length()}")
        assertTrue("${f.name} duration $d ≈ $expect", abs(d - expect) < 250)
    }

    private fun extract(src: File, name: String, ranges: List<Range>, opts: ExportOptions): File = runBlocking {
        File(dir, "$name.${opts.format.ext}").also { processor.extractAudio(Uri.fromFile(src), it, ranges, opts) {} }
    }

    /** WAV 의 PCM 데이터 부분 (44바이트 헤더 제외) */
    private fun pcm(f: File) = f.readBytes().copyOfRange(44, f.length().toInt())

    private fun shorts(b: ByteArray) = IntArray(b.size / 2) { (b[it * 2].toInt() and 0xFF) or (b[it * 2 + 1].toInt() shl 8) }

    @Test
    fun multipleRanges() {
        val stereo = asset("stereo48.mp4")    // 10초
        val ranges = listOf(Range(1_000, 3_000), Range(5_000, 6_000), Range(8_000, 9_500))  // 합계 4.5초
        assertDuration(extract(stereo, "mp3", ranges, ExportOptions(OutputFormat.MP3, 192)), 4_500)
        assertDuration(extract(stereo, "m4a-128", ranges, ExportOptions(OutputFormat.M4A, 128)), 4_500)
        assertDuration(extract(stereo, "m4a-orig", ranges, ExportOptions(OutputFormat.M4A, null)), 4_500)
        assertDuration(extract(stereo, "flac", ranges, ExportOptions(OutputFormat.FLAC, null)), 4_500)
        val wav = extract(stereo, "wav", ranges, ExportOptions(OutputFormat.WAV, null))
        // 48kHz 스테레오 16비트 → 4.5초 = 864,000바이트 (샘플 단위로 정확해야 함)
        assertEquals(48_000L * 4 * 9 / 2, wav.length() - 44)

        // 목록 순서대로 이어 붙는지: [6~8초, 1~2초] == (6~8초) + (1~2초)
        // (디코더를 이어 쓰는 경우 이음매 근처에서 ±몇 단계 반올림 차이만 허용)
        val wavOpts = ExportOptions(OutputFormat.WAV, null)
        val joined = extract(stereo, "joined", listOf(Range(6_000, 8_000), Range(1_000, 2_000)), wavOpts)
        val partA = extract(stereo, "partA", listOf(Range(6_000, 8_000)), wavOpts)
        val partB = extract(stereo, "partB", listOf(Range(1_000, 2_000)), wavOpts)
        val expect = shorts(pcm(partA) + pcm(partB))
        val actual = shorts(pcm(joined))
        assertEquals(expect.size, actual.size)
        val maxDiff = expect.indices.maxOf { abs(expect[it] - actual[it]) }
        println("MULTI joined maxDiff=$maxDiff")
        assertTrue("max sample diff $maxDiff", maxDiff <= 8)

        // 5.1 원본 + 마지막 구간이 끝까지(end = null)
        val surround = asset("surround51.mp4")  // 6초
        assertDuration(extract(surround, "surround", listOf(Range(0, 1_000), Range(4_000, null)), ExportOptions(OutputFormat.MP3, 128)), 3_000)

        // 1시간짜리처럼 긴 구간 목록도 처리 (12초 모노 영상에서 10개 구간)
        val mono = asset("sample_video.mp4")
        val many = (0 until 10).map { Range(it * 1_100L, it * 1_100L + 500) }
        assertDuration(extract(mono, "many", many, ExportOptions(OutputFormat.MP3, 128)), 5_000)
    }

    @Test
    fun trimWithFormats() = runBlocking {
        val song = asset("song.mp3")   // 5초 MP3
        val keep = File(dir, "keep.mp3")
        processor.trim(Uri.fromFile(song), 5_000, Range(1_000, 3_000), false, keep, ExportOptions(OutputFormat.MP3, 128)) {}
        assertDuration(keep, 2_000)
        val cut = File(dir, "cut.flac")
        processor.trim(Uri.fromFile(song), 5_000, Range(1_000, 3_000), true, cut, ExportOptions(OutputFormat.FLAC, null)) {}
        assertDuration(cut, 3_000)
        assertEquals(listOf(Range(0, 1_000), Range(3_000, null)), MediaProcessor.trimRanges(5_000, Range(1_000, 3_000), true))
        // 여러 구간 삭제: 시간 순서로 정렬, 겹치는 구간은 합쳐서 뺀다
        assertEquals(
            listOf(Range(0, 1_000), Range(2_000, 3_000), Range(4_000, null)),
            MediaProcessor.trimPieces(5_000, listOf(Range(3_000, 4_000), Range(1_000, 2_000)), true),
        )
        assertEquals(
            listOf(Range(0, 1_000), Range(3_000, null)),
            MediaProcessor.trimPieces(5_000, listOf(Range(1_000, 2_500), Range(2_000, 3_000)), true),
        )
        // 여러 구간 남기기: 목록 순서 그대로
        assertEquals(
            listOf(Range(3_000, 4_000), Range(1_000, 2_000)),
            MediaProcessor.trimPieces(5_000, listOf(Range(3_000, 4_000), Range(1_000, 2_000)), false),
        )
        // 여러 구간 삭제 후 하나로: 5초 - 2초 = 3초
        val multi = File(dir, "multi-cut.mp3")
        processor.extractAudio(Uri.fromFile(song), multi,
            MediaProcessor.trimPieces(5_000, listOf(Range(1_000, 2_000), Range(3_000, 4_000)), true),
            ExportOptions(OutputFormat.MP3, 128)) {}
        assertDuration(multi, 3_000)
    }

    @Test
    fun timeParsing() {
        assertEquals(65_000L, parseTime("1:05"))
        assertEquals(65_500L, parseTime("1:05.5"))
        assertEquals(65_250L, parseTime("1:05,25"))
        assertEquals(3_723_125L, parseTime("1:02:03.125"))
        assertEquals(75_200L, parseTime("75.2"))
        assertEquals(5_400_000L, parseTime("90:00"))
        assertEquals(1_800_000L, parseTime(" 30:00 "))
        assertNull(parseTime("1:75"))
        assertNull(parseTime("abc"))
        assertNull(parseTime("-5"))
        assertNull(parseTime("1:2:3:4"))
        assertNull(parseTime(""))
        for (ms in listOf(0L, 65_000L, 65_500L, 65_250L, 3_723_125L, 59_999L)) {
            assertEquals(ms, parseTime(formatPrecise(ms)))
        }
        assertEquals("1:02:03.125", formatPrecise(3_723_125L))
        assertEquals("1:05.5", formatPrecise(65_500L))
    }

    @Test
    fun overwriteTruncates() {
        val target = File(dir, "target.bin").apply { writeBytes(ByteArray(10_000) { 7 }) }
        val src = File(dir, "src.bin").apply { writeBytes(ByteArray(1_000) { 3 }) }
        MediaFiles.overwrite(ctx, Uri.fromFile(target), src)
        assertArrayEquals(src.readBytes(), target.readBytes())
    }

    /** 기기 파일(MediaStore 콘텐츠 URI)을 라이브러리 없이 열어 태그를 고치고 원본에 덮어쓰기 */
    @Test
    fun deviceFileOverwrite() {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        val resolver = ctx.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Downloads.DISPLAY_NAME, "device-test-${System.nanoTime()}.mp3")
            put(android.provider.MediaStore.Downloads.MIME_TYPE, "audio/mpeg")
        }
        val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        try {
            resolver.openOutputStream(uri)!!.use { o -> testCtx.assets.open("song.mp3").use { it.copyTo(o) } }
            assertEquals("mp3", MediaFiles.ext(MediaFiles.nameWithExt(ctx, uri)))
            val work = MediaFiles.copyToDir(ctx, uri, File(dir, "work"))
            com.example.videotoaudio.data.TagManager.write(work, com.example.videotoaudio.data.AudioTags(title = "기기에서 고친 제목"))
            MediaFiles.overwrite(ctx, uri, work)
            val back = File(dir, "back.mp3")
            resolver.openInputStream(uri)!!.use { i -> back.outputStream().use { i.copyTo(it) } }
            assertArrayEquals(work.readBytes(), back.readBytes())
            assertEquals("기기에서 고친 제목", com.example.videotoaudio.data.TagManager.read(back).title)

            // 자르기 결과(더 짧은 파일)로 덮어써도 뒤에 옛 데이터가 남지 않는지
            val short = File(dir, "short.mp3")
            runBlocking { processor.trim(Uri.fromFile(work), 5_000, Range(0, 1_000), false, short, ExportOptions(OutputFormat.MP3, 128)) {} }
            MediaFiles.overwrite(ctx, uri, short)
            resolver.openInputStream(uri)!!.use { i -> back.outputStream().use { i.copyTo(it) } }
            assertEquals(short.length(), back.length())
            assertDuration(back, 1_000)
        } finally {
            resolver.delete(uri, null, null)
        }
    }
}
