package com.example.videotoaudio.media

import android.content.Context
import android.net.Uri
import kotlin.math.abs
import kotlin.math.log10

/**
 * 소리 그래프 데이터: [bucketMs] 마다 가장 큰 소리 크기(0~1, 최대 진폭 기준).
 * 읽는 중에는 앞부분만 들어 있고 [complete] 가 false 다.
 */
class Waveform(val bucketMs: Int, val peaks: FloatArray, val complete: Boolean) {
    val coveredMs: Long get() = peaks.size.toLong() * bucketMs

    /** [fromMs, toMs) 구간의 가장 큰 소리 (0~1). 아직 읽지 않은 부분은 -1 */
    fun peak(fromMs: Long, toMs: Long): Float {
        val a = (fromMs / bucketMs).coerceAtLeast(0)
        val b = ((toMs + bucketMs - 1) / bucketMs).coerceAtLeast(a + 1)
        if (a >= peaks.size) return -1f
        var m = 0f
        for (i in a until minOf(b, peaks.size.toLong())) m = maxOf(m, peaks[i.toInt()])
        return m
    }

    companion object {
        const val BUCKET_MS = 20

        /** 진폭 → 그래프 높이(0~1). 작은 소리도 보이도록 데시벨(-60 dB ~ 0 dB) 기준으로 그린다 */
        fun level(peak: Float): Float =
            if (peak <= 0.001f) 0f else ((20f * log10(peak) + 60f) / 60f).coerceIn(0f, 1f)

        /** 이 크기(-50 dB) 아래면 무음으로 본다 */
        const val SILENCE_LEVEL = 10f / 60f

        /**
         * 파일의 오디오를 끝까지 디코딩해 소리 그래프를 만든다.
         * 읽는 동안 [onUpdate] 로 앞부분을 여러 번 알려 준다.
         */
        fun read(context: Context, uri: Uri, checkCancelled: () -> Unit, onUpdate: (Waveform) -> Unit) {
            val sink = PeakSink(onUpdate)
            PcmDecoder(context, uri, emptyList()).decodeTo(sink, onProgress = {}, checkCancelled = checkCancelled)
        }
    }
}

/** PCM 을 받아 구간별 최대 진폭을 모은다 */
private class PeakSink(private val onUpdate: (Waveform) -> Unit) : PcmSink {
    private var channels = 1
    private var framesPerBucket = 1
    private var inBucket = 0
    private var current = 0
    private var peaks = FloatArray(4096)
    private var count = 0
    private var lastUpdate = 0L

    override fun start(sampleRate: Int, channels: Int) {
        this.channels = channels
        framesPerBucket = (sampleRate.toLong() * Waveform.BUCKET_MS / 1000).toInt().coerceAtLeast(1)
        lastUpdate = System.currentTimeMillis()
    }

    override fun write(pcm: ShortArray, frames: Int) {
        var i = 0
        for (f in 0 until frames) {
            for (c in 0 until channels) {
                val v = abs(pcm[i++].toInt())
                if (v > current) current = v
            }
            if (++inBucket == framesPerBucket) push()
        }
        val now = System.currentTimeMillis()
        if (now - lastUpdate > 300) {
            lastUpdate = now
            onUpdate(snapshot(false))
        }
    }

    private fun push() {
        if (count == peaks.size) peaks = peaks.copyOf(peaks.size * 2)
        peaks[count++] = (current / 32768f).coerceAtMost(1f)
        current = 0
        inBucket = 0
    }

    private fun snapshot(complete: Boolean) = Waveform(Waveform.BUCKET_MS, peaks.copyOf(count), complete)

    override fun finish() {
        if (inBucket > 0) push()
        onUpdate(snapshot(true))
    }

    override fun release() {}
}
