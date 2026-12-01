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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.net.Uri
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedCard
import com.example.videotoaudio.EditSource
import com.example.videotoaudio.MainViewModel
import com.example.videotoaudio.data.AudioLibrary
import com.example.videotoaudio.Tab
import com.example.videotoaudio.data.AudioItem

@Composable
fun LibraryScreen(vm: MainViewModel) {
    val context = LocalContext.current
    var deviceUri by remember { mutableStateOf<Uri?>(null) }
    var renameItem by remember { mutableStateOf<AudioItem?>(null) }
    var deleteItem by remember { mutableStateOf<AudioItem?>(null) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importAudio(uris)
    }
    // 라이브러리에 넣지 않고 기기 파일을 바로 열기 (읽기·쓰기 권한을 받기 위해 문서 선택기 사용)
    val openDevice = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        deviceUri = uri
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            OutlinedCard(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PhoneAndroid, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("기기의 오디오 파일 바로 편집", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "라이브러리에 넣지 않고 태그·썸네일 편집, 자르기",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FilledTonalButton(onClick = { openDevice.launch(arrayOf("audio/*")) }) { Text("열기") }
                }
            }
            if (vm.items.isNotEmpty()) {
                Text(
                    "라이브러리 ${vm.items.size}개 · ${formatSize(vm.libraryBytes)} (앱 저장공간 사용 중)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp),
                )
            }
            if (vm.items.isEmpty()) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Default.LibraryMusic, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.height(16.dp))
                    Text("아직 오디오 파일이 없습니다", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "'변환' 탭에서 비디오를 오디오로 바꾸거나\n아래 버튼으로 기기의 오디오를 가져오세요.",
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    TextButton(onClick = { vm.tab = Tab.CONVERT }) { Text("비디오 변환하러 가기") }
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 88.dp),
                ) {
                    items(vm.items, key = { it.file.absolutePath }) { item ->
                        LibraryRow(
                            item = item,
                            playing = vm.nowPlaying == item.file && vm.isPlaying,
                            onPlay = { vm.togglePlay(item.file) },
                            onTags = { vm.openTagEditor(EditSource(item.file)) },
                            onTrim = { vm.openTrim(EditSource(item.file)); vm.tab = Tab.EDIT },
                            onShare = { shareFile(context, item.file) },
                            onExport = { vm.exportToDevice(item) },
                            onMove = { vm.moveToDevice(item) },
                            onRename = { renameItem = item },
                            onDelete = { deleteItem = item },
                        )
                        HorizontalDivider()
                    }
                }
            }
            if (vm.nowPlaying != null) MiniPlayer(vm)
        }

        ExtendedFloatingActionButton(
            onClick = { importLauncher.launch(arrayOf("audio/*")) },
            icon = { Icon(Icons.Default.LibraryAdd, null) },
            text = { Text("오디오 가져오기") },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .padding(bottom = if (vm.nowPlaying != null) 96.dp else 0.dp),
        )
    }

    deviceUri?.let { uri ->
        val name = remember(uri) { AudioLibrary.displayName(context, uri) ?: "오디오" }
        AlertDialog(
            onDismissRequest = { deviceUri = null },
            title = { Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    @Composable
                    fun choice(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, action: () -> Unit) =
                        ListItem(
                            headlineContent = { Text(label) },
                            leadingContent = { Icon(icon, null) },
                            modifier = Modifier.clickable { deviceUri = null; action() },
                        )
                    choice("태그·썸네일 편집", Icons.Default.Edit) { vm.openDeviceFile(uri) { vm.openTagEditor(it) } }
                    choice("자르기", Icons.Default.ContentCut) {
                        vm.openDeviceFile(uri) { vm.openTrim(it); vm.tab = Tab.EDIT }
                    }
                    choice("라이브러리에 복사", Icons.Default.LibraryAdd) { vm.importAudio(listOf(uri)) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { deviceUri = null }) { Text("취소") } },
        )
    }

    renameItem?.let { item ->
        var name by remember(item) { mutableStateOf(item.file.nameWithoutExtension) }
        AlertDialog(
            onDismissRequest = { renameItem = null },
            title = { Text("파일 이름 변경") },
            text = {
                OutlinedTextField(name, { name = it }, singleLine = true, suffix = { Text(".${item.extension}") })
            },
            confirmButton = {
                TextButton(onClick = { vm.rename(item, name); renameItem = null }) { Text("변경") }
            },
            dismissButton = { TextButton(onClick = { renameItem = null }) { Text("취소") } },
        )
    }

    deleteItem?.let { item ->
        AlertDialog(
            onDismissRequest = { deleteItem = null },
            title = { Text("파일 삭제") },
            text = { Text("'${item.file.name}' 파일을 삭제할까요? 되돌릴 수 없습니다.") },
            confirmButton = {
                TextButton(onClick = { vm.delete(item); deleteItem = null }) {
                    Text("삭제", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteItem = null }) { Text("취소") } },
        )
    }
}

@Composable
private fun LibraryRow(
    item: AudioItem,
    playing: Boolean,
    onPlay: () -> Unit,
    onTags: () -> Unit,
    onTrim: () -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    AudioRow(item, Modifier.fillMaxWidth().clickable(onClick = onPlay)) {
        Text(formatSize(item.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        IconButton(onClick = onPlay) {
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "일시정지" else "재생")
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "메뉴") }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                @Composable
                fun entry(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, action: () -> Unit) =
                    DropdownMenuItem(
                        text = { Text(label) },
                        leadingIcon = { Icon(icon, null) },
                        onClick = { menu = false; action() },
                    )
                entry("태그·썸네일 편집", Icons.Default.Edit, onTags)
                entry("자르기", Icons.Default.ContentCut, onTrim)
                entry("기기에 저장 (복사)", Icons.Default.FileDownload, onExport)
                entry("기기로 옮기기", Icons.Default.DriveFileMove, onMove)
                entry("공유", Icons.Default.Share, onShare)
                entry("이름 변경", Icons.Default.DriveFileRenameOutline, onRename)
                entry("삭제", Icons.Default.Delete, onDelete)
            }
        }
    }
}

@Composable
private fun MiniPlayer(vm: MainViewModel) {
    val file = vm.nowPlaying ?: return
    val item = vm.items.firstOrNull { it.file == file }
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverImage(item, 40.dp)
                Spacer(Modifier.width(12.dp))
                Text(
                    item?.title ?: file.nameWithoutExtension,
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
                IconButton(onClick = { vm.togglePlay(file) }) {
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
