package com.example.videotoaudio

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.videotoaudio.data.AudioTags
import com.example.videotoaudio.data.LibrarySource
import com.example.videotoaudio.data.MediaLibrary
import com.example.videotoaudio.data.TagManager
import com.example.videotoaudio.media.MediaProcessor
import com.example.videotoaudio.media.Range
import com.example.videotoaudio.media.VideoClip
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.abs

/** 영상 자르기·붙이기, 영상 태그 편집, 라이브러리(위치만 기억) 검증 */
@RunWith(AndroidJUnit4::class)
class VideoEditTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val testCtx = InstrumentationRegistry.getInstrumentation().context
    private val dir = File(ctx.cacheDir, "video-test").apply { deleteRecursively(); mkdirs() }
    private val processor = MediaProcessor(ctx)

    private fun asset(name: String) = File(dir, name).also { f ->
        testCtx.assets.open(name).use { i -> f.outputStream().use { i.copyTo(it) } }
    }

    private class Info(val durationMs: Long, val width: Int, val height: Int, val rotation: Int, val hasAudio: Boolean, val hasVideo: Boolean) {
        val displayW get() = if (rotation % 180 != 0) height else width
        val displayH get() = if (rotation % 180 != 0) width else height
    }

    private fun info(f: File): Info = MediaMetadataRetriever().run {
        setDataSource(f.absolutePath)
        fun k(key: Int) = extractMetadata(key)
        val i = Info(
            k(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong(),
            k(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 0,
            k(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 0,
            k(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0,
            k(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
            k(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes",
        )
        release()
        i
    }

    private fun clip(f: File, r: Range?): VideoClip {
        val i = info(f)
        return VideoClip(Uri.fromFile(f), r, i.width, i.height, i.rotation, i.hasAudio)
    }

    /** 트랙별 (MIME, 샘플 데이터·시각) 해시 — 태그를 고쳐도 영상·소리 데이터가 그대로인지 비교 */
    private fun trackHashes(f: File): List<String> {
        val probe = MediaExtractor().apply { setDataSource(f.absolutePath) }
        val n = probe.trackCount
        probe.release()
        return (0 until n).map { t ->
            val ex = MediaExtractor().apply { setDataSource(f.absolutePath); selectTrack(t) }
            val md = MessageDigest.getInstance("MD5")
            val buf = ByteBuffer.allocate(4 * 1024 * 1024)
            var count = 0
            while (true) {
                buf.clear()
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                val bytes = ByteArray(size)
                buf.get(bytes, 0, size)
                md.update(bytes)
                md.update(ex.sampleTime.toString().toByteArray())
                count++
                ex.advance()
            }
            val mime = ex.getTrackFormat(t).getString(MediaFormat.KEY_MIME)
            ex.release()
            "$mime:$count:" + md.digest().joinToString("") { "%02x".format(it) }
        }
    }

    @Test
    fun trimVideo() = runBlocking {
        val src = asset("sample_video.mp4")  // 12초 640x360
        val keep = File(dir, "keep.mp4")
        processor.editVideo(MediaProcessor.trimRanges(12_000, Range(2_000, 5_000), false).map { clip(src, it) }, keep) {}
        val k = info(keep)
        println("VIDEO keep ${k.durationMs}ms ${k.width}x${k.height} audio=${k.hasAudio}")
        assertTrue("keep ${k.durationMs}", abs(k.durationMs - 3_000) < 300)
        assertTrue(k.hasVideo && k.hasAudio)
        assertEquals(640, k.width)

        val cut = File(dir, "cut.mp4")
        processor.editVideo(MediaProcessor.trimRanges(12_000, Range(2_000, 5_000), true).map { clip(src, it) }, cut) {}
        val c = info(cut)
        println("VIDEO cut ${c.durationMs}ms")
        assertTrue("cut ${c.durationMs}", abs(c.durationMs - 9_000) < 400)

        // 두 구간(2~4초, 7~9초) 삭제 → 남는 3구간 합계 8초
        val multi = File(dir, "multi.mp4")
        val pieces = MediaProcessor.trimPieces(12_000, listOf(Range(7_000, 9_000), Range(2_000, 4_000)), true)
        assertEquals(3, pieces.size)
        processor.editVideo(pieces.map { clip(src, it) }, multi) {}
        val mm = info(multi)
        println("VIDEO multi ${mm.durationMs}ms")
        assertTrue("multi ${mm.durationMs}", abs(mm.durationMs - 8_000) < 400)
    }

    @Test
    fun mergeVideosOfDifferentSizes() = runBlocking {
        val a = asset("sample_video.mp4")       // 640x360, 소리 있음, 12초
        val b = asset("portrait_noaudio.mp4")   // 360x640, 소리 없음, 3초
        val c = asset("rotated.mp4")            // 320x240 + 90도 회전, 3초
        val out = File(dir, "merged.mp4")
        processor.editVideo(listOf(clip(a, null), clip(b, null), clip(c, null)), out) {}
        val m = info(out)
        println("VIDEO merged ${m.durationMs}ms ${m.width}x${m.height} rot=${m.rotation} audio=${m.hasAudio}")
        assertTrue("merged ${m.durationMs}", abs(m.durationMs - 18_000) < 600)
        assertTrue(m.hasAudio && m.hasVideo)
        assertEquals(640, m.displayW)
        assertEquals(360, m.displayH)

        // 세로 영상을 먼저 넣으면 결과도 세로
        val out2 = File(dir, "merged2.mp4")
        processor.editVideo(listOf(clip(c, Range(0, 1_000)), clip(a, Range(0, 1_000))), out2) {}
        val m2 = info(out2)
        println("VIDEO merged2 ${m2.durationMs}ms ${m2.width}x${m2.height} rot=${m2.rotation}")
        assertEquals(240, m2.displayW)
        assertEquals(320, m2.displayH)
    }

    @Test
    fun videoTagsKeepMediaIntact() = runBlocking {
        val cover = ByteArray(150_000).also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() }
        val media3Out = File(dir, "media3.mp4")
        processor.editVideo(listOf(clip(asset("sample_video.mp4"), Range(1_000, 4_000))), media3Out) {}
        for (f in listOf(asset("sample_video.mp4"), asset("sample_faststart.mp4"), media3Out)) {
            val before = trackHashes(f)
            TagManager.write(f, AudioTags(title = "영상 제목", artist = "만든 사람", comment = "설명", cover = cover, coverMime = "image/jpeg"))
            val after = trackHashes(f)
            println("VIDEO tags ${f.name}: $after")
            assertEquals("${f.name} 데이터가 바뀌면 안 됨", before, after)
            val t = TagManager.read(f)
            assertEquals("영상 제목", t.title)
            assertEquals("만든 사람", t.artist)
            assertEquals(cover.size, t.cover?.size)
            // 두 번째 저장 (커버 제거) 도 안전해야 함
            TagManager.write(f, t.copy(cover = null, title = "두 번째"))
            assertEquals(before, trackHashes(f))
            assertEquals("두 번째", TagManager.read(f).title)
            val mmr = MediaMetadataRetriever().apply { setDataSource(f.absolutePath) }
            assertEquals("두 번째", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
            mmr.release()
        }
    }

    @Test
    fun libraryOnlyRemembersLocations() {
        val lib = MediaLibrary(ctx)
        val f = asset("song.mp3")
        val uri = Uri.fromFile(f)
        lib.remove(uri)
        lib.add(uri, LibrarySource.RECENT)
        lib.add(uri, LibrarySource.ADDED)
        val e = lib.list(null).first { it.uri == uri }
        assertEquals(setOf(LibrarySource.RECENT, LibrarySource.ADDED), e.sources)
        assertFalse(e.isVideo)
        val meta = lib.meta(e)
        assertTrue(meta.durationMs in 4_500..5_500)
        assertNotNull(lib.describe(Uri.fromFile(asset("sample_video.mp4"))))
        assertTrue(lib.describe(Uri.fromFile(asset("sample_video.mp4")))!!.isVideo)
        // 파일이 사라지면 목록에서 자동 정리
        f.delete()
        assertTrue(lib.list(null).none { it.uri == uri })
        assertFalse(lib.contains(uri))
    }

    /** 영상 + 오디오를 섞어 소리만 이어 MP3·M4A 로 (붙이기 → 오디오로 변환) */
    @Test
    fun mergeVideoAndAudioIntoAudio() = runBlocking {
        val video = asset("sample_video.mp4")
        val song = asset("song.mp3")
        val total = info(video).durationMs + MediaMetadataRetriever().run {
            setDataSource(song.absolutePath)
            extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong().also { release() }
        }
        for (format in listOf(com.example.videotoaudio.media.OutputFormat.M4A, com.example.videotoaudio.media.OutputFormat.MP3)) {
            val out = File(dir, "mixed.${format.ext}")
            processor.mergeAudio(listOf(Uri.fromFile(video), Uri.fromFile(song)), out,
                com.example.videotoaudio.media.ExportOptions(format, 192)) {}
            val i = info(out)
            assertTrue("소리 있음", i.hasAudio)
            assertFalse("영상 없음", i.hasVideo)
            assertTrue("$format 길이 ${i.durationMs} ≈ $total", abs(i.durationMs - total) < 400)
            assertFalse("임시 파일 정리", File(dir, "mixed.merge.m4a").exists())
        }
    }

    /** 영상의 여러 구간을 오디오(MP3)로 (자르기 → 오디오로 변환) */
    @Test
    fun trimVideoToAudio() = runBlocking {
        val video = asset("sample_video.mp4")
        val out = File(dir, "cut.mp3")
        val pieces = MediaProcessor.trimPieces(info(video).durationMs, listOf(Range(1000, 3000), Range(5000, 6000)), false)
        processor.extractAudio(Uri.fromFile(video), out, pieces,
            com.example.videotoaudio.media.ExportOptions(com.example.videotoaudio.media.OutputFormat.MP3, 128)) {}
        val i = info(out)
        assertFalse(i.hasVideo)
        assertTrue("길이 ${i.durationMs} ≈ 3000", abs(i.durationMs - 3000) < 150)
    }
}
