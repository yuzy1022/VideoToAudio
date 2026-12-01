package com.example.videotoaudio.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileOutputStream

/** 기기 파일(URI) ↔ 앱 캐시 파일 복사, 이름·형식 판별 등 공통 도구 */
object MediaFiles {
    val AUDIO_EXT = setOf("m4a", "mp3", "aac", "flac", "ogg", "wav", "opus")
    val VIDEO_EXT = setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp", "avi", "ts")

    fun ext(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun mimeOfExt(ext: String): String = when (ext.lowercase()) {
        "m4a", "aac" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        "mp4", "m4v" -> "video/mp4"
        "mov" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "3gp" -> "video/3gpp"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    fun mimeOf(file: File) = mimeOfExt(file.extension)

    fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().take(120)

    fun displayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    /** 이름에 확장자가 없으면 MIME 형식으로 붙인다 */
    fun nameWithExt(context: Context, uri: Uri): String {
        val name = displayName(context, uri) ?: "media"
        if (ext(name) in AUDIO_EXT + VIDEO_EXT) return name
        val mime = context.contentResolver.getType(uri)
        val e = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: return name
        return "$name.$e"
    }

    /** 기기 파일을 [dir] 안에 원래 이름으로 복사한다 (편집용 작업 사본). */
    fun copyToDir(context: Context, uri: Uri, dir: File, onProgress: (Int) -> Unit = {}): File {
        dir.mkdirs()
        val name = nameWithExt(context, uri)
        val base = sanitize(name.substringBeforeLast('.')).ifBlank { "media" }
        val out = File(dir, "$base.${ext(name).ifBlank { "bin" }}")
        val total = sizeOf(context, uri)
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "파일을 열 수 없습니다" }
            out.outputStream().use { o -> copyWithProgress(input, o, total, onProgress) }
        }
        return out
    }

    fun sizeOf(context: Context, uri: Uri): Long {
        if (uri.scheme == "file") return File(uri.path!!).length()
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L }
        }.getOrNull() ?: -1L
    }

    /** 기기 파일(uri)을 [file] 내용으로 덮어쓴다. 기존 내용은 먼저 비운다. */
    fun overwrite(context: Context, uri: Uri, file: File) {
        if (uri.scheme == "file") {
            file.copyTo(File(uri.path!!), overwrite = true)
            return
        }
        val pfd = requireNotNull(context.contentResolver.openFileDescriptor(uri, "rwt")) { "파일을 쓸 수 없습니다" }
        pfd.use {
            FileOutputStream(it.fileDescriptor).use { out ->
                out.channel.truncate(0)
                file.inputStream().use { input -> input.copyTo(out) }
            }
        }
    }

    /** [file] 을 이미 만들어진 문서 [uri] 에 쓴다 */
    fun writeTo(context: Context, file: File, uri: Uri) {
        context.contentResolver.openOutputStream(uri, "wt").use { out ->
            requireNotNull(out) { "저장 위치를 열 수 없습니다" }
            file.inputStream().use { it.copyTo(out) }
        }
    }

    /** 폴더(문서 트리)에 새 문서를 만들어 [file] 을 저장한다. 같은 이름이 있으면 제공자가 번호를 붙인다. */
    fun saveToTree(context: Context, tree: Uri, file: File, displayName: String = file.name): Uri {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(context.contentResolver, parent, mimeOf(file), displayName)
            ?: error("저장 폴더에 파일을 만들 수 없습니다")
        try {
            writeTo(context, file, doc)
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, doc) }
            throw e
        }
        return doc
    }

    private fun copyWithProgress(input: java.io.InputStream, out: java.io.OutputStream, total: Long, onProgress: (Int) -> Unit) {
        val buf = ByteArray(256 * 1024)
        var done = 0L
        var last = -1
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            done += n
            if (total > 0) {
                val p = (done * 100 / total).toInt().coerceIn(0, 100)
                if (p != last) { last = p; onProgress(p) }
            }
        }
    }

    fun decodeThumbnail(bytes: ByteArray, maxSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxSize && bounds.outHeight / (sample * 2) >= maxSize) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun scaleDown(bmp: Bitmap, maxSize: Int): Bitmap {
        val scale = maxSize.toFloat() / maxOf(bmp.width, bmp.height)
        if (scale >= 1f) return bmp
        return Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
            .also { if (it != bmp) bmp.recycle() }
    }
}
