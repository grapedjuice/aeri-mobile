package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Once the listener has moved the big cards, they no longer turn by themselves. */
@RunWith(RobolectricTestRunner::class)
class HeroTouchTest {
    @get:Rule
    val screen = createComposeRule()

    private val touched = mutableStateOf(false)
    private val touch = HeroTouch(touched)

    private fun wheel(x: Float, y: Float) {
        screen.setContent { Box(Modifier.fillMaxSize().pointerInput(touch) { touch.watch(this) }) }
        screen.onRoot().performMouseInput {
            moveTo(center)
            scroll(Offset(x, y))
        }
        screen.waitForIdle()
    }

    @Test
    fun aWheelTurnedAlongThemMovesThem() {
        wheel(1f, 0f)
        assertEquals(true, touched.value)
    }

    @Test
    fun aWheelTurnedDownThePageDoesNot() {
        // A fine wheel, or one that tilts, is never quite straight.
        wheel(0.05f, 1f)
        assertEquals(false, touched.value)
    }
}
