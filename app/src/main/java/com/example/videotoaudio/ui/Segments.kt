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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

/**
 * 여러 구간 편집기.
 * 타임라인에 모든 구간을 표시하고, 선택한 구간은 드래그·시간 입력·미세 조정으로 편집한다.
 */
@Composable
fun SegmentsEditor(
    vm: MainViewModel,
    uri: android.net.Uri,
    durationMs: Long,
    segments: SnapshotStateList<Range>,
    removeMode: Boolean = false,
) {
    var selected by remember { mutableIntStateOf(0) }
    if (selected > segments.lastIndex) selected = segments.lastIndex.coerceAtLeast(0)
    val active = vm.playingUri == uri
    val pos = if (active) vm.positionMs else 0L
    val primary = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val track = MaterialTheme.colorScheme.surfaceVariant
    val cursor = MaterialTheme.colorScheme.onSurface
    val startTint = startColor()
    val endTint = endColor()

    DisposableEffect(uri) { onDispose { vm.pause() } }
    LaunchedEffect(uri) { vm.loadWaveform(uri) }
    val wave = vm.waveform
    val waveBar = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    val silentMark = MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
    var editorOpen by rememberSaveable { mutableStateOf(true) }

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

    // 타임라인: 전체 길이의 소리 그래프 위에 구간들을 표시. 누르면 그 구간 선택
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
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
            drawRect(
                (if (i == selected) primary else dim).copy(alpha = if (i == selected) 0.28f else 0.14f),
                Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(2f), size.height),
            )
        }
        if (wave != null) {
            val sel = segments.getOrNull(selected)
            drawWaveform(wave, 0, durationMs, { ms ->
                when {
                    sel != null && ms >= sel.startMs && ms <= (sel.endMs ?: durationMs) -> primary
                    segments.any { ms >= it.startMs && ms <= (it.endMs ?: durationMs) } -> dim
                    else -> waveBar
                }
            }, silentMark)
        } else {
            segments.forEachIndexed { i, r ->
                val x0 = r.startMs / d * size.width
                val x1 = (r.endMs ?: durationMs) / d * size.width
                drawRect(if (i == selected) primary else dim, Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(2f), size.height))
            }
        }
        // 선택한 구간의 시작(초록)·끝(주황) 표시
        segments.getOrNull(selected)?.let { r ->
            val w = 3.dp.toPx()
            val x0 = r.startMs / d * size.width
            val x1 = (r.endMs ?: durationMs) / d * size.width
            drawRect(startTint, Offset((x0 - w / 2).coerceIn(0f, size.width - w), 0f), Size(w, size.height))
            drawRect(endTint, Offset((x1 - w / 2).coerceIn(0f, size.width - w), 0f), Size(w, size.height))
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
    when {
        vm.waveformError != null -> Text(vm.waveformError!!, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        wave == null || !wave.complete -> Text(
            "소리 그래프 불러오는 중" + (wave?.let { " ${(it.coveredMs * 100 / durationMs.coerceAtLeast(1)).coerceAtMost(99)}%" } ?: "…"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = startTint)) { append(formatPrecise(r.startMs)) }
                        append(" – ")
                        withStyle(SpanStyle(color = endTint)) { append(formatPrecise(end)) }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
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
            (if (removeMode) " · 선택한 구간을 모두 잘라냅니다." else " · 위 목록 순서대로 이어 붙입니다.") +
            if (overlap && !removeMode) "\n※ 겹치는 구간이 있어 일부 소리가 두 번 들어갑니다." else "",
        style = MaterialTheme.typography.bodySmall,
        color = if (overlap && !removeMode) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )

    // 선택한 구간 편집
    segments.getOrNull(selected)?.let { r ->
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { editorOpen = !editorOpen }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("구간 ${selected + 1} 편집", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Icon(
                if (editorOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                if (editorOpen) "접기" else "펼치기",
            )
        }
        if (!editorOpen) return@let
        val end = r.endMs ?: durationMs
        // 시작·끝 부근 확대 그래프: 무음이 어디서 끝나고 시작되는지 보면서 맞춘다
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EdgeWaveform(
                "시작", wave, r.startMs, startTint, if (active) pos else null,
                minMs = 0, maxMs = end - 1, durationMs = durationMs, modifier = Modifier.weight(1f),
            ) { segments[selected] = Range(it, r.endMs) }
            EdgeWaveform(
                "끝", wave, end, endTint, if (active) pos else null,
                minMs = r.startMs + 1, maxMs = durationMs, durationMs = durationMs, modifier = Modifier.weight(1f),
            ) { segments[selected] = Range(r.startMs, it) }
        }
        RangeEditor(durationMs, r.startMs, r.endMs ?: durationMs, if (active) pos else null) { s, e ->
            segments[selected] = Range(s, e)
        }
    }
}
