package com.example.videotoaudio.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.videotoaudio.JobState
import com.example.videotoaudio.MainViewModel
import com.example.videotoaudio.SaveAsRequest
import com.example.videotoaudio.data.AppSettings
import com.example.videotoaudio.data.MediaEntry
import com.example.videotoaudio.data.MediaFiles
import com.example.videotoaudio.data.MediaMeta
import kotlinx.coroutines.launch
import java.util.Locale

fun formatTime(ms: Long, withTenth: Boolean = false): String {
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    val base = if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
    return if (withTenth) "$base.${(ms % 1000) / 100}" else base
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0)
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    bytes >= 0 -> "$bytes B"
    else -> ""
}

@Composable
fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(), border = CardDefaults.outlinedCardBorder()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
fun HintText(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

/** 썸네일 (커버 이미지 / 영상 프레임). 없으면 종류 아이콘 */
@Composable
fun MediaThumb(meta: MediaMeta?, isVideo: Boolean, size: Dp, modifier: Modifier = Modifier) {
    val bmp = meta?.thumb
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(if (isVideo) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(bmp.asImageBitmap(), null, Modifier.size(size), contentScale = ContentScale.Crop)
        } else {
            Icon(
                if (isVideo) Icons.Default.Movie else Icons.Default.MusicNote, null,
                tint = if (isVideo) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

/** 파일 정보(길이·썸네일)를 화면에 보일 때 읽어 온다 */
@Composable
fun rememberMeta(vm: MainViewModel, entry: MediaEntry): MediaMeta? {
    val meta by produceState<MediaMeta?>(null, entry) { value = vm.meta(entry) }
    return meta
}

fun mediaSummary(entry: MediaEntry, meta: MediaMeta?): String = listOfNotNull(
    meta?.artist,
    meta?.durationMs?.takeIf { it > 0 }?.let { formatTime(it) },
    meta?.takeIf { entry.isVideo && it.width > 0 }?.let { if (it.rotation % 180 != 0) "${it.height}×${it.width}" else "${it.width}×${it.height}" },
    entry.ext.uppercase().ifBlank { null },
    entry.sizeBytes.takeIf { it > 0 }?.let { formatSize(it) },
).joinToString(" · ")

@Composable
fun MediaRow(
    vm: MainViewModel,
    entry: MediaEntry,
    modifier: Modifier = Modifier,
    meta: MediaMeta? = rememberMeta(vm, entry),
    extra: String? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        MediaThumb(meta, entry.isVideo, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                mediaSummary(entry, meta),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (extra != null) {
                Text(extra, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        trailing()
    }
}

/** 고를 수 있는 미디어 종류 */
enum class MediaKind(val mimes: Array<String>, val label: String) {
    ANY(arrayOf("audio/*", "video/*"), "영상·오디오"),
    AUDIO(arrayOf("audio/*"), "오디오"),
    VIDEO(arrayOf("video/*"), "영상");

    fun accepts(e: MediaEntry) = this == ANY || (this == VIDEO) == e.isVideo
}

/**
 * 미디어 선택: '라이브러리에서 선택' / '파일 직접 선택' 중 고르는 창을 띄운다.
 * 반환된 함수를 부르면 선택 창이 열린다. ([kind] 는 부르는 시점에 정할 수도 있다)
 */
@Composable
fun rememberMediaPicker(
    vm: MainViewModel,
    title: String,
    multiple: Boolean = false,
    onPicked: (List<MediaEntry>) -> Unit,
): (MediaKind) -> Unit {
    var stage by remember { mutableStateOf(0) } // 0: 닫힘, 1: 방법 선택, 2: 라이브러리 목록
    var kind by remember { mutableStateOf(MediaKind.ANY) }
    val scope = rememberCoroutineScope()

    fun handle(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val picked = uris.mapNotNull { vm.describePicked(it) }
            if (picked.size < uris.size) vm.toast("열 수 없는 파일이 있습니다")
            val ok = picked.filter { kind.accepts(it) }
            if (ok.size < picked.size) vm.toast("${kind.label} 파일만 고를 수 있습니다")
            if (ok.isNotEmpty()) onPicked(ok)
        }
    }

    val single = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> handle(listOfNotNull(uri)) }
    val multi = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { handle(it) }

    if (stage == 1) {
        AlertDialog(
            onDismissRequest = { stage = 0 },
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ListItem(
                        headlineContent = { Text("라이브러리에서 선택") },
                        supportingContent = { Text("최근 작업했거나 추가해 둔 파일") },
                        leadingContent = { Icon(Icons.Default.LibraryMusic, null) },
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { stage = 2 },
                    )
                    ListItem(
                        headlineContent = { Text("파일 직접 선택") },
                        supportingContent = { Text("기기 저장공간에서 찾기") },
                        leadingContent = { Icon(Icons.Default.FolderOpen, null) },
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                            stage = 0
                            if (multiple) multi.launch(kind.mimes) else single.launch(kind.mimes)
                        },
                    )
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { stage = 0 }) { Text("취소") } },
        )
    }
    if (stage == 2) {
        LibraryPickDialog(vm, title, kind, multiple, onDismiss = { stage = 0 }) {
            stage = 0
            onPicked(it)
        }
    }
    return { k -> kind = k; stage = 1 }
}

@Composable
private fun LibraryPickDialog(
    vm: MainViewModel,
    title: String,
    kind: MediaKind,
    multiple: Boolean,
    onDismiss: () -> Unit,
    onPick: (List<MediaEntry>) -> Unit,
) {
    val items = vm.entries.filter { kind.accepts(it) }
    val chosen = remember { mutableStateListOf<MediaEntry>() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            if (items.isEmpty()) {
                Text("라이브러리에 ${kind.label} 파일이 없습니다. '파일 직접 선택'을 이용하세요.")
            } else {
                LazyColumn(Modifier.heightIn(max = 440.dp)) {
                    items(items, key = { it.uri.toString() }) { e ->
                        MediaRow(
                            vm, e,
                            Modifier.fillMaxWidth().clickable {
                                if (!multiple) onPick(listOf(e))
                                else if (e in chosen) chosen.remove(e) else chosen.add(e)
                            },
                        ) {
                            if (multiple) Checkbox(e in chosen, { if (it) chosen.add(e) else chosen.remove(e) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (multiple) TextButton(onClick = { onPick(chosen.toList()) }, enabled = chosen.isNotEmpty()) {
                Text("${chosen.size}개 추가")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

/** 재생 버튼 + 위치 슬라이더 */
@Composable
fun PlaybackBar(vm: MainViewModel, uri: Uri, durationMs: Long, name: String? = null) {
    val active = vm.playingUri == uri
    val pos = if (active) vm.positionMs else 0L
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.togglePlay(uri, name) }) {
            Icon(if (active && vm.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "재생")
        }
        Slider(
            value = pos.toFloat().coerceIn(0f, durationMs.coerceAtLeast(1).toFloat()),
            onValueChange = { vm.load(uri, name); vm.seekTo(it.toLong()) },
            valueRange = 0f..durationMs.coerceAtLeast(1).toFloat(),
            modifier = Modifier.weight(1f),
        )
        Text(formatTime(pos, true), style = MaterialTheme.typography.labelMedium)
    }
}

/** 플레이어 화면 (영상). 재생할 영상은 [uri] 로 플레이어에 올린다 */
@Composable
fun VideoPreview(vm: MainViewModel, uri: Uri, aspect: Float, name: String? = null) {
    // 처음 열었을 때 첫 장면이 보이도록 미리 올려 둔다
    LaunchedEffect(uri) { vm.load(uri, name) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .heightIn(max = 420.dp)
                .fillMaxWidth()
                .aspectRatio(aspect.coerceIn(0.4f, 2.5f))
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black)
                .clickable { vm.togglePlay(uri, name) },
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { c -> SurfaceView(c).also { vm.player.setVideoSurfaceView(it) } },
                onRelease = { vm.player.clearVideoSurfaceView(it) },
                modifier = Modifier.fillMaxSize(),
            )
            if (!(vm.playingUri == uri && vm.isPlaying)) {
                Icon(Icons.Default.PlayArrow, "재생", Modifier.size(56.dp), tint = Color.White.copy(alpha = 0.85f))
            }
        }
    }
}

/** 새 파일 저장 위치 안내 */
@Composable
fun SaveDestinationNote(vm: MainViewModel) {
    val folder = vm.autoFolder
    HintText(
        if (folder != null) "작업이 끝나면 기본 저장 폴더(${AppSettings.folderLabel(folder)})에 자동 저장됩니다."
        else "작업이 끝나면 저장할 위치를 고르는 창이 열립니다. (설정에서 기본 저장 폴더를 지정할 수 있습니다)",
    )
}

@Composable
fun JobDialog(job: JobState, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(job.label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LinearProgressIndicator(progress = { job.progress / 100f }, modifier = Modifier.fillMaxWidth())
                Text("${job.progress}%", style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text("취소") } },
    )
}

/** 파일 이름·MIME·처음 열 폴더를 실행 시점에 지정할 수 있는 '다른 이름으로 저장' 계약 */
class CreateMediaDocument : ActivityResultContract<SaveAsRequest, Uri?>() {
    override fun createIntent(context: Context, input: SaveAsRequest) =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(MediaFiles.mimeOf(input.file))
            .putExtra(Intent.EXTRA_TITLE, input.file.name)
            .apply { input.initialUri?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) } }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

fun shareEntry(context: Context, entry: MediaEntry) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(entry.mime ?: MediaFiles.mimeOfExt(entry.ext))
        .putExtra(Intent.EXTRA_STREAM, entry.uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "공유"))
}
