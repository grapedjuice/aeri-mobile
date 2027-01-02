package io.github.grapedjuice.ytmrs.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.util.Half
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.nio.ShortBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What a full-screen cover's background and shades are drawn from: the cover's colors, as far as it shows. */
@Immutable
data class CoverEdges(
    /** What shows of the cover as [GRID_WIDTH] by [GRID_HEIGHT] colors, row by row. */
    val grid: List<Color>,
    /** The color of the top edge, darkened, for the shade under the top bar. */
    val top: Color,
    /** How light the brightest part under the top bar is, 0 to 1. */
    val topLuma: Float,
    /** The cover's vivid color; a gray when it has none. */
    val vivid: Color,
    /** The foot is nearly black and there is a vivid color to take its place. */
    val darkFoot: Boolean,
    /** The size of the picture itself, black bars cut off. */
    val sourceWidth: Int,
    val sourceHeight: Int,
    /** What shows of the cover, finer than [grid], for the background's picture. Not kept across starts. */
    val fine: FinePicture? = null,
)

/** A picture [width] by [height], its points row by row. */
class FinePicture(val width: Int, val height: Int, val pixels: IntArray)

/** Fine enough for a soft copy of the cover, coarse enough that nothing in it is sharp. */
internal const val GRID_WIDTH = 24
internal const val GRID_HEIGHT = 30

/** The foot is this much of what shows. */
private const val FOOT = 0.15f

/** The top bar lies over this much of what shows, and the top color is read from [TOP_EDGE] of it. */
private const val UNDER_BAR = 0.2f
private const val TOP_EDGE = 0.085f

/** A foot darker than this is nearly black. */
private const val NEARLY_BLACK = 60f / 255f

/** A color is vivid from this strength (of 255), and is the cover's with at least this share of it. */
private const val VIVID = 40f
private const val VIVID_SHARE = 0.012f
private const val HUES = 24

/**
 * The edge colors of the picture in [pixels] (ARGB ints), [w] by [h], as it shows in an art area [crop] wide to 1 tall:
 * cut to that about its middle. [sourceWidth] and [sourceHeight] are the size of the picture [pixels] is a copy of.
 */
fun coverEdges(pixels: IntArray, w: Int, h: Int, crop: Float, sourceWidth: Int = w, sourceHeight: Int = h): CoverEdges {
    val shape = if (crop > 0f && crop.isFinite()) crop else w.toFloat() / h
    val wide = w > h * shape
    val cw = if (wide) (h * shape).roundToInt().coerceIn(1, w) else w
    val ch = if (wide) h else (w / shape).roundToInt().coerceIn(1, h)
    val x0 = (w - cw) / 2
    val y0 = (h - ch) / 2
    val seen = IntArray(cw * ch) { pixels[(y0 + it / cw) * w + x0 + it % cw] }

    val neutral = Palette.fromPixels(seen)?.neutral == true

    /** The middle color of a part of what shows, channel by channel. */
    fun median(left: Int, right: Int, up: Int, down: Int): Color {
        val n = (right - left) * (down - up)
        val channels = Array(3) { IntArray(n) }
        var i = 0
        for (y in up until down) {
            for (x in left until right) {
                val p = seen[y * cw + x]
                channels[0][i] = p shr 16 and 0xFF
                channels[1][i] = p shr 8 and 0xFF
                channels[2][i] = p and 0xFF
                i++
            }
        }
        channels.forEach { it.sort() }
        val c = Color(channels[0][n / 2], channels[1][n / 2], channels[2][n / 2])
        return if (neutral) grayOf(luma(c)) else c
    }

    val footTop = (ch * (1f - FOOT)).toInt().coerceIn(0, ch - 1)
    val foot = median(0, cw, footTop, ch)

    val edge = median(0, cw, 0, (ch * TOP_EDGE).roundToInt().coerceIn(1, ch))
    val (hue, saturation, _) = Palette.hsl(edge)
    val chroma = maxOf(edge.red, edge.green, edge.blue) - minOf(edge.red, edge.green, edge.blue)
    val top = Palette.hslColor(hue, if (chroma > 0.06f) (saturation * 1.5f).coerceIn(0.6f, 1f) else 0f, 0.15f)

    val under = FloatArray(cw * (ch * UNDER_BAR).roundToInt().coerceIn(1, ch)) { luma(Color(seen[it])) }
    under.sort()
    val topLuma = under[(under.size * 9 / 10).coerceAtMost(under.size - 1)].coerceIn(0f, 1f)

    val vivid = vividOf(seen)
    return CoverEdges(
        grid = gridOf(seen, cw, ch, neutral),
        top = Color(top.toArgb()),
        topLuma = topLuma,
        vivid = vivid ?: grayOf(seen.fold(0f) { sum, p -> sum + luma(Color(p)) } / seen.size),
        darkFoot = vivid != null && luma(foot) < NEARLY_BLACK,
        sourceWidth = sourceWidth,
        sourceHeight = sourceHeight,
        fine = fineOf(seen, cw, ch, neutral),
    )
}

/** [pixels], [w] by [h], as [MELT_WIDTH] across; grays for a [neutral] picture. */
private fun fineOf(pixels: IntArray, w: Int, h: Int, neutral: Boolean): FinePicture {
    val high = (MELT_WIDTH.toFloat() * h / w).roundToInt().coerceAtLeast(1)
    val values = averaged(pixels, w, h, MELT_WIDTH, high)
    return FinePicture(MELT_WIDTH, high, IntArray(MELT_WIDTH * high) { at ->
        var c = Color(values[at * 3], values[at * 3 + 1], values[at * 3 + 2])
        if (neutral) c = grayOf(luma(c))
        c.toArgb()
    })
}

/** How much of each of [from] points goes into each of [to] cells laid over them: the first point, then a share of each. */
private fun shares(from: Int, to: Int): List<Pair<Int, FloatArray>> = List(to) { i ->
    val low = i.toFloat() * from / to
    val high = (i + 1f) * from / to
    val first = low.toInt().coerceAtMost(from - 1)
    val last = (ceil(high).toInt() - 1).coerceIn(first, from - 1)
    first to FloatArray(last - first + 1) { (min(first + it + 1f, high) - maxOf(first + it.toFloat(), low)) / (high - low) }
}

/** [pixels], [w] by [h], averaged down (or spread out) to [wide] by [high], as red, green and blue from 0 to 1. */
private fun averaged(pixels: IntArray, w: Int, h: Int, wide: Int, high: Int): FloatArray {
    val across = shares(w, wide)
    val down = shares(h, high)
    val out = FloatArray(wide * high * 3)
    for (cell in 0 until wide * high) {
        val (x0, xs) = across[cell % wide]
        val (y0, ys) = down[cell / wide]
        var r = 0f
        var g = 0f
        var b = 0f
        for (j in ys.indices) {
            for (i in xs.indices) {
                val p = pixels[(y0 + j) * w + x0 + i]
                val k = xs[i] * ys[j] / 255f
                r += (p shr 16 and 0xFF) * k
                g += (p shr 8 and 0xFF) * k
                b += (p and 0xFF) * k
            }
        }
        out[cell * 3] = r.coerceIn(0f, 1f)
        out[cell * 3 + 1] = g.coerceIn(0f, 1f)
        out[cell * 3 + 2] = b.coerceIn(0f, 1f)
    }
    return out
}

/** [pixels] as the grid; grays for a [neutral] picture. */
private fun gridOf(pixels: IntArray, w: Int, h: Int, neutral: Boolean): List<Color> {
    val values = averaged(pixels, w, h, GRID_WIDTH, GRID_HEIGHT)
    return List(GRID_WIDTH * GRID_HEIGHT) {
        val c = Color(values[it * 3], values[it * 3 + 1], values[it * 3 + 2])
        if (neutral) grayOf(luma(c)) else c
    }
}

/** The strong color that has a real share of [pixels]; null when none has. */
private fun vividOf(pixels: IntArray): Color? {
    val strength = FloatArray(pixels.size)
    val bucket = IntArray(pixels.size)
    val weight = FloatArray(HUES)
    for (i in pixels.indices) {
        val c = Color(pixels[i])
        val most = maxOf(c.red, c.green, c.blue)
        val key = (most - minOf(c.red, c.green, c.blue)) * 255f * sqrt(most)
        if (key <= VIVID) continue
        strength[i] = key
        bucket[i] = (Palette.hsl(c).first / 360f * HUES).toInt().coerceIn(0, HUES - 1)
        weight[bucket[i]] += key
    }
    // Neighboring buckets are one color, so score each with its neighbors.
    val score = FloatArray(HUES) { weight[it] + 0.5f * (weight[(it + 1) % HUES] + weight[(it + HUES - 1) % HUES]) }
    val best = score.indices.maxByOrNull { score[it] } ?: return null
    val members = pixels.indices.filter {
        val away = abs(bucket[it] - best)
        strength[it] > 0f && min(away, HUES - away) <= 1
    }
    if (members.isEmpty() || members.size < pixels.size * VIVID_SHARE) return null
    // The stronger half of them, so soft edges don't dull it.
    val strong = members.sortedByDescending { strength[it] }.take((members.size + 1) / 2)
    var r = 0f
    var g = 0f
    var b = 0f
    for (i in strong) {
        val c = Color(pixels[i])
        r += c.red
        g += c.green
        b += c.blue
    }
    return Color(Color(r / strong.size, g / strong.size, b / strong.size).toArgb())
}

private fun luma(c: Color): Float = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue

private fun grayOf(l: Float): Color = l.coerceIn(0f, 1f).let { Color(Color(it, it, it).toArgb()) }

/** The top shade's color at the very top of the screen, its strength with it: more of it the lighter the cover is there. */
fun topShade(edges: CoverEdges, dim: Float): Color {
    val strength = along(edges.topLuma, floatArrayOf(0.3f, 0.6f, 0.82f, 0.96f), floatArrayOf(0.30f, 0.45f, 0.48f, 0.56f))
    return edges.top.copy(alpha = 1f - (1f - strength) * (1f - dim.coerceIn(0f, 1f)))
}

/** [ys] at [x], straight between the points at [xs] (rising) and flat past the ends. */
private fun along(x: Float, xs: FloatArray, ys: FloatArray): Float {
    if (x <= xs[0]) return ys[0]
    for (i in 1 until xs.size) {
        if (x <= xs[i]) return ys[i - 1] + (ys[i] - ys[i - 1]) * (x - xs[i - 1]) / (xs[i] - xs[i - 1])
    }
    return ys[ys.size - 1]
}

internal const val MELT_WIDTH = 148
internal const val MELT_HEIGHT = 322

/** How far the background is out of focus, as parts of its width, sharpest first. */
private val LEVELS = floatArrayOf(0.006f, 0.015f, 0.03f, 0.06f, 0.12f, 0.25f)

/** Where down the screen it is how far out of focus, in parts of the art area's height. */
private val FOCUS_AT = floatArrayOf(0.5f, 0.72f, 0.88f, 1f, 1.15f, 1.4f)
private val FOCUS = floatArrayOf(0.006f, 0.018f, 0.048f, 0.08f, 0.14f, 0.25f)

/** Under a moving cover it is never sharp, or what moves would stand there a second time. */
private val MOVING_FOCUS_AT = floatArrayOf(0.5f, 1f, 1.2f, 1.45f)
private val MOVING_FOCUS = floatArrayOf(0.06f, 0.09f, 0.16f, 0.25f)
private const val MOVING_DISSOLVE_PART = 0.55f

/** Below the cover it goes on as its last part mirrored, this much of it, and then as the row that reaches. */
private const val MIRRORED = 0.07f

/** The even darkening starts this far down the cover, and is all there this far under the title's top. */
private const val SHADE_FROM = 0.42f
private const val SHADE_PAST_TITLE = 0.016f

/** The least of that darkening, and of the one more that only the background below the title gets. */
private const val SHADE_LEAST = 0.15f
private const val BELOW_LEAST = 0.45f

/** Below the cover the color comes back to the foot's, over this much of the screen, and at most this many times over. */
private const val COLOR_OVER = 0.25f
private const val COLOR_MOST = 2f

/** The text over the background: the title's white, the times' quieter one, and how far under the title the times are. */
private const val TITLE_ALPHA = 0.78f
private const val TIMES_ALPHA = 0.62f
private const val TIMES_BELOW = 0.12f

/** A little over 4.5 to 1, so rounding to a screen's colors doesn't take it under. */
private const val LEAST_CONTRAST = 4.55

private fun linear(v: Float): Double = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

private fun light(r: Float, g: Float, b: Float): Double = 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)

/** White at [alpha] on that color, to 1. */
private fun contrastOn(r: Float, g: Float, b: Float, alpha: Float): Double {
    fun over(v: Float) = alpha + v * (1f - alpha)
    return (light(over(r), over(g), over(b)) + 0.05) / (light(r, g, b) + 0.05)
}

private fun smoother(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * x * (x * (x * 6 - 15) + 10)
}

private fun smoothstep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3 - 2 * x)
}

/**
 * The even darkening of a cover's lower part and the background alike, and where the cover dissolves. [from] and [to]
 * are parts of the art area's height: nothing above [from], e to the [strength] darker from [to] on. The cover
 * dissolves over the last [dissolve] of the area.
 */
@Immutable
data class FootShade(val strength: Float, val from: Float, val to: Float, val dissolve: Float = DISSOLVE_PART) {
    /** The alpha of black that does it, [down] the art area. */
    fun alphaAt(down: Float): Float = if (strength <= 0f) 0f else 1f - exp(-strength * smoothstep((down - from) / (to - from)))

    companion object {
        val None = FootShade(0f, 0f, 1f)
    }
}

/** [values], rows of [width], blurred by [sigma] along the rows and down them, mirrored at the ends. */
private fun blurred(values: FloatArray, width: Int, sigma: Float): FloatArray {
    val height = values.size / width
    val out = values.copyOf()
    val passes = if (sigma <= 2.5f) 1 else 3
    // Three averages in a row are as good as the bell curve where it is wide, and cost the same at any width.
    var short = sqrt(12f * sigma * sigma / passes + 1f).toInt()
    if (short % 2 == 0) short -= 1
    val shorter = if (passes == 1) 0 else {
        ((12f * sigma * sigma - passes * short * short - 4f * passes * short - 3f * passes) / (-4f * short - 4f)).roundToInt()
    }
    val bell = if (passes > 1) null else {
        val reach = ceil(sigma * 3).toInt()
        FloatArray(reach * 2 + 1) { exp(-0.5f * ((it - reach) / sigma).pow(2)) }.also { w -> val sum = w.sum(); for (i in w.indices) w[i] /= sum }
    }
    // A line with what it mirrors at both ends written out, so that the sums need not look where they are.
    val pad = if (bell != null) bell.size / 2 else (short + 2) / 2 + 1
    val line = FloatArray(maxOf(width, height) + pad * 2)
    fun run(start: Int, step: Int, n: Int) {
        for (pass in 0 until passes) {
            for (i in 0 until n) line[pad + i] = out[start + i * step]
            for (i in 1..pad) {
                var low = (-i).mod(n * 2)
                if (low >= n) low = n * 2 - 1 - low
                var high = (n - 1 + i).mod(n * 2)
                if (high >= n) high = n * 2 - 1 - high
                line[pad - i] = out[start + low * step]
                line[pad + n - 1 + i] = out[start + high * step]
            }
            if (bell != null) {
                for (i in 0 until n) {
                    var sum = 0f
                    for (j in bell.indices) sum += bell[j] * line[i + j]
                    out[start + i * step] = sum
                }
            } else {
                val reach = (if (pass < shorter) short else short + 2) / 2
                val share = 1f / (reach * 2 + 1)
                var sum = 0f
                for (i in pad - reach..pad + reach) sum += line[i]
                for (i in 0 until n) {
                    out[start + i * step] = sum * share
                    sum += line[pad + i + reach + 1] - line[pad + i - reach]
                }
            }
        }
    }
    for (y in 0 until height) run(y * width, 1, width)
    for (x in 0 until width) run(x, width, height)
    return out
}

/** Where [at], 0 to 1 over [n] cells, is read from with a cubic B-spline: four cells and their shares, mirrored ends. */
private fun spline(at: Float, n: Int, cells: IntArray, shares: FloatArray) {
    val p = at * n - 0.5f
    val i = floor(p).toInt()
    val f = p - i
    shares[0] = (1 - f) * (1 - f) * (1 - f) / 6
    shares[1] = (3 * f * f * f - 6 * f * f + 4) / 6
    shares[2] = (-3 * f * f * f + 3 * f * f + 3 * f + 1) / 6
    shares[3] = f * f * f / 6
    for (k in 0 until 4) {
        var c = (i + k - 1).mod(n * 2)
        if (c >= n) c = n * 2 - 1 - c
        cells[k] = c
    }
}

/** The background's colors and the darkening that the cover gets with them. */
internal class MeltColors(val rgb: FloatArray, val shade: FootShade)

/** The cover as [MELT_WIDTH] across, or a smooth copy of its grid where only that is known. */
private fun sourceOf(edges: CoverEdges, high: Int): FinePicture {
    edges.fine?.let { return it }
    val cells = IntArray(4)
    val shares = FloatArray(4)
    val rows = Array(high) { j ->
        spline((j + 0.5f) / high, GRID_HEIGHT, cells, shares)
        FloatArray(GRID_WIDTH * 3) { at ->
            var sum = 0f
            for (k in 0 until 4) {
                val p = edges.grid[cells[k] * GRID_WIDTH + at / 3]
                sum += shares[k] * if (at % 3 == 0) p.red else if (at % 3 == 1) p.green else p.blue
            }
            sum
        }
    }
    val pixels = IntArray(MELT_WIDTH * high)
    for (i in 0 until MELT_WIDTH) {
        spline((i + 0.5f) / MELT_WIDTH, GRID_WIDTH, cells, shares)
        for (j in 0 until high) {
            fun channel(c: Int): Float {
                var sum = 0f
                for (k in 0 until 4) sum += shares[k] * rows[j][cells[k] * 3 + c]
                return sum.coerceIn(0f, 1f)
            }
            pixels[j * MELT_WIDTH + i] = Color(channel(0), channel(1), channel(2)).toArgb()
        }
    }
    return FinePicture(MELT_WIDTH, high, pixels)
}

/** How much color there is in [count] points of [rgb] from [start]: their strongest channel less their weakest, over all. */
private fun colorIn(rgb: FloatArray, start: Int, count: Int): Float {
    var apart = 0f
    var most = 0f
    for (p in start until start + count) {
        val r = rgb[p * 3]
        val g = rgb[p * 3 + 1]
        val b = rgb[p * 3 + 2]
        apart += maxOf(r, g, b) - minOf(r, g, b)
        most += maxOf(r, g, b)
    }
    return if (most <= 0f) 0f else apart / most
}

/**
 * The background's colors, [MELT_WIDTH] by [MELT_HEIGHT] over the whole screen, as red, green and blue from 0 to 1, row
 * by row. Over the art area they are the cover itself, where it is, a little out of focus. Further down it is ever more
 * out of focus, and below the cover it goes on as the cover's foot. [artEnd] and [titleTop] are where the cover ends and
 * the title begins, as parts of the screen's height; [dim] is how much "Dim bright covers" takes off; [moving] is for a
 * cover that moves.
 */
internal fun meltPixels(edges: CoverEdges, artEnd: Float, titleTop: Float, dim: Float, moving: Boolean = false): MeltColors {
    val art = (artEnd * MELT_HEIGHT).coerceAtLeast(1f)
    val source = sourceOf(edges, art.roundToInt().coerceAtLeast(1))
    // The cover and what goes on under it, in linear light, as light mixes.
    val light = Array(3) { FloatArray(MELT_WIDTH * MELT_HEIGHT) }
    for (j in 0 until MELT_HEIGHT) {
        var down = (j + 0.5f) / art
        if (down > 1f) down = 1f - min(down - 1f, MIRRORED)
        val at = (down * source.height - 0.5f).coerceIn(0f, source.height - 1f)
        val above = at.toInt()
        val part = at - above
        val below = min(above + 1, source.height - 1)
        for (i in 0 until MELT_WIDTH) {
            val a = source.pixels[above * MELT_WIDTH + i]
            val b = source.pixels[below * MELT_WIDTH + i]
            for (c in 0 until 3) {
                val shift = 16 - 8 * c
                light[c][j * MELT_WIDTH + i] = LIGHT[a shr shift and 0xFF] * (1 - part) + LIGHT[b shr shift and 0xFF] * part
            }
        }
    }

    val focusAt = if (moving) MOVING_FOCUS_AT else FOCUS_AT
    val focus = if (moving) MOVING_FOCUS else FOCUS
    val levels = FloatArray(MELT_HEIGHT) { j ->
        // Which of the levels a row has, between two of them by the logarithm of how far out of focus they are.
        val wanted = exp(along((j + 0.5f) / art, focusAt, FloatArray(focus.size) { ln(focus[it]) }))
        var level = 0
        while (level < LEVELS.size - 2 && wanted > LEVELS[level + 1]) level++
        level + (ln(wanted / LEVELS[level]) / ln(LEVELS[level + 1] / LEVELS[level])).coerceIn(0f, 1f)
    }
    val out = FloatArray(MELT_WIDTH * MELT_HEIGHT * 3)
    for (c in 0 until 3) {
        var soft = light[c]
        var sigma = 0f
        for (level in LEVELS.indices) {
            val next = LEVELS[level] * MELT_WIDTH
            // Each is the one before blurred a little more, up to what it takes in all.
            soft = blurred(soft, MELT_WIDTH, sqrt(next * next - sigma * sigma))
            sigma = next
            for (j in 0 until MELT_HEIGHT) {
                val share = 1f - abs(levels[j] - level)
                if (share <= 0f) continue
                for (p in j * MELT_WIDTH until (j + 1) * MELT_WIDTH) out[p * 3 + c] += share * soft[p]
            }
        }
    }
    for (i in out.indices) out[i] = SCREEN[(out[i] * (SCREEN.size - 1)).roundToInt().coerceIn(0, SCREEN.size - 1)]

    // Blurred so far, much of a cover turns gray: below it, slowly, there is about as much color again as at its foot.
    val footRows = (source.height * FOOT).toInt().coerceAtLeast(1)
    val own = FloatArray(MELT_WIDTH * footRows * 3) {
        val p = source.pixels[(source.height - footRows) * MELT_WIDTH + it / 3]
        (p shr (16 - 8 * (it % 3)) and 0xFF) / 255f
    }
    val footColor = colorIn(own, 0, MELT_WIDTH * footRows)
    for (j in 0 until MELT_HEIGHT) {
        val rise = smoother(((j + 0.5f) / MELT_HEIGHT - artEnd) / COLOR_OVER)
        if (rise <= 0f) continue
        val here = colorIn(out, j * MELT_WIDTH, MELT_WIDTH)
        if (here <= 0.002f) continue
        val richer = 1f + ((footColor / here).coerceIn(1f, COLOR_MOST) - 1f) * rise
        for (p in j * MELT_WIDTH until (j + 1) * MELT_WIDTH) {
            val at = p * 3
            val gray = 0.299f * out[at] + 0.587f * out[at + 1] + 0.114f * out[at + 2]
            for (c in 0 until 3) out[at + c] = (gray + (out[at + c] - gray) * richer).coerceIn(0f, 1f)
        }
    }

    // One even darkening over cover and background, and a second one that only the background below the title has.
    val from = SHADE_FROM * artEnd
    val to = titleTop + SHADE_PAST_TITLE
    fun first(y: Float) = smoothstep((y - from) / (to - from))
    fun second(y: Float) = smoothstep((y - titleTop) / (1f - titleTop).coerceAtLeast(0.01f))
    var strength = SHADE_LEAST

    // Drawn stretched, a row shows as far as the next one, so what holds for the text starts a row early.
    val early = 1.5f / MELT_HEIGHT
    // Where the text needs more, the whole darkening is that much stronger, so that it has no bend.
    for (j in 0 until MELT_HEIGHT) {
        val y = (j + 0.5f) / MELT_HEIGHT
        if (y < titleTop - early) continue
        val alpha = if (y >= titleTop + TIMES_BELOW - early) TIMES_ALPHA else TITLE_ALPHA
        val share = first(y).coerceAtLeast(0.1f)
        for (i in 0 until MELT_WIDTH) {
            val at = (j * MELT_WIDTH + i) * 3
            fun fits(s: Float): Boolean {
                val k = exp(-s * share - BELOW_LEAST * second(y))
                return contrastOn(out[at] * k, out[at + 1] * k, out[at + 2] * k, alpha) >= LEAST_CONTRAST
            }
            if (fits(strength)) continue
            var low = strength
            var high = strength + 20f
            repeat(16) {
                val middle = (low + high) / 2
                if (fits(middle)) high = middle else low = middle
            }
            strength = high
        }
    }

    strength -= ln((1f - dim).coerceIn(0.05f, 1f))

    // A nearly black foot stays black where the cover ends; further down the vivid color glows in, weakly.
    val glow = if (edges.darkFoot) {
        val (hue, saturation, _) = Palette.hsl(edges.vivid)
        Palette.hslColor(hue, maxOf(saturation, 0.7f), 0.2f * (1f - dim.coerceIn(0f, 1f)))
    } else {
        null
    }
    for (j in 0 until MELT_HEIGHT) {
        val y = (j + 0.5f) / MELT_HEIGHT
        val k = exp(-strength * first(y) - BELOW_LEAST * second(y))
        val rise = 0.6f * smoother((y - artEnd) / 0.28f)
        for (i in 0 until MELT_WIDTH) {
            val at = (j * MELT_WIDTH + i) * 3
            for (c in 0 until 3) out[at + c] *= k
            if (glow != null) {
                // The middle a touch more than the sides.
                val w = rise * (0.7f + 0.3f * exp(-(((i + 0.5f) / MELT_WIDTH - 0.55f) / 0.45f).pow(2)))
                out[at] += (glow.red - out[at]) * w
                out[at + 1] += (glow.green - out[at + 1]) * w
                out[at + 2] += (glow.blue - out[at + 2]) * w
            }
        }
    }
    val dissolve = if (moving) MOVING_DISSOLVE_PART else DISSOLVE_PART
    return MeltColors(out, FootShade(strength, SHADE_FROM, to / artEnd, dissolve))
}

/** A screen's color, of 255, as a light level from 0 to 1, and back again in fine steps: looked up, not worked out. */
private val LIGHT by lazy { FloatArray(256) { linear(it / 255f).toFloat() } }
private val SCREEN by lazy {
    FloatArray(16384) {
        val v = it / 16383f
        if (v <= 0.0031308f) v * 12.92f else (1.055f * v.pow(1f / 2.4f) - 0.055f).coerceAtMost(1f)
    }
}

/** The background of the whole screen as a small picture, to be drawn stretched with filtering, and the cover's shade. */
class Melt(val picture: Bitmap, val shade: FootShade)

/** See [meltPixels]. */
// The half floats go straight into the buffer, as the bits they are.
@SuppressLint("HalfFloat")
fun meltPicture(edges: CoverEdges, artEnd: Float, titleTop: Float, dim: Float, moving: Boolean = false): Melt {
    val colors = meltPixels(edges, artEnd, titleTop, dim, moving)
    val rgb = colors.rgb
    // Half floats, so the slow darkening has no steps in it.
    val bitmap = Bitmap.createBitmap(MELT_WIDTH, MELT_HEIGHT, Bitmap.Config.RGBA_F16)
    // Some Android versions keep such a picture in linear light.
    val space = bitmap.colorSpace
    val straight = space == ColorSpace.get(ColorSpace.Named.LINEAR_EXTENDED_SRGB) || space == ColorSpace.get(ColorSpace.Named.LINEAR_SRGB)
    val one = Half.toHalf(1f)
    val halves = ShortArray(MELT_WIDTH * MELT_HEIGHT * 4)
    for (p in 0 until MELT_WIDTH * MELT_HEIGHT) {
        for (c in 0 until 3) {
            val v = rgb[p * 3 + c]
            halves[p * 4 + c] = Half.toHalf(if (straight) linear(v).toFloat() else v)
        }
        halves[p * 4 + 3] = one
    }
    bitmap.copyPixelsFromBuffer(ShortBuffer.wrap(halves))
    return Melt(bitmap, colors.shade)
}

/** The cover that played last and its edge colors, as kept on the disk for the next start. */
internal data class LastEdges(val cover: String, val crop: Int, val edges: CoverEdges) {
    /** As one line, the cover last, as it may have anything in it. */
    fun encode(): String = with(edges) {
        "2 ${grid.joinToString("") { (it.toArgb() and 0xFFFFFF).toString(16).padStart(6, '0') }} ${top.toArgb()} $topLuma ${vivid.toArgb()} $darkFoot $sourceWidth $sourceHeight $crop $cover"
    }

    companion object {
        /** What [encode] wrote; null for anything else. */
        fun decode(line: String?): LastEdges? {
            val parts = line?.split(' ', limit = 10)?.takeIf { it.size == 10 && it[0] == "2" } ?: return null
            val colors = parts[1].takeIf { it.length == GRID_WIDTH * GRID_HEIGHT * 6 } ?: return null
            val grid = List(GRID_WIDTH * GRID_HEIGHT) {
                val rgb = colors.substring(it * 6, it * 6 + 6).toIntOrNull(16)?.takeIf { v -> v >= 0 } ?: return null
                Color(rgb or (0xFF shl 24))
            }
            val top = parts[2].toIntOrNull() ?: return null
            val topLuma = parts[3].toFloatOrNull()?.takeIf { it in 0f..1f } ?: return null
            val vivid = parts[4].toIntOrNull() ?: return null
            val darkFoot = parts[5].toBooleanStrictOrNull() ?: return null
            val width = parts[6].toIntOrNull()?.takeIf { it > 0 } ?: return null
            val height = parts[7].toIntOrNull()?.takeIf { it > 0 } ?: return null
            val crop = parts[8].toIntOrNull()?.takeIf { it > 0 } ?: return null
            if (parts[9].isBlank()) return null
            return LastEdges(parts[9], crop, CoverEdges(grid, Color(top), topLuma, Color(vivid), darkFoot, width, height))
        }
    }
}

/** The edge colors of the covers used last, by cover and crop, with the last played one's kept across starts. */
object CoverEdgeCache {
    private const val MOST = 32

    /** The fine picture is kept for this many of them, the ones used last: it is most of what an entry weighs. */
    private const val MOST_FINE = 6
    private const val FILE = "last_cover"
    private const val KEY = "edges"

    /** A picture is read at its own size up to this, so its real size is known, and then copied down to [SMALL]. */
    private const val MOST_SIDE = 2048
    private const val SMALL = 180

    private val kept = object : LinkedHashMap<Pair<String, Int>, CoverEdges>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Int>, CoverEdges>?): Boolean = size > MOST
    }
    private val loading = HashMap<Pair<String, Int>, Deferred<CoverEdges?>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // The cover that played last, which other covers can't push out.
    private var pinned: LastEdges? = null

    @Volatile
    private var restored = false

    /** Crops this close are one, so a layout's rounding doesn't load a cover again. */
    private fun key(url: String, crop: Float) = url to (crop * 200).roundToInt()

    /** The colors of [url] cut to [crop], if they are known now. */
    fun peek(url: String, crop: Float): CoverEdges? {
        val key = key(url, crop)
        return synchronized(kept) { kept[key] ?: pinned?.takeIf { it.cover == key.first && it.crop == key.second }?.edges }
    }

    /** Reads the last cover's colors off the disk, once, so [peek] has them in the first frame. Not for the main thread. */
    fun restore(context: Context) {
        if (restored) return
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val saved = LastEdges.decode(try { prefs.getString(KEY, null) } catch (_: ClassCastException) { null })
        synchronized(kept) {
            if (pinned == null) pinned = saved
            restored = true
        }
    }

    /** Keeps [url]'s colors, the playing cover's, for the next start. */
    fun keep(context: Context, url: String, crop: Float, edges: CoverEdges) {
        val last = LastEdges(url, key(url, crop).second, edges)
        synchronized(kept) {
            if (pinned == last) return
            pinned = last
        }
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit { putString(KEY, last.encode()) }
    }

    /** The colors of [url] cut to [crop]; null when the cover can't be had now. */
    suspend fun load(context: Context, url: String, crop: Float): CoverEdges? {
        // What was kept from the last start has no fine picture: the cover is read again for that.
        peek(url, crop)?.takeIf { it.fine != null }?.let { return it }
        if (!restored) {
            withContext(Dispatchers.IO) { restore(context) }
        }
        val app = context.applicationContext
        val key = key(url, crop)
        val job = synchronized(loading) {
            loading[key] ?: scope.async(start = CoroutineStart.LAZY) {
                try {
                    read(app, url, crop)?.also {
                        synchronized(kept) {
                            kept[key] = it
                            // Oldest used first; writing to an entry here is not a use of it.
                            var older = kept.size - MOST_FINE
                            for (entry in kept.entries) {
                                if (older-- <= 0) break
                                if (entry.value.fine != null) entry.setValue(entry.value.copy(fine = null))
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } finally {
                    synchronized(loading) { loading.remove(key) }
                }
            }.also { loading[key] = it }
        }
        return job.await()
    }

    private suspend fun read(context: Context, url: String, crop: Float): CoverEdges? {
        // Through the app's loader, so a video thumbnail has its other sizes to fall back to and its black bars cut.
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(MOST_SIDE)
            .precision(Precision.INEXACT)
            .allowHardware(false)
            // It is large and only read once.
            .memoryCachePolicy(CachePolicy.DISABLED)
            .build()
        val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
        return withContext(Dispatchers.Default) {
            val full = result.image.toBitmap()
            var small = full
            // Halved step by step, so every point of the large one counts.
            while (minOf(small.width, small.height) >= SMALL * 2) {
                small = Bitmap.createScaledBitmap(small, small.width / 2, small.height / 2, true)
            }
            val scale = SMALL.toFloat() / minOf(small.width, small.height)
            if (scale < 1f) {
                small = Bitmap.createScaledBitmap(
                    small, (small.width * scale).roundToInt().coerceAtLeast(1), (small.height * scale).roundToInt().coerceAtLeast(1), true,
                )
            }
            // The screen shows the middle square of the picture and cuts that to the art area, so the colors do too.
            val side = minOf(small.width, small.height)
            val pixels = IntArray(side * side)
            small.getPixels(pixels, 0, side, (small.width - side) / 2, (small.height - side) / 2, side, side)
            coverEdges(pixels, side, side, crop, full.width, full.height)
        }
    }
}
