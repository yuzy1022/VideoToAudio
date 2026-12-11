package com.example.videotoaudio

import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.videotoaudio.media.Waveform
import com.example.videotoaudio.ui.EdgeWaveform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 확대 그래프: 두 손가락 벌리기/오므리기로 확대·축소, 한 손가락 끌기·누르기로 위치 이동 */
@RunWith(AndroidJUnit4::class)
class EdgeWaveformGestureTest {
    @get:Rule val rule = createComposeRule()

    private var point by mutableLongStateOf(6_000L)

    private fun setUp() {
        val wave = Waveform(Waveform.BUCKET_MS, FloatArray(600) { if (it % 50 < 25) 0.5f else 0f }, true)
        rule.setContent {
            MaterialTheme {
                EdgeWaveform("끝", wave, point, Color.Red, null, 0, 12_000, 12_000,
                    Modifier.width(320.dp).testTag("graph")) { point = it }
            }
        }
    }

    /** 오른쪽 위의 '±n초' 표시 → 초 */
    private fun span(): Float {
        val node = rule.onAllNodesWithText("±", substring = true).fetchSemanticsNodes().single()
        val text = node.config[SemanticsProperties.Text].joinToString("") { it.text }
        return text.removePrefix("±").removeSuffix("초").toFloat()
    }

    @Test
    fun pinchZooms() {
        setUp()
        assertEquals(5f, span())
        val graph = rule.onNodeWithTag("graph")
        // 가운데에서 양쪽 가장자리로 벌리기 → 확대 (보이는 시간 줄어듦)
        graph.performTouchInput {
            pinch(center - Offset(20f, 0f), Offset(10f, center.y), center + Offset(20f, 0f), Offset(width - 10f, center.y))
        }
        rule.waitForIdle()
        val zoomedIn = span()
        assertTrue("확대 후 $zoomedIn", zoomedIn < 1.5f)
        assertEquals("두 손가락 제스처는 위치를 바꾸지 않음", 6_000L, point)
        // 가장자리에서 가운데로 오므리기 → 축소
        graph.performTouchInput {
            pinch(Offset(10f, center.y), center - Offset(20f, 0f), Offset(width - 10f, center.y), center + Offset(20f, 0f))
        }
        rule.waitForIdle()
        assertTrue("축소 후 ${span()}", span() > zoomedIn * 3)
        assertEquals(6_000L, point)
    }

    @Test
    fun dragAndTapMove() {
        setUp()
        val graph = rule.onNodeWithTag("graph")
        // 왼쪽으로 끌면 뒤쪽이 가운데로 → 지점이 뒤로
        graph.performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertTrue("끈 뒤 $point", point > 7_000L)
        val before = point
        // 왼쪽 가장자리 근처를 누르면 그쪽(앞쪽)으로 이동
        graph.performTouchInput { click(Offset(15f, center.y)) }
        rule.waitForIdle()
        assertTrue("누른 뒤 $point", point < before - 3_000L)
    }
}
