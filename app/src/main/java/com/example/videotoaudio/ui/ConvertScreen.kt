package com.example.videotoaudio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import com.example.videotoaudio.MainViewModel
import com.example.videotoaudio.data.AudioTags
import com.example.videotoaudio.media.OutputFormat
import com.example.videotoaudio.media.Range
import java.io.File

@Composable
fun ConvertScreen(vm: MainViewModel) {
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(vm::selectVideo)
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::selectVideo)
    }

    val info = vm.videoInfo
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (info == null) {
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Default.VideoLibrary, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("비디오를 선택하세요", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "MP4, MKV, WEBM, 3GP 등 기기에서 재생 가능한 비디오의 소리를 M4A·MP3·FLAC·WAV 오디오로 추출합니다. 원하는 구간 여러 개만 골라 하나로 합칠 수도 있습니다.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.VideoLibrary, null)
                        Text("  갤러리에서 선택")
                    }
                    OutlinedButton(onClick = { pickFile.launch(arrayOf("video/*")) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.FolderOpen, null)
                        Text("  파일에서 선택")
                    }
                }
            }
        } else {
            ConvertForm(vm, info)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConvertForm(vm: MainViewModel, info: com.example.videotoaudio.media.VideoInfo) {
    val duration = info.durationMs.coerceAtLeast(1L).toFloat()
    var outName by remember(info) { mutableStateOf(File(info.name).nameWithoutExtension) }
    var title by remember(info) { mutableStateOf(info.title ?: File(info.name).nameWithoutExtension) }
    var artist by remember(info) { mutableStateOf(info.artist ?: "") }
    var album by remember(info) { mutableStateOf("") }
    var useRange by remember(info) { mutableStateOf(false) }
    // 여러 구간: 목록 순서대로 이어 붙인다
    val segments = remember(info) { mutableStateListOf<Range>() }
    var useCover by remember(info) { mutableStateOf(true) }
    var frameAt by remember(info) { mutableFloatStateOf(duration / 10f) }

    // 슬라이더를 놓았을 때 해당 프레임을 다시 추출
    var frameRequest by remember { mutableStateOf(0L) }
    LaunchedEffect(frameRequest) { if (frameRequest > 0) vm.loadFrame(frameAt.toLong()) }

    // 비디오 정보
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(info.name, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                    Text(
                        "길이 ${formatTime(info.durationMs)}" +
                            (if (info.width > 0) " · ${info.width}×${info.height}" else "") +
                            if (info.hasAudio) "" else " · 오디오 없음",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (info.hasAudio) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
                IconButton(onClick = vm::clearVideo) { Icon(Icons.Default.Close, "다른 비디오 선택") }
            }
        }
    }

    // 썸네일(커버)
    Section("썸네일 (커버 이미지)") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(useCover, { useCover = it })
            Text("비디오 프레임을 커버 이미지로 사용")
        }
        if (useCover) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                vm.videoFrame?.let {
                    Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                } ?: Text("미리보기 불러오는 중…", color = Color.White)
            }
            Text("프레임 위치: ${formatTime(frameAt.toLong())}", style = MaterialTheme.typography.bodySmall)
            Slider(
                value = frameAt,
                onValueChange = { frameAt = it },
                onValueChangeFinished = { frameRequest++ },
                valueRange = 0f..duration,
            )
        }
    }

    // 구간
    Section("변환 구간") {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!useRange, { useRange = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("전체") }
            SegmentedButton(useRange, {
                useRange = true
                if (segments.isEmpty()) segments.add(Range(0, minOf(info.durationMs, 60_000L)))
            }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("구간 선택 (여러 개)") }
        }
        if (useRange) SegmentsEditor(vm, info.durationMs, segments)
    }

    // 형식 · 비트레이트
    val options = vm.exportOptions
    val selectedMs = if (useRange) segments.sumOf { (it.endMs ?: info.durationMs) - it.startMs } else info.durationMs
    Section("출력 형식 · 비트레이트") {
        FormatPicker(options, selectedMs, onFormat = vm::selectFormat, onBitrate = vm::selectBitrate)
    }

    Section("저장 위치") {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!vm.convertToDevice, { vm.selectConvertToDevice(false) }, SegmentedButtonDefaults.itemShape(0, 2)) {
                Text("앱 라이브러리")
            }
            SegmentedButton(vm.convertToDevice, { vm.selectConvertToDevice(true) }, SegmentedButtonDefaults.itemShape(1, 2)) {
                Text("기기에 바로 저장")
            }
        }
        Text(
            if (vm.convertToDevice) "변환이 끝나면 저장할 폴더를 고르는 창이 열립니다. 앱 저장공간에는 남지 않습니다."
            else "앱 안에 보관합니다 (앱 저장공간 사용). 라이브러리에서 재생·편집하고 나중에 기기로 내보낼 수 있습니다.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // 태그
    Section("파일 이름 및 태그") {
        OutlinedTextField(outName, { outName = it }, Modifier.fillMaxWidth(), label = { Text("파일 이름") },
            suffix = { Text(".${vm.exportOptions.format.ext}") }, singleLine = true)
        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("제목") }, singleLine = true)
        OutlinedTextField(artist, { artist = it }, Modifier.fillMaxWidth(), label = { Text("아티스트") }, singleLine = true)
        OutlinedTextField(album, { album = it }, Modifier.fillMaxWidth(), label = { Text("앨범") }, singleLine = true)
    }

    FilledTonalButton(
        onClick = {
            vm.convert(
                outName = outName.ifBlank { "audio" },
                ranges = if (useRange) segments.toList() else emptyList(),
                tags = AudioTags(title = title, artist = artist, album = album),
                useFrameAsCover = useCover,
            )
        },
        enabled = info.hasAudio && (!useRange || segments.isNotEmpty()),
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        Icon(Icons.Default.AudioFile, null)
        Text("  ${vm.exportOptions.format.label}로 변환")
    }
    Spacer(Modifier.height(24.dp))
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

/**
 * 여러 구간 편집기.
 * 타임라인에 모든 구간을 표시하고, 선택한 구간은 드래그·시간 입력·미세 조정으로 편집한다.
 */
@Composable
private fun SegmentsEditor(vm: MainViewModel, durationMs: Long, segments: SnapshotStateList<Range>) {
    val uri = vm.videoUri ?: return
    var selected by remember { mutableIntStateOf(0) }
    if (selected > segments.lastIndex) selected = segments.lastIndex.coerceAtLeast(0)
    val active = vm.playingUri == uri
    val pos = if (active) vm.positionMs else 0L
    val primary = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val track = MaterialTheme.colorScheme.surfaceVariant
    val cursor = MaterialTheme.colorScheme.error

    DisposableEffect(uri) { onDispose { vm.pause() } }

    // 재생 (구간 위치를 귀로 확인하고 '현재 위치 → 시작/끝' 으로 지정)
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.togglePlay(uri) }) {
            Icon(if (active && vm.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "재생")
        }
        Slider(
            value = pos.toFloat().coerceIn(0f, durationMs.toFloat()),
            onValueChange = { vm.load(uri); vm.seekTo(it.toLong()) },
            valueRange = 0f..durationMs.coerceAtLeast(1).toFloat(),
            modifier = Modifier.weight(1f),
        )
        Text(formatTime(pos, true), style = MaterialTheme.typography.labelMedium)
    }

    // 타임라인: 전체 길이 위에 구간들을 표시. 누르면 그 구간 선택
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .clip(RoundedCornerShape(6.dp))
            .pointerInput(segments.toList()) {
                detectTapGestures { o ->
                    val ms = (o.x / size.width * durationMs).toLong()
                    val i = segments.indexOfFirst { ms in it.startMs..(it.endMs ?: durationMs) }
                    if (i >= 0) selected = i
                }
            },
    ) {
        drawRect(track)
        val d = durationMs.coerceAtLeast(1).toFloat()
        segments.forEachIndexed { i, r ->
            val x0 = r.startMs / d * size.width
            val x1 = (r.endMs ?: durationMs) / d * size.width
            drawRect(if (i == selected) primary else dim, Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(2f), size.height))
        }
        if (active) {
            val x = pos / d * size.width
            drawRect(cursor, Offset(x - 1f, 0f), Size(2f, size.height))
        }
    }
    Row {
        Text("0:00", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
        Text(formatTime(durationMs), style = MaterialTheme.typography.labelSmall)
    }

    // 구간 목록
    segments.forEachIndexed { i, r ->
        val end = r.endMs ?: durationMs
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (i == selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .clickable { selected = i }
                .padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${i + 1}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text("${formatPrecise(r.startMs)} – ${formatPrecise(end)}", style = MaterialTheme.typography.bodyMedium)
                Text("길이 ${formatTime(end - r.startMs, true)}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { selected = i; vm.playRange(uri, r.startMs, end) }) {
                Icon(Icons.Default.PlayArrow, "구간 미리듣기")
            }
            IconButton(onClick = { segments.add(i - 1, segments.removeAt(i)); selected = i - 1 }, enabled = i > 0) {
                Icon(Icons.Default.ArrowUpward, "위로")
            }
            IconButton(onClick = { segments.removeAt(i) }, enabled = segments.size > 1) {
                Icon(Icons.Default.Delete, "구간 삭제")
            }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
                // 마지막 구간 뒤에서 시작하는 1분짜리 구간 추가 (끝에 닿으면 처음부터)
                val last = segments.maxOfOrNull { it.endMs ?: durationMs } ?: 0L
                val start = if (last >= durationMs - 100) 0L else last
                segments.add(Range(start, minOf(durationMs, start + 60_000L)))
                selected = segments.lastIndex
            },
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Default.Add, null)
            Text(" 구간 추가")
        }
        OutlinedButton(
            onClick = {
                val cur = segments.getOrNull(selected)
                val sorted = segments.sortedBy { it.startMs }
                segments.clear(); segments.addAll(sorted)
                selected = cur?.let { sorted.indexOf(it) } ?: 0
            },
            modifier = Modifier.weight(1f),
            enabled = segments.zipWithNext().any { (a, b) -> a.startMs > b.startMs },
        ) { Text("시간순 정렬") }
    }

    val sorted = segments.sortedBy { it.startMs }
    val overlap = sorted.zipWithNext().any { (a, b) -> (a.endMs ?: durationMs) > b.startMs }
    Text(
        "구간 ${segments.size}개 · 합계 ${formatTime(segments.sumOf { (it.endMs ?: durationMs) - it.startMs }, true)}" +
            " · 위 목록 순서대로 이어 붙여 하나의 파일로 만듭니다." +
            if (overlap) "\n※ 겹치는 구간이 있어 일부 소리가 두 번 들어갑니다." else "",
        style = MaterialTheme.typography.bodySmall,
        color = if (overlap) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )

    // 선택한 구간 편집
    segments.getOrNull(selected)?.let { r ->
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Text("구간 ${selected + 1} 편집", style = MaterialTheme.typography.titleSmall)
        RangeEditor(durationMs, r.startMs, r.endMs ?: durationMs, if (active) pos else null) { s, e ->
            segments[selected] = Range(s, e)
        }
    }
}
