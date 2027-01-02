package io.github.grapedjuice.ytmrs.ui

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SidewaysWheelTest {
    private fun turned(v: Float, h: Float = 0f, keys: Int = KeyEvent.META_SHIFT_ON, action: Int = MotionEvent.ACTION_SCROLL): MotionEvent {
        val pointer = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val at = MotionEvent.PointerCoords().apply {
            x = 120f
            y = 340f
            setAxisValue(MotionEvent.AXIS_VSCROLL, v)
            setAxisValue(MotionEvent.AXIS_HSCROLL, h)
        }
        return MotionEvent.obtain(5L, 9L, action, 1, arrayOf(pointer), arrayOf(at), keys, 0, 1f, 1f, 3, 0, InputDevice.SOURCE_MOUSE, 0)
    }

    @Test
    fun withShiftTheWheelGoesSideways() {
        // Down is on along the row, up is back.
        for (v in listOf(-1f, 2f)) {
            val e = sideways(turned(v))!!
            assertEquals(-v, e.getAxisValue(MotionEvent.AXIS_HSCROLL), 0f)
            assertEquals(0f, e.getAxisValue(MotionEvent.AXIS_VSCROLL), 0f)
            assertEquals(listOf(120f, 340f), listOf(e.x, e.y))
            assertEquals(listOf(5L, 9L), listOf(e.downTime, e.eventTime))
            assertEquals(MotionEvent.TOOL_TYPE_MOUSE, e.getToolType(0))
            assertEquals(InputDevice.SOURCE_MOUSE, e.source)
        }
    }

    @Test
    fun anythingElseStaysAsItIs() {
        assertNull(sideways(turned(-1f, keys = 0)))
        assertNull(sideways(turned(-1f, keys = KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)))
        // A wheel or touchpad that goes sideways by itself.
        assertNull(sideways(turned(0f, h = 1f)))
        assertNull(sideways(turned(-1f, h = 1f)))
        assertNull(sideways(turned(-1f, action = MotionEvent.ACTION_HOVER_MOVE)))
    }
}
