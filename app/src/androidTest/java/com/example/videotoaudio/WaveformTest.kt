package com.example.videotoaudio

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.videotoaudio.media.WavSink
import com.example.videotoaudio.media.Waveform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** 소리 그래프: 소리 있는 곳·무음 구간이 제 위치에 나오는지 */
@RunWith(AndroidJUnit4::class)
class WaveformTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val testCtx = InstrumentationRegistry.getInstrumentation().context
    private val dir = File(ctx.cacheDir, "wave-test").apply { deleteRecursively(); mkdirs() }

    private fun read(f: File): Waveform {
        var last: Waveform? = null
        Waveform.read(ctx, Uri.fromFile(f), checkCancelled = {}) { last = it }
        return last!!
    }

    @Test
    fun silenceIsFound() {
        // 1초 소리 + 1초 무음 + 1초 소리 (44.1 kHz 모노)
        val rate = 44100
        val wav = File(dir, "tone_gap.wav")
        val pcm = ShortArray(rate * 3) { i ->
            if (i in rate until rate * 2) 0 else (sin(2 * PI * 440 * i / rate) * 16000).toInt().toShort()
        }
        WavSink(wav).apply { start(rate, 1); write(pcm, pcm.size); finish(); release() }

        val w = read(wav)
        assertTrue(w.complete)
        assertEquals(3000.0, w.coveredMs.toDouble(), 40.0)
        fun lv(a: Long, b: Long) = Waveform.level(w.peak(a, b))
        assertTrue("소리 0~0.9초", lv(0, 900) > 0.8f)
        assertTrue("무음 1.05~1.95초", lv(1050, 1950) < Waveform.SILENCE_LEVEL)
        assertTrue("소리 2.1~3초", lv(2100, 3000) > 0.8f)
        // 무음 경계가 0.05초 안에서 잡힌다
        assertTrue(lv(960, 1000) > 0.8f && lv(1000, 1040) < Waveform.SILENCE_LEVEL)
    }

    @Test
    fun videoAudioTrackAndNoAudio() {
        val video = File(dir, "sample_video.mp4").also { f -> testCtx.assets.open(f.name).use { i -> f.outputStream().use { i.copyTo(it) } } }
        val w = read(video)
        assertTrue(w.coveredMs > 1000)
        val silent = File(dir, "portrait_noaudio.mp4").also { f -> testCtx.assets.open(f.name).use { i -> f.outputStream().use { i.copyTo(it) } } }
        try { read(silent); fail("소리 없는 영상은 오류여야 함") } catch (e: IllegalStateException) { }
    }
}
