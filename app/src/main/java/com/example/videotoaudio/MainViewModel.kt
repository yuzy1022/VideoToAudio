package com.example.videotoaudio

import android.app.Application
import android.content.Intent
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
import com.example.videotoaudio.data.AppSettings
import com.example.videotoaudio.data.AudioTags
import com.example.videotoaudio.data.EditSaveSetting
import com.example.videotoaudio.data.FolderMode
import com.example.videotoaudio.data.LibrarySource
import com.example.videotoaudio.data.MediaEntry
import com.example.videotoaudio.data.MediaFiles
import com.example.videotoaudio.data.MediaLibrary
import com.example.videotoaudio.data.MediaMeta
import com.example.videotoaudio.data.TagManager
import com.example.videotoaudio.media.ExportOptions
import com.example.videotoaudio.media.MediaProcessor
import com.example.videotoaudio.media.MediaProcessor.Companion.toJpeg
import com.example.videotoaudio.media.OutputFormat
import com.example.videotoaudio.media.Range
import com.example.videotoaudio.media.VideoClip
import com.example.videotoaudio.media.Waveform
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** 화면 */
enum class Screen { HOME, TRIM, MERGE, TAGS, LIBRARY, SETTINGS }

/** 진행 중인 변환/편집 작업 */
data class JobState(val label: String, val progress: Int)

/** 저장 방법 */
enum class SaveMode { NEW_FILE, OVERWRITE }

/** 편집용으로 연 미디어 파일 (기기에 있는 원본 + 길이·크기 등 정보) */
data class OpenedMedia(val entry: MediaEntry, val meta: MediaMeta) {
    val uri: Uri get() = entry.uri
    val isVideo: Boolean get() = entry.isVideo || (meta.hasVideo && !entry.mime.orEmpty().startsWith("audio/"))
}

/** 결과 파일 하나의 이름과 태그 (title 등이 비어 있으면 넣지 않음) */
data class PieceMeta(val name: String, val title: String, val artist: String, val album: String)

/** 태그 편집 대상: 원본과 앱 캐시에 만든 작업 사본 */
data class TagTarget(val media: OpenedMedia, val work: File)

/** '다른 이름으로 저장' 요청 (매번 저장 위치를 고르는 설정일 때) */
data class SaveAsRequest(val file: File, val initialUri: Uri?)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx: Application get() = getApplication()
    val settings = AppSettings(app)
    val library = MediaLibrary(app)
    private val processor = MediaProcessor(app)

    // ── 화면 이동 ─────────────────────────────────────────
    var stack by mutableStateOf(listOf(Screen.HOME))
        private set
    val screen: Screen get() = stack.last()

    fun open(s: Screen) {
        if (screen != s) stack = stack + s
    }

    /** 뒤로 가기. 첫 화면이면 false */
    fun back(): Boolean {
        if (stack.size <= 1) return false
        pause()
        stack = stack.dropLast(1)
        return true
    }

    // ── 설정 ─────────────────────────────────────────────
    var folderMode by mutableStateOf(settings.folderMode)
        private set
    var folderUri by mutableStateOf(settings.folderUri)
        private set
    var editSave by mutableStateOf(settings.editSave)
        private set
    /** 기본 폴더를 쓸 수 있는지 (권한이 사라지면 false) */
    var folderUsable by mutableStateOf(settings.isFolderUsable())
        private set

    /** 폴더 선택 창에서 고른 폴더를 기본 저장 폴더로 지정 */
    fun setDefaultFolder(tree: Uri) {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.onFailure {
            toast("이 폴더에는 저장할 수 없습니다. 다른 폴더를 고르세요.")
            return
        }
        settings.folderUri = tree
        settings.folderMode = FolderMode.DEFAULT
        syncSettings()
        toast("기본 저장 폴더: ${AppSettings.folderLabel(tree)}")
        refresh()
    }

    fun selectFolderMode(mode: FolderMode) {
        settings.folderMode = mode
        syncSettings()
        refresh()
    }

    fun selectEditSave(value: EditSaveSetting) {
        settings.editSave = value
        syncSettings()
    }

    private fun syncSettings() {
        folderMode = settings.folderMode
        folderUri = settings.folderUri
        editSave = settings.editSave
        folderUsable = settings.isFolderUsable()
    }

    /** 결과물이 자동 저장될 폴더 (매번 지정이면 null) */
    val autoFolder: Uri? get() = folderUri.takeIf { folderMode == FolderMode.DEFAULT && folderUsable }

    // ── 라이브러리 ────────────────────────────────────────
    var entries by mutableStateOf<List<MediaEntry>>(emptyList())
        private set
    var libraryLoading by mutableStateOf(false)
        private set
    var legacyFiles by mutableStateOf<List<File>>(emptyList())
        private set

    /** 기기 파일 편집용 작업 사본·임시 결과물 폴더 (앱 시작 때마다 비움) */
    private val workDir = File(app.cacheDir, "work").apply { deleteRecursively(); mkdirs() }

    var job by mutableStateOf<JobState?>(null)
        private set
    private var runningJob: Job? = null

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    // ── 저장 ─────────────────────────────────────────────
    /** 저장 위치를 골라야 하는 결과물들 (여러 파일이면 차례로 묻는다) */
    private var saveQueue by mutableStateOf<List<SaveAsRequest>>(emptyList())
    val pendingSaveAs: SaveAsRequest? get() = if (unsavedResult == null) saveQueue.firstOrNull() else null
    /** 저장 위치 창을 이미 띄웠는지 (화면 회전 등으로 다시 띄우지 않도록) */
    var saveAsShown = false
    /** 저장 창을 취소한 결과물: 다시 저장할지 버릴지 묻는다 */
    var unsavedResult by mutableStateOf<SaveAsRequest?>(null)
        private set

    // ── 편집 대상 ─────────────────────────────────────────
    var trimTarget by mutableStateOf<OpenedMedia?>(null)
        private set
    /** 자르기 화면을 '오디오로 저장'이 켜진 상태로 열지 (라이브러리·공유의 '오디오로 변환') */
    var trimToAudio by mutableStateOf(false)
        private set
    var tagTarget by mutableStateOf<TagTarget?>(null)
        private set
    /** 다른 앱에서 '공유'로 받은 파일 → 무엇을 할지 묻는다 */
    var incoming by mutableStateOf<OpenedMedia?>(null)

    // ── 플레이어 ─────────────────────────────────────────
    val player: ExoPlayer = ExoPlayer.Builder(app).build()
    var playingUri by mutableStateOf<Uri?>(null)
        private set
    /** 미니 플레이어에 표시할 이름 */
    var playingName by mutableStateOf<String?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    /** 구간 미리보기: 이 위치에 도달하면 일시정지 */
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
            folderUsable = settings.isFolderUsable()
            libraryLoading = true
            val folder = autoFolder
            entries = withContext(Dispatchers.IO) { library.list(folder) }
            legacyFiles = withContext(Dispatchers.IO) { library.legacyFiles() }
            libraryLoading = false
        }
    }

    suspend fun meta(entry: MediaEntry): MediaMeta = withContext(Dispatchers.IO) { library.meta(entry) }

    private fun newWorkDir(prefix: String) =
        File(workDir, "$prefix-${System.nanoTime()}").apply { mkdirs() }

    fun toast(msg: String) {
        _messages.trySend(msg)
    }

    // ── 파일 열기 ─────────────────────────────────────────

    /** 파일 선택 창에서 고른 URI: 권한을 유지하고 정보를 읽는다 */
    suspend fun describePicked(uri: Uri): MediaEntry? = withContext(Dispatchers.IO) {
        library.keepPermission(uri)
        library.describe(uri)
    }

    suspend fun openMedia(entry: MediaEntry): OpenedMedia? {
        val m = meta(entry)
        if (m.durationMs <= 0 && !m.hasAudio && !m.hasVideo) {
            toast("재생할 수 없는 파일입니다: ${entry.name}")
            return null
        }
        return OpenedMedia(entry, m)
    }

    /** 다른 앱에서 '공유'로 받은 파일 */
    fun receive(uri: Uri) {
        viewModelScope.launch {
            val e = withContext(Dispatchers.IO) { library.describe(uri) }
            if (e == null) toast("받은 파일을 열 수 없습니다") else incoming = openMedia(e)
        }
    }

    /** 파일 선택 창에서 고른 파일들을 라이브러리에 추가 (복사하지 않고 위치만 기억) */
    fun addToLibrary(uris: List<Uri>) {
        viewModelScope.launch {
            var ok = 0
            for (uri in uris) {
                val e = describePicked(uri)
                if (e == null) toast("파일을 열 수 없습니다") else {
                    withContext(Dispatchers.IO) { library.add(e.uri, LibrarySource.ADDED) }
                    ok++
                }
            }
            if (ok > 0) toast("라이브러리에 ${ok}개 추가했습니다")
            refresh()
        }
    }

    fun removeFromLibrary(entry: MediaEntry) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { library.remove(entry.uri) }
            toast("라이브러리 목록에서 뺐습니다 (파일은 그대로 있습니다)")
            refresh()
        }
    }

    fun deleteFile(entry: MediaEntry) {
        if (playingUri == entry.uri) stopPlayback()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { library.deleteFile(entry) }
                toast("파일을 삭제했습니다")
            } catch (e: Exception) {
                toast("삭제하지 못했습니다: ${e.message}")
            }
            refresh()
        }
    }

    fun rename(entry: MediaEntry, newName: String) {
        if (playingUri == entry.uri) stopPlayback()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { library.rename(entry, newName) }
            } catch (e: Exception) {
                toast(e.message ?: "이름 변경 실패")
            }
            refresh()
        }
    }

    // ── 공통 작업 실행기 ──────────────────────────────────

    /** 진행 상태 표시, 취소, 오류 메시지 처리. [block] 이 돌려준 문자열을 완료 메시지로 보여준다. */
    private fun runJob(label: String, onSuccess: () -> Unit = {}, block: suspend (onProgress: (Int) -> Unit) -> String?) {
        if (runningJob?.isActive == true) {
            toast("이미 진행 중인 작업이 있습니다")
            return
        }
        job = JobState(label, 0)
        runningJob = viewModelScope.launch {
            try {
                val done = block { p -> job = job?.copy(progress = p) }
                done?.let { toast(it) }
                onSuccess()
            } catch (e: CancellationException) {
                toast("작업을 취소했습니다")
            } catch (e: SecurityException) {
                toast("원본 파일에 쓸 권한이 없습니다. '새 파일로 저장'을 사용하세요.")
            } catch (e: Exception) {
                toast("실패: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                job = null
                refresh()
            }
        }
    }

    fun cancelJob() {
        runningJob?.cancel()
    }

    // ── 결과물 저장 ───────────────────────────────────────

    /** 결과물 임시 파일 경로 (이름은 저장될 파일 이름이 된다) */
    private fun outFile(name: String, ext: String) =
        File(newWorkDir("out"), "${MediaFiles.sanitize(name).ifBlank { "media" }}.$ext")

    /**
     * 결과물 [out] 을 기기에 저장한다.
     * 기본 폴더가 있으면 바로 그 폴더에, 매번 지정이면 저장 위치 창을 띄운다 ([initialUri] 폴더에서 시작).
     */
    private suspend fun deliver(out: File, initialUri: Uri?): String? {
        val folder = autoFolder
        if (folder == null) {
            if (folderMode == FolderMode.DEFAULT) toast("기본 저장 폴더에 접근할 수 없어 저장 위치를 직접 고릅니다")
            saveQueue = saveQueue + SaveAsRequest(out, initialUri)
            return null
        }
        val doc = withContext(Dispatchers.IO) {
            val d = MediaFiles.saveToTree(ctx, folder, out)
            library.add(d, LibrarySource.RECENT)
            out.delete()
            d
        }
        val name = withContext(Dispatchers.IO) { MediaFiles.displayName(ctx, doc) } ?: out.name
        return "저장했습니다: $name (${AppSettings.folderLabel(folder)})"
    }

    /** 저장 위치 창 결과. [uri] = null 이면 취소 */
    fun finishSaveAs(uri: Uri?) {
        val req = pendingSaveAs ?: return
        saveQueue = saveQueue.drop(1)
        saveAsShown = false
        if (uri == null) {
            unsavedResult = req
            return
        }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    MediaFiles.writeTo(ctx, req.file, uri)
                    library.keepPermission(uri)
                    library.add(uri, LibrarySource.RECENT)
                    req.file.delete()
                }
                toast("저장했습니다: ${withContext(Dispatchers.IO) { MediaFiles.displayName(ctx, uri) } ?: req.file.name}")
            } catch (e: Exception) {
                toast("저장 실패: ${e.message}")
                unsavedResult = req
            }
            refresh()
        }
    }

    fun retrySave() {
        val req = unsavedResult ?: return
        unsavedResult = null
        saveQueue = listOf(req) + saveQueue
    }

    fun discardResult() {
        unsavedResult?.file?.delete()
        unsavedResult = null
        toast("결과물을 버렸습니다")
    }

    /** 편집 결과를 원본에 덮어쓸 수 있는지 (쓰기 권한 + 같은 형식) */
    fun canOverwrite(media: OpenedMedia, outExt: String): Boolean =
        media.entry.canWrite && media.entry.ext == outExt.lowercase()

    /** 설정에 따른 기본 저장 방법 (매번 지정이면 null) */
    val defaultSaveMode: SaveMode?
        get() = when (editSave) {
            EditSaveSetting.NEW_FILE -> SaveMode.NEW_FILE
            EditSaveSetting.OVERWRITE -> SaveMode.OVERWRITE
            EditSaveSetting.ASK -> null
        }

    /** 편집 결과 저장: 덮어쓰기면 원본 교체, 아니면 새 파일로 저장 */
    private suspend fun saveEdit(out: File, media: OpenedMedia, mode: SaveMode): String? {
        if (mode == SaveMode.NEW_FILE) return deliver(out, media.uri)
        if (playingUri == media.uri) stopPlayback()
        withContext(Dispatchers.IO) {
            MediaFiles.overwrite(ctx, media.uri, out)
            library.add(media.uri, LibrarySource.RECENT)
            library.forget(media.uri)
            out.delete()
        }
        // 바뀐 길이·크기 다시 읽기
        if (trimTarget?.uri == media.uri) {
            val e = withContext(Dispatchers.IO) { library.describe(media.uri) }
            trimTarget = e?.let { openMedia(it) }
        }
        return "원본 파일을 덮어썼습니다: ${media.entry.name}"
    }

    // ── 소리 그래프 ───────────────────────────────────────

    /** 지금 편집 중인 파일의 소리 그래프 (읽는 중이면 앞부분만) */
    var waveform by mutableStateOf<Waveform?>(null)
        private set
    var waveformError by mutableStateOf<String?>(null)
        private set
    private var waveformUri: Uri? = null
    private var waveformJob: Job? = null
    private var waveformGen = 0

    /** [uri] 의 소리 그래프를 읽는다. 같은 파일을 이미 읽었거나 읽는 중이면 그대로 둔다. */
    fun loadWaveform(uri: Uri) {
        if (waveformUri == uri && (waveform?.complete == true || waveformJob?.isActive == true)) return
        waveformJob?.cancel()
        waveformUri = uri
        waveform = null
        waveformError = null
        val gen = ++waveformGen
        waveformJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) {
                    val job = coroutineContext[Job]!!
                    Waveform.read(ctx, uri, checkCancelled = { job.ensureActive() }) { w ->
                        // 마지막 결과는 읽기가 끝난 뒤에 반영되므로 job 상태 대신 '같은 요청인지'로 확인한다
                        viewModelScope.launch { if (waveformGen == gen) waveform = w }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (waveformGen == gen) waveformError = "소리를 읽을 수 없습니다 (소리가 없는 파일일 수 있음)"
            }
        }
    }

    // ── 영상 → 오디오 출력 설정 ─────────────────────────

    /** 영상의 한 장면 (커버 미리보기용) */
    suspend fun frameAt(uri: Uri, timeMs: Long): Bitmap? = withContext(Dispatchers.IO) {
        MediaProcessor.frameAt(ctx, uri, timeMs)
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

    // ── 2. 태그 편집 ─────────────────────────────────────

    /** 태그 편집 열기: 원본을 앱 캐시에 복사해 작업 사본을 만든다 */
    fun openTags(media: OpenedMedia) {
        if (!TagManager.isSupportedExt(media.entry.ext)) {
            toast("${media.entry.ext.uppercase()} 파일은 태그 편집을 지원하지 않습니다 (오디오: M4A·MP3·FLAC·OGG·WAV, 영상: MP4·M4V·MOV)")
            return
        }
        runJob("파일 준비 중", onSuccess = { open(Screen.TAGS) }) { progress ->
            val work = withContext(Dispatchers.IO) { MediaFiles.copyToDir(ctx, media.uri, newWorkDir("tag"), progress) }
            // 확장자가 다르게 복사됐으면(이름에 확장자가 없던 경우) 맞춰 준다
            tagTarget = TagTarget(media, work)
            null
        }
    }

    fun closeTags() {
        tagTarget = null
        back()
    }

    suspend fun readTags(file: File): AudioTags = withContext(Dispatchers.IO) { TagManager.read(file) }

    /**
     * 태그 저장.
     * - [SaveMode.OVERWRITE]: 원본 파일에 바로 저장
     * - [SaveMode.NEW_FILE]: 원본은 그대로 두고 [newName] 으로 새 파일 저장
     */
    fun saveTags(target: TagTarget, tags: AudioTags, mode: SaveMode, newName: String) {
        runJob("태그 저장 중", onSuccess = { closeTags() }) {
            val work = target.work
            withContext(Dispatchers.IO) { TagManager.write(work, tags) }
            if (mode == SaveMode.OVERWRITE) {
                saveEdit(work, target.media, SaveMode.OVERWRITE)
                "원본 파일에 태그를 저장했습니다"
            } else {
                val out = outFile(newName, work.extension)
                withContext(Dispatchers.IO) { work.copyTo(out) }
                deliver(out, target.media.uri)
            }
        }
    }

    /** 갤러리에서 고른 이미지를 커버용 JPEG(최대 1000px)로 변환 */
    suspend fun loadCoverImage(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            val bmp = MediaFiles.decodeThumbnail(bytes, 1000) ?: return@runCatching null
            MediaFiles.scaleDown(bmp, 1000).toJpeg()
        }.getOrNull()
    }

    /** 영상의 한 장면을 커버용 JPEG 로 */
    suspend fun frameCover(uri: Uri, timeMs: Long): ByteArray? = withContext(Dispatchers.IO) {
        MediaProcessor.frameAt(ctx, uri, timeMs, 1000)?.toJpeg()
    }

    // ── 3. 자르기 / 붙이기 ────────────────────────────────

    fun openTrim(media: OpenedMedia?, toAudio: Boolean = false) {
        pause()
        trimTarget = media
        trimToAudio = toAudio && media?.isVideo == true
        open(Screen.TRIM)
    }

    /** 원본 정보로 만든 기본 이름·태그 */
    fun defaultPieceMeta(media: OpenedMedia, name: String) =
        PieceMeta(name, name, media.meta.artist.orEmpty(), media.meta.album.orEmpty())

    /**
     * 자르기.
     * - 결과 형식: 오디오 원본이거나 [toAudio] 면 [options] 형식의 오디오, 아니면 MP4 영상.
     * - [selections]: 선택 구간들. [removeSelection] 이면 선택 구간들을 빼고 남은 부분을 쓴다.
     * - [pieces]: 결과 파일마다 이름·태그. 하나면 남는 구간을 모두 이어 붙인 파일 하나,
     *   여러 개면 남는 구간마다 따로 파일을 만든다(새 파일로만).
     * - [mode] = OVERWRITE 면 원본 파일을 교체한다 (원본과 같은 형식, 파일 하나일 때만. 태그는 원본 유지).
     * - [coverAtMs]: 영상 → 오디오일 때 커버로 쓸 장면 위치 (null 이면 커버 없음).
     */
    fun trim(
        media: OpenedMedia,
        selections: List<Range>,
        removeSelection: Boolean,
        options: ExportOptions,
        toAudio: Boolean,
        mode: SaveMode,
        pieces: List<PieceMeta>,
        coverAtMs: Long? = null,
    ) {
        pause()
        val duration = media.meta.durationMs
        val audioOut = !media.isVideo || toAudio
        val label = when {
            media.isVideo && toAudio -> "오디오로 변환 중"
            removeSelection -> "구간 삭제 중"
            else -> "자르는 중"
        }
        runJob(label) { progress ->
            val ranges = MediaProcessor.trimPieces(duration, selections, removeSelection)
            val ext = if (audioOut) options.format.ext else "mp4"
            val cover = if (media.isVideo && toAudio && coverAtMs != null) frameCover(media.uri, coverAtMs) else null
            if (pieces.size > 1) {
                require(pieces.size == ranges.size) { "구간 수가 맞지 않습니다" }
                require(mode == SaveMode.NEW_FILE) { "여러 파일로 나눌 때는 새 파일로만 저장할 수 있습니다" }
                val messages = mutableListOf<String?>()
                ranges.forEachIndexed { i, range ->
                    val meta = pieces[i]
                    val out = outFile(meta.name, ext)
                    val part: (Int) -> Unit = { p -> progress((i * 100 + p) / ranges.size) }
                    render(media, listOf(range), out, options, audioOut, meta, cover, part)
                    messages += deliver(out, media.uri)
                }
                val auto = messages.filterNotNull()
                if (auto.size == ranges.size) "${ranges.size}개 파일로 저장했습니다 (${AppSettings.folderLabel(autoFolder)})"
                else auto.lastOrNull()
            } else {
                val overwrite = mode == SaveMode.OVERWRITE
                if (overwrite) require(canOverwrite(media, ext)) { "이 파일은 덮어쓸 수 없습니다" }
                val meta = pieces.first()
                val out = outFile(if (overwrite) media.entry.baseName else meta.name, ext)
                render(media, ranges, out, options, audioOut, if (overwrite) null else meta, cover, progress)
                saveEdit(out, media, mode)
            }
        }
    }

    /**
     * [ranges] 를 이어 붙여 [out] 에 만든다.
     * [meta] 가 null 이면 원본 태그 그대로, 아니면 그 제목·아티스트·앨범으로 바꾼다.
     */
    private suspend fun render(
        media: OpenedMedia,
        ranges: List<Range>,
        out: File,
        options: ExportOptions,
        audioOut: Boolean,
        meta: PieceMeta?,
        cover: ByteArray?,
        progress: (Int) -> Unit,
    ) {
        when {
            !audioOut -> {
                processor.editVideo(ranges.map { clipOf(media, it) }, out, progress)
                writeBasicTags(out, meta ?: defaultPieceMeta(media, media.meta.title.orEmpty()), null)
            }
            media.isVideo -> {
                processor.extractAudio(media.uri, out, ranges, options, progress)
                writeBasicTags(out, meta ?: defaultPieceMeta(media, media.meta.title.orEmpty()), cover)
            }
            else -> {
                processor.extractAudio(media.uri, out, ranges, options, progress)
                copyAudioTags(media, out) {
                    if (meta == null) it else it.copy(title = meta.title, artist = meta.artist, album = meta.album)
                }
            }
        }
    }

    private fun clipOf(m: OpenedMedia, range: Range?) =
        VideoClip(m.uri, range, m.meta.width, m.meta.height, m.meta.rotation, m.meta.hasAudio)

    /** 원본 오디오의 태그·커버를 결과물에 복사 (원본을 잠깐 캐시에 복사해서 읽는다) */
    private suspend fun copyAudioTags(src: OpenedMedia, out: File, transform: (AudioTags) -> AudioTags) =
        withContext(Dispatchers.IO) {
            if (!TagManager.isSupportedExt(src.entry.ext) || !TagManager.isSupported(out)) return@withContext
            runCatching {
                val copy = MediaFiles.copyToDir(ctx, src.uri, newWorkDir("tags"))
                TagManager.copy(copy, out, transform)
                copy.delete()
            }
        }

    /** 제목·아티스트·앨범(+커버)을 넣는다 (Transformer 는 메타데이터를 옮기지 않음) */
    private suspend fun writeBasicTags(out: File, meta: PieceMeta, cover: ByteArray?) = withContext(Dispatchers.IO) {
        if (meta.title.isBlank() && meta.artist.isBlank() && meta.album.isBlank() && cover == null) return@withContext
        if (!TagManager.isSupported(out)) return@withContext
        runCatching {
            TagManager.write(
                out,
                AudioTags(title = meta.title, artist = meta.artist, album = meta.album, cover = cover, coverMime = cover?.let { "image/jpeg" }),
            )
        }
    }

    /**
     * 붙이기.
     * - 모두 영상이고 [toAudio] 가 아니면 MP4 영상
     * - 그 밖에는 [options] 형식의 오디오 (영상과 오디오를 섞을 수 있다. 영상은 소리만 쓴다)
     */
    fun merge(items: List<OpenedMedia>, outName: String, toAudio: Boolean, options: ExportOptions) {
        pause()
        val video = items.all { it.isVideo } && !toAudio
        runJob(if (video || items.none { it.isVideo }) "붙이는 중" else "붙여서 오디오로 변환 중") { progress ->
            require(items.size >= 2) { "두 개 이상의 파일을 선택하세요" }
            val first = items.first()
            if (video) {
                val out = outFile(outName, "mp4")
                processor.editVideo(items.map { clipOf(it, null) }, out, progress)
                writeBasicTags(out, defaultPieceMeta(first, outName), null)
                return@runJob deliver(out, null)
            }
            val out = outFile(outName, options.format.ext)
            processor.mergeAudio(items.map { it.uri }, out, options, progress)
            if (first.isVideo) writeBasicTags(out, defaultPieceMeta(first, outName), null)
            else copyAudioTags(first, out) { it.copy(title = outName, track = "") }
            deliver(out, null)
        }
    }

    // ── 이전 버전 라이브러리 옮기기 ───────────────────────

    /** 1.x 의 앱 내부 라이브러리 파일을 [tree] 폴더(없으면 기본 폴더)로 옮긴다 */
    fun migrateLegacy(tree: Uri?) {
        val target = tree ?: autoFolder ?: return
        if (tree != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        val files = legacyFiles
        if (playingUri?.scheme == "file") stopPlayback()
        runJob("이전 파일 옮기는 중") { progress ->
            var moved = 0
            withContext(Dispatchers.IO) {
                files.forEachIndexed { i, f ->
                    val doc = MediaFiles.saveToTree(ctx, target, f)
                    library.add(doc, LibrarySource.RECENT)
                    f.delete()
                    moved++
                    withContext(Dispatchers.Main) { progress((i + 1) * 100 / files.size) }
                }
            }
            "${moved}개 파일을 ${AppSettings.folderLabel(target)} 폴더로 옮겼습니다"
        }
    }

    fun deleteLegacy() {
        if (playingUri?.scheme == "file") stopPlayback()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { library.legacyFiles().forEach { it.delete() } }
            toast("이전 버전 파일을 삭제했습니다")
            refresh()
        }
    }

    // ── 재생 ─────────────────────────────────────────────

    fun load(uri: Uri, name: String? = null) {
        if (playingUri != uri) {
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            playingUri = uri
            playingName = name ?: MediaFiles.displayName(ctx, uri)
        }
    }

    fun togglePlay(uri: Uri, name: String? = null) {
        load(uri, name)
        stopAtMs = null
        if (player.isPlaying) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
    }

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
        playingName = null
        stopAtMs = null
    }

    override fun onCleared() {
        player.release()
    }
}
