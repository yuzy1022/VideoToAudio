package com.example.videotoaudio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.positionChange
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.example.videotoaudio.media.Waveform

/**
 * [fromMs, toMs] 범위의 소리 그래프를 가운데 기준 막대로 그린다.
 * 무음(-50 dB 아래)인 곳은 [silentColor] 로 바닥에 얇게 표시해 눈에 띄게 한다.
 */
fun DrawScope.drawWaveform(
    wave: Waveform,
    fromMs: Long,
    toMs: Long,
    color: (Long) -> Color,
    silentColor: Color,
) {
    val span = (toMs - fromMs).coerceAtLeast(1)
    val step = 2f // 막대 하나의 폭(px)
    val cols = (size.width / step).toInt().coerceAtLeast(1)
    val mid = size.height / 2
    for (c in 0 until cols) {
        val a = fromMs + span * c / cols
        val b = fromMs + span * (c + 1) / cols
        if (b <= 0) continue
        val p = wave.peak(a.coerceAtLeast(0), b)
        if (p < 0) break // 아직 읽지 않은 부분
        val lv = Waveform.level(p)
        val x = c * step
        if (lv < Waveform.SILENCE_LEVEL) {
            drawRect(silentColor, Offset(x, size.height - 3.dp.toPx()), Size(step, 3.dp.toPx()))
        }
        val h = (lv * (size.height - 4)).coerceAtLeast(1f)
        drawRect(color((a + b) / 2), Offset(x, mid - h / 2), Size(step * 0.8f, h))
    }
}

/**
 * 구간의 시작 또는 끝 부근을 크게 보여 주는 소리 그래프.
 * 표시한 지점은 항상 가운데에 있다.
 * - 한 손가락으로 좌우로 끌면 지점이 옮겨지고, 누르면 누른 곳으로 옮겨진다.
 * - 두 손가락을 벌리면 확대(보이는 시간이 짧아짐), 오므리면 축소된다.
 */
@Composable
fun EdgeWaveform(
    label: String,
    wave: Waveform?,
    pointMs: Long,
    tint: Color,
    positionMs: Long?,
    minMs: Long,
    maxMs: Long,
    durationMs: Long,
    modifier: Modifier = Modifier,
    onMove: (Long) -> Unit,
) {
    val point by rememberUpdatedState(pointMs)
    val bounds by rememberUpdatedState(minMs..maxMs)
    val move by rememberUpdatedState(onMove)
    // 가운데에서 양옆으로 보이는 시간 (ms)
    var halfSpan by rememberSaveable { mutableFloatStateOf(5_000f) }
    val track = MaterialTheme.colorScheme.surfaceVariant
    val bar = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val silent = MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
    val cursor = MaterialTheme.colorScheme.onSurface
    Column(modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(label + " " + formatPrecise(pointMs), style = MaterialTheme.typography.labelMedium, color = tint,
                modifier = Modifier.weight(1f))
            Text(
                "±" + if (halfSpan < 10_000f) "%.1f초".format(halfSpan / 1000f) else "${(halfSpan / 1000f).roundToInt()}초",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(72.dp)
                .clip(RoundedCornerShape(6.dp))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dragging = false // 한 손가락으로 좌우로 끄는 중
                        var pinched = false  // 두 손가락을 쓴 제스처
                        var scrolled = false // 위아래로 움직임 → 화면 스크롤에 맡긴다
                        var acc = 0f
                        // 끄는 동안의 위치는 여기서 이어서 계산한다 (화면 갱신을 기다리면 빠르게 끌 때 움직임이 빠짐)
                        var cur = point
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2) {
                                pinched = true
                                val zoom = event.calculateZoom()
                                if (zoom != 1f) halfSpan = (halfSpan / zoom).coerceIn(MIN_HALF_SPAN, MAX_HALF_SPAN)
                                event.changes.forEach { it.consume() }
                                continue
                            }
                            if (pinched || scrolled) continue
                            val ch = pressed.first()
                            if (!dragging) {
                                val d = ch.position - down.position
                                if (abs(d.y) > viewConfiguration.touchSlop && abs(d.y) > abs(d.x)) { scrolled = true; continue }
                                if (abs(d.x) > viewConfiguration.touchSlop) { dragging = true; cur = point } else continue
                            }
                            // 그래프를 왼쪽으로 끌면 뒤쪽 소리가 가운데로 온다 → 지점이 뒤로
                            acc -= ch.positionChange().x
                            ch.consume()
                            val msPerPx = 2f * halfSpan / size.width
                            val delta = (acc * msPerPx).toLong()
                            if (delta != 0L) {
                                acc -= delta / msPerPx
                                cur = (cur + delta).coerceIn(bounds.first, bounds.last)
                                move(cur)
                            }
                        }
                        if (!dragging && !pinched && !scrolled) {
                            val ms = point + ((down.position.x / size.width * 2f - 1f) * halfSpan).toLong()
                            move(ms.coerceIn(bounds.first, bounds.last))
                        }
                    }
                },
        ) {
            drawRect(track)
            val half = halfSpan.toLong()
            val from = pointMs - half
            val to = pointMs + half
            wave?.let { w -> drawWaveform(w, from, to, { bar }, silent) }
            // 파일 처음·끝 밖은 어둡게
            val pxPerMs = size.width / (to - from)
            if (from < 0) drawRect(Color.Black.copy(alpha = 0.25f), Offset.Zero, Size(-from * pxPerMs, size.height))
            if (to > durationMs) {
                val x = (durationMs - from) * pxPerMs
                drawRect(Color.Black.copy(alpha = 0.25f), Offset(x, 0f), Size(size.width - x, size.height))
            }
            if (positionMs != null && positionMs in from..to) {
                drawRect(cursor, Offset((positionMs - from) * pxPerMs - 1f, 0f), Size(2f, size.height))
            }
            val w = 3.dp.toPx()
            drawRect(tint, Offset(size.width / 2 - w / 2, 0f), Size(w, size.height))
        }
    }
}

private const val MIN_HALF_SPAN = 300f     // ±0.3초까지 확대
private const val MAX_HALF_SPAN = 120_000f // ±2분까지 축소
