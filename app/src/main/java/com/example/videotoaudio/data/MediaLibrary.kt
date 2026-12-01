package com.example.videotoaudio.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 라이브러리에 파일이 보이는 이유 */
enum class LibrarySource { RECENT, ADDED, FOLDER }

/** 기기에 있는 미디어 파일 한 개 (앱은 위치만 기억하고 파일을 복사해 두지 않는다) */
data class MediaEntry(
    val uri: Uri,
    val name: String,
    val mime: String?,
    val sizeBytes: Long,
    val lastModified: Long,
    val canWrite: Boolean,
    val canRename: Boolean,
    val canDelete: Boolean,
    val sources: Set<LibrarySource> = emptySet(),
    /** 라이브러리 정렬용: 작업·추가한 시각과 파일 수정 시각 중 늦은 쪽 */
    val activityAt: Long = lastModified,
) {
    val ext: String get() = MediaFiles.ext(name)
    val baseName: String get() = name.substringBeforeLast('.').ifBlank { name }
    val isVideo: Boolean
        get() = mime?.startsWith("video/") == true || (mime?.startsWith("audio/") != true && ext in MediaFiles.VIDEO_EXT)
}

/** 재생 길이·태그·썸네일 등 (파일을 열어 읽어야 하는 정보) */
data class MediaMeta(
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val hasAudio: Boolean,
    val hasVideo: Boolean,
    val thumb: Bitmap?,
) {
    /** 화면에 보이는 가로/세로 비율 (회전 반영) */
    val aspect: Float
        get() = if (width <= 0 || height <= 0) 16f / 9f
        else if (rotation % 180 != 0) height.toFloat() / width else width.toFloat() / height

    companion object {
        val EMPTY = MediaMeta(null, null, null, 0, 0, 0, 0, false, false, null)
    }
}

/**
 * 라이브러리 = 최근 작업한 파일 + 직접 추가한 파일 + 기본 저장 폴더의 파일.
 * 파일 자체는 기기 저장소에 그대로 있고, 앱은 위치(URI) 목록만 files/library.json 에 기록한다.
 */
class MediaLibrary(private val context: Context) {

    private val indexFile = File(context.filesDir, "library.json")
    private val metaCache = LruCache<String, MediaMeta>(200)

    private data class Ref(val uri: String, val source: LibrarySource, val at: Long)

    @Synchronized
    private fun load(): MutableList<Ref> = runCatching {
        val arr = JSONArray(indexFile.readText())
        MutableList(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Ref(o.getString("uri"), LibrarySource.valueOf(o.getString("source")), o.getLong("at"))
        }
    }.getOrElse { mutableListOf() }

    @Synchronized
    private fun save(refs: List<Ref>) {
        val arr = JSONArray()
        refs.forEach { arr.put(JSONObject().put("uri", it.uri).put("source", it.source.name).put("at", it.at)) }
        val tmp = File(indexFile.path + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(indexFile)
    }

    /** 최근 작업 / 직접 추가 목록에 넣는다 (이미 있으면 시각만 갱신) */
    @Synchronized
    fun add(uri: Uri, source: LibrarySource) {
        val refs = load()
        refs.removeAll { it.uri == uri.toString() && it.source == source }
        refs.add(0, Ref(uri.toString(), source, System.currentTimeMillis()))
        // 최근 작업은 최대 개수만 유지
        val recent = refs.filter { it.source == LibrarySource.RECENT }
        if (recent.size > MAX_RECENT) {
            val drop = recent.drop(MAX_RECENT).toSet()
            refs.removeAll(drop)
            drop.forEach { d -> if (refs.none { it.uri == d.uri }) releasePermission(Uri.parse(d.uri)) }
        }
        save(refs)
    }

    /** 목록에서 뺀다 (파일은 지우지 않음) */
    @Synchronized
    fun remove(uri: Uri) {
        val refs = load()
        if (refs.removeAll { it.uri == uri.toString() }) {
            save(refs)
            releasePermission(uri)
        }
    }

    /** 이름 변경 등으로 URI 가 바뀌었을 때 */
    @Synchronized
    fun replace(old: Uri, new: Uri) {
        val refs = load().map { if (it.uri == old.toString()) it.copy(uri = new.toString()) else it }
        save(refs)
    }

    fun contains(uri: Uri) = load().any { it.uri == uri.toString() }

    /** 라이브러리 전체 목록. 사라진 파일은 목록에서 정리한다. */
    fun list(folder: Uri?): List<MediaEntry> {
        val refs = load()
        val out = LinkedHashMap<String, MediaEntry>()
        val missing = mutableListOf<Ref>()
        for (ref in refs) {
            val key = ref.uri
            val existing = out[key]
            if (existing != null) {
                out[key] = existing.copy(sources = existing.sources + ref.source, activityAt = maxOf(existing.activityAt, ref.at))
                continue
            }
            val e = describe(Uri.parse(ref.uri))
            if (e == null) missing += ref
            else out[key] = e.copy(sources = setOf(ref.source), activityAt = maxOf(e.lastModified, ref.at))
        }
        if (folder != null) {
            for (e in listFolder(folder)) {
                val key = e.uri.toString()
                val existing = out[key]
                out[key] = existing?.copy(sources = existing.sources + LibrarySource.FOLDER)
                    ?: e.copy(sources = setOf(LibrarySource.FOLDER))
            }
        }
        if (missing.isNotEmpty()) {
            synchronized(this) { save(load().filterNot { r -> missing.any { it.uri == r.uri } }) }
        }
        return out.values.sortedByDescending { it.activityAt }
    }

    /** 폴더(문서 트리) 바로 아래의 오디오·비디오 파일 */
    fun listFolder(tree: Uri): List<MediaEntry> = runCatching {
        val treeId = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
        )
        context.contentResolver.query(children, cols, null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2)
                    if (!isMedia(name, mime)) continue
                    val flags = c.getInt(5)
                    add(
                        MediaEntry(
                            uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)),
                            name = name,
                            mime = mime,
                            sizeBytes = c.getLong(3),
                            lastModified = c.getLong(4),
                            canWrite = flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0,
                            canRename = flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0,
                            canDelete = flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0,
                        ),
                    )
                }
            }
        }.orEmpty()
    }.getOrDefault(emptyList())

    /** URI 의 이름·크기·권한 정보. 파일이 없거나 접근할 수 없으면 null */
    fun describe(uri: Uri): MediaEntry? {
        if (uri.scheme == "file") {
            val f = File(uri.path!!)
            if (!f.exists()) return null
            return MediaEntry(uri, f.name, MediaFiles.mimeOf(f), f.length(), f.lastModified(), f.canWrite(), false, true)
        }
        return try {
            val resolver = context.contentResolver
            val isDoc = DocumentsContract.isDocumentUri(context, uri)
            val cols = if (isDoc) arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_FLAGS,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ) else arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            resolver.query(uri, cols, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return null
                val name = c.getString(0) ?: MediaFiles.nameWithExt(context, uri)
                val size = if (c.isNull(1)) -1L else c.getLong(1)
                val modified = if (isDoc && !c.isNull(2)) c.getLong(2) else 0L
                val flags = if (isDoc) c.getInt(3) else 0
                val mime = if (isDoc) c.getString(4) else resolver.getType(uri)
                val granted = hasWriteGrant(uri)
                MediaEntry(
                    uri = uri,
                    name = if (MediaFiles.ext(name).isEmpty()) MediaFiles.nameWithExt(context, uri) else name,
                    mime = mime,
                    sizeBytes = size,
                    lastModified = modified,
                    canWrite = isDoc && granted && flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0,
                    canRename = isDoc && granted && flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0,
                    canDelete = isDoc && granted && flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0,
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun hasWriteGrant(uri: Uri) =
        context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED

    /** 길이·태그·썸네일 (캐시) */
    fun meta(entry: MediaEntry): MediaMeta {
        val key = "${entry.uri}|${entry.lastModified}|${entry.sizeBytes}"
        metaCache.get(key)?.let { return it }
        val m = readMeta(entry.uri)
        metaCache.put(key, m)
        return m
    }

    fun forget(uri: Uri) {
        metaCache.snapshot().keys.filter { it.startsWith("$uri|") }.forEach { metaCache.remove(it) }
    }

    fun readMeta(uri: Uri): MediaMeta {
        val r = MediaMetadataRetriever()
        return try {
            if (uri.scheme == "file") r.setDataSource(uri.path) else r.setDataSource(context, uri)
            fun key(k: Int) = r.extractMetadata(k)?.takeIf { it.isNotBlank() }
            val duration = key(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val hasVideo = key(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            val thumb = r.embeddedPicture?.let { MediaFiles.decodeThumbnail(it, 160) }
                ?: if (hasVideo) runCatching {
                    r.getFrameAtTime(minOf(1_000_000L, duration * 500), MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?.let { MediaFiles.scaleDown(it, 200) }
                }.getOrNull() else null
            MediaMeta(
                title = key(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = key(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = key(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                durationMs = duration,
                width = key(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                height = key(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
                rotation = key(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0,
                hasAudio = key(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
                hasVideo = hasVideo,
                thumb = thumb,
            )
        } catch (e: Exception) {
            MediaMeta.EMPTY
        } finally {
            runCatching { r.release() }
        }
    }

    /** 이름 바꾸기. 새 URI 를 돌려준다 */
    fun rename(entry: MediaEntry, newBaseName: String): Uri {
        val safe = MediaFiles.sanitize(newBaseName)
        require(safe.isNotBlank()) { "이름을 입력하세요" }
        val newName = if (entry.ext.isNotEmpty()) "$safe.${entry.ext}" else safe
        val newUri = DocumentsContract.renameDocument(context.contentResolver, entry.uri, newName)
            ?: error("이름을 바꾸지 못했습니다")
        if (newUri != entry.uri) replace(entry.uri, newUri)
        forget(entry.uri)
        return newUri
    }

    /** 파일을 실제로 삭제한다 */
    fun deleteFile(entry: MediaEntry) {
        val ok = if (entry.uri.scheme == "file") File(entry.uri.path!!).delete()
        else DocumentsContract.deleteDocument(context.contentResolver, entry.uri)
        check(ok) { "삭제하지 못했습니다" }
        remove(entry.uri)
        forget(entry.uri)
    }

    /** 파일 선택 창에서 고른 파일의 접근 권한을 앱을 다시 켜도 유지되게 한다 */
    fun keepPermission(uri: Uri) {
        val resolver = context.contentResolver
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }.onFailure {
            runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    private fun releasePermission(uri: Uri) {
        // 기본 폴더 안의 파일은 폴더 권한으로 접근하므로 개별 권한이 없다 → 실패해도 무시
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    // ── 이전 버전(1.x) 의 앱 내부 라이브러리 ────────────────────

    /** 1.x 버전이 앱 저장공간(files/library)에 보관하던 파일 */
    val legacyDir = File(context.filesDir, "library")

    fun legacyFiles(): List<File> = legacyDir.listFiles { f -> f.isFile }.orEmpty().sortedByDescending { it.lastModified() }

    companion object {
        const val MAX_RECENT = 100

        fun isMedia(name: String, mime: String?): Boolean =
            mime?.startsWith("audio/") == true || mime?.startsWith("video/") == true ||
                MediaFiles.ext(name) in MediaFiles.AUDIO_EXT + MediaFiles.VIDEO_EXT
    }
}
