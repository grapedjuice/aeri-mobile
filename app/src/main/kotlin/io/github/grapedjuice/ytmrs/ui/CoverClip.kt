package io.github.grapedjuice.ytmrs.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.get
import io.github.grapedjuice.ytmrs.player.CoverLoop
import io.github.grapedjuice.ytmrs.ui.np.FullCover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** A cover that moves: the short clip in [file], whole and on the phone, that goes over the still cover at [artwork]. */
data class ShownClip(val artwork: String?, val file: File)

/** What a clip's screen reports, on the main thread. */
internal interface ClipEvents {
    /** The picture's width by its height. */
    fun sized(ratio: Float)

    /** The first frame shows; [picture] is a small copy of it, null when none could be made. */
    fun first(picture: Bitmap?)

    /** It can't be played. */
    fun failed()

    /** A background may follow the clip: where it can't, nothing is set up for later frames. */
    val follows: Boolean get() = false

    /** Later frames are wanted now, for that background. */
    val following: Boolean get() = false

    /** A later frame, a small copy like the first, while [following]. */
    fun again(picture: Bitmap) {}

    /** How to get the frame that shows now, [width] px across; told once there is one. */
    fun shows(frame: (width: Int) -> Bitmap?) {}
}

/** What plays a clip and draws its frames, stretched to the room it gets. */
internal interface ClipScreen {
    @Composable
    fun Frames(file: File, playing: Boolean, events: ClipEvents)
}

internal val LocalClipScreen = staticCompositionLocalOf<ClipScreen> { VideoScreen }

/**
 * The moving cover, over the still one ([MeltCover]) at [url]: it fades in once its first frame is there, and out
 * when [clip] is no longer the one of that cover. It has one clip at a time, so there are never two
 * decoders: the next one waits until the last has faded out. One that can't be played is left out, and the still cover stays.
 * It is cut to fill its own room, or the [room] around its middle where only that much of it shows.
 *
 * With a full-screen cover ([full]) its background goes by what the clip shows, and takes a new frame now and then
 * while [following].
 */
@Composable
internal fun CoverClip(
    clip: ShownClip?, url: String?, playing: Boolean, modifier: Modifier = Modifier, room: (() -> Size?)? = null,
    full: FullCover? = null, following: () -> Boolean = { false },
) {
    val hidden = LocalHideCovers.current
    var current by remember { mutableStateOf<ShownClip?>(null) }
    var broken by remember { mutableStateOf<ShownClip?>(null) }
    val wanted = clip?.takeIf { !hidden && it.artwork != null && it.artwork == url && it != broken }
    LaunchedEffect(wanted, current) {
        if (current == null) current = wanted
    }
    LaunchedEffect(broken) {
        val gone = broken ?: return@LaunchedEffect
        ClipColors.drop(gone)
        // Nor has it any say in the background from here on.
        if (full?.followed?.clip == gone) full.followed = null
        if (full?.holding?.clip == gone) full.holding = null
    }
    // Taken away and found again, it is another file. Also when it breaks as it fades out.
    LaunchedEffect(clip == null, broken) { if (clip == null) broken = null }
    val shown = current ?: return
    key(shown) {
        FadingClip(
            shown, wanted = shown == wanted, playing = playing, modifier = modifier, room = room, full = full, following = following,
            onFailed = { broken = shown },
            onGone = { current = null },
        )
    }
}

/** One clip from its first frame until it has faded out, which [onGone] tells. */
@Composable
private fun FadingClip(
    clip: ShownClip, wanted: Boolean, playing: Boolean, modifier: Modifier, room: (() -> Size?)?, full: FullCover?, following: () -> Boolean,
    onFailed: () -> Unit, onGone: () -> Unit,
) {
    val context = LocalContext.current
    val motion = LocalMotion.current
    val failedNow by rememberUpdatedState(onFailed)
    val goneNow by rememberUpdatedState(onGone)
    var shape by remember { mutableFloatStateOf(1f) }
    var up by remember { mutableStateOf(false) }
    var firstShot by remember { mutableStateOf<Bitmap?>(null) }
    var lastShot by remember { mutableStateOf<Bitmap?>(null) }
    var frameNow by remember { mutableStateOf<((Int) -> Bitmap?)?>(null) }
    val followingNow by rememberUpdatedState(following)
    val backing by rememberUpdatedState(full != null && wanted)
    val fade = remember { Animatable(0f) }
    val events = remember {
        object : ClipEvents {
            override fun sized(ratio: Float) {
                shape = ratio
            }

            override fun first(picture: Bitmap?) {
                firstShot = picture
                up = true
            }

            override fun failed() = failedNow()

            override val follows: Boolean get() = backing

            override val following: Boolean get() = backing && followingNow()

            override fun again(picture: Bitmap) {
                lastShot = picture
            }

            override fun shows(frame: (width: Int) -> Bitmap?) {
                frameNow = frame
            }
        }
    }
    LaunchedEffect(wanted, up) {
        if (wanted) {
            if (up) {
                fade.animateTo(1f, motion.fadeTween(320))
                full?.faded = clip
            }
        } else {
            if (fade.value > 0f) fade.animateTo(0f, motion.fadeTween(320))
            goneNow()
        }
    }
    // Until it has a frame the still cover is what shows, and the background goes by that.
    DisposableEffect(full, wanted, up) {
        if (wanted && !up) {
            full?.pending = clip
            full?.followed = null
        }
        if (wanted && up) full?.moving = clip
        onDispose {
            if (full?.pending == clip) full.pending = null
            if (full?.moving == clip) full.moving = null
            if (full?.faded == clip) full.faded = null
        }
    }
    // A swipe takes what shows with it, also when the clip is already on its way out.
    DisposableEffect(full, frameNow) {
        val take = if (full == null) null else frameNow?.let { FullCover.Grab(clip, it) }
        if (take != null) full?.grab = take
        onDispose { if (full?.grab === take) full?.grab = null }
    }
    // A later frame goes to the background when it is much another picture than the one that has its say.
    LaunchedEffect(wanted, lastShot) {
        val last = lastShot
        if (full == null || !wanted || last == null) return@LaunchedEffect
        val before = full.followed?.takeIf { it.clip == clip }?.picture ?: firstShot
        val art = full.art
        val same = before != null && withContext(Dispatchers.Default) {
            samePicture(shownPixels(last, art.width / art.height), shownPixels(before, art.width / art.height))
        }
        if (!same) full.followed = FullCover.Followed(clip, last)
    }
    // The app takes the first frame's colors when it is another picture than the still cover.
    LaunchedEffect(wanted, firstShot) {
        val first = firstShot
        if (!wanted || first == null || ClipColors.frame?.clip == clip) return@LaunchedEffect
        val still = coverNow(context, clip.artwork)
        val colors = withContext(Dispatchers.Default) {
            val px = middlePixels(first)
            if (still != null && samePicture(px, middlePixels(still))) null else Palette.fromPixels(px)
        }
        if (colors != null) ClipColors.show(ClipFrame(clip, first, colors))
    }
    Box(
        modifier.graphicsLayer {
            // Never quite 0: a layer at 0 may not be drawn at all, and then the video would never get its surface.
            // Until the first frame it is see-through anyway.
            alpha = fade.value.coerceAtLeast(0.01f)
            this.clip = true
        },
    ) {
        Box(Modifier.fillMaxSize().cropped(room) { shape }, propagateMinConstraints = true) {
            LocalClipScreen.current.Frames(clip.file, playing && up && wanted, events)
        }
    }
}

/** Fills its room with what is [ratio] times as wide as high, around the middle; what sticks out is for the parent to cut. */
private fun Modifier.cropped(room: (() -> Size?)?, ratio: () -> Float): Modifier = layout { m, c ->
    val r = usable(ratio())
    val w = c.maxWidth
    val h = c.maxHeight
    val wide = if (r > 1f) (h * r).roundToInt() else w
    val high = if (r < 1f) (w / r).roundToInt() else h
    val p = m.measure(Constraints.fixed(wide, high))
    layout(w, h) {
        val x = (w - wide) / 2
        val y = (h - high) / 2
        // Less of it shows: it is made smaller by its layer, so the view keeps its size as the player opens and closes.
        if (room == null) p.place(x, y) else p.placeWithLayer(x, y) {
            val shows = room() ?: return@placeWithLayer
            val scale = maxOf(shows.width, shows.height * r) / wide.coerceAtLeast(1)
            scaleX = scale
            scaleY = scale
        }
    }
}

/** A clip's [ratio] as it can be measured with: 1 when it is none, and nothing extreme. */
private fun usable(ratio: Float): Float = if (ratio.isFinite() && ratio > 0f) ratio.coerceIn(0.1f, 10f) else 1f

/** Whether two pictures, as [middlePixels] gives them, are the same but for how they were packed. */
internal fun samePicture(a: IntArray, b: IntArray): Boolean {
    if (a.isEmpty() || a.size != b.size) return false
    var apart = 0L
    for (shift in intArrayOf(16, 8, 0)) {
        for (i in a.indices) apart += abs((a[i] shr shift and 0xFF) - (b[i] shr shift and 0xFF))
    }
    return apart < a.size * 3L * SAME_WITHIN
}

/** What of [frame] shows in an art area [ratio] times as wide as high, its middle, as a small square of points. */
private fun shownPixels(frame: Bitmap, ratio: Float): IntArray {
    val shape = usable(ratio)
    val w = if (frame.width > frame.height * shape) (frame.height * shape).roundToInt().coerceIn(1, frame.width) else frame.width
    val h = if (frame.width > frame.height * shape) frame.height else (frame.width / shape).roundToInt().coerceIn(1, frame.height)
    val shown = Bitmap.createBitmap(frame, (frame.width - w) / 2, (frame.height - h) / 2, w, h)
    val small = Bitmap.createScaledBitmap(shown, CoverBlur.SIDE, CoverBlur.SIDE, true)
    return IntArray(CoverBlur.SIDE * CoverBlur.SIDE).also { small.getPixels(it, 0, CoverBlur.SIDE, 0, 0, CoverBlur.SIDE, CoverBlur.SIDE) }
}

/** How far apart the same picture's channels may be on average, of 255. */
private const val SAME_WITHIN = 10

/** How often a later frame is taken for a background that follows the clip, ms. */
private const val FOLLOW_EVERY = 2_000L

/** How wide the copy of the first frame is, in px, and how many frames it is waited for. */
private const val PICTURE = CoverBlur.SIDE * 2
private const val TRIES = 12

/** Plays the clip as a video. The decoder is there as long as this is composed. */
internal object VideoScreen : ClipScreen {
    @Composable
    override fun Frames(file: File, playing: Boolean, events: ClipEvents) {
        val context = LocalContext.current
        val now by rememberUpdatedState(events)
        key(file) {
            var shape by remember { mutableFloatStateOf(1f) }
            var there by remember { mutableStateOf(false) }
            // Only a view until it is started.
            val loop = remember {
                CoverLoop(
                    context, file,
                    object : CoverLoop.Events {
                        override fun sized(ratio: Float) {
                            shape = ratio
                            now.sized(ratio)
                        }

                        override fun rendered() {
                            there = true
                        }

                        override fun failed() = now.failed()
                    },
                )
            }
            DisposableEffect(loop) {
                loop.start()
                onDispose { loop.release() }
            }
            SideEffect { loop.playing = playing }
            LaunchedEffect(loop, there) {
                if (!there) return@LaunchedEffect
                now.first(firstPicture(loop, usable(shape)))
                now.shows { width -> shownPicture(loop, width, usable(shape)) }
            }
            val follows = now.follows
            LaunchedEffect(loop, there, playing, follows) {
                while (there && playing && follows) {
                    delay(FOLLOW_EVERY)
                    if (now.following) shownPicture(loop, PICTURE, usable(shape))?.let(now::again)
                }
            }
            AndroidView(factory = { loop.view }, modifier = Modifier.fillMaxSize())
        }
    }

    /** The first frame, small. The view has it a frame or two after the player gave it, and is see-through until then. */
    private suspend fun firstPicture(loop: CoverLoop, ratio: Float): Bitmap? {
        repeat(TRIES) {
            withFrameNanos {}
            shownPicture(loop, PICTURE, ratio)?.let { return it }
        }
        return null
    }

    /** The frame the view shows now, whole and [width] across; null while it has none. */
    private fun shownPicture(loop: CoverLoop, width: Int, ratio: Float): Bitmap? =
        loop.picture(width, (width / ratio).roundToInt())?.takeIf { it[it.width / 2, it.height / 2] ushr 24 != 0 }
}
