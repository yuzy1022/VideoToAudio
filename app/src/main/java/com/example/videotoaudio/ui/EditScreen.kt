package com.example.videotoaudio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableLongStateOf
import com.example.videotoaudio.EditSource
import com.example.videotoaudio.MainViewModel
import com.example.videotoaudio.SaveMode
import com.example.videotoaudio.media.ExportOptions
import com.example.videotoaudio.media.OutputFormat
import com.example.videotoaudio.data.AudioItem
import com.example.videotoaudio.media.Range

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(vm: MainViewModel) {
    var sub by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(vm.editTarget) { if (vm.editTarget != null) sub = 0 }
    // 다른 탭으로 나가면 재생 중지
    DisposableEffect(Unit) { onDispose { vm.pause() } }
    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = sub) {
            Tab(sub == 0, { sub = 0 }, text = { Text("자르기") }, icon = { Icon(Icons.Default.ContentCut, null) })
            Tab(sub == 1, { sub = 1 }, text = { Text("붙이기") }, icon = { Icon(Icons.Default.MergeType, null) })
        }
        if (sub == 0) TrimPanel(vm) else MergePanel(vm)
    }
}

// ── 자르기 ──────────────────────────────────────────────

@Composable
private fun TrimPanel(vm: MainViewModel) {
    var picking by remember { mutableStateOf(false) }
    val source = vm.editTarget
    val item = vm.editItem
    val openDevice = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.openDeviceFile(it) { src -> vm.openTrim(src) } }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Section("편집할 파일") {
            if (source != null && item != null) {
                AudioRow(item, Modifier.fillMaxWidth())
                Text(
                    if (source.isDevice) "기기 파일 · 라이브러리에 추가하지 않고 편집합니다" else "라이브러리 파일",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) {
                    Text(if (source == null) "라이브러리에서" else "라이브러리 파일로 변경", maxLines = 1)
                }
                OutlinedButton(onClick = { openDevice.launch(arrayOf("audio/*")) }, modifier = Modifier.weight(1f)) {
                    Text(if (source == null) "기기에서 열기" else "기기 파일로 변경", maxLines = 1)
                }
            }
        }
        if (source != null && item != null && item.durationMs > 0) TrimEditor(vm, source, item)
    }

    if (picking) {
        AudioPickerDialog(vm.items, "자를 파일 선택", onDismiss = { picking = false }) {
            vm.openTrim(EditSource(it.file))
            picking = false
        }
    }
}

@Composable
private fun TrimEditor(vm: MainViewModel, source: EditSource, item: AudioItem) {
    val key = item   // 덮어쓰기 후 다시 읽으면 상태 초기화
    val duration = item.durationMs
    var start by remember(key) { mutableLongStateOf(0L) }
    var end by remember(key) { mutableLongStateOf(duration) }
    var removeSelection by remember(key) { mutableStateOf(false) }
    var outName by remember(key) { mutableStateOf("${item.file.nameWithoutExtension} (편집)") }
    var mode by remember(key) { mutableStateOf(SaveMode.NEW_FILE) }
    var confirmOverwrite by remember { mutableStateOf(false) }
    // 원본과 같은 형식·비슷한 비트레이트를 기본값으로
    val sourceFormat = remember(key) { OutputFormat.entries.firstOrNull { it.ext == item.extension } }
    var options by remember(key) {
        val f = sourceFormat ?: OutputFormat.M4A
        val srcKbps = if (duration > 0) (item.sizeBytes * 8 / duration).toInt() else 0
        val kbps = f.bitrates.minByOrNull { kotlin.math.abs(it - srcKbps) }
        mutableStateOf(ExportOptions(f, kbps))
    }
    val active = vm.nowPlaying == item.file
    val pos = if (active) vm.positionMs else 0L

    LaunchedEffect(item.file) { vm.pause(); vm.load(item.file) }

    Section("구간 선택") {
        // 재생 위치
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.togglePlay(item.file) }) {
                Icon(if (active && vm.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "재생")
            }
            Slider(
                value = pos.toFloat().coerceIn(0f, duration.toFloat()),
                onValueChange = { vm.load(item.file); vm.seekTo(it.toLong()) },
                valueRange = 0f..duration.toFloat(),
                modifier = Modifier.weight(1f),
            )
            Text(formatTime(pos, true), style = MaterialTheme.typography.labelMedium)
        }
        HorizontalDivider()
        RangeEditor(duration, start, end, pos) { s, e -> start = s; end = e }
        OutlinedButton(
            onClick = { vm.playRange(item.file, start, end) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.PlayArrow, null)
            Text("  선택 구간 미리듣기")
        }
    }

    Section("자르기 방식") {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!removeSelection, { removeSelection = false }, SegmentedButtonDefaults.itemShape(0, 2)) {
                Text("선택 구간 남기기")
            }
            SegmentedButton(removeSelection, { removeSelection = true }, SegmentedButtonDefaults.itemShape(1, 2)) {
                Text("선택 구간 삭제")
            }
        }
        Text(
            if (removeSelection) "선택한 부분을 잘라내고 앞뒤를 이어 붙입니다."
            else "선택한 부분만 남깁니다.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    val resultMs = if (removeSelection) duration - (end - start) else end - start
    Section("저장") {
        SaveModeSelector(mode, {
            mode = it
            if (it == SaveMode.OVERWRITE && sourceFormat != null && options.format != sourceFormat) {
                options = ExportOptions(sourceFormat, sourceFormat.defaultBitrate)
            }
        }, overwriteEnabled = sourceFormat != null)
        Text(
            when {
                sourceFormat == null -> "${item.extension.uppercase()} 파일은 덮어쓸 수 없습니다. 새 파일로 저장하세요."
                mode == SaveMode.OVERWRITE && source.isDevice -> "기기에 있는 원본 파일을 편집 결과로 바꿉니다. 원본과 같은 형식으로 저장됩니다."
                mode == SaveMode.OVERWRITE -> "라이브러리의 원본 파일을 편집 결과로 바꿉니다. 원본과 같은 형식으로 저장됩니다."
                source.isDevice -> "저장할 위치와 이름을 골라 기기에 새 파일로 저장합니다."
                else -> "라이브러리에 새 파일로 저장합니다."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (mode == SaveMode.NEW_FILE) {
            OutlinedTextField(outName, { outName = it }, Modifier.fillMaxWidth(), label = { Text("저장할 파일 이름") },
                suffix = { Text(".${options.format.ext}") }, singleLine = true)
        }
        Text("출력 형식", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
        FormatPicker(
            options, resultMs,
            onFormat = { f -> options = ExportOptions(f, if (f.bitrates.isEmpty()) null else f.defaultBitrate) },
            onBitrate = { options = options.copy(bitrateKbps = it) },
            allowOriginal = true,
            lockedFormat = if (mode == SaveMode.OVERWRITE) sourceFormat else null,
        )
    }

    FilledTonalButton(
        onClick = {
            if (mode == SaveMode.OVERWRITE) confirmOverwrite = true
            else vm.trim(source, duration, Range(start, end), removeSelection, options, mode, outName.ifBlank { "edited" })
        },
        modifier = Modifier.fillMaxWidth().height(52.dp),
        enabled = end - start >= 100 && resultMs >= 100,
    ) {
        Icon(Icons.Default.ContentCut, null)
        Text(if (mode == SaveMode.OVERWRITE) "  원본에 덮어쓰기" else "  새 파일로 저장")
    }
    Spacer(Modifier.height(24.dp))

    if (confirmOverwrite) {
        AlertDialog(
            onDismissRequest = { confirmOverwrite = false },
            title = { Text("원본 덮어쓰기") },
            text = { Text("'${item.file.name}' 원본이 편집 결과로 바뀝니다. 되돌릴 수 없습니다.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmOverwrite = false
                    vm.trim(source, duration, Range(start, end), removeSelection, options, SaveMode.OVERWRITE, item.file.nameWithoutExtension)
                }) { Text("덮어쓰기", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmOverwrite = false }) { Text("취소") } },
        )
    }
}

// ── 붙이기 ──────────────────────────────────────────────

@Composable
private fun MergePanel(vm: MainViewModel) {
    val selected = remember { mutableStateListOf<AudioItem>() }
    var picking by remember { mutableStateOf(false) }
    var outName by rememberSaveable { mutableStateOf("합친 오디오") }
    var toDevice by rememberSaveable { mutableStateOf(false) }
    val addDevice = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri -> vm.openDeviceForMerge(uri) { selected.add(it) } }
    }

    // 라이브러리에서 삭제된 파일은 목록에서 제거 (기기에서 연 파일은 그대로)
    LaunchedEffect(vm.items) {
        val alive = vm.items.map { it.file }.toSet()
        selected.removeAll { it.file.parentFile == vm.library.dir && it.file !in alive }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Section("붙일 순서 (${selected.size}개 · 총 ${formatTime(selected.sumOf { it.durationMs })})") {
            if (selected.isEmpty()) {
                Text(
                    "아래 버튼으로 파일을 추가하세요. 같은 파일을 여러 번 넣을 수도 있습니다.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            selected.forEachIndexed { i, item ->
                AudioRow(item, Modifier.fillMaxWidth()) {
                    IconButton(onClick = { selected.add(i - 1, selected.removeAt(i)) }, enabled = i > 0) {
                        Icon(Icons.Default.ArrowUpward, "위로")
                    }
                    IconButton(onClick = { selected.add(i + 1, selected.removeAt(i)) }, enabled = i < selected.lastIndex) {
                        Icon(Icons.Default.ArrowDownward, "아래로")
                    }
                    IconButton(onClick = { selected.removeAt(i) }) { Icon(Icons.Default.Close, "빼기") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(4.dp))
                    Text("라이브러리에서", maxLines = 1)
                }
                OutlinedButton(onClick = { addDevice.launch(arrayOf("audio/*")) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(4.dp))
                    Text("기기에서", maxLines = 1)
                }
            }
        }

        Section("저장") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(!toDevice, { toDevice = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("라이브러리") }
                SegmentedButton(toDevice, { toDevice = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("기기에 저장") }
            }
            OutlinedTextField(outName, { outName = it }, Modifier.fillMaxWidth(), label = { Text("저장할 파일 이름") },
                suffix = { Text(".m4a") }, singleLine = true)
            Text(
                "첫 번째 파일의 태그와 커버 이미지가 결과 파일에 복사됩니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        FilledTonalButton(
            onClick = { vm.pause(); vm.merge(selected.toList(), outName.ifBlank { "merged" }, toDevice) },
            enabled = selected.size >= 2,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Icon(Icons.Default.MergeType, null)
            Text("  이어 붙이기")
        }
        Spacer(Modifier.height(24.dp))
    }

    if (picking) {
        AudioPickerDialog(vm.items, "추가할 파일 선택", onDismiss = { picking = false }) {
            selected.add(it)
            picking = false
        }
    }
}
