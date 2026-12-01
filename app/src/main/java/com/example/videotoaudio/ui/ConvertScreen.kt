package com.example.videotoaudio.ui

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
    val pick = rememberMediaPicker(vm, "변환할 영상 선택") { list -> vm.selectVideo(list.first().uri) }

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
                    Text("영상을 선택하세요", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "MP4, MKV, WEBM, 3GP 등 기기에서 재생 가능한 영상의 소리를 M4A·MP3·FLAC·WAV 오디오로 추출합니다. 원하는 구간 여러 개만 골라 하나로 합칠 수도 있습니다.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = { pick(MediaKind.VIDEO) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.FolderOpen, null)
                        Text("  영상 선택")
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
                IconButton(onClick = vm::clearVideo) { Icon(Icons.Default.Close, "다른 영상 선택") }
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
        if (useRange) vm.videoUri?.let { SegmentsEditor(vm, it, info.durationMs, segments) }
    }

    // 형식 · 비트레이트
    val options = vm.exportOptions
    val selectedMs = if (useRange) segments.sumOf { (it.endMs ?: info.durationMs) - it.startMs } else info.durationMs
    Section("출력 형식 · 비트레이트") {
        FormatPicker(options, selectedMs, onFormat = vm::selectFormat, onBitrate = vm::selectBitrate)
    }

    Section("저장 위치") {
        SaveDestinationNote(vm)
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

