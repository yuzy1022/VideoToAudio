package com.example.videotoaudio.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/** 결과물 저장 위치 방식 */
enum class FolderMode { DEFAULT, ASK }

/** 편집 결과 저장 방법 설정 */
enum class EditSaveSetting { NEW_FILE, OVERWRITE, ASK }

/** 앱 설정 (SharedPreferences) */
class AppSettings(private val context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var folderMode: FolderMode
        get() = runCatching { FolderMode.valueOf(prefs.getString("folder_mode", null)!!) }.getOrDefault(FolderMode.ASK)
        set(v) = prefs.edit().putString("folder_mode", v.name).apply()

    /** 기본 저장 폴더 (문서 트리 URI) */
    var folderUri: Uri?
        get() = prefs.getString("folder_uri", null)?.let(Uri::parse)
        set(v) {
            val old = folderUri
            prefs.edit().putString("folder_uri", v?.toString()).apply()
            if (old != null && old != v) {
                runCatching {
                    context.contentResolver.releasePersistableUriPermission(
                        old, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
            }
        }

    var editSave: EditSaveSetting
        get() = runCatching { EditSaveSetting.valueOf(prefs.getString("edit_save", null)!!) }.getOrDefault(EditSaveSetting.ASK)
        set(v) = prefs.edit().putString("edit_save", v.name).apply()

    /** 기본 폴더에 아직 쓸 수 있는지 (권한이 남아 있는지) */
    fun isFolderUsable(uri: Uri? = folderUri): Boolean =
        uri != null && context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }

    /** 작업 결과를 자동으로 넣을 폴더. 매번 지정이거나 폴더를 쓸 수 없으면 null */
    fun autoFolder(): Uri? = folderUri?.takeIf { folderMode == FolderMode.DEFAULT && isFolderUsable(it) }

    companion object {
        /** "primary:Download/Media" → "내장 저장공간/Download/Media" */
        fun folderLabel(tree: Uri?): String {
            if (tree == null) return "지정 안 됨"
            val id = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return tree.toString()
            val volume = id.substringBefore(':')
            val path = id.substringAfter(':', "")
            val root = if (volume == "primary") "내장 저장공간" else volume
            return if (path.isEmpty()) root else "$root/$path"
        }
    }
}
