package com.example.videotoaudio.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File

/** 앱 내부 라이브러리에 저장된 오디오 파일 한 개 */
data class AudioItem(
    val file: File,
    val title: String,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val sizeBytes: Long,
    val lastModified: Long,
    val cover: Bitmap?,
) {
    val extension: String get() = file.extension.lowercase()
}

/**
 * 앱 전용 저장소(filesDir/library)에 있는 오디오 파일을 관리한다.
 * 모든 변환·편집 결과는 여기에 저장되고, 사용자는 '기기에 저장'이나 '공유'로 밖으로 내보낸다.
 */
class AudioLibrary(private val context: Context) {

    val dir: File = File(context.filesDir, "library").apply { mkdirs() }

    fun list(): List<AudioItem> =
        dir.listFiles { f -> f.isFile && f.extension.lowercase() in SUPPORTED_EXT }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .map { readItem(it) }

    fun readItem(file: File): AudioItem {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            AudioItem(
                file = file,
                title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension,
                artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() },
                album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() },
                durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                sizeBytes = file.length(),
                lastModified = file.lastModified(),
                cover = r.embeddedPicture?.let { decodeThumbnail(it, 160) },
            )
        } catch (e: Exception) {
            AudioItem(file, file.nameWithoutExtension, null, null, 0L, file.length(), file.lastModified(), null)
        } finally {
            runCatching { r.release() }
        }
    }

    /** 이름이 겹치지 않는 새 파일 경로를 만든다. (파일은 생성하지 않음) */
    fun newFile(baseName: String, ext: String): File {
        val safe = sanitize(baseName).ifBlank { "audio" }
        var f = File(dir, "$safe.$ext")
        var i = 2
        while (f.exists()) {
            f = File(dir, "$safe ($i).$ext")
            i++
        }
        return f
    }

    /** 기기의 오디오 파일을 라이브러리로 복사해 온다. */
    fun import(uri: Uri): File {
        val (base, ext) = nameAndExt(uri)
        return copyFrom(uri, newFile(base, ext))
    }

    /** 기기 파일을 [dir] 안에 원래 이름 그대로 복사한다 (편집용 작업 사본). */
    fun copyToDir(uri: Uri, dir: File): File {
        val (base, ext) = nameAndExt(uri)
        dir.mkdirs()
        return copyFrom(uri, File(dir, "${sanitize(base).ifBlank { "audio" }}.$ext"))
    }

    /** 파일 이름(확장자 제외)과 지원되는 확장자 */
    fun nameAndExt(uri: Uri): Pair<String, String> {
        val name = displayName(context, uri) ?: "audio"
        val mime = context.contentResolver.getType(uri)
        val ext = File(name).extension.lowercase().takeIf { it in SUPPORTED_EXT }
            ?: mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }?.takeIf { it in SUPPORTED_EXT }
            ?: throw IllegalArgumentException("지원하지 않는 오디오 형식입니다 ($name)")
        return File(name).nameWithoutExtension.ifBlank { "audio" } to ext
    }

    private fun copyFrom(uri: Uri, out: File): File {
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "파일을 열 수 없습니다" }
            out.outputStream().use { input.copyTo(it) }
        }
        return out
    }

    /** 기기 파일(uri)을 [file] 내용으로 덮어쓴다. 기존 내용은 먼저 비운다. */
    fun overwrite(uri: Uri, file: File) {
        val pfd = requireNotNull(context.contentResolver.openFileDescriptor(uri, "rwt")) { "파일을 쓸 수 없습니다" }
        pfd.use {
            java.io.FileOutputStream(it.fileDescriptor).use { out ->
                out.channel.truncate(0)
                file.inputStream().use { input -> input.copyTo(out) }
            }
        }
    }

    fun rename(file: File, newBaseName: String): File {
        val safe = sanitize(newBaseName)
        require(safe.isNotBlank()) { "이름을 입력하세요" }
        val target = File(dir, "$safe.${file.extension}")
        if (target == file) return file
        require(!target.exists()) { "같은 이름의 파일이 이미 있습니다" }
        check(file.renameTo(target)) { "이름을 바꾸지 못했습니다" }
        return target
    }

    /** 라이브러리 파일 전체 용량 */
    fun totalBytes(): Long = dir.listFiles().orEmpty().sumOf { it.length() }

    fun exportTo(file: File, uri: Uri) {
        context.contentResolver.openOutputStream(uri, "w").use { out ->
            requireNotNull(out) { "저장 위치를 열 수 없습니다" }
            file.inputStream().use { it.copyTo(out) }
        }
    }

    companion object {
        val SUPPORTED_EXT = setOf("m4a", "mp3", "aac", "flac", "ogg", "wav", "opus")

        fun mimeOf(file: File): String = when (file.extension.lowercase()) {
            "m4a", "aac" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "ogg", "opus" -> "audio/ogg"
            "wav" -> "audio/wav"
            else -> "audio/*"
        }

        fun sanitize(name: String): String =
            name.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().take(120)

        fun displayName(context: Context, uri: Uri): String? =
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: uri.lastPathSegment

        fun decodeThumbnail(bytes: ByteArray, maxSize: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxSize && bounds.outHeight / (sample * 2) >= maxSize) sample *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
}
