package io.github.grapedjuice.ytmrs.ui

import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.launch

/**
 * Lets a mouse drag a row that [state] scrolls sideways, which Compose's scrolling leaves to a
 * finger; let go, it moves on as [fling] has it.
 */
@Composable
internal fun Modifier.mouseDrag(state: ScrollableState, fling: FlingBehavior = ScrollableDefaults.flingBehavior()): Modifier {
    val scope = rememberCoroutineScope()
    val on = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1f else 1f
    return pointerInput(state, fling, on) {
        var at = 0f
        axisDrags(
            mouseOnly = true,
            // One still rolling is caught, and that press opens nothing.
            caught = { if (state.isScrollInProgress) Axis.X else null },
            accept = { it == Axis.X },
            onStart = {
                at = 0f
                scope.launch { state.stopScroll(MutatePriority.UserInput) }
            },
            onDrag = { _, total ->
                state.dispatchRawDelta((total.x - at) * on)
                at = total.x
            },
            // No lower than the stop: one still on its way would turn it down.
            onEnd = { _, velocity -> scope.launch { state.scroll(MutatePriority.UserInput) { with(fling) { performFling(velocity.x * on) } } } },
        )
    }
}

/**
 * [event] with the wheel turned sideways, when Shift is held: most mice have no other way to scroll
 * a row, and Android leaves it to the app. Null for anything else.
 */
internal fun sideways(event: MotionEvent): MotionEvent? {
    if (event.actionMasked != MotionEvent.ACTION_SCROLL || !KeyEvent.metaStateHasModifiers(event.metaState, KeyEvent.META_SHIFT_ON)) return null
    val turn = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
    if (turn == 0f || event.getAxisValue(MotionEvent.AXIS_HSCROLL) != 0f) return null
    val pointer = MotionEvent.PointerProperties().also { event.getPointerProperties(0, it) }
    val at = MotionEvent.PointerCoords().also {
        event.getPointerCoords(0, it)
        it.setAxisValue(MotionEvent.AXIS_HSCROLL, -turn)
        it.setAxisValue(MotionEvent.AXIS_VSCROLL, 0f)
    }
    return MotionEvent.obtain(
        event.downTime, event.eventTime, event.action, 1, arrayOf(pointer), arrayOf(at), event.metaState, event.buttonState,
        event.xPrecision, event.yPrecision, event.deviceId, event.edgeFlags, event.source, event.flags,
    )
}
