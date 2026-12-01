package com.example.videotoaudio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MoveUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.videotoaudio.MainViewModel
import com.example.videotoaudio.Screen
import com.example.videotoaudio.data.AppSettings
import com.example.videotoaudio.data.LibrarySource
import com.example.videotoaudio.data.MediaEntry
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(vm: MainViewModel) {
    var filter by rememberSaveable { mutableStateOf(MediaKind.ANY) }
    var menuFor by remember { mutableStateOf<MediaEntry?>(null) }
    var renaming by remember { mutableStateOf<MediaEntry?>(null) }
    var deleting by remember { mutableStateOf<MediaEntry?>(null) }
    var previewing by remember { mutableStateOf<MediaEntry?>(null) }
    var legacyDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val add = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addToLibrary(uris)
    }
    val legacyFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(vm::migrateLegacy)
    }
    DisposableEffect(Unit) { onDispose { if (vm.playingUri?.let { u -> vm.entries.any { it.uri == u && it.isVideo } } == true) vm.stopPlayback() } }

    val shown = vm.entries.filter { filter.accepts(it) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // 이전 버전(앱 안에 보관)의 파일
                    if (vm.legacyFiles.isNotEmpty()) {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "이전 버전에서 앱 안에 보관한 파일 ${vm.legacyFiles.size}개 (${formatSize(vm.legacyFiles.sumOf { it.length() })})",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    "이제 라이브러리는 파일을 앱 안에 복사해 두지 않습니다. 기기 폴더로 옮기면 앱 저장공간이 비워지고, 라이브러리에서 계속 볼 수 있습니다.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = {
                                        if (vm.autoFolder != null) vm.migrateLegacy(null) else legacyFolder.launch(null)
                                    }) {
                                        Icon(Icons.Default.MoveUp, null)
                                        Text(if (vm.autoFolder != null) " 저장 폴더로 옮기기" else " 폴더 골라 옮기기")
                                    }
                                    TextButton(onClick = { legacyDelete = true }) { Text("삭제") }
                                }
                            }
                        }
                    }

                    HintText(
                        if (vm.autoFolder != null) "최근 작업한 파일, 직접 추가한 파일, 저장 폴더(${AppSettings.folderLabel(vm.autoFolder)})의 파일이 보입니다. 파일은 기기에 그대로 있고 앱 저장공간을 차지하지 않습니다."
                        else "최근 작업한 파일과 직접 추가한 파일이 보입니다. 파일은 기기에 그대로 있고 앱 저장공간을 차지하지 않습니다.",
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MediaKind.entries.forEach { k ->
                            FilterChip(filter == k, { filter = k }, label = { Text(if (k == MediaKind.ANY) "전체" else k.label) })
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = vm::refresh) { Icon(Icons.Default.Refresh, "새로 고침") }
                    }
                    OutlinedButton(onClick = { add.launch(MediaKind.ANY.mimes) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Add, null)
                        Text(" 파일 추가 (복사하지 않고 목록에만 추가)")
                    }
                    if (vm.libraryLoading && vm.entries.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            if (shown.isEmpty() && !vm.libraryLoading) {
                item {
                    Text(
                        "아직 파일이 없습니다. 편집·변환한 파일이 여기에 나타납니다.",
                        Modifier.padding(vertical = 24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(shown, key = { it.uri.toString() }) { e ->
                Box {
                    MediaRow(
                        vm, e,
                        Modifier.fillMaxWidth().clickable {
                            if (e.isVideo) previewing = e else vm.togglePlay(e.uri, e.name)
                        },
                        extra = sourceLabel(e),
                    ) {
                        IconButton(onClick = { menuFor = e }) { Icon(Icons.Default.MoreVert, "메뉴") }
                    }
                    DropdownMenu(expanded = menuFor == e, onDismissRequest = { menuFor = null }) {
                        @Composable
                        fun entry(label: String, icon: ImageVector, action: () -> Unit) =
                            DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = {
                                menuFor = null
                                action()
                            })
                        entry(if (e.isVideo) "재생" else "재생 / 일시정지", Icons.Default.PlayArrow) {
                            if (e.isVideo) previewing = e else vm.togglePlay(e.uri, e.name)
                        }
                        entry("자르기", Icons.Default.ContentCut) {
                            scope.launch { vm.openMedia(e)?.let { vm.openTrim(it) } }
                        }
                        entry("태그 편집", Icons.Default.Sell) {
                            scope.launch { vm.openMedia(e)?.let(vm::openTags) }
                        }
                        if (e.isVideo) entry("오디오로 변환", Icons.Default.AudioFile) {
                            vm.selectVideo(e.uri)
                            vm.open(Screen.CONVERT)
                        }
                        entry("공유", Icons.Default.Share) { shareEntry(vm.getApplication(), e) }
                        if (e.canRename) entry("이름 변경", Icons.Default.DriveFileRenameOutline) { renaming = e }
                        if (e.sources.any { it != LibrarySource.FOLDER }) {
                            entry("목록에서 빼기", Icons.Default.PlaylistRemove) { vm.removeFromLibrary(e) }
                        }
                        if (e.canDelete) entry("파일 삭제", Icons.Default.Delete) { deleting = e }
                    }
                }
            }
        }
        if (vm.playingUri != null && vm.screen == Screen.LIBRARY && previewing == null &&
            vm.entries.none { it.uri == vm.playingUri && it.isVideo }
        ) MiniPlayer(vm)
    }

    previewing?.let { e ->
        val meta = rememberMeta(vm, e)
        AlertDialog(
            onDismissRequest = { vm.stopPlayback(); previewing = null },
            title = { Text(e.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (meta != null) {
                        VideoPreview(vm, e.uri, meta.aspect, e.name)
                        PlaybackBar(vm, e.uri, meta.durationMs, e.name)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.stopPlayback(); previewing = null }) { Text("닫기") } },
        )
    }

    renaming?.let { e ->
        var name by remember(e) { mutableStateOf(e.baseName) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("이름 변경") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, suffix = { Text(".${e.ext}") }) },
            confirmButton = { TextButton(onClick = { vm.rename(e, name); renaming = null }) { Text("변경") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("취소") } },
        )
    }

    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("파일 삭제") },
            text = { Text("'${e.name}' 파일을 기기에서 삭제합니다. 되돌릴 수 없습니다.") },
            confirmButton = {
                TextButton(onClick = { vm.deleteFile(e); deleting = null }) {
                    Text("삭제", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("취소") } },
        )
    }

    if (legacyDelete) {
        AlertDialog(
            onDismissRequest = { legacyDelete = false },
            title = { Text("이전 버전 파일 삭제") },
            text = { Text("앱 안에 보관된 파일 ${vm.legacyFiles.size}개를 삭제합니다. 되돌릴 수 없습니다.") },
            confirmButton = {
                TextButton(onClick = { vm.deleteLegacy(); legacyDelete = false }) {
                    Text("삭제", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { legacyDelete = false }) { Text("취소") } },
        )
    }
}

private fun sourceLabel(e: MediaEntry): String = buildList {
    if (LibrarySource.RECENT in e.sources) add("최근 작업")
    if (LibrarySource.ADDED in e.sources) add("직접 추가")
    if (LibrarySource.FOLDER in e.sources) add("저장 폴더")
}.joinToString(" · ")

@Composable
private fun MiniPlayer(vm: MainViewModel) {
    val uri = vm.playingUri ?: return
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    vm.playingName ?: "",
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
                IconButton(onClick = { vm.togglePlay(uri) }) {
                    Icon(if (vm.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null)
                }
                IconButton(onClick = { vm.stopPlayback() }) { Icon(Icons.Default.Close, "닫기") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatTime(vm.positionMs), style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = vm.positionMs.toFloat(),
                    onValueChange = { vm.seekTo(it.toLong()) },
                    valueRange = 0f..maxOf(1f, vm.durationMs.toFloat()),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp).height(24.dp),
                )
                Text(formatTime(vm.durationMs), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
