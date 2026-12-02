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
import androidx.compose.material.icons.automirrored.filled.MergeType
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
import com.example.videotoaudio.PieceMeta
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Slider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction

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
    var perFile by remember(key) { mutableStateOf(false) }
    var toAudio by remember(key) { mutableStateOf(isVideo && vm.trimToAudio) }
    var outName by remember(key) { mutableStateOf("${media.entry.baseName} (편집)") }
    var asked by remember(key) { mutableStateOf(SaveMode.NEW_FILE) }
    var confirmOverwrite by remember { mutableStateOf(false) }
    // 영상 → 오디오: 커버로 쓸 장면
    var useCover by remember(key) { mutableStateOf(true) }
    var coverAt by remember(key) { mutableLongStateOf(duration / 10) }
    // 파일마다 따로 지정한 이름·태그 (지정하지 않은 칸은 기본값)
    val custom = remember(key) { mutableStateListOf<PieceMeta?>() }
    // 오디오 원본: 같은 형식·비슷한 비트레이트를 기본값으로
    val sourceFormat = remember(key) { if (isVideo) null else OutputFormat.entries.firstOrNull { it.ext == media.entry.ext } }
    var audioOptions by remember(key) {
        val f = sourceFormat ?: OutputFormat.M4A
        val srcKbps = if (duration > 0 && media.entry.sizeBytes > 0) (media.entry.sizeBytes * 8 / duration).toInt() else 0
        mutableStateOf(ExportOptions(f, f.bitrates.minByOrNull { kotlin.math.abs(it - srcKbps) }))
    }
    // 영상 → 오디오는 마지막으로 고른 형식을 기억한다
    val options = if (isVideo) vm.exportOptions else audioOptions
    val audioOut = !isVideo || toAudio
    // 결과로 남는 구간들
    val pieces = remember(segments.toList(), removeSelection, duration) {
        runCatching { MediaProcessor.trimPieces(duration, segments.toList(), removeSelection) }.getOrDefault(emptyList())
    }
    val resultMs = pieces.sumOf { (it.endMs ?: duration) - it.startMs }
    val multiple = pieces.size > 1
    val split = multiple && separate
    val outExt = if (audioOut) options.format.ext else "mp4"
    val choice = if (split) SaveChoice(SaveMode.NEW_FILE, null) else resolveSaveMode(vm, media, outExt, asked)
    fun defaultMeta(i: Int) = vm.defaultPieceMeta(media, "${outName.ifBlank { "edited" }} (${i + 1})")
    fun metaOf(i: Int) = custom.getOrNull(i) ?: defaultMeta(i)
    fun setMeta(i: Int, m: PieceMeta) {
        while (custom.size <= i) custom.add(null)
        custom[i] = m
    }

    if (isVideo) VideoPreview(vm, media.uri, media.meta.aspect, media.entry.name)

    if (isVideo) {
        Section("결과 형식") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(!toAudio, { toAudio = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("영상 (MP4)") }
                SegmentedButton(toAudio, { toAudio = true }, SegmentedButtonDefaults.itemShape(1, 2), enabled = media.meta.hasAudio) {
                    Text("오디오로 변환")
                }
            }
            HintText(
                when {
                    !media.meta.hasAudio -> "이 영상에는 소리가 없어 오디오로 변환할 수 없습니다."
                    toAudio -> "고른 구간의 소리만 M4A·MP3·FLAC·WAV 오디오로 저장합니다."
                    else -> "MP4(H.264·AAC)로 저장합니다. 구간 경계를 정확히 자르기 위해 다시 인코딩하므로 시간이 걸릴 수 있습니다."
                },
            )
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
                if (separate) "남는 구간마다 따로 파일을 만듭니다."
                else "남는 구간들을 순서대로 이어 붙여 파일 하나로 만듭니다.",
            )
        }
    }

    if (isVideo && toAudio && media.meta.hasVideo) {
        Section("커버 이미지") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(useCover, { useCover = it })
                Text("영상 장면을 커버 이미지로 사용")
            }
            if (useCover) CoverFramePicker(vm, media.uri, duration, coverAt) { coverAt = it }
        }
    }

    Section("저장") {
        if (split) {
            HintText("여러 파일로 저장하므로 원본은 그대로 두고 새 파일로 저장합니다.")
            SaveDestinationNote(vm)
        } else {
            val overwritePossible = media.entry.canWrite && (if (audioOut) sourceFormat != null else media.entry.ext == "mp4")
            SaveModeSection(vm, media, outExt, asked, overwritePossible) {
                asked = it
                // 매번 지정에서 덮어쓰기를 고르면 원본 형식으로 맞춘다
                if (it == SaveMode.OVERWRITE && sourceFormat != null && audioOptions.format != sourceFormat) {
                    audioOptions = ExportOptions(sourceFormat, sourceFormat.defaultBitrate)
                }
            }
        }
        if (audioOut) {
            Text("출력 형식", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
            FormatPicker(
                options, resultMs,
                onFormat = { f ->
                    if (isVideo) vm.selectFormat(f)
                    else audioOptions = ExportOptions(f, if (f.bitrates.isEmpty()) null else f.defaultBitrate)
                },
                onBitrate = { if (isVideo) vm.selectBitrate(it) else audioOptions = audioOptions.copy(bitrateKbps = it) },
                allowOriginal = true,
                lockedFormat = if (!split && vm.defaultSaveMode == null && asked == SaveMode.OVERWRITE) sourceFormat else null,
            )
        }
        if (split) {
            Text("파일 이름·태그", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(!perFile, { perFile = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("끝에 번호 붙이기") }
                SegmentedButton(perFile, { perFile = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("파일마다 지정") }
            }
            if (!perFile) {
                TextInput("저장할 파일 이름", outName, suffix = " (1~${pieces.size}).$outExt") { outName = it }
                HintText("이름 뒤에 (1), (2)… 가 붙고, 제목도 같은 이름이 됩니다. 아티스트·앨범은 원본 것을 씁니다.")
            } else {
                pieces.forEachIndexed { i, r ->
                    PieceMetaEditor(
                        index = i,
                        range = "${formatPrecise(r.startMs)} – ${formatPrecise(r.endMs ?: duration)}",
                        meta = metaOf(i),
                        ext = outExt,
                        onPlay = { vm.playRange(media.uri, r.startMs, r.endMs ?: duration) },
                    ) { setMeta(i, it) }
                }
                TextButton(onClick = { custom.clear() }) { Text("모두 기본값으로") }
            }
        } else if (choice.mode == SaveMode.NEW_FILE) {
            TextInput("저장할 파일 이름", outName, suffix = ".$outExt") { outName = it }
        }
    }

    val run = { mode: SaveMode ->
        val name = outName.ifBlank { "edited" }
        val metas = when {
            !split -> listOf(vm.defaultPieceMeta(media, name))
            perFile -> pieces.indices.map { i -> metaOf(i).let { it.copy(name = it.name.ifBlank { defaultMeta(i).name }) } }
            else -> pieces.indices.map { defaultMeta(it) }
        }
        vm.trim(
            media, segments.toList(), removeSelection, options, toAudio, mode, metas,
            coverAtMs = if (useCover && media.meta.hasVideo) coverAt else null,
        )
    }
    FilledTonalButton(
        onClick = { if (choice.mode == SaveMode.OVERWRITE) confirmOverwrite = true else run(SaveMode.NEW_FILE) },
        modifier = Modifier.fillMaxWidth().height(52.dp),
        enabled = pieces.isNotEmpty() && resultMs >= 100 && (!audioOut || media.meta.hasAudio),
    ) {
        Icon(if (isVideo && toAudio) Icons.Default.AudioFile else Icons.Default.ContentCut, null)
        Text(
            when {
                choice.mode == SaveMode.OVERWRITE -> "  원본에 덮어쓰기"
                split -> "  ${pieces.size}개 파일로 저장"
                isVideo && toAudio -> "  ${options.format.label}로 변환"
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

/** 각각 저장할 때 파일 하나의 이름·태그 입력 */
@Composable
private fun PieceMetaEditor(
    index: Int,
    range: String,
    meta: PieceMeta,
    ext: String,
    onPlay: () -> Unit,
    onChange: (PieceMeta) -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}번 파일", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.width(8.dp))
                Text(range, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f))
                IconButton(onClick = onPlay) { Icon(Icons.Default.PlayArrow, "구간 미리듣기") }
            }
            // 제목을 따로 고치지 않았으면 이름을 바꿀 때 제목도 같이 바꾼다
            TextInput("파일 이름", meta.name, suffix = ".$ext") {
                onChange(meta.copy(name = it, title = if (meta.title == meta.name) it else meta.title))
            }
            TextInput("제목", meta.title) { onChange(meta.copy(title = it)) }
            TextInput("아티스트", meta.artist) { onChange(meta.copy(artist = it)) }
            TextInput("앨범", meta.album) { onChange(meta.copy(album = it)) }
        }
    }
}

/** 영상의 한 장면을 골라 커버로 쓴다: 미리보기 + 위치 슬라이더 */
@Composable
fun CoverFramePicker(vm: MainViewModel, uri: android.net.Uri, durationMs: Long, timeMs: Long, onTime: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    var frame by remember(uri) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(uri, timeMs) { frame = vm.frameAt(uri, timeMs) }
    Box(
        Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        frame?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            ?: Text("미리보기 불러오는 중…", color = Color.White)
    }
    val shown = dragging?.toLong() ?: timeMs
    Text("장면 위치: ${formatTime(shown)}", style = MaterialTheme.typography.bodySmall)
    Slider(
        value = shown.toFloat(),
        onValueChange = { dragging = it },
        onValueChangeFinished = { dragging?.let { onTime(it.toLong()) }; dragging = null },
        valueRange = 0f..durationMs.coerceAtLeast(1).toFloat(),
    )
}

/** 한 줄 입력란 (다른 곳을 누르면 확정되고 키보드가 내려간다) */
@Composable
fun TextInput(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), suffix: String? = null, placeholder: String? = null, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value, onChange, modifier.focusArea(),
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        suffix = suffix?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
    )
}

// ── 붙이기 ──────────────────────────────────────────────

@Composable
fun MergeScreen(vm: MainViewModel) {
    val selected = remember { mutableStateListOf<OpenedMedia>() }
    var outName by rememberSaveable { mutableStateOf("") }
    var toAudio by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pick = rememberMediaPicker(vm, "붙일 파일 추가", multiple = true) { list ->
        scope.launch { for (e in list) vm.openMedia(e)?.let { selected.add(it) } }
    }
    DisposableEffect(Unit) { onDispose { vm.pause() } }
    val allVideo = selected.isNotEmpty() && selected.all { it.isVideo }
    val anyVideo = selected.any { it.isVideo }
    val mixed = anyVideo && !allVideo
    val audioOut = !allVideo || toAudio
    val options = vm.exportOptions
    val ext = if (audioOut) options.format.ext else "mp4"
    val defaultName = if (audioOut) "합친 오디오" else "합친 영상"

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Section("붙일 순서 (${selected.size}개 · 총 ${formatTime(selected.sumOf { it.meta.durationMs })})") {
            if (selected.isEmpty()) {
                HintText("파일을 추가하세요. 영상끼리 붙이면 영상으로, 오디오가 섞이거나 '오디오로 변환'을 고르면 소리만 이어 오디오로 저장합니다. 같은 파일을 여러 번 넣을 수도 있습니다.")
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
            OutlinedButton(onClick = { pick(MediaKind.ANY) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(4.dp))
                Text("미디어 추가")
            }
        }

        if (anyVideo) {
            Section("결과 형식") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!audioOut, { toAudio = false }, SegmentedButtonDefaults.itemShape(0, 2), enabled = allVideo) {
                        Text("영상 (MP4)")
                    }
                    SegmentedButton(audioOut, { toAudio = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("오디오로 변환") }
                }
                HintText(
                    when {
                        mixed -> "영상과 오디오가 섞여 있어 오디오로만 저장할 수 있습니다. 영상은 소리만 씁니다."
                        audioOut -> "영상들의 소리만 이어 오디오로 저장합니다."
                        else -> "MP4(H.264·AAC)로 저장합니다. 화면 크기가 다른 영상은 첫 번째 영상 크기에 맞춰 비율을 유지하고, 남는 부분은 검은 여백이 됩니다."
                    },
                )
            }
        }

        Section("저장") {
            if (audioOut) {
                FormatPicker(options, selected.sumOf { it.meta.durationMs }, onFormat = vm::selectFormat, onBitrate = vm::selectBitrate, allowOriginal = false)
            }
            TextInput("저장할 파일 이름", outName, suffix = ".$ext", placeholder = defaultName) { outName = it }
            if (audioOut && selected.firstOrNull()?.isVideo == false) HintText("첫 번째 파일의 태그와 커버 이미지가 결과 파일에 복사됩니다.")
            SaveDestinationNote(vm)
        }

        FilledTonalButton(
            onClick = {
                val opts = if (options.bitrateKbps == null && options.format.bitrates.isNotEmpty()) options.copy(bitrateKbps = options.format.defaultBitrate) else options
                vm.merge(selected.toList(), outName.ifBlank { defaultName }, toAudio || mixed, opts)
            },
            enabled = selected.size >= 2,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.MergeType, null)
            Text(if (audioOut && anyVideo) "  이어 붙여 ${options.format.label}로 저장" else "  이어 붙이기")
        }
        Spacer(Modifier.height(24.dp))
    }
}
