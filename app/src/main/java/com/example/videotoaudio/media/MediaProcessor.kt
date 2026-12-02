package com.example.videotoaudio.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** 오디오 구간 (밀리초). end가 null이면 끝까지 */
data class Range(val startMs: Long, val endMs: Long?)

/** 비디오 파일 정보 */
data class VideoInfo(
    val name: String,
    val durationMs: Long,
    val hasAudio: Boolean,
    val width: Int,
    val height: Int,
    val title: String?,
    val artist: String?,
)

/** 영상 자르기·붙이기에 쓰는 원본 정보 */
data class VideoClip(val uri: Uri, val range: Range?, val width: Int, val height: Int, val rotation: Int, val hasAudio: Boolean) {
    /** 화면에 보이는 크기 (회전 반영) */
    val displayWidth get() = if (rotation % 180 != 0) height else width
    val displayHeight get() = if (rotation % 180 != 0) width else height
}

/**
 * Media3 Transformer 를 이용한 비디오→오디오 변환, 오디오·영상 자르기와 붙이기.
 * 오디오 변환·자르기는 M4A/MP3/FLAC/WAV, 오디오 붙이기는 M4A, 영상은 MP4(H.264/AAC) 로 저장된다.
 */
@OptIn(UnstableApi::class)
class MediaProcessor(private val context: Context) {

    /**
     * 비디오(또는 오디오)에서 오디오를 추출해 [options] 형식으로 저장한다.
     * [ranges] 가 비어 있으면 전체, 여러 개면 각 구간을 목록 순서대로 이어 붙여 하나의 파일로 만든다.
     * - M4A: Media3 Transformer (비트레이트 지정, 또는 bitrate=null 이면 원본 스트림 복사)
     * - MP3 / FLAC / WAV: 직접 디코딩한 PCM 을 각 인코더로 저장
     */
    suspend fun extractAudio(
        input: Uri,
        output: File,
        ranges: List<Range>,
        options: ExportOptions,
        onProgress: (Int) -> Unit,
    ) {
        if (options.format != OutputFormat.M4A) {
            val sink = when (options.format) {
                OutputFormat.MP3 -> Mp3Sink(output, options.bitrateKbps ?: 192)
                OutputFormat.FLAC -> FlacSink(output)
                else -> WavSink(output)
            }
            encodePcm(input, ranges, sink, output, onProgress)
            return
        }
        val keepOriginal = options.bitrateKbps == null
        fun composition(transcode: Boolean): Composition {
            val items = ranges.ifEmpty { listOf(null) }.map { item(input, it, forceTranscode = transcode) }
            return Composition.Builder(EditedMediaItemSequence(items)).setTransmuxAudio(!transcode).build()
        }
        try {
            // 비트레이트를 지정했으면 원본이 이미 AAC 여도 반드시 재인코딩하도록 한다
            export(composition(transcode = !keepOriginal), output, reencode = !keepOriginal, onProgress, options.bitrateKbps)
        } catch (e: ExportException) {
            if (!keepOriginal) throw e
            // 원본 코덱이 m4a 컨테이너에 그대로 들어갈 수 없는 경우 → AAC로 재인코딩해서 다시 시도
            export(composition(transcode = true), output, reencode = true, onProgress, 192)
        }
    }

    private suspend fun encodePcm(input: Uri, ranges: List<Range>, sink: PcmSink, output: File, onProgress: (Int) -> Unit) =
        withContext(Dispatchers.Default) {
            output.parentFile?.mkdirs()
            output.delete()
            try {
                PcmDecoder(context, input, ranges).decodeTo(
                    sink,
                    onProgress = { p -> launch(Dispatchers.Main) { onProgress(p) } },
                    checkCancelled = { ensureActive() },
                )
            } catch (e: Throwable) {
                sink.release()
                output.delete()
                throw e
            }
            sink.release()
        }

    /**
     * 자르기.
     * - [removeSelection] = false: 선택 구간만 남김
     * - [removeSelection] = true : 선택 구간을 잘라내고 앞뒤를 이어붙임
     */
    suspend fun trim(
        source: Uri,
        durationMs: Long,
        selection: Range,
        removeSelection: Boolean,
        output: File,
        options: ExportOptions,
        onProgress: (Int) -> Unit,
    ) {
        extractAudio(source, output, trimRanges(durationMs, selection, removeSelection), options, onProgress)
    }

    /** 여러 오디오 파일을 순서대로 이어붙인다. 각 파일에 구간을 지정할 수도 있다. */
    suspend fun merge(sources: List<Pair<Uri, Range?>>, output: File, onProgress: (Int) -> Unit) {
        require(sources.size >= 2) { "두 개 이상의 파일을 선택하세요" }
        val items = sources.map { (u, r) -> item(u, r) }
        export(Composition.Builder(EditedMediaItemSequence(items)).build(), output, reencode = true, onProgress)
    }

    /**
     * 여러 파일(영상이면 소리만)을 순서대로 이어 [options] 형식의 오디오로 저장한다.
     * M4A 는 바로 만들고, MP3·FLAC·WAV 는 고음질 M4A 로 이은 뒤 그 형식으로 변환한다.
     */
    suspend fun mergeAudio(sources: List<Uri>, output: File, options: ExportOptions, onProgress: (Int) -> Unit) {
        require(sources.size >= 2) { "두 개 이상의 파일을 선택하세요" }
        val items = sources.map { item(it, null, forceTranscode = true) }
        val composition = Composition.Builder(EditedMediaItemSequence(items)).build()
        if (options.format == OutputFormat.M4A) {
            export(composition, output, reencode = true, onProgress, options.bitrateKbps ?: 256)
            return
        }
        val temp = File(output.parentFile, output.nameWithoutExtension + ".merge.m4a")
        try {
            export(composition, temp, reencode = true, { onProgress(it / 2) }, 320)
            extractAudio(Uri.fromFile(temp), output, emptyList(), options) { onProgress(50 + it / 2) }
        } finally {
            temp.delete()
        }
    }

    /**
     * 영상 자르기·붙이기: [clips] 를 순서대로 이어 MP4(H.264 + AAC) 로 저장한다.
     * 화면 크기가 서로 다르면 첫 번째 영상 크기에 맞춰 비율을 유지한 채 넣는다(남는 부분은 검은 여백).
     * 구간 경계는 키프레임과 상관없이 정확하게 자르기 위해 다시 인코딩한다.
     */
    suspend fun editVideo(clips: List<VideoClip>, output: File, onProgress: (Int) -> Unit) {
        require(clips.isNotEmpty()) { "영상이 없습니다" }
        val first = clips.first()
        val sameSize = clips.all { it.displayWidth == first.displayWidth && it.displayHeight == first.displayHeight }
        val presentation = if (sameSize || first.displayWidth <= 0) null else Presentation.createForWidthAndHeight(
            first.displayWidth and 1.inv(), first.displayHeight and 1.inv(), Presentation.LAYOUT_SCALE_TO_FIT,
        )
        val items = clips.map { c ->
            val builder = MediaItem.Builder().setUri(c.uri)
            c.range?.let { r ->
                val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(r.startMs)
                r.endMs?.let { clip.setEndPositionMs(it) }
                builder.setClippingConfiguration(clip.build())
            }
            EditedMediaItem.Builder(builder.build()).apply {
                if (presentation != null) setEffects(Effects(emptyList(), listOf(presentation)))
            }.build()
        }
        val anyAudio = clips.any { it.hasAudio }
        val composition = Composition.Builder(EditedMediaItemSequence(items))
            // 소리가 없는 영상이 섞여 있으면 그 부분은 무음으로 채운다
            .experimentalSetForceAudioTrack(anyAudio && clips.any { !it.hasAudio })
            .build()
        export(composition, output, reencode = anyAudio, onProgress, video = true)
    }

    private fun item(uri: Uri, range: Range?, forceTranscode: Boolean = false): EditedMediaItem {
        val builder = MediaItem.Builder().setUri(uri)
        if (range != null) {
            val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(range.startMs)
            range.endMs?.let { clip.setEndPositionMs(it) }
            builder.setClippingConfiguration(clip.build())
        }
        val edited = EditedMediaItem.Builder(builder.build()).setRemoveVideo(true)
        // Transformer 는 변환이 필요 없다고 판단하면 원본 AAC 를 그대로 복사해 버린다.
        // 오디오 프로세서(속도 1.0 = 소리 변화 없음)를 넣으면 디코딩→인코딩 경로를 타서 비트레이트가 적용된다.
        if (forceTranscode) edited.setEffects(Effects(listOf(SonicAudioProcessor()), emptyList()))
        return edited.build()
    }

    /** Transformer 는 Looper 가 있는 스레드에서 다뤄야 하므로 Main 에서 실행 (실제 처리는 내부 스레드) */
    private suspend fun export(
        composition: Composition,
        output: File,
        reencode: Boolean,
        onProgress: (Int) -> Unit,
        bitrateKbps: Int? = null,
        video: Boolean = false,
    ) = withContext(Dispatchers.Main) {
        output.parentFile?.mkdirs()
        output.delete()
        coroutineScope {
            val done = CompletableDeferred<Unit>()
            val builder = Transformer.Builder(context)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        done.complete(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException,
                    ) {
                        done.completeExceptionally(exportException)
                    }
                })
            if (reencode) builder.setAudioMimeType(MimeTypes.AUDIO_AAC)
            // 어떤 기기·플레이어에서도 재생되도록 H.264 로 저장
            if (video) builder.setVideoMimeType(MimeTypes.VIDEO_H264)
            if (reencode && bitrateKbps != null) {
                builder.setEncoderFactory(
                    DefaultEncoderFactory.Builder(context)
                        .setRequestedAudioEncoderSettings(
                            AudioEncoderSettings.Builder().setBitrate(bitrateKbps * 1000).build(),
                        )
                        .build(),
                )
            }
            val transformer = builder.build()
            transformer.start(composition, output.absolutePath)

            val poller = launch {
                val holder = ProgressHolder()
                while (isActive) {
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress(holder.progress)
                    }
                    delay(200)
                }
            }
            try {
                done.await()
                onProgress(100)
            } catch (e: CancellationException) {
                transformer.cancel()
                output.delete()
                throw e
            } catch (e: Exception) {
                output.delete()
                throw e
            } finally {
                poller.cancel()
            }
        }
    }

    companion object {
        private const val MIN_PIECE_MS = 50L

        /** 자르기 결과로 남길 구간 목록 (선택 구간 하나) */
        fun trimRanges(durationMs: Long, selection: Range, removeSelection: Boolean): List<Range> =
            trimPieces(durationMs, listOf(selection), removeSelection)

        /**
         * 자르기 결과로 남길 구간 목록.
         * - 남기기: 선택 구간들을 목록 순서 그대로
         * - 삭제: 선택 구간들(겹치면 합쳐서)을 모두 빼고 남는 부분들을 시간 순서로
         */
        fun trimPieces(durationMs: Long, selections: List<Range>, removeSelection: Boolean): List<Range> {
            val pieces = if (!removeSelection) {
                selections.filter { (it.endMs ?: durationMs) - it.startMs >= MIN_PIECE_MS }
            } else buildList {
                var pos = 0L
                for (s in selections.sortedBy { it.startMs }) {
                    val end = s.endMs ?: durationMs
                    if (s.startMs - pos > MIN_PIECE_MS) add(Range(pos, s.startMs))
                    pos = maxOf(pos, end)
                }
                if (durationMs - pos > MIN_PIECE_MS) add(Range(pos, null))
            }
            require(pieces.isNotEmpty()) { "남는 구간이 없습니다. 선택 범위를 확인하세요." }
            return pieces
        }

        fun readVideoInfo(context: Context, uri: Uri, name: String): VideoInfo {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                fun key(k: Int) = r.extractMetadata(k)
                return VideoInfo(
                    name = name,
                    durationMs = key(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                    hasAudio = key(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
                    width = key(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                    height = key(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
                    title = key(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() },
                    artist = key(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() },
                )
            } finally {
                runCatching { r.release() }
            }
        }

        /** 비디오의 특정 시점 프레임을 커버 이미지로 쓸 수 있게 가져온다 (긴 변 최대 [maxSize]px) */
        fun frameAt(context: Context, uri: Uri, timeMs: Long, maxSize: Int = 800): Bitmap? {
            val r = MediaMetadataRetriever()
            return try {
                r.setDataSource(context, uri)
                val frame = r.getFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: return null
                val scale = maxSize.toFloat() / maxOf(frame.width, frame.height)
                if (scale < 1f) {
                    Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt(), (frame.height * scale).toInt(), true)
                        .also { if (it != frame) frame.recycle() }
                } else frame
            } catch (e: Exception) {
                null
            } finally {
                runCatching { r.release() }
            }
        }

        fun Bitmap.toJpeg(quality: Int = 90): ByteArray =
            ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
    }
}
