package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** The room beside the cover, and over and under it together; the most between the parts beside it, and how wide they get. */
private val SIDE_AIR = 24.dp
private val SIDE_GAP = 24.dp
private val BESIDE_MOST = 560.dp

/** How much of the width the cover takes at most. */
private const val COVER_SHARE = 0.42f

/** Now Playing with the phone on its side: the [cover]'s place, and the [parts] one under the other beside it. */
internal fun MeasureScope.besideCover(cover: Measurable, parts: List<Measurable>, constraints: Constraints, geo: PlayerGeometry): MeasureResult {
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val air = SIDE_AIR.roundToPx()
    val side = minOf(height - air, (width * COVER_SHARE).roundToInt()).coerceAtLeast(0)
    val beside = minOf(width - air - side, BESIDE_MOST.roundToPx()).coerceAtLeast(0)
    val slot = cover.measure(Constraints.fixed(side, side))
    // Each with what those before it have left, as a column gives it out.
    var spare = height
    val placed = parts.map { part ->
        part.measure(Constraints(minWidth = beside, maxWidth = beside, maxHeight = spare)).also { spare -= it.height }
    }
    val gap = minOf(spare / 4, SIDE_GAP.roundToPx())
    val start = (width - air - side - beside) / 2 + air
    // Only a full-screen cover goes by the title, and there is none here.
    geo.titleDown = 0f
    geo.lane = (side + air * 2).toFloat()
    geo.thrown.makeRoom(geo.bigCover, most = height - air, room = (start * 2 + side - air).toFloat(), density = this)
    val rtl = layoutDirection == LayoutDirection.Rtl
    return layout(width, height) {
        slot.place(if (rtl) width - start - side else start, (height - side) / 2)
        var y = (spare - gap * (placed.size - 1)) / 2
        for (part in placed) {
            part.place(if (rtl) width - start - side - beside else start + side, y)
            y += part.height + gap
        }
    }
}
