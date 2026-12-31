package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * With the phone on its side Up next covers the controls, so Previous, Play and Next are thrown under the cover while
 * it is open: they fly a little past their place there and settle back into it. The cover gets smaller to make room.
 * Once it closes they are thrown back the same way. All places are in px, on the open Now Playing.
 */
@Stable
internal class Thrown {
    /** How far the cover is on its way, 0 to 1; what stays behind fades by it. */
    val cover = Animatable(0f)
    private val flights = List(3) { Animatable(0f) }
    private val places = mutableStateListOf(Rect.Zero, Rect.Zero, Rect.Zero)

    /** What the places are measured in. */
    var root: LayoutCoordinates? = null

    /** The cover's place over the buttons. */
    var coverPlace by mutableStateOf(Rect.Zero)
        private set

    /** The middle of the buttons' place under it, and how wide they can be there. */
    private var middle by mutableStateOf(Offset.Zero)
    private var room by mutableFloatStateOf(0f)

    /** The least between two buttons there. */
    private var gap by mutableFloatStateOf(0f)

    private val wide: Float get() = places.sumOf { it.width.toDouble() }.toFloat() + gap * 2

    /** The buttons are as large as in their row, unless they would be wider than the room. */
    private val scale: Float get() = if (room > 0f && wide > room) room / wide else 1f

    /** Where the three are under the cover. */
    val landing: Rect
        get() {
            val size = Size(wide * scale, places.maxOf { it.height })
            return Rect(middle - Offset(size.width / 2f, size.height / 2f), size)
        }

    /** Finds the places under the [big] cover: it and the buttons are at [most] so high together, around its middle, and the buttons [room] wide. */
    fun makeRoom(big: Rect, most: Int, room: Float, density: Density) = with(density) {
        val row = ROW.toPx()
        gap = GAP.toPx()
        this@Thrown.room = room
        val side = minOf(big.width, most - row - gap).coerceAtLeast(0f)
        val top = big.center.y - (side + gap + row) / 2f
        coverPlace = Rect(Offset(big.center.x - side / 2f, top), Size(side, side))
        middle = Offset(big.center.x, top + side + gap + row / 2f)
    }

    /** The buttons from left to right, which is the other way round in a language written that way. */
    private fun order(): List<Int> = places.indices.sortedBy { places[it].center.x }

    /** Throws them under the cover, or back ([under] false): the one nearest to where they go first, the others right behind it. */
    suspend fun fly(under: Boolean, motion: Motion) = coroutineScope {
        val goal = if (under) 1f else 0f
        // The buttons pass where its lower end is: it makes way ahead of them, and takes its room back once they have left.
        launch {
            if (!under) delay(motion.move(BEHIND * flights.size).toLong())
            cover.animateTo(goal, motion.spring(if (under) 700f else 300f, 0.9f, 0.001f))
        }
        val row = order()
        val left = middle.x < places[row[1]].center.x
        val first = if (left == under) row else row.reversed()
        first.forEachIndexed { turn, i ->
            launch {
                delay(motion.move(BEHIND * turn).toLong())
                flights[i].animateTo(goal, motion.spring(230f, 0.6f, 0.001f))
            }
        }
    }

    /** Back in their row at once. */
    suspend fun land() {
        cover.snapTo(0f)
        flights.forEach { it.snapTo(0f) }
    }

    fun placed(i: Int, at: LayoutCoordinates) {
        root?.let { r -> if (r.isAttached) places[i] = r.localBoundingBoxOf(at, clipBounds = false) }
    }

    /** How far button [i] has gone, 0 to 1 and a little past both. */
    fun flown(i: Int): Float = flights[i].value

    fun sizeOf(i: Int): Float = 1f + (scale - 1f) * flown(i).coerceIn(0f, 1f)

    /** How far button [i] is from its place in the row. It drops ahead of going across, and so passes under the cover. */
    fun offset(i: Int): Offset {
        val t = flown(i)
        if (t == 0f) return Offset.Zero
        val row = order()
        var x = middle.x - wide * scale / 2f
        for (other in row) {
            if (other == i) break
            x += (places[other].width + gap) * scale
        }
        val from = places[i].center
        return Offset((x + places[i].width * scale / 2f - from.x) * t, (middle.y - from.y) * (1f - (1f - t) * (1f - t)))
    }
}

/** How high the row of buttons under the cover is, and the room over it and between them. */
private val ROW = 64.dp
private val GAP = 12.dp

/** How much later than the one before it a button is thrown, in ms. */
private const val BEHIND = 45

/** Button [i] of the three that are [thrown]. */
internal fun Modifier.thrown(thrown: Thrown, i: Int): Modifier = onGloballyPositioned { thrown.placed(i, it) }.graphicsLayer {
    val by = thrown.offset(i)
    translationX = by.x
    translationY = by.y
    scaleX = thrown.sizeOf(i)
    scaleY = scaleX
}

/** What stays in its place, under the sheet, as the buttons are [thrown]. */
internal fun Modifier.staysBehind(thrown: Thrown): Modifier = graphicsLayer {
    alpha = 1f - thrown.cover.value.coerceIn(0f, 1f)
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

/** What can't be seen while the buttons lie over it: no touch gets to what is in it, and screen readers pass it by. */
internal fun Modifier.outOfReach(): Modifier = clearAndSetSemantics {}.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}
