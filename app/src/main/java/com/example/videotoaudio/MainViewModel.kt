package com.example.videotoaudio

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.example.videotoaudio.data.AudioItem
import com.example.videotoaudio.data.AudioLibrary
import com.example.videotoaudio.data.AudioTags
import com.example.videotoaudio.data.TagManager
import com.example.videotoaudio.media.ExportOptions
import android.content.Intent
import com.example.videotoaudio.media.MediaProcessor
import com.example.videotoaudio.media.OutputFormat
import com.example.videotoaudio.media.MediaProcessor.Companion.toJpeg
import com.example.videotoaudio.media.Range
import com.example.videotoaudio.media.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

enum class Tab { LIBRARY, CONVERT, EDIT }

/** 진행 중인 변환/편집 작업 */
data class JobState(val label: String, val progress: Int)

/**
 * 편집 대상 파일.
 * - 라이브러리 파일: [uri] = null, [file] 이 실제 파일
 * - 기기 파일: [file] 은 앱 캐시에 만든 작업용 사본, [uri] 가 원본 위치
 */
data class EditSource(val file: File, val uri: Uri? = null) {
    val isDevice: Boolean get() = uri != null
}

/** 저장 방법 */
enum class SaveMode { NEW_FILE, OVERWRITE }

/**
 * '다른 이름으로 저장' 요청. UI 가 저장 위치 선택 창을 띄우고 [MainViewModel.finishSaveAs] 를 부른다.
 * @param removeAfter 저장에 성공하면 [file] 을 지운다 (임시 결과물, 또는 라이브러리 → 기기로 옮기기)
 * @param isTemp 임시 결과물이면 true: 저장을 취소해도 버리지 않고 라이브러리에 보관
 */
data class SaveAsRequest(val file: File, val initialUri: Uri?, val removeAfter: Boolean, val isTemp: Boolean)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val library = AudioLibrary(app)
    private val processor = MediaProcessor(app)

    // ── 화면 상태 ─────────────────────────────────────────
    var tab by mutableStateOf(Tab.LIBRARY)
    var items by mutableStateOf<List<AudioItem>>(emptyList())
        private set
    var tagEditTarget by mutableStateOf<EditSource?>(null)
    /** 편집 탭에서 자를 파일과 그 정보 */
    var editTarget by mutableStateOf<EditSource?>(null)
        private set
    var editItem by mutableStateOf<AudioItem?>(null)
        private set
    var libraryBytes by mutableLongStateOf(0L)
        private set
    var pendingSaveAs by mutableStateOf<SaveAsRequest?>(null)
        private set
    /** 저장 위치 창을 이미 띄웠는지 (화면 회전 등으로 다시 띄우지 않도록) */
    var saveAsShown = false

    /** 기기 파일 편집용 작업 사본·임시 결과물 폴더 (앱 시작 때마다 비움) */
    private val workDir = File(app.cacheDir, "work").apply { deleteRecursively(); mkdirs() }
    var job by mutableStateOf<JobState?>(null)
        private set
    private var runningJob: Job? = null

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    // ── 변환 탭 상태 ──────────────────────────────────────
    var videoUri by mutableStateOf<Uri?>(null)
        private set
    var videoInfo by mutableStateOf<VideoInfo?>(null)
        private set
    var videoFrame by mutableStateOf<Bitmap?>(null)
        private set

    // ── 플레이어 ─────────────────────────────────────────
    val player: ExoPlayer = ExoPlayer.Builder(app).build()
    /** 플레이어에 올라간 미디어 (라이브러리 파일, 작업 사본, 또는 변환할 비디오) */
    var playingUri by mutableStateOf<Uri?>(null)
        private set
    /** 재생 중인 미디어가 파일이면 그 파일 */
    val nowPlaying: File? get() = playingUri?.takeIf { it.scheme == "file" }?.path?.let(::File)
    var isPlaying by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    /** 구간 미리듣기: 이 위치에 도달하면 일시정지 */
    private var stopAtMs: Long? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        })
        viewModelScope.launch {
            while (true) {
                positionMs = player.currentPosition
                durationMs = player.duration.takeIf { it > 0 } ?: 0L
                stopAtMs?.let { if (positionMs >= it) { player.pause(); stopAtMs = null } }
                delay(100)
            }
        }
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            items = withContext(Dispatchers.IO) { library.list() }
            libraryBytes = items.sumOf { it.sizeBytes }
        }
    }

    private fun newWorkDir(prefix: String) =
        File(workDir, "$prefix-${System.nanoTime()}").apply { mkdirs() }

    // ── 기기 파일 열기 / 저장 ─────────────────────────────

    /** 기기의 오디오 파일을 라이브러리에 넣지 않고 편집용으로 연다 (캐시에 작업 사본을 만든다). */
    fun openDeviceFile(uri: Uri, onOpened: (EditSource) -> Unit) {
        val ctx = getApplication<Application>()
        // 덮어쓰기를 위해 쓰기 권한을 유지해 둔다 (제공자가 지원하지 않으면 무시)
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        viewModelScope.launch {
            try {
                val copy = withContext(Dispatchers.IO) { library.copyToDir(uri, newWorkDir("src")) }
                onOpened(EditSource(copy, uri))
            } catch (e: Exception) {
                toast(e.message ?: "파일을 열 수 없습니다")
            }
        }
    }

    fun openTagEditor(source: EditSource) {
        tagEditTarget = source
    }

    fun openTrim(source: EditSource?) {
        editTarget = source
        editItem = null
        if (source == null) return
        viewModelScope.launch { editItem = withContext(Dispatchers.IO) { library.readItem(source.file) } }
    }

    /** 결과물 [out] 을 기기에 저장하도록 저장 위치 선택 창을 요청한다. */
    private fun requestSaveAs(out: File, initialUri: Uri?, isTemp: Boolean = true) {
        pendingSaveAs = SaveAsRequest(out, initialUri, removeAfter = isTemp, isTemp = isTemp)
    }

    /** 라이브러리 파일을 기기로 옮긴다 (저장 후 라이브러리에서 삭제) */
    fun moveToDevice(item: AudioItem) {
        if (nowPlaying == item.file) stopPlayback()
        pendingSaveAs = SaveAsRequest(item.file, null, removeAfter = true, isTemp = false)
    }

    fun exportToDevice(item: AudioItem) {
        pendingSaveAs = SaveAsRequest(item.file, null, removeAfter = false, isTemp = false)
    }

    /** 저장 위치 선택 결과 처리. [uri] = null 이면 취소 */
    fun finishSaveAs(uri: Uri?) {
        val req = pendingSaveAs ?: return
        pendingSaveAs = null
        saveAsShown = false
        viewModelScope.launch {
            try {
                if (uri == null) {
                    if (req.isTemp) {
                        // 결과물을 버리지 않도록 라이브러리에 보관
                        val kept = withContext(Dispatchers.IO) { keepInLibrary(req.file) }
                        toast("저장을 취소해서 라이브러리에 보관했습니다: ${kept.name}")
                    }
                } else {
                    withContext(Dispatchers.IO) { library.exportTo(req.file, uri) }
                    if (req.removeAfter) req.file.delete()
                    toast(if (req.removeAfter && !req.isTemp) "기기로 옮겼습니다" else "기기에 저장했습니다")
                }
            } catch (e: Exception) {
                val kept = if (req.isTemp) runCatching { withContext(Dispatchers.IO) { keepInLibrary(req.file) } }.getOrNull() else null
                toast("저장 실패: ${e.message}" + (kept?.let { " (라이브러리에 보관: ${it.name})" } ?: ""))
            }
            refresh()
        }
    }

    private fun keepInLibrary(file: File): File {
        val target = library.newFile(file.nameWithoutExtension, file.extension)
        if (!file.renameTo(target)) {
            file.copyTo(target)
            file.delete()
        }
        return target
    }

    fun toast(msg: String) {
        _messages.trySend(msg)
    }

    /** 공통 작업 실행기: 진행 상태 표시, 취소, 오류 메시지 처리 */
    private fun runJob(label: String, block: suspend (onProgress: (Int) -> Unit) -> String?) {
        if (runningJob?.isActive == true) {
            toast("이미 진행 중인 작업이 있습니다")
            return
        }
        job = JobState(label, 0)
        runningJob = viewModelScope.launch {
            try {
                val done = block { p -> job = job?.copy(progress = p) }
                refresh()
                done?.let { toast(it) }
            } catch (e: CancellationException) {
                toast("작업을 취소했습니다")
            } catch (e: Exception) {
                toast("실패: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                job = null
            }
        }
    }

    fun cancelJob() {
        runningJob?.cancel()
    }

    // ── 1. 비디오 → 오디오 ───────────────────────────────

    fun selectVideo(uri: Uri) {
        val ctx = getApplication<Application>()
        videoUri = uri
        videoInfo = null
        videoFrame = null
        viewModelScope.launch {
            try {
                val name = AudioLibrary.displayName(ctx, uri) ?: "video"
                val info = withContext(Dispatchers.IO) { MediaProcessor.readVideoInfo(ctx, uri, name) }
                videoInfo = info
                if (!info.hasAudio) toast("이 비디오에는 오디오 트랙이 없습니다")
                loadFrame(info.durationMs / 10)
            } catch (e: Exception) {
                videoUri = null
                toast("비디오를 열 수 없습니다: ${e.message}")
            }
        }
    }

    fun clearVideo() {
        videoUri = null
        videoInfo = null
        videoFrame = null
    }

    fun loadFrame(timeMs: Long) {
        val uri = videoUri ?: return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            videoFrame = withContext(Dispatchers.IO) { MediaProcessor.frameAt(ctx, uri, timeMs) }
        }
    }

    // 마지막으로 고른 형식·비트레이트를 기억 (bitrate = null: M4A 원본 복사)
    private val prefs = app.getSharedPreferences("convert", android.content.Context.MODE_PRIVATE)
    var exportOptions by mutableStateOf(loadExportOptions())
        private set

    private fun loadExportOptions(): ExportOptions {
        val format = runCatching { OutputFormat.valueOf(prefs.getString("format", null)!!) }.getOrDefault(OutputFormat.M4A)
        return ExportOptions(format, savedBitrate(format))
    }

    /** 저장값: 없음(-1) 또는 0 → M4A 는 원본 복사(null), 나머지는 기본 비트레이트 */
    private fun savedBitrate(format: OutputFormat): Int? {
        if (format.bitrates.isEmpty()) return null
        val saved = prefs.getInt("bitrate_${format.name}", -1)
        return when {
            saved > 0 && saved in format.bitrates -> saved
            format == OutputFormat.M4A -> null
            else -> format.defaultBitrate
        }
    }

    fun selectFormat(format: OutputFormat) {
        exportOptions = ExportOptions(format, savedBitrate(format))
        prefs.edit().putString("format", format.name).apply()
    }

    /** [kbps] = null 은 M4A '원본 복사' */
    fun selectBitrate(kbps: Int?) {
        exportOptions = exportOptions.copy(bitrateKbps = kbps)
        prefs.edit().putInt("bitrate_${exportOptions.format.name}", kbps ?: 0).apply()
    }

    /** 변환 결과를 기기에 바로 저장할지 (false 면 라이브러리에 보관) */
    var convertToDevice by mutableStateOf(prefs.getBoolean("to_device", false))
        private set

    fun selectConvertToDevice(value: Boolean) {
        convertToDevice = value
        prefs.edit().putBoolean("to_device", value).apply()
    }

    /** [ranges] 가 비어 있으면 전체, 여러 개면 목록 순서대로 이어 붙여 하나의 파일로 만든다. */
    fun convert(
        outName: String,
        ranges: List<Range>,
        tags: AudioTags,
        useFrameAsCover: Boolean,
    ) {
        val uri = videoUri ?: return
        val cover = if (useFrameAsCover) videoFrame?.toJpeg() else null
        val options = exportOptions
        val toDevice = convertToDevice
        pause()
        runJob("${options.format.label}로 변환 중") { progress ->
            val out = if (toDevice) outFile(outName, options.format.ext) else library.newFile(outName, options.format.ext)
            processor.extractAudio(uri, out, ranges, options, progress)
            withContext(Dispatchers.IO) {
                runCatching {
                    TagManager.write(out, tags.copy(cover = cover, coverMime = cover?.let { "image/jpeg" }))
                }
            }
            if (toDevice) {
                requestSaveAs(out, null)
                null
            } else "변환 완료: ${out.name} (라이브러리)"
        }
    }

    /** 기기에 저장할 임시 결과물 경로 (이름은 저장 창의 기본 파일 이름이 된다) */
    private fun outFile(name: String, ext: String) =
        File(newWorkDir("out"), "${AudioLibrary.sanitize(name).ifBlank { "audio" }}.$ext")

    // ── 2. 태그 편집 ─────────────────────────────────────

    suspend fun readTags(file: File): AudioTags = withContext(Dispatchers.IO) { TagManager.read(file) }

    /**
     * 태그 저장.
     * - [SaveMode.OVERWRITE]: 원본 파일(라이브러리 파일 또는 기기 파일)에 바로 저장
     * - [SaveMode.NEW_FILE]: 원본은 그대로 두고 [newName] 으로 새 파일 저장 (라이브러리 파일 → 라이브러리, 기기 파일 → 기기)
     */
    fun saveTags(source: EditSource, tags: AudioTags, mode: SaveMode, newName: String, onDone: () -> Unit) {
        viewModelScope.launch {
            try {
                if (nowPlaying == source.file) stopPlayback()
                val ext = source.file.extension
                val msg = withContext(Dispatchers.IO) {
                    when {
                        mode == SaveMode.OVERWRITE && !source.isDevice -> {
                            TagManager.write(source.file, tags)
                            "태그를 저장했습니다"
                        }
                        mode == SaveMode.OVERWRITE -> {
                            // 작업 사본에 쓴 뒤 원본 위치로 덮어쓰기
                            TagManager.write(source.file, tags)
                            library.overwrite(source.uri!!, source.file)
                            "원본 파일에 저장했습니다"
                        }
                        !source.isDevice -> {
                            val out = library.newFile(newName, ext)
                            source.file.copyTo(out)
                            runCatching { TagManager.write(out, tags) }.onFailure { out.delete(); throw it }
                            "새 파일로 저장했습니다: ${out.name}"
                        }
                        else -> {
                            val out = outFile(newName, ext)
                            source.file.copyTo(out)
                            TagManager.write(out, tags)
                            withContext(Dispatchers.Main) { requestSaveAs(out, source.uri) }
                            null
                        }
                    }
                }
                refresh()
                msg?.let(::toast)
                onDone()
            } catch (e: SecurityException) {
                toast("원본 파일에 쓸 권한이 없습니다. '새 파일로 저장'을 사용하세요.")
            } catch (e: Exception) {
                toast("태그 저장 실패: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** 갤러리에서 고른 이미지를 커버용 JPEG(최대 1000px)로 변환 */
    suspend fun loadCoverImage(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        val ctx = getApplication<Application>()
        runCatching {
            val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            val bmp = AudioLibrary.decodeThumbnail(bytes, 1000) ?: return@runCatching null
            val scale = 1000f / maxOf(bmp.width, bmp.height)
            val scaled = if (scale < 1f) Bitmap.createScaledBitmap(
                bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true,
            ) else bmp
            scaled.toJpeg()
        }.getOrNull()
    }

    // ── 3. 자르기 / 붙이기 ────────────────────────────────

    /**
     * 자르기. [mode] = OVERWRITE 면 원본과 같은 형식으로 원본 파일을 교체한다.
     * NEW_FILE 이면 라이브러리 파일은 라이브러리에, 기기 파일은 기기(저장 위치 선택)에 새로 저장한다.
     */
    fun trim(
        source: EditSource,
        durationMs: Long,
        selection: Range,
        removeSelection: Boolean,
        options: ExportOptions,
        mode: SaveMode,
        outName: String,
    ) {
        pause()
        runJob(if (removeSelection) "구간 삭제 중" else "자르는 중") { progress ->
            val ext = options.format.ext
            if (mode == SaveMode.OVERWRITE) {
                require(ext == source.file.extension.lowercase()) { "덮어쓰려면 원본과 같은 형식이어야 합니다" }
            }
            val out = if (mode == SaveMode.NEW_FILE && !source.isDevice) library.newFile(outName, ext)
            else outFile(if (mode == SaveMode.OVERWRITE) source.file.nameWithoutExtension else outName, ext)
            processor.trim(source.file, durationMs, selection, removeSelection, out, options, progress)
            withContext(Dispatchers.IO) {
                TagManager.copy(source.file, out) { if (mode == SaveMode.OVERWRITE) it else it.copy(title = outName) }
            }
            when {
                mode == SaveMode.NEW_FILE && !source.isDevice -> "저장됨: ${out.name}"
                mode == SaveMode.NEW_FILE -> {
                    requestSaveAs(out, source.uri)
                    null
                }
                else -> {
                    if (nowPlaying == source.file) stopPlayback()
                    withContext(Dispatchers.IO) {
                        if (source.isDevice) library.overwrite(source.uri!!, out)
                        out.copyTo(source.file, overwrite = true)
                        out.delete()
                    }
                    openTrim(source)   // 바뀐 길이·정보 다시 읽기
                    "원본 파일을 덮어썼습니다"
                }
            }
        }
    }

    /** 붙이기. [toDevice] 면 결과를 기기에 저장 (저장 위치 선택) */
    fun merge(sources: List<AudioItem>, outName: String, toDevice: Boolean) {
        pause()
        runJob("붙이는 중") { progress ->
            val out = if (toDevice) outFile(outName, "m4a") else library.newFile(outName, "m4a")
            processor.merge(sources.map { it.file to null }, out, progress)
            withContext(Dispatchers.IO) {
                TagManager.copy(sources.first().file, out) { it.copy(title = outName, track = "") }
            }
            if (toDevice) {
                requestSaveAs(out, null)
                null
            } else "저장됨: ${out.name}"
        }
    }

    /** 붙이기 목록에 넣을 기기 파일을 열어 정보를 읽는다 */
    fun openDeviceForMerge(uri: Uri, onOpened: (AudioItem) -> Unit) {
        openDeviceFile(uri) { src ->
            viewModelScope.launch { onOpened(withContext(Dispatchers.IO) { library.readItem(src.file) }) }
        }
    }

    // ── 라이브러리 관리 ───────────────────────────────────

    fun importAudio(uris: List<Uri>) {
        viewModelScope.launch {
            var ok = 0
            for (uri in uris) {
                try {
                    withContext(Dispatchers.IO) { library.import(uri) }
                    ok++
                } catch (e: Exception) {
                    toast(e.message ?: "가져오기 실패")
                }
            }
            refresh()
            if (ok > 0) toast("${ok}개 파일을 가져왔습니다")
        }
    }

    fun delete(item: AudioItem) {
        if (nowPlaying == item.file) stopPlayback()
        if (item.file.delete()) toast("삭제했습니다") else toast("삭제하지 못했습니다")
        refresh()
    }

    fun rename(item: AudioItem, newName: String) {
        try {
            val wasPlaying = nowPlaying == item.file
            if (wasPlaying) stopPlayback()
            library.rename(item.file, newName)
            refresh()
        } catch (e: Exception) {
            toast(e.message ?: "이름 변경 실패")
        }
    }

    // ── 재생 ─────────────────────────────────────────────

    fun load(file: File) = load(Uri.fromFile(file))

    fun load(uri: Uri) {
        if (playingUri != uri) {
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            playingUri = uri
        }
    }

    fun togglePlay(file: File) = togglePlay(Uri.fromFile(file))

    fun togglePlay(uri: Uri) {
        load(uri)
        stopAtMs = null
        if (player.isPlaying) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
    }

    fun playRange(file: File, startMs: Long, endMs: Long) = playRange(Uri.fromFile(file), startMs, endMs)

    fun playRange(uri: Uri, startMs: Long, endMs: Long) {
        load(uri)
        player.seekTo(startMs)
        stopAtMs = endMs
        player.play()
    }

    fun seekTo(ms: Long) {
        player.seekTo(ms)
        positionMs = ms
    }

    fun pause() = player.pause()

    fun stopPlayback() {
        player.stop()
        player.clearMediaItems()
        playingUri = null
        stopAtMs = null
    }

    override fun onCleared() {
        player.release()
    }
}
