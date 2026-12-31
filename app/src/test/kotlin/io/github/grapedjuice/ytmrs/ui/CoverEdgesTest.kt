package io.github.grapedjuice.ytmrs.ui

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow

private const val ART_END = 0.54f
private const val TITLE_TOP = 0.585f

private fun picture(w: Int, h: Int, at: (x: Int, y: Int) -> Int) = IntArray(w * h) { at(it % w, it / w) or (0xFF shl 24) }

private fun edgesOf(w: Int = 96, h: Int = 96, crop: Float = 1f, at: (x: Int, y: Int) -> Int) = coverEdges(picture(w, h, at), w, h, crop)

private fun flat(rgb: Int) = edgesOf { _, _ -> rgb }

private fun rgb(c: Color) = c.toArgb() and 0xFFFFFF

/** The full-screen cover's colors: what its edges give, and a background that text can always be read on. */
class CoverEdgesTest {
    private val stripes = intArrayOf(0xC02020, 0xC08020, 0x80C020, 0x20C080, 0x2080C0, 0x8020C0)

    private val covers = mapOf(
        "white" to flat(0xFFFFFF),
        "black" to flat(0x000000),
        "red" to flat(0xFF0000),
        "yellow" to flat(0xFFFF00),
        "sky blue" to flat(0x87CEEB),
        "gray" to flat(0x808080),
        "stripes" to edgesOf { x, _ -> stripes[x * 6 / 96] },
        "dark foot" to edgesOf { _, y -> if (y < 30) 0xE03020 else 0x0B0B0B },
    )

    private fun part(v: Float): Double = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

    private fun light(r: Float, g: Float, b: Float) = 0.2126 * part(r) + 0.7152 * part(g) + 0.0722 * part(b)

    private fun white(alpha: Float, r: Float, g: Float, b: Float): Double {
        fun over(v: Float) = alpha + v * (1f - alpha)
        return (light(over(r), over(g), over(b)) + 0.05) / (light(r, g, b) + 0.05)
    }

    private fun lightAt(px: FloatArray, x: Int, y: Int) = ((y * MELT_WIDTH + x) * 3).let { light(px[it], px[it + 1], px[it + 2]) }

    private fun gridAt(edges: CoverEdges, x: Int, y: Int) = rgb(edges.grid[y * GRID_WIDTH + x])

    @Test
    fun theGridIsThePictureFromLeftToRightAndTopToBottom() {
        // A dark blue over them: a picture with next to no color in it is read as grays.
        val edges = edgesOf { x, y -> if (y < 48) 0x102040 else stripes[x * 6 / 96] }
        for (x in 0 until GRID_WIDTH) {
            assertEquals(0x102040, gridAt(edges, x, 0))
            assertEquals(stripes[x * 6 / GRID_WIDTH], gridAt(edges, x, GRID_HEIGHT - 1))
        }
    }

    @Test
    fun aSquareInATallAreaLosesItsSides() {
        val edges = edgesOf(crop = 0.5f) { x, _ -> if (x < 24 || x >= 72) 0x00FF00 else 0x2040E0 }
        assertTrue(edges.grid.all { rgb(it) == 0x2040E0 })
    }

    @Test
    fun aWidePictureIsCutToItsMiddle() {
        // 16:9, shown as wide as it is tall: the middle 54 of 96 across.
        val edges = edgesOf(w = 96, h = 54, crop = 1f) { x, _ -> if (x < 21 || x >= 75) 0x00FF00 else stripes[(x - 21) / 9] }
        for (x in 0 until GRID_WIDTH) assertEquals(stripes[x * 6 / GRID_WIDTH], gridAt(edges, x, GRID_HEIGHT / 2))
    }

    @Test
    fun belowTheCoverItOnlyGetsDarker() {
        // A nearly black foot's glow is the one thing that gets lighter again.
        for ((name, edges) in covers - "dark foot") {
            val px = meltPixels(edges, ART_END, TITLE_TOP, 0f).rgb
            var last = Double.MAX_VALUE
            for (y in 0 until MELT_HEIGHT) {
                if ((y + 0.5f) / MELT_HEIGHT < ART_END) continue
                val most = (0 until MELT_WIDTH).maxOf { lightAt(px, it, y) }
                assertTrue("$name at row $y", most <= last + 0.000001)
                last = most
            }
        }
    }

    @Test
    fun theTextReadsOnEveryCover() {
        for ((name, edges) in covers) {
            for ((artEnd, titleTop) in listOf(ART_END to TITLE_TOP, 0.4f to 0.45f, 0.7f to 0.74f)) {
                val px = meltPixels(edges, artEnd, titleTop, 0f).rgb
                for (y in 0 until MELT_HEIGHT) {
                    val down = (y + 0.5f) / MELT_HEIGHT
                    if (down < titleTop) continue
                    for (x in 0 until MELT_WIDTH) {
                        val at = (y * MELT_WIDTH + x) * 3
                        val alpha = if (down >= titleTop + 0.13f) 0.62f else 0.78f
                        assertTrue("$name at $x $y", white(alpha, px[at], px[at + 1], px[at + 2]) >= 4.5)
                    }
                }
            }
        }
    }

    @Test
    fun aBlackFootStaysBlackWhereTheCoverEndsAndGlowsFurtherDown() {
        val edges = covers.getValue("dark foot")
        assertTrue(edges.darkFoot)
        assertEquals(0xE03020, rgb(edges.vivid))
        val px = meltPixels(edges, ART_END, TITLE_TOP, 0f).rgb
        fun red(down: Float) = px[((down * MELT_HEIGHT).toInt() * MELT_WIDTH + MELT_WIDTH / 2) * 3]
        assertTrue("${red(ART_END)}", red(ART_END) < 0.08f)
        val low = ((0.9f * MELT_HEIGHT).toInt() * MELT_WIDTH + MELT_WIDTH / 2) * 3
        assertTrue("${px[low]}", px[low] > 0.08f && px[low] < 0.3f && px[low] > px[low + 1] * 2 && px[low] > px[low + 2] * 2)
    }

    @Test
    fun aFewStrayPointsAreNoVividColor() {
        val edges = edgesOf { x, y -> if (x < 4 && y < 4) 0xFF0000 else 0x0B0B0B }
        assertTrue(!edges.darkFoot)
    }

    @Test
    fun aBlackAndWhiteCoverStaysGray() {
        // As a JPEG leaves it, a touch off gray.
        val edges = edgesOf { x, y -> ((x * 2 + y) % 256).let { (it shl 16) or (it shl 8) or minOf(it + 2, 255) } }
        assertTrue(!edges.darkFoot)
        for (c in edges.grid + edges.top + edges.vivid) assertTrue(c.red == c.green && c.green == c.blue)
        val px = meltPixels(edges, ART_END, TITLE_TOP, 0f).rgb
        for (i in px.indices step 3) assertTrue(abs(px[i] - px[i + 1]) < 0.001f && abs(px[i] - px[i + 2]) < 0.001f)
    }

    @Test
    fun dimBrightCoversMakesItDarker() {
        val edges = covers.getValue("white")
        val plain = meltPixels(edges, ART_END, TITLE_TOP, 0f)
        val dimmed = meltPixels(edges, ART_END, TITLE_TOP, 0.6f)
        // Where the cover ends, and the cover with it.
        val at = (ART_END * MELT_HEIGHT).toInt() * MELT_WIDTH * 3
        assertTrue(dimmed.rgb[at] < plain.rgb[at] - 0.05f)
        assertTrue(dimmed.shade.alphaAt(1f) > plain.shade.alphaAt(1f) + 0.1f)
        assertTrue(topShade(edges, 0.6f).alpha > topShade(edges, 0f).alpha)
    }

    @Test
    fun theTopShadeGrowsWithTheCoversLight() {
        val shades = listOf(0x202020, 0x999999, 0xFFFFFF).map { topShade(flat(it), 0f).alpha }
        assertEquals(0.30f, shades[0], 0.01f)
        assertEquals(0.45f, shades[1], 0.01f)
        assertEquals(0.56f, shades[2], 0.01f)
    }

    @Test
    fun theLastCoverIsReadAsItWasWritten() {
        for (edges in covers.values) {
            val kept = LastEdges("https://lh3.googleusercontent.com/a b=w1200", 166, edges)
            // All but the fine picture, which is read from the cover again.
            assertEquals(kept.copy(edges = edges.copy(fine = null)), LastEdges.decode(kept.encode()))
        }
    }

    @Test
    fun brokenTextGivesNothing() {
        val good = LastEdges("a", 166, covers.getValue("red")).encode()
        // "1" at the start is the line an older version wrote.
        val broken = listOf(null, "", "a", good.dropLast(2), "1" + good.drop(1), good.replace("false", "no"), good.replace(" 166 ", " x "))
        for (line in broken) assertNull(line, LastEdges.decode(line))
    }
}

/** The background as a picture: the same colors as it was worked out in. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverEdgesPictureTest {
    @Test
    fun thePictureHasTheWorkedOutColors() {
        val edges = coverEdges(picture(96, 96) { _, _ -> 0x87CEEB }, 96, 96, 1f)
        val picture = meltPicture(edges, ART_END, TITLE_TOP, 0f).picture
        assertNotNull(picture)
        assertEquals(Bitmap.Config.RGBA_F16, picture.config)
        val px = meltPixels(edges, ART_END, TITLE_TOP, 0f).rgb
        for (y in listOf(0, 128, MELT_HEIGHT - 1)) {
            val at = (y * MELT_WIDTH + 12) * 3
            val got = picture.getPixel(12, y)
            assertEquals(px[at] * 255f, (got shr 16 and 0xFF).toFloat(), 2f)
            assertEquals(px[at + 1] * 255f, (got shr 8 and 0xFF).toFloat(), 2f)
            assertEquals(px[at + 2] * 255f, (got and 0xFF).toFloat(), 2f)
        }
    }
}

/** A screen a third the size of a phone's, with the cover's end and the title where they are on it. */
private const val WIDE = 394
private const val TALL = 859
private const val ART = 473
private const val TITLE = 510

/** The cover over its background as they are drawn: does it show anywhere where the one ends? */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverMeltTest {
    private fun cover(at: (x: Float, y: Float) -> Int) = picture(ART, ART) { x, y -> at((x + 0.5f) / ART, (y + 0.5f) / ART) }

    private val stripes = intArrayOf(0xC02020, 0xC08020, 0x80C020, 0x20C080, 0x2080C0, 0x8020C0)

    private val flat = mapOf(
        "white" to cover { _, _ -> 0xF6F4F0 },
        "gray" to cover { _, _ -> 0x808080 },
        "stone" to cover { _, _ -> 0x5F7480 },
        "sky blue" to cover { _, _ -> 0x87CEEB },
    )

    private val detailed = mapOf(
        "split foot" to cover { x, y -> if (y < 0.63f) 0x5A78AA else if (x < 0.5f) 0x19141E else 0xE6BE82 },
        "black foot" to cover { x, y -> if ((x - 0.5f) * (x - 0.5f) + (y - 0.35f) * (y - 0.35f) < 0.09f) 0xE12823 else 0x060606 },
        "stripes" to cover { x, _ -> stripes[(x * 18).toInt() % 6] },
        "towers" to cover { x, y ->
            val tall = (x * 7).toInt()
            if (y < 0.45f + 0.04f * (tall % 3)) {
                0x8FB4BE
            } else if (y > 0.82f && y < 0.9f && x < 0.6f && (x * 40).toInt() % 2 == 0) {
                0xE8F4F8
            } else {
                intArrayOf(0x0A1012, 0x0E6470, 0x1B2A30, 0xB0783C)[tall % 4]
            }
        },
        "panels" to cover { x, y ->
            val bar = (x * 9).toInt()
            if ((y * 8).toInt() % 3 == bar % 3) {
                0x101010
            } else {
                intArrayOf(0xE0207A, 0x20B0C0, 0xF0A020, 0x7030B0)[bar % 4]
            }
        },
        "lettering" to cover { x, y ->
            if (y > 0.77f && y < 0.95f && x > 0.11f && x < 0.89f && (x * 30).toInt() % 2 == 0) {
                0xFFFFFF
            } else if (y > 0.63f && ((x + y * 0.14f) * 20).toInt() % 4 == 0) {
                0xF0F0E6
            } else {
                0x286E8C
            }
        },
    )

    /** Red, green and blue from 0 to 255, of the screen as composed and of its background alone. */
    private class Shot(val whole: Array<FloatArray>, val back: Array<FloatArray>, val shade: FootShade)

    private fun channels(b: Bitmap) = Array(3) { c ->
        FloatArray(WIDE * TALL) { val v = b.getColor(it % WIDE, it / WIDE); (if (c == 0) v.red() else if (c == 1) v.green() else v.blue()) * 255f }
    }

    private fun compose(pixels: IntArray): Shot {
        val edges = coverEdges(pixels, ART, ART, WIDE.toFloat() / ART)
        val melt = meltPicture(edges, ART.toFloat() / TALL, TITLE.toFloat() / TALL, 0f)
        // In half floats, so that rounding to a screen's colors is not taken for a step.
        val screen = Bitmap.createBitmap(WIDE, TALL, Bitmap.Config.RGBA_F16, false, ColorSpace.get(ColorSpace.Named.SRGB))
        val filtered = Paint(Paint.FILTER_BITMAP_FLAG)
        android.graphics.Canvas(screen).drawBitmap(melt.picture, null, RectF(0f, 0f, WIDE.toFloat(), TALL.toFloat()), filtered)
        val back = channels(screen)
        val cover = Bitmap.createBitmap(pixels, ART, ART, Bitmap.Config.ARGB_8888)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(screen.asImageBitmap()), Size(WIDE.toFloat(), TALL.toFloat())) {
            val canvas = drawContext.canvas.nativeCanvas
            val layer = canvas.saveLayer(0f, 0f, WIDE.toFloat(), ART.toFloat(), null)
            canvas.drawBitmap(cover, (WIDE - ART) / 2f, 0f, filtered)
            drawCoverEnds(ART.toFloat(), Color.Transparent, 0f, 1f, melt.shade)
            canvas.restoreToCount(layer)
        }
        return Shot(channels(screen), back, melt.shade)
    }

    private fun linear(v: Float): Float = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

    private fun screen(v: Float): Float = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f

    private fun mirrored(i: Int, n: Int): Int = i.mod(n * 2).let { if (it >= n) n * 2 - 1 - it else it }

    /**
     * The row [y] of the cover blurred in its light as much as the background is there, by the whole bell curve, and
     * darkened as the cover is.
     */
    private fun softRow(pixels: IntArray, shade: FootShade, gray: Boolean, y: Int): Array<FloatArray> {
        val down = floatArrayOf(0.5f, 0.72f, 0.88f, 1f)
        val far = floatArrayOf(0.006f, 0.018f, 0.048f, 0.08f)
        val at = (y + 0.5f) / ART
        var k = 0
        while (k < down.size - 2 && at > down[k + 1]) k++
        val part = ((at - down[k]) / (down[k + 1] - down[k])).coerceIn(0f, 1f)
        val sigma = exp(ln(far[k]) * (1 - part) + ln(far[k + 1]) * part) * WIDE
        val reach = ceil(sigma * 3).toInt()
        val weights = FloatArray(reach * 2 + 1) { exp(-0.5f * (it - reach) * (it - reach) / (sigma * sigma)) }
        val total = weights.sum()
        return Array(3) { c ->
            val column = FloatArray(WIDE) { x ->
                var sum = 0f
                for (j in weights.indices) {
                    // Below the cover it goes on as its last part mirrored.
                    var row = (y + j - reach).let { if (it < 0) -1 - it else it }
                    if (row >= ART) row = ART - 1 - min(row - ART, (ART * 0.07f).toInt())
                    val p = pixels[row * ART + x + (ART - WIDE) / 2]
                    val v = if (gray) 0.299f * (p shr 16 and 255) + 0.587f * (p shr 8 and 255) + 0.114f * (p and 255) else (p shr (16 - 8 * c) and 255).toFloat()
                    sum += weights[j] * linear(v / 255f)
                }
                sum / total
            }
            FloatArray(WIDE) { x ->
                var sum = 0f
                for (j in weights.indices) sum += weights[j] * column[mirrored(x + j - reach, WIDE)]
                screen(sum / total) * (1f - shade.alphaAt(at)) * 255f
            }
        }
    }

    @Test
    fun whereTheCoverDissolvesTheBackgroundIsTheCoverOutOfFocus() {
        for ((name, pixels) in flat + detailed) {
            val shot = compose(pixels)
            var off = 0f
            var apart = 0f
            for (at in floatArrayOf(0.5f, 0.6f, 0.72f, 0.8f, 0.88f, 0.95f)) {
                val y = (ART * at).toInt()
                val soft = softRow(pixels, shot.shade, gray = name == "white" || name == "gray", y = y)
                var sum = 0f
                for (x in 0 until WIDE) for (c in 0..2) {
                    val d = abs(shot.back[c][y * WIDE + x] - soft[c][x])
                    off = maxOf(off, d)
                    sum += d
                }
                apart = maxOf(apart, sum / (WIDE * 3))
            }
            // Hard edges are finer than the small picture: only a cover without any is held to each point.
            if (name in flat) assertTrue("$name: $off of 255 from the blurred cover", off <= 4f)
            assertTrue("$name: $apart of 255 from the blurred cover on the whole", apart <= 4f)
        }
    }

    @Test
    fun nothingStepsBendsOrTurnsItsColorOnTheWayDown() {
        for ((name, pixels) in flat) {
            val shot = compose(pixels)
            val rows = Array(3) { c -> FloatArray(TALL) { y -> var sum = 0f; for (x in 0 until WIDE) sum += shot.whole[c][y * WIDE + x]; sum / WIDE } }
            var step = 0f
            var bend = 0f
            for (c in 0..2) for (y in ART / 4 until TITLE + 60) {
                step = maxOf(step, abs(rows[c][y + 1] - rows[c][y]))
                bend = maxOf(bend, abs(rows[c][y + 8] - 2 * rows[c][y] + rows[c][y - 8]))
            }
            fun saturation(y: Int): Float {
                val most = maxOf(rows[0][y], rows[1][y], rows[2][y])
                return (most - minOf(rows[0][y], rows[1][y], rows[2][y])) / most.coerceAtLeast(1f)
            }
            var turn = 0f
            for (y in ART * 3 / 10 until ART) turn = maxOf(turn, abs(saturation(y) - saturation(ART * 3 / 10)))
            assertTrue("$name: a step of $step", step <= 1f)
            assertTrue("$name: a bend of $bend", bend <= 1.9f)
            assertTrue("$name: its color turns by $turn", turn <= 0.04f)
        }
    }

    @Test
    fun theBackgroundHasNoJointsFromSideToSide() {
        for ((name, pixels) in detailed) {
            val shot = compose(pixels)
            var joint = 0f
            for (c in 0..2) for (y in listOf(TITLE, 560, 600, 700, 800)) for (x in 1 until WIDE - 1) {
                val at = y * WIDE + x
                joint = maxOf(joint, abs(shot.back[c][at + 1] - 2 * shot.back[c][at] + shot.back[c][at - 1]))
            }
            assertTrue("$name: a joint of $joint", joint <= 0.6f)
        }
    }
}
