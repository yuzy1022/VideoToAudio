package com.example.videotoaudio.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 변환 결과 파일 형식 */
enum class OutputFormat(
    val ext: String,
    val label: String,
    /** 선택 가능한 비트레이트(kbps). 비어 있으면 무손실 형식 */
    val bitrates: List<Int>,
    val defaultBitrate: Int?,
    val description: String,
) {
    M4A("m4a", "M4A", listOf(96, 128, 160, 192, 256), 192, "AAC · 대부분의 기기·앱과 호환, 같은 용량 대비 음질 좋음"),
    MP3("mp3", "MP3", listOf(96, 128, 160, 192, 256, 320), 192, "가장 널리 쓰이는 형식 · 오래된 기기·차량 오디오와도 호환"),
    FLAC("flac", "FLAC", emptyList(), null, "무손실 압축 · 원음 그대로, WAV의 약 절반 용량"),
    WAV("wav", "WAV", emptyList(), null, "무압축 PCM 16비트 · 편집용, 용량이 가장 큼"),
}

/**
 * 변환 옵션.
 * [bitrateKbps] 가 null 이고 형식이 M4A 면 원본 오디오 스트림을 재인코딩 없이 복사한다.
 */
data class ExportOptions(val format: OutputFormat, val bitrateKbps: Int?)

// ── MP3 (LAME, JNI) ──────────────────────────────────────

object Mp3Encoder {
    init {
        System.loadLibrary("mp3encoder")
    }

    @JvmStatic external fun nativeInit(sampleRate: Int, channels: Int, bitrateKbps: Int): Long
    @JvmStatic external fun nativeOutputSampleRate(handle: Long): Int
    @JvmStatic external fun nativeEncode(handle: Long, pcm: ShortArray, frames: Int, channels: Int, out: ByteArray): Int
    @JvmStatic external fun nativeFlush(handle: Long, out: ByteArray): Int
    @JvmStatic external fun nativeClose(handle: Long)
}

/** 디코딩된 16비트 PCM 을 받아 파일로 쓰는 인코더 */
interface PcmSink {
    fun start(sampleRate: Int, channels: Int)
    /** [pcm] 은 인터리브된 샘플, [frames] 는 채널당 샘플 수 */
    fun write(pcm: ShortArray, frames: Int)
    fun finish()
    fun release()
}

class Mp3Sink(private val file: File, private val bitrateKbps: Int) : PcmSink {
    private var handle = 0L
    private var channels = 2
    private var out: BufferedOutputStream? = null
    private var buf = ByteArray(0)

    override fun start(sampleRate: Int, channels: Int) {
        this.channels = channels
        handle = Mp3Encoder.nativeInit(sampleRate, channels, bitrateKbps)
        check(handle != 0L) { "MP3 인코더를 시작할 수 없습니다 (${sampleRate}Hz, ${channels}ch)" }
        out = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
    }

    override fun write(pcm: ShortArray, frames: Int) {
        val need = (frames * 1.25 + 7200).toInt()
        if (buf.size < need) buf = ByteArray(need)
        val n = Mp3Encoder.nativeEncode(handle, pcm, frames, channels, buf)
        check(n >= 0) { "MP3 인코딩 오류 ($n)" }
        out!!.write(buf, 0, n)
    }

    override fun finish() {
        if (buf.size < 7200) buf = ByteArray(7200)
        val n = Mp3Encoder.nativeFlush(handle, buf)
        if (n > 0) out!!.write(buf, 0, n)
        out!!.flush()
    }

    override fun release() {
        runCatching { out?.close() }
        if (handle != 0L) Mp3Encoder.nativeClose(handle)
        handle = 0L
    }
}

// ── WAV ───────────────────────────────────────────────

class WavSink(private val file: File) : PcmSink {
    private var out: BufferedOutputStream? = null
    private var dataBytes = 0L
    private var sampleRate = 44100
    private var channels = 2
    private var bytes = ByteArray(0)

    override fun start(sampleRate: Int, channels: Int) {
        this.sampleRate = sampleRate
        this.channels = channels
        out = BufferedOutputStream(FileOutputStream(file), 64 * 1024).also { it.write(header(0)) }
    }

    override fun write(pcm: ShortArray, frames: Int) {
        val n = frames * channels
        if (bytes.size < n * 2) bytes = ByteArray(n * 2)
        for (i in 0 until n) {
            val s = pcm[i].toInt()
            bytes[i * 2] = s.toByte()
            bytes[i * 2 + 1] = (s shr 8).toByte()
        }
        out!!.write(bytes, 0, n * 2)
        dataBytes += n * 2
    }

    override fun finish() {
        out!!.close()
        out = null
        check(dataBytes <= 0xFFFFFFFFL - 36) { "WAV 파일은 4GB를 넘을 수 없습니다" }
        RandomAccessFile(file, "rw").use { it.seek(0); it.write(header(dataBytes)) }
    }

    override fun release() {
        runCatching { out?.close() }
    }

    private fun header(dataLen: Long): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt((36 + dataLen).toInt())
        put("WAVE".toByteArray())
        put("fmt ".toByteArray()); putInt(16)
        putShort(1) // PCM
        putShort(channels.toShort())
        putInt(sampleRate)
        putInt(sampleRate * channels * 2)
        putShort((channels * 2).toShort())
        putShort(16)
        put("data".toByteArray()); putInt(dataLen.toInt())
    }.array()
}

// ── FLAC (Android 내장 인코더) ────────────────────────────

class FlacSink(private val file: File) : PcmSink {
    private lateinit var codec: MediaCodec
    private var out: RandomAccessFile? = null
    private var sampleRate = 44100
    private var channels = 2
    private var framesQueued = 0L
    private var wroteHeader = false
    private val info = MediaCodec.BufferInfo()

    override fun start(sampleRate: Int, channels: Int) {
        this.sampleRate = sampleRate
        this.channels = channels
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_FLAC, sampleRate, channels).apply {
            setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_FLAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        file.delete()
        out = RandomAccessFile(file, "rw")
    }

    override fun write(pcm: ShortArray, frames: Int) {
        var offset = 0 // 샘플(인터리브) 단위
        val total = frames * channels
        while (offset < total) {
            val idx = codec.dequeueInputBuffer(10_000)
            if (idx >= 0) {
                val buffer = codec.getInputBuffer(idx)!!.order(ByteOrder.LITTLE_ENDIAN)
                buffer.clear()
                val samples = minOf(total - offset, buffer.capacity() / 2 / channels * channels)
                buffer.asShortBuffer().put(pcm, offset, samples)
                val pts = framesQueued * 1_000_000L / sampleRate
                codec.queueInputBuffer(idx, 0, samples * 2, pts, 0)
                offset += samples
                framesQueued += samples / channels
            }
            drain(false)
        }
    }

    override fun finish() {
        while (true) {
            val idx = codec.dequeueInputBuffer(10_000)
            if (idx >= 0) {
                codec.queueInputBuffer(idx, 0, 0, framesQueued * 1_000_000L / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                break
            }
            drain(false)
        }
        drain(true)
        patchTotalSamples()
        out!!.close()
        out = null
    }

    private fun drain(untilEos: Boolean) {
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, if (untilEos) 10_000 else 0)
            when {
                idx >= 0 -> {
                    val data = codec.getOutputBuffer(idx)!!
                    if (info.size > 0) {
                        val bytes = ByteArray(info.size)
                        data.position(info.offset)
                        data.get(bytes)
                        writeChunk(bytes, info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0)
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!untilEos) return
                else -> Unit // 출력 형식 변경 등
            }
        }
    }

    private fun writeChunk(bytes: ByteArray, isConfig: Boolean) {
        val o = out!!
        if (!wroteHeader) {
            wroteHeader = true
            // 일부 인코더는 'fLaC' 시그니처 없이 STREAMINFO 블록만 내보낸다
            if (!(bytes.size >= 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "fLaC")) {
                o.write("fLaC".toByteArray())
            }
        }
        o.write(bytes)
    }

    /** 인코더가 STREAMINFO 의 '총 샘플 수'를 0(미상)으로 남기므로 실제 값으로 채워 재생 시간이 표시되게 한다 */
    private fun patchTotalSamples() {
        val o = out ?: return
        if (o.length() < 42) return
        val head = ByteArray(26)
        o.seek(0); o.readFully(head)
        if (String(head, 0, 4, Charsets.ISO_8859_1) != "fLaC" || (head[4].toInt() and 0x7F) != 0) return
        val total = framesQueued and 0xFFFFFFFFFL
        head[21] = ((head[21].toInt() and 0xF0) or ((total shr 32).toInt() and 0x0F)).toByte()
        for (i in 0 until 4) head[22 + i] = (total shr (24 - 8 * i)).toByte()
        o.seek(21); o.write(head, 21, 5)
    }

    override fun release() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { out?.close() }
    }
}

// ── 디코더: 비디오/오디오의 오디오 트랙 → 16비트 PCM ─────────────

/**
 * 입력 파일의 오디오 트랙을 16비트 PCM 으로 디코딩한다.
 * [ranges] 가 비어 있으면 전체, 아니면 각 구간을 목록 순서대로 이어서 내보낸다 (샘플 단위로 정확히 자름).
 */
class PcmDecoder(private val context: Context, private val uri: Uri, private val ranges: List<Range>) {

    /**
     * 오디오 트랙을 디코딩해 [sink] 로 보낸다. 3채널 이상은 스테레오로 다운믹스한다.
     * [checkCancelled] 는 주기적으로 호출되며, 취소되었으면 예외를 던져야 한다.
     */
    fun decodeTo(sink: PcmSink, onProgress: (Int) -> Unit, checkCancelled: () -> Unit) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalStateException("오디오 트랙이 없습니다")
            extractor.selectTrack(track)
            val inFormat = extractor.getTrackFormat(track)
            val durationUs = if (inFormat.containsKey(MediaFormat.KEY_DURATION)) inFormat.getLong(MediaFormat.KEY_DURATION) else 0L
            val fileEndUs = durationUs.takeIf { it > 0 } ?: Long.MAX_VALUE

            val segments = ranges.ifEmpty { listOf(Range(0, null)) }.map { r ->
                r.startMs * 1000 to (r.endMs?.let { it * 1000 } ?: Long.MAX_VALUE)
            }
            fun span(s: Pair<Long, Long>) = (minOf(s.second, fileEndUs) - s.first).coerceAtLeast(1)
            val totalUs = segments.sumOf { span(it) }.coerceAtLeast(1)

            val dec = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!)
            decoder = dec
            dec.configure(inFormat, null, null, 0)
            dec.start()

            val info = MediaCodec.BufferInfo()
            var srcRate = 0
            var srcChannels = 0
            var isFloat = false
            var outChannels = 0
            var started = false
            var lastProgress = -1
            var pcm = ShortArray(0)
            var doneUs = 0L

            fun readOutputFormat(f: MediaFormat) {
                srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                srcChannels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            }

            segments.forEachIndexed { segIndex, seg ->
                val (startUs, endUs) = seg
                if (segIndex > 0) dec.flush()
                // 디코더 예열(AAC 등은 앞 프레임이 있어야 첫 소리가 온전함)을 위해 조금 앞에서 시작하고, 앞부분은 버린다
                extractor.seekTo((startUs - PREROLL_US).coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var inputDone = false
                loop@ while (true) {
                    checkCancelled()
                    if (!inputDone) {
                        val idx = dec.dequeueInputBuffer(10_000)
                        if (idx >= 0) {
                            val buf = dec.getInputBuffer(idx)!!
                            val size = extractor.readSampleData(buf, 0)
                            val t = extractor.sampleTime
                            if (size < 0 || t > endUs) {
                                dec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(idx, 0, size, t, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val idx = dec.dequeueOutputBuffer(info, 10_000)
                    when {
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> readOutputFormat(dec.outputFormat)
                        idx >= 0 -> {
                            if (srcRate == 0) readOutputFormat(dec.outputFormat)
                            if (!started) {
                                outChannels = minOf(srcChannels, 2)
                                sink.start(srcRate, outChannels)
                                started = true
                            }
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            val ptsUs = info.presentationTimeUs
                            if (info.size > 0) {
                                val buf = dec.getOutputBuffer(idx)!!.order(ByteOrder.LITTLE_ENDIAN)
                                buf.position(info.offset).limit(info.offset + info.size)
                                val bytesPerSample = if (isFloat) 4 else 2
                                val frames = info.size / bytesPerSample / srcChannels
                                // 구간 밖 샘플은 잘라낸다
                                val skip = if (ptsUs < startUs) ((startUs - ptsUs) * srcRate / 1_000_000L).toInt().coerceIn(0, frames) else 0
                                val keepEnd = if (endUs == Long.MAX_VALUE) frames
                                else ((endUs - ptsUs) * srcRate / 1_000_000L).toInt().coerceIn(0, frames)
                                val n = keepEnd - skip
                                if (n > 0) {
                                    if (pcm.size < n * outChannels) pcm = ShortArray(n * outChannels)
                                    convert(buf, isFloat, srcChannels, outChannels, skip, n, pcm)
                                    sink.write(pcm, n)
                                }
                            }
                            dec.releaseOutputBuffer(idx, false)
                            val segDone = (ptsUs - startUs).coerceIn(0, span(seg))
                            val p = (((doneUs + segDone) * 100) / totalUs).toInt().coerceIn(0, 99)
                            if (p != lastProgress) { lastProgress = p; onProgress(p) }
                            if (eos || ptsUs >= endUs) break@loop
                        }
                    }
                }
                doneUs += span(seg)
            }
            if (!started) throw IllegalStateException("디코딩된 오디오가 없습니다")
            sink.finish()
            onProgress(100)
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            extractor.release()
        }
    }

    /** 디코더 출력(16비트 또는 float, N채널) → 16비트 인터리브 1~2채널 */
    private fun convert(buf: ByteBuffer, isFloat: Boolean, inCh: Int, outCh: Int, skip: Int, n: Int, out: ShortArray) {
        val base = buf.position()
        val bps = if (isFloat) 4 else 2
        fun sample(frame: Int, ch: Int): Float {
            val pos = base + ((skip + frame) * inCh + ch) * bps
            return if (isFloat) buf.getFloat(pos) * 32767f else buf.getShort(pos).toFloat()
        }
        for (f in 0 until n) {
            if (inCh <= 2) {
                for (c in 0 until outCh) out[f * outCh + c] = clamp(sample(f, c))
            } else {
                // 5.1 등: 앞 좌/우 + 센터(0.707) 다운믹스 (안드로이드 채널 순서: FL, FR, FC, LFE, ...)
                val center = sample(f, 2) * 0.707f
                out[f * 2] = clamp((sample(f, 0) + center) * 0.7f)
                out[f * 2 + 1] = clamp((sample(f, 1) + center) * 0.7f)
            }
        }
    }

    private fun clamp(v: Float): Short = v.coerceIn(-32768f, 32767f).toInt().toShort()

    private companion object {
        const val PREROLL_US = 100_000L
    }
}
