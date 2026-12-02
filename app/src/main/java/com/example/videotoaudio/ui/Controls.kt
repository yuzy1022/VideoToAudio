package com.example.videotoaudio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.width
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SliderDefaults
import com.example.videotoaudio.SaveMode
import com.example.videotoaudio.media.ExportOptions
import com.example.videotoaudio.media.OutputFormat
import java.util.Locale

/** 입력란용 시간 표기: 1:05, 1:05.5, 1:05.25, 1:02:03.125 (불필요한 0은 생략) */
fun formatPrecise(ms: Long): String {
    val base = formatTime(ms)
    val frac = (ms % 1000).toInt()
    return if (frac == 0) base else base + "." + String.format(Locale.US, "%03d", frac).trimEnd('0')
}

/**
 * "1:02:03.5", "62:03", "75.25", "1:05,5" 같은 입력을 밀리초로 바꾼다. 형식이 틀리면 null.
 * 콜론이 있으면 마지막 칸(초)은 60 미만이어야 한다.
 */
fun parseTime(text: String): Long? {
    val t = text.trim().replace(',', '.').replace('：', ':')
    if (t.isEmpty()) return null
    val parts = t.split(':')
    if (parts.size > 3) return null
    val sec = parts.last().toBigDecimalOrNull() ?: return null
    if (sec.signum() < 0 || (parts.size > 1 && sec >= 60.toBigDecimal())) return null
    var total = sec.movePointRight(3).toLong()
    var mult = 60_000L
    for (p in parts.dropLast(1).reversed()) {
        val v = p.trim().toLongOrNull()?.takeIf { it >= 0 } ?: return null
        total += v * mult
        mult *= 60
    }
    return total
}

/**
 * 시간을 직접 입력하는 칸. 확인(완료 키)이나 다른 곳을 누르면 적용된다.
 * [onCommit] 이 오류 메시지를 돌려주면 적용하지 않고 표시한다 (null 이면 성공).
 */
@Composable
fun TimeField(
    label: String,
    valueMs: Long,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    onCommit: (Long) -> String?,
) {
    var text by remember { mutableStateOf(formatPrecise(valueMs)) }
    var focused by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    // 슬라이더 등으로 값이 바뀌면 입력 중이 아닐 때 표시를 맞춘다
    LaunchedEffect(valueMs) { if (!focused) { text = formatPrecise(valueMs); error = null } }

    fun commit() {
        val ms = parseTime(text)
        error = if (ms == null) "예: 1:05:30.5 / 12:34 / 75.2" else onCommit(ms)
        if (error == null) text = formatPrecise(ms!!)
    }

    OutlinedTextField(
        value = text,
        onValueChange = { text = it; error = null },
        modifier = modifier.focusArea().onFocusChanged {
            if (focused && !it.isFocused) {
                commit()
                if (error != null) { text = formatPrecise(valueMs); error = null }
            }
            focused = it.isFocused
        },
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        colors = if (accent == null) OutlinedTextFieldDefaults.colors() else OutlinedTextFieldDefaults.colors(
            focusedBorderColor = accent,
            unfocusedBorderColor = accent.copy(alpha = 0.6f),
            focusedLabelColor = accent,
            unfocusedLabelColor = accent,
        ),
        supportingText = error?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { commit(); if (error == null) focus.clearFocus() }),
    )
}

/** 구간 시작 표시 색 (초록) */
@Composable
fun startColor(): Color = if (isSystemInDarkTheme()) Color(0xFF81C784) else Color(0xFF2E7D32)

/** 구간 끝 표시 색 (주황) */
@Composable
fun endColor(): Color = if (isSystemInDarkTheme()) Color(0xFFFFB74D) else Color(0xFFE65100)

/**
 * 구간 편집: 드래그(RangeSlider, 시작=초록·끝=주황 손잡이) + 시작/끝 시간 직접 입력.
 * [positionMs] 가 있으면 '현재 재생 위치 → 시작/끝' 버튼을 보여준다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RangeEditor(
    durationMs: Long,
    startMs: Long,
    endMs: Long,
    positionMs: Long?,
    onChange: (Long, Long) -> Unit,
) {
    val duration = durationMs.coerceAtLeast(1)
    val startTint = startColor()
    val endTint = endColor()
    val startSource = remember { MutableInteractionSource() }
    val endSource = remember { MutableInteractionSource() }
    RangeSlider(
        value = startMs.toFloat()..endMs.toFloat(),
        onValueChange = { onChange(it.start.toLong(), it.endInclusive.toLong()) },
        valueRange = 0f..duration.toFloat(),
        startInteractionSource = startSource,
        endInteractionSource = endSource,
        startThumb = {
            SliderDefaults.Thumb(startSource, colors = SliderDefaults.colors(thumbColor = startTint), thumbSize = DpSize(8.dp, 44.dp))
        },
        endThumb = {
            SliderDefaults.Thumb(endSource, colors = SliderDefaults.colors(thumbColor = endTint), thumbSize = DpSize(8.dp, 44.dp))
        },
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TimeField("시작", startMs, Modifier.weight(1f), accent = startTint) { ms ->
            when {
                ms >= endMs -> "끝보다 앞이어야 합니다"
                else -> { onChange(ms, endMs); null }
            }
        }
        TimeField("끝", endMs, Modifier.weight(1f), accent = endTint) { ms ->
            when {
                ms > duration -> "전체 길이(${formatPrecise(duration)})를 넘습니다"
                ms <= startMs -> "시작보다 뒤여야 합니다"
                else -> { onChange(startMs, ms); null }
            }
        }
    }
    Text(
        "선택 길이 ${formatTime(endMs - startMs, true)} · 전체 ${formatTime(duration)}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (positionMs != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Nudge("현재 위치 → 시작", Modifier.weight(1f)) { if (positionMs < endMs) onChange(positionMs, endMs) }
            Nudge("현재 위치 → 끝", Modifier.weight(1f)) { if (positionMs > startMs) onChange(startMs, positionMs.coerceAtMost(duration)) }
        }
    }
}

@Composable
fun Nudge(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = {
            Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 1,
                style = MaterialTheme.typography.labelSmall)
        },
        modifier = modifier,
    )
}

/** 출력 형식 · 비트레이트 선택. [allowOriginal] 이면 M4A 에 '원본 그대로' 칩을 보여준다. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FormatPicker(
    options: ExportOptions,
    durationMs: Long,
    onFormat: (OutputFormat) -> Unit,
    onBitrate: (Int?) -> Unit,
    allowOriginal: Boolean = true,
    lockedFormat: OutputFormat? = null,
) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        OutputFormat.entries.forEachIndexed { i, f ->
            SegmentedButton(
                selected = options.format == f,
                onClick = { onFormat(f) },
                enabled = lockedFormat == null || lockedFormat == f,
                shape = SegmentedButtonDefaults.itemShape(i, OutputFormat.entries.size),
                icon = {},
            ) { Text(f.label) }
        }
    }
    Text(options.format.description, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)

    if (options.format.bitrates.isNotEmpty()) {
        Text("비트레이트", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (options.format == OutputFormat.M4A && allowOriginal) {
                FilterChip(
                    selected = options.bitrateKbps == null,
                    onClick = { onBitrate(null) },
                    label = { Text("원본 그대로") },
                )
            }
            options.format.bitrates.forEach { kbps ->
                FilterChip(
                    selected = options.bitrateKbps == kbps,
                    onClick = { onBitrate(kbps) },
                    label = { Text("$kbps kbps") },
                )
            }
        }
    }
    val estimateKbps = when (options.format) {
        OutputFormat.WAV -> 1411
        OutputFormat.FLAC -> 850
        else -> options.bitrateKbps
    }
    Text(
        when {
            options.bitrateKbps == null && options.format == OutputFormat.M4A ->
                "원본 오디오를 재인코딩 없이 복사합니다 (음질 손실 없음, 가장 빠름). 원본이 AAC가 아니면 192 kbps로 변환합니다."
            estimateKbps != null -> "예상 크기: 약 ${formatSize(durationMs * estimateKbps / 8)}" +
                if (options.format == OutputFormat.FLAC) " (소리에 따라 달라짐)" else ""
            else -> ""
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 저장 방법 선택: 새 파일 / 기존 파일 덮어쓰기 */
@Composable
fun SaveModeSelector(mode: SaveMode, onChange: (SaveMode) -> Unit, overwriteEnabled: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(mode == SaveMode.NEW_FILE, { onChange(SaveMode.NEW_FILE) }, SegmentedButtonDefaults.itemShape(0, 2)) {
                Text("새 파일로 저장")
            }
            SegmentedButton(
                mode == SaveMode.OVERWRITE, { onChange(SaveMode.OVERWRITE) }, SegmentedButtonDefaults.itemShape(1, 2),
                enabled = overwriteEnabled,
            ) {
                Text("기존 파일 덮어쓰기")
            }
        }
    }
}
