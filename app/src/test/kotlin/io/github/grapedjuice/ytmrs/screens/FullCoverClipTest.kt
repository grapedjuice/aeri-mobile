package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.ui.ClipColors
import io.github.grapedjuice.ytmrs.ui.ClipEvents
import io.github.grapedjuice.ytmrs.ui.CoverEdgeCache
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.Assert.assertNotNull
import io.github.grapedjuice.ytmrs.ui.middlePixels
import io.github.grapedjuice.ytmrs.ui.samePicture
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.QueueItem
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.MediaItem
import org.junit.Assert.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import io.github.grapedjuice.ytmrs.ui.ClipScreen
import io.github.grapedjuice.ytmrs.ui.LocalClipScreen
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.PlayerCover
import io.github.grapedjuice.ytmrs.ui.ShownClip
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.np.PlayerGeometry
import io.github.grapedjuice.ytmrs.ui.np.PlayerSheet
import io.github.grapedjuice.ytmrs.ui.rememberUi
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import android.os.Looper
import java.io.File
import kotlin.math.roundToInt

private const val PICTURED = "w411dp-h891dp-mdpi"
/** For what is watched frame by frame: every one of them is drawn in software. */
private const val MOVING = "w411dp-h891dp-ldpi"
private const val SKY = "https://covers.invalid/full-clip-sky"

/** The clip: red on the left, green on the right, neither of them in the blue still cover. */
private const val LEFT = 0xFFC02020.toInt()
private const val RIGHT = 0xFF20A030.toInt()

private class StripedScreen : ClipScreen {
    lateinit var events: ClipEvents
    var there = false
    var drawn by mutableStateOf(false)

    @Composable
    override fun Frames(file: File, playing: Boolean, events: ClipEvents) {
        SideEffect {
            this.events = events
            there = true
        }
        ComposeCanvas(Modifier.fillMaxSize()) {
            if (!drawn) return@ComposeCanvas
            drawRect(Color(LEFT), size = Size(size.width / 2f, size.height))
            drawRect(Color(RIGHT), Offset(size.width / 2f, 0f), Size(size.width / 2f, size.height))
        }
    }
}

/** A frame as the video's screen would copy it: whole, 128 across. */
private fun stripes(first: Int = LEFT, second: Int = RIGHT): Bitmap {
    val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint()
    paint.color = first
    canvas.drawRect(0f, 0f, 64f, 128f, paint)
    paint.color = second
    canvas.drawRect(64f, 0f, 128f, 128f, paint)
    return bitmap
}

private fun blue(): Bitmap = Bitmap.createBitmap(1200, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF4A80B0.toInt()) }

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PICTURED)
class FullCoverClipTest : OfflineScreens() {
    private val video = StripedScreen()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private lateinit var ui: Ui
    private lateinit var geo: PlayerGeometry
    private var queue = QueueView()

    @After
    fun forgetClip() {
        ClipColors.frame?.let { ClipColors.drop(it.clip) }
    }

    private fun open(cover: PlayerCover = PlayerCover.Full) {
        app(signedIn = false, downloads = false)
        val pictures = Interceptor { chain -> SuccessResult(blue().asImage(), chain.request, DataSource.MEMORY) }
        val context = ApplicationProvider.getApplicationContext<Context>()
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(context).components { add(pictures) }.build())
        context.getSharedPreferences("look", Context.MODE_PRIVATE).edit().clear().putString("player_cover", cover.name).commit()
        val prefs = savedLook(LookStyle.Aeri)
        val player = PlayerController(context)
        val state = PlayerState(isPlaying = true, playWhenReady = true, artworkUri = SKY, mediaId = "one", title = "Paper Kite Parade", artist = "The Paper Kites Club", durationMs = 297_000)
        screen.mainClock.autoAdvance = false
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        screen.show(LookStyle.Aeri, prefs) {
            CompositionLocalProvider(LocalUi provides rememberUi(model, player), LocalClipScreen provides video, LocalLifecycleOwner provides owner) {
                ui = LocalUi.current
                geo = remember { PlayerGeometry({ ui.np.value }, dropped = { 0f }, away = { 0f }) }
                LaunchedEffect(ui) { ui.np.snapTo(1f) }
                Box(Modifier.fillMaxSize()) { PlayerSheet(ui, state, queue, geo, Modifier, idle = { false }) }
            }
        }
        settle()
        settle()
    }

    /** Does [what] without waiting for what follows from it, so that it can be watched. */
    private fun start(what: () -> Unit) = screen.runOnUiThread {
        what()
        Snapshot.sendApplyNotifications()
    }

    private fun change(what: () -> Unit) {
        start(what)
        settle()
    }

    private fun pixels() = screen.onRoot().captureToImage().toPixelMap()

    /** A little under the cover's end, near the left and the right edge: background alone, above the title. */
    private fun PixelMap.under(): Pair<Color, Color> {
        val y = geo.full!!.art.height.roundToInt() + 6
        return this[(width * 0.08f).roundToInt(), y] to this[(width * 0.92f).roundToInt(), y]
    }

    private fun PixelMap.blueUnder() = under().toList().all { it.blue > it.red + 0.05f && it.blue > it.green }

    private fun PixelMap.stripesUnder(): Boolean {
        val (left, right) = under()
        return left.red > left.green + 0.05f && right.green > right.red + 0.05f
    }

    private fun background(what: String, there: (PixelMap) -> Boolean) = until(what) {
        settle()
        there(pixels())
    }

    private fun play(frame: Bitmap = stripes()) {
        change { ui.coverClip = ShownClip(SKY, File("made-up.mp4")) }
        until("No screen for the clip") {
            settle()
            video.there
        }
        change {
            video.drawn = true
            video.events.first(frame)
            video.events.shows { frame }
        }
    }

    @Test
    fun aLaterFrameOfOtherColorsTakesTheBackgroundAlongAndOneAlikeDoesNot() {
        open()
        play()
        background("The first frame's colors did not come") { it.stripesUnder() }
        assertTrue("no frames are asked for with the cover up", video.events.following)
        assertEquals(SKY, geo.full!!.grab?.clip?.artwork)

        change { video.events.again(stripes()) }
        assertNull("a frame like the first was taken", geo.full!!.followed)

        start { video.events.again(stripes(RIGHT, LEFT)) }
        var between = false
        until("The background did not follow the clip") {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
            screen.mainClock.advanceTimeBy(16)
            screen.waitForIdle()
            val full = geo.full!!
            if (full.was != null && full.mix.value in 0.05f..0.95f) between = true
            full.was == null && pixels().under().let { (left, right) -> left.green > left.red + 0.05f && right.red > right.green + 0.05f }
        }
        assertTrue("they jumped over instead of easing", between)
        assertEquals("the app's colors followed too", stripes().getPixel(0, 0), ClipColors.frame!!.picture.getPixel(0, 0))
    }

    /** A swipe on to a next song with the same cover, watched at every frame until [done]. */
    private fun swipeWithinAlbum() {
        val next = QueueItem(1, "two", "two", "Somebody", SKY, Origin.entries.first(), false, MediaItem.Builder().setMediaId("two").build())
        queue = QueueView(rest = listOf(next))
        open()
        play()
        background("The clip's colors did not come") { it.stripesUnder() }
        until("The next one was not ready") {
            settle()
            geo.full!!.canPour(SKY, SKY)
        }
        val y = geo.full!!.art.height * 0.55f
        screen.onRoot().performTouchInput {
            down(Offset(width * 0.85f, y))
            repeat(10) { moveBy(Offset(-width * 0.05f, 0f)) }
        }
        settle()
        assertTrue("no picture of the swipe", geo.full!!.pouring)
        clipsColorsUnder()
        // What the clip is made anew with has no frame yet.
        screen.runOnUiThread { video.drawn = false }
        screen.onRoot().performTouchInput { up() }
        watch("It did not land") { !geo.full!!.pouring && geo.full!!.holding != null }
    }

    private fun clipsColorsUnder() = assertTrue("the background took the still cover's colors", pixels().stripesUnder())

    /** A frame at a time until [done], with the clip's colors under the cover in each. */
    private fun watch(what: String, done: () -> Boolean) {
        repeat(600) {
            if (done()) return
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
            screen.mainClock.advanceTimeBy(16)
            screen.waitForIdle()
            clipsColorsUnder()
        }
        throw AssertionError(what)
    }

    /** The clip's own stripes where the still cover is one blue. */
    private fun PixelMap.heldUp(): Boolean {
        val y = (geo.full!!.art.height * 0.3f).roundToInt()
        return this[(width * 0.08f).roundToInt(), y].let { it.red > it.blue } && this[(width * 0.92f).roundToInt(), y].let { it.green > it.blue }
    }

    @Test
    @Config(qualifiers = MOVING)
    fun aSwipeWithinAnAlbumKeepsTheFrameUpUntilTheClipIsBack() {
        swipeWithinAlbum()
        repeat(20) {
            screen.mainClock.advanceTimeBy(16)
            screen.waitForIdle()
            clipsColorsUnder()
        }
        assertTrue("the frame is not over the still cover", pixels().heldUp())
        screen.runOnUiThread {
            video.drawn = true
            video.events.first(stripes())
            video.events.shows { stripes() }
            Snapshot.sendApplyNotifications()
        }
        watch("The frame was not let go") { geo.full!!.holding == null }
    }

    @Test
    @Config(qualifiers = MOVING)
    fun aHeldFrameWithNoClipToComeGivesWayToTheStillCover() {
        swipeWithinAlbum()
        until("The still cover's colors did not come") {
            screen.mainClock.advanceTimeBy(200)
            settle()
            geo.full!!.holding == null && pixels().blueUnder()
        }
    }

    @Test
    @Config(qualifiers = MOVING)
    fun leavingTheAppAndComingBackGoesNoWayOverTheStillCover() {
        open()
        play()
        background("The clip's colors did not come") { it.stripesUnder() }
        screen.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        settle()
        assertNotNull("nothing was taken along", geo.full!!.holding)
        screen.runOnUiThread {
            video.drawn = false
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        repeat(20) {
            screen.mainClock.advanceTimeBy(16)
            screen.waitForIdle()
            clipsColorsUnder()
        }
        assertTrue("the frame is not over the still cover", pixels().heldUp())
        screen.runOnUiThread {
            video.drawn = true
            video.events.first(stripes())
            video.events.shows { stripes() }
            Snapshot.sendApplyNotifications()
        }
        watch("The frame was not let go") { geo.full!!.holding == null }
    }

    @Test
    fun aClipThatFailsLeavesNoneOfItsColorsBehind() {
        open()
        play()
        background("The first frame's colors did not come") { it.stripesUnder() }
        change { video.events.again(stripes(RIGHT, LEFT)) }
        until("No later frame was taken") {
            settle()
            geo.full!!.followed != null
        }
        change { video.events.failed() }
        background("Its colors stayed behind the still cover") { geo.full!!.followed == null && it.blueUnder() }
    }

    @Test
    fun onTheSquareCoverNoLaterFramesAreSetUp() {
        open(PlayerCover.Square)
        play()
        settle()
        assertNull(geo.full)
        assertFalse(video.events.follows)
        assertFalse(video.events.following)
    }

    @Test
    fun aLaterFrameIsToldApartByAllThatShowsOfItAlsoItsFoot() {
        /** A tall clip's frame with [foot] below its middle square. */
        fun tall(foot: Int) = Bitmap.createBitmap(128, 170, Bitmap.Config.ARGB_8888).apply {
            eraseColor(LEFT)
            Canvas(this).drawRect(0f, 149f, 128f, 170f, Paint().apply { color = foot })
        }
        open()
        play(tall(LEFT))
        until("The first frame's colors did not come") {
            settle()
            ClipColors.frame != null
        }
        assertTrue("the middle square tells them apart", samePicture(middlePixels(tall(LEFT)), middlePixels(tall(-1))))
        change { video.events.again(tall(-1)) }
        until("The change at the foot was not seen") {
            settle()
            geo.full!!.followed != null
        }
    }

    @Test
    fun aWidePictureIsReadAsItShowsItsMiddleSquare() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val wide = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(LEFT) }
        Canvas(wide).drawRect(100f, 0f, 300f, 200f, Paint().apply { color = RIGHT })
        val pictures = Interceptor { chain -> SuccessResult(wide.asImage(), chain.request, DataSource.MEMORY) }
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(context).components { add(pictures) }.build())
        val edges = runBlocking { CoverEdgeCache.load(context, "https://covers.invalid/wide", 1.1f) }!!
        assertTrue("its cut off sides have a say", edges.grid.all { it.green > it.red })
    }

    @Test
    fun underTheDissolveAreTheClipsColorsWhereTheyAreInItAndTheyEaseBack() {
        open()
        background("The still cover's colors did not come") { geo.full?.face?.melt != null && it.blueUnder() }
        play()
        background("The background did not take the frame's colors, each on its side") { it.stripesUnder() }
        val up = pixels()
        val y = (geo.full!!.art.height * 0.4f).roundToInt()
        assertTrue("the clip is not up", up[(up.width * 0.08f).roundToInt(), y].let { it.red > it.blue })
        assertTrue("the clip is not up", up[(up.width * 0.92f).roundToInt(), y].let { it.green > it.blue })
        // No step where the cover ends, on either side.
        val end = geo.full!!.art.height.toInt()
        for (x in listOf((up.width * 0.08f).roundToInt(), (up.width * 0.92f).roundToInt())) {
            val a = up[x, end - 3]
            val b = up[x, end + 3]
            assertTrue("a step at the cover's end, column $x: $a and $b", kotlin.math.abs(a.red - b.red) < 0.06f && kotlin.math.abs(a.green - b.green) < 0.06f && kotlin.math.abs(a.blue - b.blue) < 0.06f)
        }
        picture("full-cover-clip")

        start { ui.coverClip = null }
        var between = false
        until("The still cover's colors did not come back") {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
            screen.mainClock.advanceTimeBy(16)
            screen.waitForIdle()
            val full = geo.full!!
            // Only once the clip's colors are dropped: before that, an ease is another one.
            if (ClipColors.frame == null && full.was != null && full.mix.value in 0.05f..0.95f) between = true
            ClipColors.frame == null && full.was == null && pixels().blueUnder()
        }
        assertTrue("they jumped back instead of easing", between)
    }
}
