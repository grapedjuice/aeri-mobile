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

/** How much of the width is the cover's, which is in the middle of that. */
private const val COVER_SHARE = 0.44f

/** Between the cover and the row under it. */
private val UNDER_GAP = 12.dp

/** How high that row is with text of the usual size. */
private val ROW_LEAST = 48.dp

/** Now Playing with the phone on its side: the [cover]'s place with the row of buttons [under] it, and the [parts] one under the other beside them. */
internal fun MeasureScope.besideCover(cover: Measurable, under: Measurable, parts: List<Measurable>, constraints: Constraints, geo: PlayerGeometry): MeasureResult {
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val air = SIDE_AIR.roundToPx()
    val lane = (width * COVER_SHARE).roundToInt()
    // The row is as wide as the cover, which gives way to it where large text makes it higher.
    val gap = UNDER_GAP.roundToPx()
    val wide = minOf(height - air - gap - ROW_LEAST.roundToPx(), lane - air * 2).coerceAtLeast(0)
    val row = under.measure(Constraints(minWidth = wide, maxWidth = wide, maxHeight = height))
    val foot = gap + row.height
    val side = minOf(height - air - foot, wide).coerceAtLeast(0)
    val beside = minOf(width - lane, BESIDE_MOST.roundToPx()).coerceAtLeast(0)
    val slot = cover.measure(Constraints.fixed(side, side))
    // Each with what those before it have left, as a column gives it out.
    var spare = height
    val placed = parts.map { part ->
        part.measure(Constraints(minWidth = beside, maxWidth = beside, maxHeight = spare)).also { spare -= it.height }
    }
    val between = minOf(spare / 4, SIDE_GAP.roundToPx())
    val start = (width - lane - beside) / 2
    // Only a full-screen cover goes by the title, and there is none here.
    geo.titleDown = 0f
    geo.lane = lane.toFloat()
    // Up next has them land where the row is.
    geo.thrown.makeRoom(geo.bigCover.let { it.copy(bottom = it.bottom + foot) }, most = height - air, room = (start * 2 + lane - air * 2).toFloat(), density = this)
    val rtl = layoutDirection == LayoutDirection.Rtl
    return layout(width, height) {
        val top = (height - side - foot) / 2
        val left = (if (rtl) width - start - lane else start) + (lane - wide) / 2
        slot.place(left + (wide - side) / 2, top)
        row.place(left, top + side + gap)
        var y = (spare - between * (placed.size - 1)) / 2
        for (part in placed) {
            // Over the row, where the buttons that are thrown there are touched.
            part.place(if (rtl) width - start - lane - beside else start + lane, y, zIndex = 1f)
            y += part.height + between
        }
    }
}
