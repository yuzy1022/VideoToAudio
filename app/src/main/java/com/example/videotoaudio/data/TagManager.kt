package com.example.videotoaudio.data

import android.graphics.BitmapFactory
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.mp4.Mp4TagReader
import org.jaudiotagger.audio.mp4.Mp4TagWriter
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger

/** 편집 가능한 태그 항목 */
data class AudioTags(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val genre: String = "",
    val year: String = "",
    val track: String = "",
    val composer: String = "",
    val comment: String = "",
    val lyrics: String = "",
    /** 커버 이미지 원본 바이트 (JPEG/PNG). null 이면 커버 없음 */
    val cover: ByteArray? = null,
    val coverMime: String? = null,
)

/**
 * jaudiotagger 로 m4a / mp3 / flac / ogg / wav 오디오와 mp4 / m4v / mov 영상의 태그를 읽고 쓴다.
 * (영상은 jaudiotagger 의 일반 경로가 거부하므로 MP4 태그 리더/라이터를 직접 쓴다)
 */
object TagManager {

    init {
        TagOptionSingleton.getInstance().isAndroid = true
        Logger.getLogger("org.jaudiotagger").level = Level.OFF
    }

    private val TEXT_FIELDS: List<Pair<FieldKey, (AudioTags) -> String>> = listOf(
        FieldKey.TITLE to { t -> t.title },
        FieldKey.ARTIST to { t -> t.artist },
        FieldKey.ALBUM to { t -> t.album },
        FieldKey.ALBUM_ARTIST to { t -> t.albumArtist },
        FieldKey.GENRE to { t -> t.genre },
        FieldKey.YEAR to { t -> t.year },
        FieldKey.TRACK to { t -> t.track },
        FieldKey.COMPOSER to { t -> t.composer },
        FieldKey.COMMENT to { t -> t.comment },
        FieldKey.LYRICS to { t -> t.lyrics },
    )

    private val VIDEO_EXT = setOf("mp4", "m4v", "mov")
    private val MP4_EXT = setOf("m4a", "mp4", "m4v", "mov", "aac")

    private fun isVideo(file: File) = file.extension.lowercase() in VIDEO_EXT

    fun read(file: File): AudioTags {
        val tag = (if (isVideo(file)) Mp4TagReader().read(file.toPath()) else AudioFileIO.read(file).tag)
            ?: return AudioTags()
        fun get(k: FieldKey) = runCatching { tag.getFirst(k) }.getOrNull().orEmpty()
        val art = runCatching { tag.firstArtwork }.getOrNull()
        return AudioTags(
            title = get(FieldKey.TITLE),
            artist = get(FieldKey.ARTIST),
            album = get(FieldKey.ALBUM),
            albumArtist = get(FieldKey.ALBUM_ARTIST),
            genre = get(FieldKey.GENRE),
            year = get(FieldKey.YEAR),
            track = get(FieldKey.TRACK),
            composer = get(FieldKey.COMPOSER),
            comment = get(FieldKey.COMMENT),
            lyrics = get(FieldKey.LYRICS),
            cover = art?.binaryData,
            coverMime = art?.mimeType,
        )
    }

    fun write(file: File, tags: AudioTags) {
        val snapshot = if (file.extension.lowercase() in MP4_EXT) Mp4OffsetFixer.snapshot(file) else null
        writeTags(file, tags)
        if (snapshot != null) Mp4OffsetFixer.fix(file, snapshot)
    }

    private fun writeTags(file: File, tags: AudioTags) {
        if (isVideo(file)) {
            val path = file.toPath()
            val tag = Mp4TagReader().read(path)
            fill(tag, tags)
            Mp4TagWriter(file.path).write(tag, path)
            return
        }
        val audio = AudioFileIO.read(file)
        fill(audio.tagOrCreateAndSetDefault, tags)
        audio.commit()
    }

    private fun fill(tag: Tag, tags: AudioTags) {
        for ((key, getter) in TEXT_FIELDS) {
            val value = getter(tags).trim()
            if (value.isEmpty()) {
                runCatching { tag.deleteField(key) }
            } else {
                if (key == FieldKey.TRACK || key == FieldKey.YEAR) {
                    require(value.all { it.isDigit() || (key == FieldKey.YEAR && it == '-') }) {
                        if (key == FieldKey.TRACK) "트랙 번호는 숫자만 입력하세요" else "연도 형식이 올바르지 않습니다"
                    }
                }
                tag.setField(key, value)
            }
        }
        runCatching { tag.deleteArtworkField() }
        tags.cover?.let { bytes ->
            val mime = tags.coverMime ?: guessMime(bytes)
            if (tag is FlacTag) {
                // FLAC 은 그림 크기를 직접 넣어야 함 (안드로이드용 Artwork 는 이미지 크기를 읽지 못해 예외 발생)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                tag.setField(tag.createArtworkField(bytes, 3, mime, "", bounds.outWidth, bounds.outHeight, 24, 0))
            } else {
                val art = ArtworkFactory.getNew().apply {
                    binaryData = bytes
                    mimeType = mime
                    pictureType = 3 // Front cover
                    description = ""
                }
                tag.setField(art)
            }
        }
    }

    /** 원본 파일의 태그를 새로 만든 파일로 복사 (자르기/붙이기 결과물에 사용) */
    fun copy(from: File, to: File, transform: (AudioTags) -> AudioTags = { it }) {
        runCatching { write(to, transform(read(from))) }
    }

    fun isSupported(file: File) = isSupportedExt(file.extension)

    fun isSupportedExt(ext: String) = ext.lowercase() in setOf("m4a", "mp3", "flac", "ogg", "wav") + VIDEO_EXT

    private fun guessMime(bytes: ByteArray): String =
        if (bytes.size > 3 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) "image/png" else "image/jpeg"
}
