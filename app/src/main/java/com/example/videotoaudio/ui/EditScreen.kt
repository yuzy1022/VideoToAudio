package com.example.videotoaudio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.videotoaudio.MainViewModel
import com.example.videotoaudio.OpenedMedia
import com.example.videotoaudio.SaveMode
import com.example.videotoaudio.media.ExportOptions
import com.example.videotoaudio.media.MediaProcessor
import com.example.videotoaudio.media.OutputFormat
import com.example.videotoaudio.media.Range
import kotlinx.coroutines.launch

/** 저장 방법 결정 결과 */
data class SaveChoice(val mode: SaveMode, val note: String?)

/**
 * 설정(새 파일 / 덮어쓰기 / 매번 지정)과 파일 상태에 따라 실제 저장 방법을 정한다.
 * [asked] 는 '매번 지정'일 때 화면에서 고른 값.
 */
fun resolveSaveMode(vm: MainViewModel, media: OpenedMedia, outExt: String, asked: SaveMode): SaveChoice {
    val wanted = vm.defaultSaveMode ?: asked
    if (wanted == SaveMode.NEW_FILE || vm.canOverwrite(media, outExt)) return SaveChoice(wanted, null)
    val why = if (!media.entry.canWrite) "이 파일은 쓰기 권한이 없어(공유로 받았거나 읽기 전용 위치)"
    else "원본(${media.entry.ext.uppercase()})과 다른 형식(${outExt.uppercase()})으로 저장하므로"
    return SaveChoice(SaveMode.NEW_FILE, "$why 덮어쓸 수 없습니다. 새 파일로 저장합니다.")
}

/** 저장 방법 영역: 매번 지정이면 선택 버튼, 아니면 설정값 안내 */
@Composable
fun SaveModeSection(
    vm: MainViewModel,
    media: OpenedMedia,
    outExt: String,
    asked: SaveMode,
    overwritePossible: Boolean,
    onAsk: (SaveMode) -> Unit,
) {
    val choice = resolveSaveMode(vm, media, outExt, asked)
    if (vm.defaultSaveMode == null) {
        SaveModeSelector(asked, onAsk, overwriteEnabled = overwritePossible)
    } else {
        Text(
            "저장 방법: " + (if (vm.defaultSaveMode == SaveMode.OVERWRITE) "원본 덮어쓰기" else "새 파일로 저장") + " (설정)",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    choice.note?.let { HintText(it, MaterialTheme.colorScheme.error) }
    if (choice.mode == SaveMode.OVERWRITE) HintText("원본 파일 '${media.entry.name}'을(를) 편집 결과로 바꿉니다.")
    else SaveDestinationNote(vm)
}

@Composable
private fun OverwriteConfirm(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("원본 덮어쓰기") },
        text = { Text("'$name' 원본이 편집 결과로 바뀝니다. 되돌릴 수 없습니다.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("덮어쓰기", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

// ── 자르기 ──────────────────────────────────────────────

@Composable
fun TrimScreen(vm: MainViewModel) {
    val scope = rememberCoroutineScope()
    val pick = rememberMediaPicker(vm, "자를 파일 선택") { list ->
        scope.launch { vm.openMedia(list.first())?.let { vm.openTrim(it) } }
    }
    val media = vm.trimTarget
    DisposableEffect(Unit) { onDispose { vm.pause() } }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (media == null) {
            Section("자를 파일") {
                HintText("영상 또는 오디오 파일을 고르세요.")
                Button(onClick = { pick(MediaKind.ANY) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.FileOpen, null)
                    Text("  미디어 선택")
                }
            }
        } else {
            Section("편집할 파일") {
                MediaRow(vm, media.entry, Modifier.fillMaxWidth(), meta = media.meta)
                OutlinedButton(onClick = { pick(MediaKind.ANY) }) { Text("다른 파일 선택") }
            }
            if (media.meta.durationMs > 0) TrimEditor(vm, media)
            else HintText("이 파일의 길이를 알 수 없어 자를 수 없습니다.", MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun TrimEditor(vm: MainViewModel, media: OpenedMedia) {
    val key = media   // 덮어쓰기 후 다시 읽으면 상태 초기화
    val duration = media.meta.durationMs
    val isVideo = media.isVideo
    // 선택 구간들 (여러 개 가능)
    val segments = remember(key) { mutableStateListOf(Range(0, duration)) }
    var removeSelection by remember(key) { mutableStateOf(false) }
    var separate by remember(key) { mutableStateOf(false) }
    var outName by remember(key) { mutableStateOf("${media.entry.baseName} (편집)") }
    var asked by remember(key) { mutableStateOf(SaveMode.NEW_FILE) }
    var confirmOverwrite by remember { mutableStateOf(false) }
    // 오디오: 원본과 같은 형식·비슷한 비트레이트를 기본값으로
    val sourceFormat = remember(key) { OutputFormat.entries.firstOrNull { it.ext == media.entry.ext } }
    var options by remember(key) {
        val f = sourceFormat ?: OutputFormat.M4A
        val srcKbps = if (duration > 0 && media.entry.sizeBytes > 0) (media.entry.sizeBytes * 8 / duration).toInt() else 0
        mutableStateOf(ExportOptions(f, f.bitrates.minByOrNull { kotlin.math.abs(it - srcKbps) }))
    }
    // 결과로 남는 구간들
    val pieces = remember(segments.toList(), removeSelection, duration) {
        runCatching { MediaProcessor.trimPieces(duration, segments.toList(), removeSelection) }.getOrDefault(emptyList())
    }
    val resultMs = pieces.sumOf { (it.endMs ?: duration) - it.startMs }
    val multiple = pieces.size > 1
    val split = multiple && separate
    val outExt = if (isVideo) "mp4" else options.format.ext
    val choice = if (split) SaveChoice(SaveMode.NEW_FILE, null) else resolveSaveMode(vm, media, outExt, asked)

    if (isVideo) VideoPreview(vm, media.uri, media.meta.aspect, media.entry.name)

    Section("자르기 방식") {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!removeSelection, { removeSelection = false }, SegmentedButtonDefaults.itemShape(0, 2)) {
                Text("선택 구간 남기기")
            }
            SegmentedButton(removeSelection, { removeSelection = true }, SegmentedButtonDefaults.itemShape(1, 2)) {
                Text("선택 구간 삭제")
            }
        }
        HintText(
            if (removeSelection) "선택한 구간들을 잘라내고 나머지를 남깁니다."
            else "선택한 구간들만 남깁니다. 구간을 여러 개 추가할 수 있습니다.",
        )
    }

    Section("구간 선택") {
        SegmentsEditor(vm, media.uri, duration, segments, removeMode = removeSelection)
    }

    Section("결과") {
        if (pieces.isEmpty()) {
            HintText("남는 구간이 없습니다. 선택 범위를 확인하세요.", MaterialTheme.colorScheme.error)
        } else {
            Text(
                "남는 구간 ${pieces.size}개 · 합계 ${formatTime(resultMs, true)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            pieces.forEachIndexed { i, r ->
                HintText("${i + 1}. ${formatPrecise(r.startMs)} – ${formatPrecise(r.endMs ?: duration)}")
            }
        }
        if (multiple) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                SegmentedButton(!separate, { separate = false }, SegmentedButtonDefaults.itemShape(0, 2)) {
                    Text("하나로 합치기")
                }
                SegmentedButton(separate, { separate = true }, SegmentedButtonDefaults.itemShape(1, 2)) {
                    Text("각각 저장 (${pieces.size}개)")
                }
            }
            HintText(
                if (separate) "남는 구간마다 따로 파일을 만듭니다: 이름 뒤에 (1), (2)… 가 붙습니다."
                else "남는 구간들을 순서대로 이어 붙여 파일 하나로 만듭니다.",
            )
        }
    }

    Section("저장") {
        if (split) {
            HintText("여러 파일로 저장하므로 원본은 그대로 두고 새 파일로 저장합니다.")
            SaveDestinationNote(vm)
        } else {
            val overwritePossible = media.entry.canWrite && (if (isVideo) media.entry.ext == "mp4" else sourceFormat != null)
            SaveModeSection(vm, media, outExt, asked, overwritePossible) {
                asked = it
                // 매번 지정에서 덮어쓰기를 고르면 원본 형식으로 맞춘다
                if (it == SaveMode.OVERWRITE && !isVideo && sourceFormat != null && options.format != sourceFormat) {
                    options = ExportOptions(sourceFormat, sourceFormat.defaultBitrate)
                }
            }
        }
        if (choice.mode == SaveMode.NEW_FILE) {
            OutlinedTextField(outName, { outName = it }, Modifier.fillMaxWidth(), label = { Text("저장할 파일 이름") },
                suffix = { Text(if (split) " (1~${pieces.size}).$outExt" else ".$outExt") }, singleLine = true)
        }
        if (isVideo) {
            HintText("MP4(H.264·AAC)로 저장합니다. 구간 경계를 정확히 자르기 위해 영상을 다시 인코딩하므로 시간이 걸릴 수 있습니다.")
        } else {
            Text("출력 형식", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
            FormatPicker(
                options, resultMs,
                onFormat = { f -> options = ExportOptions(f, if (f.bitrates.isEmpty()) null else f.defaultBitrate) },
                onBitrate = { options = options.copy(bitrateKbps = it) },
                allowOriginal = true,
                lockedFormat = if (!split && vm.defaultSaveMode == null && asked == SaveMode.OVERWRITE) sourceFormat else null,
            )
        }
    }

    val run = { mode: SaveMode ->
        vm.trim(media, segments.toList(), removeSelection, options, mode, outName.ifBlank { "edited" }, split)
    }
    FilledTonalButton(
        onClick = { if (choice.mode == SaveMode.OVERWRITE) confirmOverwrite = true else run(SaveMode.NEW_FILE) },
        modifier = Modifier.fillMaxWidth().height(52.dp),
        enabled = pieces.isNotEmpty() && resultMs >= 100,
    ) {
        Icon(Icons.Default.ContentCut, null)
        Text(
            when {
                choice.mode == SaveMode.OVERWRITE -> "  원본에 덮어쓰기"
                split -> "  ${pieces.size}개 파일로 저장"
                else -> "  새 파일로 저장"
            },
        )
    }
    Spacer(Modifier.height(24.dp))

    if (confirmOverwrite) {
        OverwriteConfirm(media.entry.name, onConfirm = { confirmOverwrite = false; run(SaveMode.OVERWRITE) }) {
            confirmOverwrite = false
        }
    }
}

// ── 붙이기 ──────────────────────────────────────────────

@Composable
fun MergeScreen(vm: MainViewModel) {
    val selected = remember { mutableStateListOf<OpenedMedia>() }
    var outName by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val isVideo = selected.firstOrNull()?.isVideo
    val pick = rememberMediaPicker(vm, "붙일 파일 추가", multiple = true) { list ->
        scope.launch {
            for (e in list) {
                val m = vm.openMedia(e) ?: continue
                val first = selected.firstOrNull()
                if (first != null && first.isVideo != m.isVideo) {
                    vm.toast("영상과 오디오는 섞어서 붙일 수 없습니다: ${e.name}")
                    continue
                }
                selected.add(m)
            }
        }
    }
    DisposableEffect(Unit) { onDispose { vm.pause() } }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Section("붙일 순서 (${selected.size}개 · 총 ${formatTime(selected.sumOf { it.meta.durationMs })})") {
            if (selected.isEmpty()) {
                HintText("파일을 추가하세요. 영상끼리 또는 오디오끼리 붙일 수 있고, 같은 파일을 여러 번 넣을 수도 있습니다.")
            }
            selected.forEachIndexed { i, m ->
                MediaRow(vm, m.entry, Modifier.fillMaxWidth(), meta = m.meta) {
                    IconButton(onClick = { selected.add(i - 1, selected.removeAt(i)) }, enabled = i > 0) {
                        Icon(Icons.Default.ArrowUpward, "위로")
                    }
                    IconButton(onClick = { selected.add(i + 1, selected.removeAt(i)) }, enabled = i < selected.lastIndex) {
                        Icon(Icons.Default.ArrowDownward, "아래로")
                    }
                    IconButton(onClick = { selected.removeAt(i) }) { Icon(Icons.Default.Close, "빼기") }
                }
            }
            OutlinedButton(
                onClick = { pick(when (isVideo) { true -> MediaKind.VIDEO; false -> MediaKind.AUDIO; null -> MediaKind.ANY }) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(4.dp))
                Text(if (isVideo == null) "미디어 추가" else if (isVideo) "영상 추가" else "오디오 추가")
            }
        }

        val ext = if (isVideo == true) "mp4" else "m4a"
        Section("저장") {
            OutlinedTextField(
                outName, { outName = it }, Modifier.fillMaxWidth(),
                label = { Text("저장할 파일 이름") },
                placeholder = { Text(if (isVideo == true) "합친 영상" else "합친 오디오") },
                suffix = { Text(".$ext") }, singleLine = true,
            )
            HintText(
                if (isVideo == true) "MP4(H.264·AAC)로 저장합니다. 화면 크기가 다른 영상은 첫 번째 영상 크기에 맞춰 비율을 유지하고, 남는 부분은 검은 여백이 됩니다."
                else "M4A(AAC)로 저장합니다. 첫 번째 파일의 태그와 커버 이미지가 결과 파일에 복사됩니다.",
            )
            SaveDestinationNote(vm)
        }

        FilledTonalButton(
            onClick = { vm.merge(selected.toList(), outName.ifBlank { if (isVideo == true) "합친 영상" else "합친 오디오" }) },
            enabled = selected.size >= 2,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Icon(Icons.Default.MergeType, null)
            Text("  이어 붙이기")
        }
        Spacer(Modifier.height(24.dp))
    }
}
