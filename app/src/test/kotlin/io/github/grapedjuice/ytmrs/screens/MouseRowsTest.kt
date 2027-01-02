package io.github.grapedjuice.ytmrs.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.ui.CardStrip
import io.github.grapedjuice.ytmrs.ui.mouseDrag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The rows that go sideways, with a mouse: on a computer's screen there is no finger to swipe them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class MouseRowsTest {
    @get:Rule
    val screen = createComposeRule()

    private val opened = mutableListOf<String>()
    private val cards = (0..11).map { Card("Card $it", "", emptyList(), Target.Album("a$it"), round = false, kind = ItemKind.Album) }

    private fun row(direction: LayoutDirection = LayoutDirection.Ltr) = screen.show {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            CardStrip(cards) { c -> Box(Modifier.size(144.dp).combinedClickable(onLongClick = { opened += "${c.title}'s menu" }) { opened += c.title }) { BasicText(c.title) } }
        }
    }

    private fun left(card: Int) = screen.onNodeWithText("Card $card").getUnclippedBoundsInRoot().left

    /** Pressed on the second card, moved by [by] in steps, held still, then let go. */
    private fun drag(by: Offset, button: MouseButton = MouseButton.Primary, heldFor: Long = 500) = screen.onRoot().performMouseInput {
        moveTo(Offset(200.dp.toPx(), 70.dp.toPx()))
        press(button)
        repeat(STEPS) { moveBy(by / STEPS.toFloat()) }
        advanceEventTime(heldFor)
        release(button)
    }

    @Test
    fun aDragMovesTheRow() {
        row()
        val from = left(1)
        drag(Offset(-300f, 0f))
        screen.waitForIdle()
        // It was held still at the end: no speed is left to roll on with.
        val went = with(screen.density) { 300f.toDp() }
        assertTrue("moved by ${left(1) - from} of $went", left(1) < from - 80.dp && left(1) >= from - went - 1.dp)
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun aDragBackMovesItBack() {
        row()
        val from = left(1)
        drag(Offset(-300f, 0f))
        screen.waitForIdle()
        assertTrue(left(1) < from)
        drag(Offset(600f, 0f))
        screen.waitForIdle()
        assertEquals(from, left(1))
    }

    @Test
    fun rightToLeftTheRowFollowsTheMouseToo() {
        row(LayoutDirection.Rtl)
        val from = left(1)
        drag(Offset(300f, 0f))
        screen.waitForIdle()
        assertTrue("moved by ${left(1) - from}", left(1) > from + 80.dp)
    }

    @Test
    fun aQuickDragRollsOn() {
        row()
        val from = left(2)
        screen.onRoot().performMouseInput {
            moveTo(Offset(350.dp.toPx(), 70.dp.toPx()))
            press()
            repeat(STEPS / 2) { moveBy(Offset(-40f, 0f)) }
            release()
        }
        screen.waitForIdle()
        val went = with(screen.density) { 200f.toDp() }
        assertTrue("moved by ${left(2) - from} of $went", left(2) < from - went - 40.dp)
    }

    private fun flick() = screen.onRoot().performMouseInput {
        moveTo(Offset(350.dp.toPx(), 70.dp.toPx()))
        press()
        repeat(STEPS) { moveBy(Offset(-40f, 0f)) }
        release()
    }

    @Test
    fun aPressStopsARollingRowAndOpensNothing() = pressARollingRow(holdFor = 200)

    @Test
    fun heldStillOnARollingRowItOpensNoMenu() = pressARollingRow(holdFor = 2000)

    @Test
    fun heldStillOnARestingRowItOpensTheMenu() {
        row()
        drag(Offset.Zero, heldFor = 2000)
        assertEquals(listOf("Card 1's menu"), opened)
    }

    private fun pressARollingRow(holdFor: Long) {
        row()
        screen.mainClock.autoAdvance = false
        flick()
        screen.mainClock.advanceTimeBy(100)
        screen.onRoot().performMouseInput { press() }
        screen.mainClock.advanceTimeBy(100)
        val held = left(2)
        screen.mainClock.advanceTimeBy(holdFor)
        screen.onRoot().performMouseInput { release() }
        screen.mainClock.autoAdvance = true
        screen.waitForIdle()
        assertEquals(held, left(2))
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun aSecondFlickRollsOnToo() {
        val scroll = ScrollState(0)
        screen.show { Row(Modifier.mouseDrag(scroll).horizontalScroll(scroll)) { Box(Modifier.size(5000.dp, 144.dp)) } }
        screen.mainClock.autoAdvance = false
        flick()
        screen.mainClock.advanceTimeBy(64)
        val from = scroll.value
        // All within one frame.
        screen.onRoot().performMouseInput {
            press()
            repeat(4) { moveBy(Offset(-40f, 0f), 2) }
            release()
        }
        screen.mainClock.autoAdvance = true
        screen.waitForIdle()
        assertTrue("moved by ${scroll.value - from} of 160", scroll.value > from + 260)
    }

    @Test
    fun aClickOpensTheCard() {
        row()
        drag(Offset(-3f, 0f), heldFor = 100)
        assertEquals(listOf("Card 1"), opened)
    }

    @Test
    fun aDragDownThePageLeavesTheRow() {
        row()
        val from = left(1)
        drag(Offset(-20f, 300f))
        screen.waitForIdle()
        assertEquals(from, left(1))
    }

    @Test
    fun aDragThatSetsOffDownThePageLeavesTheRowToo() {
        row()
        val from = left(1)
        screen.onRoot().performMouseInput {
            moveTo(Offset(200.dp.toPx(), 70.dp.toPx()))
            press()
            repeat(3) { moveBy(Offset(0f, 20f)) }
            repeat(STEPS) { moveBy(Offset(-30f, 0f)) }
            release()
        }
        screen.waitForIdle()
        assertEquals(from, left(1))
    }

    @Test
    fun theOtherButtonLeavesIt() {
        row()
        val from = left(1)
        drag(Offset(-300f, 0f), MouseButton.Secondary)
        screen.waitForIdle()
        assertEquals(from, left(1))
    }

    @Test
    fun aFingerMovesItAsFarAsItWent() {
        row()
        val from = left(1)
        screen.onRoot().performTouchInput {
            down(Offset(350.dp.toPx(), 70.dp.toPx()))
            repeat(STEPS) { moveBy(Offset(-30f, 0f)) }
            advanceEventTime(500)
            up()
        }
        screen.waitForIdle()
        val went = with(screen.density) { 300f.toDp() }
        assertTrue("moved by ${left(1) - from} of $went", left(1) < from - 80.dp && left(1) >= from - went)
        assertEquals(emptyList<String>(), opened)
    }

    private companion object {
        const val STEPS = 10
    }
}
