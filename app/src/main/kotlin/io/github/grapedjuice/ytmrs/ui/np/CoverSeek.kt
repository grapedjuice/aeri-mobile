package io.github.grapedjuice.ytmrs.ui.np

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.CoverSwipe
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Sheet
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.leftToRight
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.delay
import kotlin.math.abs

/** How long the cover seek overlay stays visible after the last tap, and how long a tap on the same side adds to it. */
private const val BURST_HIDE_MS = 750L
private const val BURST_CONT_MS = 650L

/** Which side of a cover [width] wide a tap at [x] is on: -1 left (back), 1 right (ahead), 0 when empty. */
internal fun coverTapDir(x: Float, width: Float): Int {
    if (width <= 0f) return 0
    return if (x < width / 2f) -1 else 1
}

/**
 * Recognizes a double-tap on the left or right half of the cover, and lets further quick taps
 * on the same side keep adding to that seek burst. Resets when the playing song changes.
 */
internal class CoverTapTracker(
    private val minGapMs: Long = 40L,
    private val maxGapMs: Long = 300L,
    private val burstGapMs: Long = BURST_CONT_MS,
) {
    private var lastUpMs: Long? = null
    private var lastDir = 0
    private var bursting = false
    private var lastSong: String? = null

    /**
     * Handles a completed tap at [x] on a box [width] wide, pressed at [downMs] and lifted at [upMs].
     * [burstActive] says whether the seek overlay is still up from the previous seek, and [song] is
     * the current media ID so a song change starts fresh.
     * Returns the seek direction (-1 or 1) when a seek should happen, or 0 for a first tap.
     */
    fun onTap(
        x: Float,
        width: Float,
        downMs: Long,
        upMs: Long,
        burstActive: Boolean,
        song: String? = lastSong,
    ): Int {
        if (song != lastSong) reset()
        val dir = coverTapDir(x, width)
        if (dir == 0) {
            reset()
            return 0
        }
        val previous = lastUpMs
        val gap = if (previous != null) downMs - previous else Long.MAX_VALUE
        val hit = when {
            bursting && burstActive && dir == lastDir && gap in minGapMs..burstGapMs -> true
            lastDir == dir && gap in minGapMs..maxGapMs -> true
            else -> false
        }
        lastUpMs = upMs
        lastDir = dir
        bursting = hit
        lastSong = song
        return if (hit) dir else 0
    }

    fun reset() {
        lastUpMs = null
        lastDir = 0
        bursting = false
        lastSong = null
    }
}

/**
 * Double-tapping the left or right side of the Now Playing cover: jumps by the chosen step,
 * holds the seek bar at the new place ([hold]), and drives the cover's overlay. In a jam, a
 * guest with control sends one seek at the end of a burst so everyone hears only the final jump.
 */
@Stable
internal class CoverSeekState(
    private val canSeek: () -> Boolean,
    private val positionMs: () -> Long,
    private val seekTo: (Long) -> Unit,
    private val hold: SeekHold,
    private val isGuest: () -> Boolean = { false },
) {
    constructor(player: PlayerController, hold: SeekHold) : this(
        canSeek = { player.takesSeeks },
        positionMs = player::positionMs,
        seekTo = player::seekTo,
        hold = hold,
        isGuest = { player.jam.state.value.guest },
    )

    /** Direction of the current or fading overlay: -1 back, 1 ahead, 0 none. */
    var dir by mutableIntStateOf(0)
        private set

    /** Total seconds jumped in this burst (negative when back). */
    var secs by mutableIntStateOf(0)
        private set

    /** Whether the overlay is actively shown; false lets it fade out. */
    var active by mutableStateOf(false)
        private set

    /** Incremented on each seek tap to reset the hide timer and replay the ripple. */
    var count by mutableIntStateOf(0)
        private set

    /** Last tap point inside the cover, in px. */
    var tapAt by mutableStateOf(Offset.Zero)
        private set

    private var song: String? = null
    private var lastHoldCount = 0
    private var pendingAt: Long? = null
    private var pendingSong: String? = null
    private var pendingHoldCount = 0

    /** Attempts a seek by [stepSecs] in [way] (-1 or 1) at [at]; true when accepted. */
    fun seek(way: Int, stepSecs: Int, state: PlayerState, at: Offset, nowMs: Long? = null): Boolean {
        if (way == 0 || stepSecs <= 0 || state.mediaId == null || state.durationMs <= 0) return false
        if (song != null && state.mediaId != song) clear()
        if (!canSeek()) {
            // A guest who may not control the jam is told so, and nothing moves.
            clear()
            seekTo(positionMs())
            return false
        }
        val from = hold.shown(positionMs(), state.mediaId)
        val to = jumpFrom(from, way, state.durationMs, stepSecs) ?: return false
        val sameBurst = active && dir == way && song == state.mediaId && hold.count == lastHoldCount
        val guest = isGuest()
        hold.letGo(to, state.mediaId, nowMs ?: SystemClock.elapsedRealtime())
        lastHoldCount = hold.count
        if (guest) {
            // Everyone in a jam hears its host seek, so a guest sends one seek at the burst's end.
            pendingAt = to
            pendingSong = state.mediaId
            pendingHoldCount = hold.count
        } else {
            clearPending()
            seekTo(to)
        }
        song = state.mediaId
        dir = way
        secs = if (sameBurst) secs + way * stepSecs else way * stepSecs
        tapAt = at
        active = true
        count++
        return true
    }

    fun finishBurst(songId: String? = song, nowMs: Long? = null) {
        active = false
        commitPending(songId, nowMs)
    }

    /** Hides the overlay for a cover drag while keeping any pending guest seek until the song settles. */
    fun hide() {
        active = false
        dir = 0
        secs = 0
    }

    fun clear(commitForSong: String? = null, nowMs: Long? = null) {
        if (commitForSong != null) commitPending(commitForSong, nowMs) else clearPending()
        active = false
        dir = 0
        secs = 0
        song = null
    }

    private fun commitPending(songId: String?, nowMs: Long?) {
        val at = pendingAt
        val forSong = pendingSong
        val holdCount = pendingHoldCount
        clearPending()
        if (at == null || forSong == null || forSong != songId || hold.count != holdCount) return
        if (!canSeek()) {
            hold.clear()
            seekTo(positionMs())
            return
        }
        hold.letGo(at, forSong, nowMs ?: SystemClock.elapsedRealtime())
        lastHoldCount = hold.count
        seekTo(at)
    }

    private fun clearPending() {
        pendingAt = null
        pendingSong = null
        pendingHoldCount = 0
    }
}

/**
 * Listens for double-taps (and follow-up taps) on the cover slot without consuming drags or
 * single taps, so sideways cover swipes and vertical sheet drags still take hold.
 */
@Composable
internal fun Modifier.coverDoubleTap(
    ui: Ui,
    state: PlayerState,
    swipe: CoverSwipe,
    coverSeek: CoverSeekState,
    stepSecs: Int,
): Modifier {
    val stateNow by rememberUpdatedState(state)
    val stepNow by rememberUpdatedState(stepSecs)
    val mediaIdNow by rememberUpdatedState(state.mediaId)
    val haptics = LocalHapticFeedback.current
    val tracker = remember(ui, swipe, coverSeek) { mutableStateOf<CoverTapTracker?>(null) }
    LaunchedEffect(coverSeek, state.mediaId) {
        tracker.value?.reset()
        coverSeek.clear()
    }
    LaunchedEffect(coverSeek, ui.nowPlayingOpen, ui.lyricsOpen, ui.npAwake) {
        if (!ui.nowPlayingOpen || ui.lyricsOpen || !ui.npAwake) {
            coverSeek.clear(commitForSong = mediaIdNow)
        }
    }
    DisposableEffect(coverSeek) {
        onDispose { coverSeek.clear(commitForSong = mediaIdNow) }
    }
    return pointerInput(ui, swipe, coverSeek) {
        val taps = tracker.value ?: CoverTapTracker(
            minGapMs = viewConfiguration.doubleTapMinTimeMillis,
            maxGapMs = viewConfiguration.doubleTapTimeoutMillis,
        ).also { tracker.value = it }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed || stepNow <= 0 || !canTapCover(ui, swipe)) return@awaitEachGesture
            val downSong = stateNow.mediaId
            val slop = viewConfiguration.touchSlop
            val maxHold = viewConfiguration.longPressTimeoutMillis
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (event.changes.count { it.pressed } > 1) return@awaitEachGesture
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (change.isConsumed || (change.position - down.position).getDistance() > slop) return@awaitEachGesture
                if (!change.pressed) {
                    val song = stateNow.mediaId
                    if (song != downSong || change.uptimeMillis - down.uptimeMillis > maxHold) {
                        taps.reset()
                        return@awaitEachGesture
                    }
                    val way = taps.onTap(
                        x = change.position.x,
                        width = size.width.toFloat(),
                        downMs = down.uptimeMillis,
                        upMs = change.uptimeMillis,
                        burstActive = coverSeek.active,
                        song = song,
                    )
                    if (way != 0 && coverSeek.seek(way, stepNow, stateNow, change.position)) {
                        change.consume()
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    }
                    return@awaitEachGesture
                }
            }
        }
    }
}

private fun canTapCover(ui: Ui, swipe: CoverSwipe): Boolean =
    ui.np.value > 0.97f && !swipe.busy && abs(swipe.x.value) < 1f && ui.lyr.value < 0.05f && ui.sheet == Sheet.None

/**
 * The YouTube Music-style left/right seek overlay drawn inside the cover card.
 */
@Composable
internal fun CoverSeekOverlay(
    coverSeek: CoverSeekState,
    mediaId: String?,
    open: Boolean,
    lyricsOpen: Boolean,
    swiping: Boolean,
    stepSecs: Int,
) {
    val motion = LocalMotion.current
    val mediaIdNow by rememberUpdatedState(mediaId)
    LaunchedEffect(coverSeek.count) {
        if (coverSeek.count == 0) return@LaunchedEffect
        delay(BURST_HIDE_MS)
        coverSeek.finishBurst(mediaIdNow)
    }
    LaunchedEffect(mediaId, open, lyricsOpen, swiping, stepSecs) {
        when {
            !open || lyricsOpen || stepSecs <= 0 -> coverSeek.clear(commitForSong = mediaId)
            swiping -> coverSeek.hide()
        }
    }
    LaunchedEffect(mediaId) { coverSeek.clear() }

    val alpha by animateFloatAsState(
        if (coverSeek.active) 1f else 0f,
        motion.fadeTween(if (coverSeek.active) 110 else 240, EaseOut),
        label = "coverSeekAlpha",
    )
    val dir = coverSeek.dir
    val secs = coverSeek.secs
    if (dir == 0 || secs == 0 || (!coverSeek.active && alpha <= 0.001f)) return

    val ripple = remember { Animatable(1f) }
    val wave = remember { Animatable(1f) }
    LaunchedEffect(coverSeek.count, motion.still) {
        if (coverSeek.count == 0 || motion.still) {
            ripple.snapTo(1f)
            wave.snapTo(1f)
            return@LaunchedEffect
        }
        ripple.snapTo(0f)
        ripple.animateTo(1f, motion.moveTween(420, EaseOut))
    }
    LaunchedEffect(coverSeek.count, motion.still) {
        if (coverSeek.count == 0 || motion.still) return@LaunchedEffect
        wave.snapTo(0f)
        wave.animateTo(1f, motion.moveTween(460, LinearEasing))
    }

    // Physical left/right halves regardless of language direction.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            Modifier.fillMaxSize()
                .clipToBounds()
                .clearAndSetSemantics {}
                .drawBehind {
                    val w = size.width
                    val h = size.height
                    val arc = if (dir < 0) {
                        Rect(-w * 0.50f, -h * 0.25f, w * 0.55f, h * 1.25f)
                    } else {
                        Rect(w * 0.45f, -h * 0.25f, w * 1.50f, h * 1.25f)
                    }
                    val path = Path().apply { addOval(arc) }
                    clipPath(path) {
                        drawRect(Color.Black.copy(alpha = 0.42f * alpha))
                        val r = ripple.value
                        if (r < 1f) {
                            val center = Offset(coverSeek.tapAt.x.coerceIn(0f, w), coverSeek.tapAt.y.coerceIn(0f, h))
                            drawCircle(
                                color = Color.White.copy(alpha = 0.24f * (1f - r) * alpha),
                                radius = lerp(12.dp.toPx(), w * 0.65f, r),
                                center = center,
                            )
                        }
                    }
                },
        ) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    if (dir < 0) SeekSideIndicator(dir = -1, secs = secs, alpha = alpha, wave = wave.value, still = motion.still)
                }
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    if (dir > 0) SeekSideIndicator(dir = 1, secs = secs, alpha = alpha, wave = wave.value, still = motion.still)
                }
            }
        }
    }
}

@Composable
private fun SeekSideIndicator(dir: Int, secs: Int, alpha: Float, wave: Float, still: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(
            Modifier.size(width = 50.dp, height = 20.dp).drawBehind {
                val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val cy = size.height / 2f
                val halfH = 6.dp.toPx()
                val dx = 5.5.dp.toPx()
                val stepX = size.width / 3f
                for (i in 0..2) {
                    val cx = (i + 0.5f) * stepX
                    val order = if (dir > 0) i else 2 - i
                    val a = if (still) {
                        0.95f
                    } else {
                        val center = 0.22f + order * 0.28f
                        (1f - abs(wave - center) / 0.34f).coerceIn(0.32f, 1f)
                    }
                    val path = Path().apply {
                        if (dir < 0) {
                            moveTo(cx + dx * 0.5f, cy - halfH)
                            lineTo(cx - dx * 0.5f, cy)
                            lineTo(cx + dx * 0.5f, cy + halfH)
                        } else {
                            moveTo(cx - dx * 0.5f, cy - halfH)
                            lineTo(cx + dx * 0.5f, cy)
                            lineTo(cx - dx * 0.5f, cy + halfH)
                        }
                    }
                    drawPath(path, color = Color.White.copy(alpha = a * alpha), style = stroke)
                }
            },
        )
        Spacer(Modifier.height(6.dp))
        Text(
            leftToRight(stringResource(if (dir < 0) R.string.jump_back else R.string.jump_ahead, abs(secs))),
            color = Color.White.copy(alpha = alpha),
            style = TextStyle(fontFamily = uiFont, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
    }
}
