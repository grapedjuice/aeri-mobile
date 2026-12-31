package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.ui.BottomSheet
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.PlayerCover
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.np.PlayerGeometry
import io.github.grapedjuice.ytmrs.ui.np.PlayerSheet
import io.github.grapedjuice.ytmrs.ui.np.PlayerTurns
import io.github.grapedjuice.ytmrs.ui.np.fitsSideways
import io.github.grapedjuice.ytmrs.ui.np.mayTurn
import io.github.grapedjuice.ytmrs.ui.rememberUi
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A phone as low as many are on their side. */
private const val LOW_PHONE = "w800dp-h360dp-land-xhdpi"

/** A tablet of ten inches. */
private const val TABLET = "sw800dp-w1280dp-h800dp-land-xhdpi"

/** Now Playing with the phone on its side: the cover beside the controls, all of them on the screen. Everything is made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = LANDSCAPE)
class PlayerSidewaysTest : OfflineScreens() {
    private val state = PlayerState(artworkUri = "https://covers.invalid/sideways", mediaId = "one", title = "Paper Kite Parade", artist = "The Paper Kites Club", durationMs = 297_000)
    private lateinit var ui: Ui
    private lateinit var geo: PlayerGeometry
    private lateinit var activity: ComponentActivity

    private fun open(style: LookStyle = LookStyle.Aeri, direction: LayoutDirection = LayoutDirection.Ltr, cover: PlayerCover = PlayerCover.Square) {
        app(signedIn = false, downloads = false)
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("look", Context.MODE_PRIVATE).edit().clear().putString("player_cover", cover.name).commit()
        val player = PlayerController(context)
        screen.mainClock.autoAdvance = false
        screen.show(style, savedLook(style)) {
            activity = LocalActivity.current as ComponentActivity
            CompositionLocalProvider(LocalUi provides rememberUi(model, player), LocalLayoutDirection provides direction) {
                ui = LocalUi.current
                geo = remember { PlayerGeometry({ ui.np.value }, dropped = { 0f }, away = { 0f }) }
                LaunchedEffect(ui) { ui.np.snapTo(1f) }
                PlayerTurns(ui)
                Box(Modifier.fillMaxSize()) { PlayerSheet(ui, state, QueueView(), geo, Modifier, idle = { false }) }
            }
        }
        settle()
        settle()
    }

    private fun change(what: () -> Unit) {
        screen.runOnUiThread {
            what()
            Snapshot.sendApplyNotifications()
        }
        settle()
    }

    /** Now Playing's own part: the mini player's, faded out at the top, has the same words. */
    private fun part(nodes: SemanticsNodeInteractionCollection): Rect = nodes.fetchSemanticsNodes().maxBy { it.boundsInRoot.top }.boundsInRoot

    private fun controls() = listOf(
        part(screen.onAllNodesWithText("Paper Kite Parade")),
        part(screen.onAllNodesWithContentDescription(string(R.string.play))),
        part(screen.onAllNodesWithText(string(R.string.lyrics))),
        part(screen.onAllNodesWithText(string(R.string.up_next))),
    )

    private fun allThere(name: String, rtl: Boolean = false) {
        picture(name)
        val window = screen.onRoot().fetchSemanticsNode().boundsInRoot
        val cover = geo.bigCover
        assertTrue("$cover", cover.width > window.height * 0.6f && cover.top >= 0f && cover.bottom <= window.height)
        val parts = controls()
        for (p in parts) {
            assertTrue("$p is not beside $cover", if (rtl) p.right <= cover.left else p.left >= cover.right)
            assertTrue("$p is off the screen, $window", p.top >= 0f && p.bottom <= window.height && p.left >= 0f && p.right <= window.width)
        }
        assertTrue("$parts", parts[0].bottom <= parts[1].top && parts[1].bottom <= parts[2].top)
        assertTrue("the row is cut: ${parts[2]}", parts[2].height > 0f && parts[2].height == parts[3].height)
    }

    @Test
    fun aeri() {
        open()
        allThere("player_sideways_aeri")
    }

    @Test
    fun material() {
        open(LookStyle.Material)
        allThere("player_sideways_material")
    }

    @Test
    fun glass() {
        open(LookStyle.Glass)
        allThere("player_sideways_glass")
    }

    @Test
    @Config(qualifiers = LOW_PHONE)
    fun onALowPhone() {
        open()
        allThere("player_sideways_low")
    }

    @Test
    @Config(qualifiers = TABLET)
    fun onATablet() {
        open()
        allThere("player_sideways_tablet")
    }

    @Test
    fun rightToLeft() {
        open(direction = LayoutDirection.Rtl)
        allThere("player_sideways_right_to_left", rtl = true)
    }

    @Test
    fun aFullScreenCoverIsSquareHere() {
        open(cover = PlayerCover.Full)
        assertNull(geo.full)
        allThere("player_sideways_full_cover")
    }

    /** The pixels' covers are one color: how much of the row across the middle of the cover has it, from [from] on. */
    private fun coverPast(from: Float): Boolean {
        val map = screen.onRoot().captureToImage().toPixelMap()
        val at = geo.bigCover.center
        val plain = Color(0xFFBDBF68)
        return (from.toInt() until map.width).any { x -> map[x, at.y.toInt()].let { abs(it.red - plain.red) + abs(it.green - plain.green) + abs(it.blue - plain.blue) < 0.06f } }
    }

    @Test
    fun lyricsOpenInPlaceAndTheCoverGoesBesideThem() {
        open()
        val big = geo.bigCover
        screen.onAllNodesWithText(string(R.string.lyrics))[0].performClick()
        settle()
        settle()
        assertTrue(ui.lyricsOpen)
        assertNull("it opened a screen of its own", shadowOf(activity).nextStartedActivity)
        val cover = geo.cover(1f, Rect.Zero)
        val half = screen.onRoot().fetchSemanticsNode().boundsInRoot.width / 2f
        assertTrue("$cover", cover.width > big.width * 0.5f && cover.right <= half)
        picture("player_sideways_lyrics")
        change { ui.closeLyrics() }
        settle()
        assertFalse(ui.lyricsOpen)
        assertEquals(big, geo.cover(0f, Rect.Zero))
    }

    @Test
    fun aSwipedCoverStaysOffTheControls() {
        open()
        val at = geo.bigCover.center
        val words = part(screen.onAllNodesWithText("Paper Kite Parade")).left
        // The other way, over to the controls.
        screen.onRoot().performTouchInput {
            down(at)
            repeat(10) { moveBy(Offset(geo.bigCover.width * 0.08f, 0f)) }
        }
        settle()
        picture("player_sideways_swipe")
        assertFalse("the cover is over the controls", coverPast(words))
        val map = screen.onRoot().captureToImage().toPixelMap()
        val before = map[(geo.bigCover.left + geo.bigCover.width * 0.15f).toInt(), at.y.toInt()]
        assertTrue("the cover did not move: $before", before.green < 0.4f)
        val low = map[at.x.toInt(), (geo.bigCover.bottom - geo.bigCover.height * 0.1f).toInt()]
        assertTrue("the cover is cut off below: $low", low.green > 0.6f)
        screen.onRoot().performTouchInput { up() }
        settle()
    }

    @Test
    fun upNextIsAPanelBesideTheCover() {
        app(signedIn = false, downloads = false)
        screen.mainClock.autoAdvance = false
        screen.show {
            BottomSheet(open = true, onDismiss = {}, tall = true) { Text("In the sheet", Modifier.fillMaxSize()) }
        }
        settle()
        val window = screen.onRoot().fetchSemanticsNode().boundsInRoot
        val panel = screen.onAllNodesWithText("In the sheet").fetchSemanticsNodes().single().boundsInRoot
        assertTrue("$panel in $window", panel.left > window.width * 0.4f && panel.right == window.right)
        assertTrue("$panel in $window", panel.top < window.height * 0.2f && panel.bottom <= window.bottom)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun thePhoneTurnsOnlyWithNowPlayingOpen() {
        open()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, activity.requestedOrientation)
        change { ui.openLyrics() }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, activity.requestedOrientation)
        change { ui.np.snapTo(0f) }
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)
    }

    @Test
    fun nothingTurnsUnderAFinger() {
        assertFalse(mayTurn(now = false, open = 0.9f))
        assertTrue(mayTurn(now = true, open = 0.2f))
        assertTrue(mayTurn(now = false, open = 1f))
        assertFalse(mayTurn(now = true, open = 0f))
    }

    @Test
    fun itStaysUprightWhereTheControlsWouldNotFit() {
        assertTrue(fitsSideways(360, 1f))
        assertTrue(fitsSideways(360, 1.3f))
        assertFalse(fitsSideways(320, 1f))
        assertFalse(fitsSideways(360, 2f))
    }
}
