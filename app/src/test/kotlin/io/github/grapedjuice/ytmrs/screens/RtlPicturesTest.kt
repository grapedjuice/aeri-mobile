package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.link.LinkState
import io.github.grapedjuice.ytmrs.link.LinkView
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.player.link.Computer
import io.github.grapedjuice.ytmrs.player.link.ComputerState
import io.github.grapedjuice.ytmrs.player.link.LinkNow
import io.github.grapedjuice.ytmrs.player.link.RemoteView
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.LyricsBottomBar
import io.github.grapedjuice.ytmrs.ui.MiniPlayer
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.np.PlayerGeometry
import io.github.grapedjuice.ytmrs.ui.np.PlayerSheet
import io.github.grapedjuice.ytmrs.ui.settings.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The app read from the left and from the right: what follows the language, and the playback
 * buttons and song progress that stay left to right. `recordRoborazziDebug` writes the pictures
 * to app/build/outputs/roborazzi as rtl_*.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class RtlPicturesTest : OfflineScreens() {
    private val song = PlayerState(
        artworkUri = "https://covers.invalid/rtl", mediaId = "one", title = "Paper Kite Parade",
        artist = "The Paper Kites Club", durationMs = 297_000, hasNext = true,
    )

    /** The accent of the look shown. */
    private var accent = Color.Unspecified

    private fun drawn(direction: LayoutDirection, style: LookStyle = LookStyle.Aeri, content: @Composable () -> Unit) {
        show(style) {
            accent = Ytm.accent
            CompositionLocalProvider(LocalLayoutDirection provides direction, content = content)
        }
    }

    private fun settings(page: SettingsPage, direction: LayoutDirection, name: String) {
        app(signedIn = false, downloads = false)
        drawn(direction) { SettingsScreen(page, model) }
        picture(name)
    }

    private fun nowPlaying(direction: LayoutDirection, style: LookStyle = LookStyle.Aeri) {
        app(signedIn = false, downloads = false)
        drawn(direction, style) {
            val ui = LocalUi.current
            val geo = remember { PlayerGeometry({ ui.np.value }, dropped = { 0f }, away = { 0f }) }
            LaunchedEffect(ui) { ui.np.snapTo(1f) }
            PlayerSheet(ui, song, QueueView(), geo, Modifier, idle = { false })
        }
    }

    @Test
    fun settingsList() = settings(SettingsPage.Root, LayoutDirection.Ltr, "rtl_settings_ltr")

    @Test
    fun settingsListFromTheRight() = settings(SettingsPage.Root, LayoutDirection.Rtl, "rtl_settings_rtl")

    @Test
    fun pageWithBack() = settings(SettingsPage.About, LayoutDirection.Ltr, "rtl_back_ltr")

    @Test
    fun pageWithBackFromTheRight() = settings(SettingsPage.About, LayoutDirection.Rtl, "rtl_back_rtl")

    /** How far from the left the middle of the lowest button called [name] is. */
    private fun across(name: Int) =
        screen.onAllNodesWithContentDescription(string(name)).fetchSemanticsNodes().maxBy { it.boundsInRoot.top }.boundsInRoot.center.x

    private fun left(text: String) = screen.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.left

    private fun seekBar() = screen.onNodeWithContentDescription(string(R.string.seek_bar))

    private fun said() = seekBar().fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    /** A finger a quarter of the way along the bar, from its left, is a quarter into the song. */
    private fun dragToAQuarter() {
        seekBar().performTouchInput { down(Offset(width * 0.25f, centerY)) }
        settle()
        assertTrue(said(), said().startsWith("1:14"))
        seekBar().performTouchInput { up() }
        settle()
    }

    private fun near(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) < 0.06f

    /** The line along the middle of [this], or [up] from its bottom, has the played color at its left and not at its right. */
    private fun SemanticsNodeInteraction.playedFromTheLeft(inset: Float = 0.06f, up: Int? = null) {
        val pixels = captureToImage().toPixelMap()
        val y = if (up == null) pixels.height / 2 else pixels.height - up
        val start = pixels[(pixels.width * inset).toInt(), y]
        val end = pixels[(pixels.width * (1f - inset)).toInt(), y]
        assertTrue("left is $start, played is $accent", near(start, accent))
        assertTrue("right is $end, played is $accent", !near(end, accent))
    }

    /** The playback buttons and the elapsed and whole times stand as they do from the left, in every language. */
    private fun controlsStayLeftToRight() {
        assertTrue(across(R.string.previous) < across(R.string.next))
        assertTrue(left("0:00") < left("4:57"))
    }

    private fun seeksFromTheLeft() {
        dragToAQuarter()
        assertTrue(left("1:14") < left("4:57"))
        seekBar().playedFromTheLeft()
        // What a screen reader asks for is a share of the song, the same from either side.
        seekBar().performSemanticsAction(SemanticsActions.SetProgress) { it(0.6f) }
        settle()
        assertTrue(said(), said().startsWith("2:58"))
    }

    private fun player(direction: LayoutDirection, name: String) {
        nowPlaying(direction)
        picture(name)
        controlsStayLeftToRight()
        seeksFromTheLeft()
    }

    @Test
    fun player() = player(LayoutDirection.Ltr, "rtl_now_playing_ltr")

    @Test
    fun playerFromTheRight() = player(LayoutDirection.Rtl, "rtl_now_playing_rtl")

    /** The picture has the song a quarter in, to show the side the wave grows from. */
    private fun materialPlayer(direction: LayoutDirection, name: String) {
        nowPlaying(direction, LookStyle.Material)
        controlsStayLeftToRight()
        dragToAQuarter()
        picture(name)
        seekBar().playedFromTheLeft()
    }

    @Test
    fun materialPlayer() = materialPlayer(LayoutDirection.Ltr, "rtl_now_playing_material_ltr")

    @Test
    fun materialPlayerFromTheRight() = materialPlayer(LayoutDirection.Rtl, "rtl_now_playing_material_rtl")

    /** Play, the seek bar and Next under the lyrics. */
    private fun lyricsBar(direction: LayoutDirection, name: String) {
        app(signedIn = false, downloads = false)
        drawn(direction) {
            val ui = LocalUi.current
            LaunchedEffect(ui) { ui.openLyrics() }
            LyricsBottomBar(ui, song)
        }
        assertTrue(across(R.string.play) < across(R.string.next))
        assertTrue(left("0:00") < left("4:57"))
        dragToAQuarter()
        seekBar().playedFromTheLeft()
        picture(name)
    }

    @Test
    fun lyricsBar() = lyricsBar(LayoutDirection.Ltr, "rtl_lyrics_bar_ltr")

    @Test
    fun lyricsBarFromTheRight() = lyricsBar(LayoutDirection.Rtl, "rtl_lyrics_bar_rtl")

    /** The mini player's line, with the song a quarter in: a picked computer says where it is. */
    private fun miniPlayer(direction: LayoutDirection, name: String) {
        app(signedIn = false, downloads = false)
        val view = LinkView(LinkState(pos = 74_250, dur = 297_000), at = 0)
        val desk = ComputerState(Computer("desk", "Desk", emptyList()), on = true, remote = RemoteView(view))
        flow<LinkNow>(services.link, "_now").value = LinkNow(ready = true, computers = listOf(desk), picked = "desk")
        drawn(direction) {
            val ui = LocalUi.current
            val geo = remember { PlayerGeometry({ ui.np.value }, dropped = { 0f }, away = { 0f }) }
            Box(Modifier.testTag("mini")) { MiniPlayer(song, QueueView(), ui, geo) }
        }
        // The line is 2 dp high along the bottom, 16 dp in from either end.
        screen.onNodeWithTag("mini").playedFromTheLeft(up = 2)
        picture(name)
    }

    @Test
    fun miniPlayer() = miniPlayer(LayoutDirection.Ltr, "rtl_mini_ltr")

    @Test
    fun miniPlayerFromTheRight() = miniPlayer(LayoutDirection.Rtl, "rtl_mini_rtl")

    /** A home screen widget's [layout], laid out [wide] by [tall] dp as a launcher of [direction] would, its line a quarter full. */
    private fun widget(layout: Int, direction: Int, wide: Int, tall: Int, name: String): Pair<ViewGroup, Bitmap> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dp = context.resources.displayMetrics.density
        val host = FrameLayout(context).apply { layoutDirection = direction }
        LayoutInflater.from(context).inflate(layout, host, true)
        host.findViewById<ImageView?>(R.id.widget_progress)?.setImageLevel(2_500)
        val w = (wide * dp).toInt()
        val h = (tall * dp).toInt()
        host.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, w, h)
        val drawn = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(drawn)
        canvas.drawColor(AndroidColor.DKGRAY)
        host.draw(canvas)
        drawn.captureRoboImage("build/outputs/roborazzi/$name.png")
        return host to drawn
    }

    private fun ViewGroup.place(id: Int): Rect = findViewById<View>(id).let { v ->
        Rect(0, 0, v.width, v.height).also { offsetDescendantRectToMyCoords(v, it) }
    }

    private fun card(direction: Int, name: String) {
        val card = widget(R.layout.widget_card, direction, 320, 190, name).first
        assertTrue(card.place(R.id.widget_previous).left < card.place(R.id.widget_play).left)
        assertTrue(card.place(R.id.widget_play).left < card.place(R.id.widget_next).left)
    }

    @Test
    fun widgetCard() = card(View.LAYOUT_DIRECTION_LTR, "rtl_widget_card_ltr")

    @Test
    fun widgetCardFromTheRight() = card(View.LAYOUT_DIRECTION_RTL, "rtl_widget_card_rtl")

    /** The strip: Play before Next and the line filling from the left, with the cover on the language's side. */
    private fun strip(direction: Int, name: String) {
        val (strip, drawn) = widget(R.layout.widget_strip, direction, 320, 76, name)
        assertTrue(strip.place(R.id.widget_play).left < strip.place(R.id.widget_next).left)
        assertEquals(direction == View.LAYOUT_DIRECTION_LTR, strip.place(R.id.widget_cover).left < strip.place(R.id.widget_play).left)
        // A quarter full: white a tenth of the way along from the left, and only the track a tenth from the right.
        val line = strip.place(R.id.widget_track)
        fun light(x: Int) = AndroidColor.luminance(drawn.getPixel(x, line.centerY()))
        assertTrue("The line does not fill from the left", light(line.left + line.width() / 10) > light(line.right - line.width() / 10) + 0.2f)
    }

    @Test
    fun widgetStrip() = strip(View.LAYOUT_DIRECTION_LTR, "rtl_widget_strip_ltr")

    @Test
    fun widgetStripFromTheRight() = strip(View.LAYOUT_DIRECTION_RTL, "rtl_widget_strip_rtl")
}
