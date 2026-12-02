package com.example.videotoaudio.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

/** 지금 포커스를 가진 입력란의 화면 위치 (그 안을 누를 때는 포커스를 유지한다) */
private object FocusedField {
    var owner: Any? = null
    var bounds: Rect? = null
}

/** 입력란에 붙인다: 포커스를 가지면 위치를 알려 [clearFocusOnTapOutside] 가 그 안의 터치는 무시하게 한다. */
fun Modifier.focusArea(): Modifier = composed {
    val key = remember { Any() }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    var focused by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { if (FocusedField.owner === key) { FocusedField.owner = null; FocusedField.bounds = null } }
    }
    onGloballyPositioned {
        bounds = it.boundsInRoot()
        if (focused) FocusedField.bounds = bounds
    }.onFocusChanged {
        focused = it.isFocused
        if (it.isFocused) {
            FocusedField.owner = key
            FocusedField.bounds = bounds
        } else if (FocusedField.owner === key) {
            FocusedField.owner = null
            FocusedField.bounds = null
        }
    }
}

/**
 * 화면 맨 바깥에 붙인다: 입력란 밖을 톡 누르면(스크롤·드래그 제외) 포커스를 해제한다.
 * 포커스가 풀리면 입력란은 값을 확정하고 키보드가 내려간다. 누른 버튼 등은 평소대로 동작한다.
 */
fun Modifier.clearFocusOnTapOutside(focus: FocusManager): Modifier = pointerInput(focus) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (FocusedField.owner == null || FocusedField.bounds?.contains(down.position) == true) return@awaitEachGesture
        var moved = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
            if (!change.pressed) {
                if (!moved) focus.clearFocus()
                break
            }
        }
    }
}
