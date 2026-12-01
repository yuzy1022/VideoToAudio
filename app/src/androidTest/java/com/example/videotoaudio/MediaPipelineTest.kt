package com.example.videotoaudio

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.videotoaudio.data.AudioTags
import com.example.videotoaudio.data.TagManager
import com.example.videotoaudio.media.ExportOptions
import com.example.videotoaudio.media.MediaProcessor
import com.example.videotoaudio.media.OutputFormat
import com.example.videotoaudio.media.MediaProcessor.Companion.toJpeg
import com.example.videotoaudio.media.Range
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** 실제 기기/에뮬레이터에서 변환·자르기·붙이기·태그 기능을 끝까지 실행해 본다. */
@RunWith(AndroidJUnit4::class)
class MediaPipelineTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val testCtx = InstrumentationRegistry.getInstrumentation().context
    private val dir = File(ctx.cacheDir, "pipeline-test").apply { deleteRecursively(); mkdirs() }
    private val processor = MediaProcessor(ctx)

    private fun asset(name: String) = File(dir, name).also { f ->
        testCtx.assets.open(name).use { i -> f.outputStream().use { i.copyTo(it) } }
    }

    private fun probe(f: File): Pair<Long, Boolean> {
        val r = MediaMetadataRetriever()
        r.setDataSource(f.absolutePath)
        val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        val video = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
        r.release()
        return d to video
    }

    private fun assertDuration(f: File, expectedMs: Long) {
        val (d, video) = probe(f)
        println("PIPELINE ${f.name}: ${d}ms, ${f.length()} bytes, video=$video")
        assertTrue("${f.name} should be audio only", !video)
        assertTrue("${f.name} duration $d ≈ $expectedMs", kotlin.math.abs(d - expectedMs) < 400)
    }

    @Test
    fun fullPipeline() = runBlocking {
        val video = asset("sample_video.mp4")
        val mp3 = asset("song.mp3")

        // 1. 비디오 → 오디오 (원본 복사)
        val a = File(dir, "a.m4a")
        processor.extractAudio(Uri.fromFile(video), a, emptyList(), ExportOptions(OutputFormat.M4A, null)) {}
        assertDuration(a, 12_000)

        // 1b. 비디오 → 오디오 (재인코딩 + 구간)
        val b = File(dir, "b.m4a")
        processor.extractAudio(Uri.fromFile(video), b, listOf(Range(2_000, 6_000)), ExportOptions(OutputFormat.M4A, 128)) {}
        assertDuration(b, 4_000)

        // 2. 태그 + 썸네일
        val frame = MediaProcessor.frameAt(ctx, Uri.fromFile(video), 3_000)
        assertNotNull(frame)
        val cover = frame!!.toJpeg()
        val tags = AudioTags(title = "테스트 제목", artist = "아티스트", album = "앨범", year = "2026",
            track = "3", genre = "Pop", lyrics = "가사 한 줄\n두 줄", cover = cover, coverMime = "image/jpeg")
        TagManager.write(a, tags)
        val back = TagManager.read(a)
        assertEquals("테스트 제목", back.title)
        assertEquals("아티스트", back.artist)
        assertEquals("2026", back.year)
        assertEquals("3", back.track)
        assertEquals("가사 한 줄\n두 줄", back.lyrics)
        assertArrayEquals(cover, back.cover)
        // 안드로이드 시스템도 태그를 인식하는지
        MediaMetadataRetriever().apply {
            setDataSource(a.absolutePath)
            assertEquals("테스트 제목", extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
            assertNotNull(embeddedPicture)
            release()
        }
        assertDuration(a, 12_000) // 태그 쓰기 후에도 재생 가능
        val covered = File(dir, "covered.m4a").also { a.copyTo(it, true) }
        // 커버 제거
        TagManager.write(a, back.copy(cover = null))
        assertEquals(null, TagManager.read(a).cover)

        // 3a. 자르기 - 구간 남기기
        val c = File(dir, "c.m4a")
        processor.trim(Uri.fromFile(a), 12_000, Range(1_000, 3_500), removeSelection = false, c, ExportOptions(OutputFormat.M4A, 128)) {}
        assertDuration(c, 2_500)
        TagManager.copy(a, c) { it.copy(title = "잘라낸 것") }
        assertEquals("잘라낸 것", TagManager.read(c).title)

        // 3b. 자르기 - 구간 삭제
        val d = File(dir, "d.m4a")
        processor.trim(Uri.fromFile(a), 12_000, Range(4_000, 9_000), removeSelection = true, d, ExportOptions(OutputFormat.M4A, 128)) {}
        assertDuration(d, 7_000)

        // 3c. 붙이기 (m4a 44.1kHz + mp3 48kHz)
        val e = File(dir, "e.m4a")
        processor.merge(listOf(Uri.fromFile(c) to null, Uri.fromFile(b) to null, Uri.fromFile(mp3) to null), e) {}
        assertDuration(e, 2_500 + 4_000 + 5_000)

        // 3d. 커버가 들어간 파일을 앞에 두고 붙이기 (mdat 이동 후 오프셋 보정 확인)
        val f = File(dir, "f.m4a")
        processor.merge(listOf(Uri.fromFile(covered) to null, Uri.fromFile(c) to null), f) {}
        assertDuration(f, 12_000 + 2_500)
        val g = File(dir, "g.m4a")
        processor.trim(Uri.fromFile(covered), 12_000, Range(4_000, 9_000), removeSelection = true, g, ExportOptions(OutputFormat.M4A, 128)) {}
        assertDuration(g, 7_000)

        // mp3 태그
        TagManager.write(mp3, AudioTags(title = "MP3 제목", cover = cover))
        assertEquals("MP3 제목", TagManager.read(mp3).title)
    }
}
