package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import android.content.pm.ActivityInfo
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.media3.common.MediaItem
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricLine
import io.github.grapedjuice.ytmrs.innertube.LyricWord
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueItem
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.ui.BottomSheet
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.LyricsShare
import io.github.grapedjuice.ytmrs.ui.NameAsk
import io.github.grapedjuice.ytmrs.ui.PlayerCover
import io.github.grapedjuice.ytmrs.ui.Sheet
import io.github.grapedjuice.ytmrs.ui.Sheets
import io.github.grapedjuice.ytmrs.ui.ToastHost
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

/** Now Playing with the phone on its side: the cover, with the row of buttons under it, beside the controls, all of them on the screen. Everything is made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = LANDSCAPE)
class PlayerSidewaysTest : OfflineScreens() {
    private val state = PlayerState(artworkUri = "https://covers.invalid/sideways", mediaId = "one", title = "Paper Kite Parade", artist = "The Paper Kites Club", durationMs = 297_000)
    private lateinit var ui: Ui
    private lateinit var geo: PlayerGeometry
    private lateinit var activity: ComponentActivity

    /** The window's size in dp, when it is to change while the page is open. */
    private var window by mutableStateOf<DpSize?>(null)

    private fun open(style: LookStyle = LookStyle.Aeri, direction: LayoutDirection = LayoutDirection.Ltr, cover: PlayerCover = PlayerCover.Square, queue: QueueView = QueueView(), page: @Composable () -> Unit = {}) {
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
                LaunchedEffect(ui) { flow<QueueView>(player, "_queue").value = queue }
                PlayerTurns(ui)
                InWindow {
                    page()
                    Box(Modifier.fillMaxSize()) { PlayerSheet(ui, state, queue, geo, Modifier, idle = { false }) }
                    Sheets(ui, state, queue)
                    ToastHost(ui, 12.dp)
                }
            }
        }
        settle()
        settle()
    }

    /** [content] in the [window] there is now, as after the phone was turned. */
    @Composable
    private fun InWindow(content: @Composable () -> Unit) {
        val real = LocalWindowInfo.current
        val size = window
        val px = with(LocalDensity.current) { size?.let { IntSize(it.width.roundToPx(), it.height.roundToPx()) } }
        val info = object : WindowInfo by real {
            override val containerSize get() = px ?: real.containerSize
        }
        CompositionLocalProvider(LocalWindowInfo provides info) {
            Box(if (size != null) Modifier.size(size) else Modifier.fillMaxSize()) { content() }
        }
    }

    private fun song(index: Int, title: String) =
        QueueItem(index, title, title, "The Paper Kites Club", null, Origin.Context, false, MediaItem.Builder().setMediaId(title).build())

    private fun songs(added: Int = 0) = QueueView(
        current = song(0, "Now this one"), user = List(added) { song(1 + it, "Added $it") }, rest = List(12) { song(1 + added + it, "Song $it") },
    )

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

    /** The cover is drawn where its place is: its color is just inside of that, and not just outside. */
    private fun drawnInPlace() {
        val map = screen.onRoot().captureToImage().toPixelMap()
        val at = geo.cover(0f, Rect.Zero)
        val y = at.center.y.toInt()
        val color = map[at.center.x.toInt(), y]
        // It is smaller while paused.
        assertEquals(color, map[(at.left + at.width * 0.1f).toInt(), y])
        assertEquals(color, map[(at.right - at.width * 0.1f).toInt(), y])
        assertTrue("no cover at $at", color != map[(at.left - 40f).toInt().coerceAtLeast(0), y] && color != map[(at.right + 40f).toInt().coerceAtMost(map.width - 1), y])
    }

    private fun allThere(name: String, rtl: Boolean = false) {
        picture(name)
        val window = screen.onRoot().fetchSemanticsNode().boundsInRoot
        val cover = geo.bigCover
        assertTrue("$cover", cover.width > window.height * 0.6f && cover.top >= 0f && cover.bottom <= window.height)
        drawnInPlace()
        val parts = controls()
        for ((i, p) in parts.withIndex()) {
            if (i < 2) {
                assertTrue("$p is not beside $cover", if (rtl) p.right <= cover.left else p.left >= cover.right)
            } else {
                assertTrue("$p is not under $cover", p.top >= cover.bottom && p.left >= cover.left - 1f && p.right <= cover.right + 1f)
            }
            assertTrue("$p is off the screen, $window", p.top >= 0f && p.bottom <= window.height && p.left >= 0f && p.right <= window.width)
        }
        // Room on both sides of the cover, about the same: the controls don't push it to the edge.
        val (outer, inner) = if (rtl) window.right - cover.right to cover.left - parts[1].right else cover.left to parts[0].left - cover.right
        assertTrue("$outer and $inner beside $cover", with(screen.density) { minOf(outer, inner) > 36.dp.toPx() })
        assertTrue("$parts", parts[0].bottom <= parts[1].top)
        assertTrue("the row is cut: ${parts[2]}", parts[2].height > 0f && parts[2].height == parts[3].height)
    }

    /** The row under the cover is out of the way while Up next has the buttons there: a tap between two of them opens nothing of it. */
    @Test
    fun theRowTakesNoTouchesUnderTheThrownButtons() {
        open(queue = songs())
        val lyrics = part(screen.onAllNodesWithText(string(R.string.lyrics)))
        for (x in listOf(lyrics.left + 6f, lyrics.center.x, lyrics.right - 6f)) {
            // A tap beside the buttons closes it.
            change { ui.show(Sheet.Queue) }
            settle()
            settle()
            screen.onRoot().performTouchInput { click(Offset(x, lyrics.bottom - 2f)) }
            settle()
            assertFalse("Lyrics opened at $x", ui.lyricsOpen)
        }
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

    /** One of 1080 by 2340 at its own density. */
    @Test
    @Config(qualifiers = "w832dp-h384dp-land-450dpi")
    fun onALongPhone() {
        open()
        allThere("player_sideways_long")
    }

    /** The row is in the middle upright, however the phone was held before. */
    private fun turned(style: LookStyle, sidewaysFirst: Boolean) {
        val upright = DpSize(384.dp, 832.dp)
        val sideways = DpSize(832.dp, 384.dp)
        window = if (sidewaysFirst) sideways else upright
        open(style)
        fun row() = listOf(R.string.lyrics, R.string.up_next).map { part(screen.onAllNodesWithText(string(it))) }
        for (size in if (sidewaysFirst) listOf(upright, sideways, upright) else listOf(sideways, upright)) {
            change { window = size }
            settle()
            val middle = if (size == upright) with(screen.density) { 192.dp.toPx() } else geo.bigCover.center.x
            assertEquals("Up next in $size", middle, row()[1].center.x, 1.5f)
            assertTrue("under the cover", row()[0].top >= geo.bigCover.bottom)
        }
        picture("player_turned_$style")
    }

    @Test
    @Config(qualifiers = "w900dp-h900dp-xhdpi")
    fun turnedAndBackTheRowIsInTheMiddle() = turned(LookStyle.Aeri, sidewaysFirst = false)

    @Test
    @Config(qualifiers = "w900dp-h900dp-xhdpi")
    fun turnedUprightTheRowIsInTheMiddle() = turned(LookStyle.Aeri, sidewaysFirst = true)

    @Test
    @Config(qualifiers = "w900dp-h900dp-xhdpi")
    fun turnedInGlassTheRowIsInTheMiddle() = turned(LookStyle.Glass, sidewaysFirst = false)

    @Test
    @Config(qualifiers = "w900dp-h900dp-xhdpi")
    fun turnedUprightInGlassTheRowIsInTheMiddle() = turned(LookStyle.Glass, sidewaysFirst = true)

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

    private fun line(at: Int, text: String) = LyricLine(at, at + 2_800, text, listOf(LyricWord(at, at + 2_800, text)))

    /** The options of the lyrics over the cover: the lines beside them stay as they are to see what changes. */
    private fun optionsOverTheCover(name: String, style: LookStyle = LookStyle.Aeri, rtl: Boolean = false) {
        val lines = Lyrics(List(12) { line(it * 3_000, "Harbor lights over water $it") }, LyricsSync.Word, LyricsProvider.UnisonRich)
        open(style, if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr, queue = songs())
        change { model.lyrics.use("Now this one", lines) }
        change { ui.openLyrics() }
        settle()
        settle()
        picture(name + "_button")
        val window = screen.onRoot().fetchSemanticsNode().boundsInRoot
        val button = part(screen.onAllNodesWithContentDescription(string(R.string.lyrics_options)))
        assertTrue("$button", if (rtl) button.left >= window.center.x else button.right <= window.center.x)
        screen.onRoot().performTouchInput { click(button.center) }
        settle()
        settle()
        assertEquals(Sheet.LyricsOptions, ui.sheet)
        picture(name)
        for (label in listOf(R.string.text_size, R.string.lyrics_options)) {
            for (at in screen.onAllNodesWithText(string(label)).fetchSemanticsNodes().map { it.boundsInRoot }) {
                assertTrue("$at is over the lines", if (rtl) at.left >= window.center.x else at.right <= window.center.x)
            }
        }
        val size = model.lyrics.options.value.size
        screen.onRoot().performTouchInput { click(part(screen.onAllNodesWithContentDescription(string(R.string.larger))).center) }
        settle()
        assertEquals("it stays open", Sheet.LyricsOptions, ui.sheet)
        assertEquals(size + 1, model.lyrics.options.value.size)
        // A tap on the lines closes it.
        screen.onRoot().performTouchInput { click(Offset(if (rtl) window.width * 0.25f else window.width * 0.75f, window.center.y)) }
        settle()
        assertEquals(Sheet.None, ui.sheet)
        assertTrue(ui.lyricsOpen)
    }

    @Test
    fun theLyricsOptionsAreOverTheCover() = optionsOverTheCover("player_sideways_options")

    @Test
    fun theLyricsOptionsInGlass() = optionsOverTheCover("player_sideways_options_glass", LookStyle.Glass)

    @Test
    fun theLyricsOptionsRightToLeft() = optionsOverTheCover("player_sideways_options_right_to_left", rtl = true)

    @Test
    @Config(qualifiers = LOW_PHONE)
    fun theLyricsOptionsOnALowPhone() = optionsOverTheCover("player_sideways_options_low", LookStyle.Material)

    @Test
    @Config(qualifiers = TABLET)
    fun theLyricsOptionsOnATablet() = optionsOverTheCover("player_tablet_options")

    /** Lyrics scrolled through by hand, with two lines picked: the phone is turned and turned back, and the same line is on top, the same ones are picked. */
    private fun lyricsKeepTheirPlace(style: LookStyle = LookStyle.Aeri) {
        val upright = DpSize(384.dp, 832.dp)
        val sideways = DpSize(832.dp, 384.dp)
        window = upright
        open(style, queue = songs())
        val words = List(40) { i -> "Line $i " + "goes on over the harbor ".repeat(i % 4) }.map { it.trim() }
        change { model.lyrics.use("Now this one", Lyrics(words.map { LyricLine(0, 0, it) }, LyricsSync.None, LyricsProvider.UnisonPlain)) }
        change { ui.openLyrics() }
        settle()
        settle()
        // Where a line is, also out of sight; the first ones are in the player's preview too, which comes before.
        fun top(i: Int) = screen.onAllNodesWithText(words[i], useUnmergedTree = true).fetchSemanticsNodes().last().let { Rect(it.positionInRoot, it.size.toSize()) }
        // Slowly at the end, so that it stays where it is let go.
        screen.onRoot().performTouchInput {
            down(Offset(with(screen.density) { 192.dp.toPx() }, with(screen.density) { 600.dp.toPx() }))
            repeat(40) { moveBy(Offset(0f, -25.dp.toPx())) }
            repeat(10) { moveBy(Offset(0f, 0f)) }
            up()
        }
        settle()
        settle()
        val pane = part(screen.onAllNodes(hasScrollAction() and hasAnyDescendant(hasText(words[0])), useUnmergedTree = true)).top
        fun onTop() = words.indices.first { top(it).bottom > pane }
        val first = onTop()
        assertTrue("it was not scrolled: $first", first > 5)
        val at = top(first + 2)
        screen.onRoot().performTouchInput { longClick(at.topLeft + Offset(20f, 20f)) }
        settle()
        screen.onRoot().performTouchInput { click(top(first + 3).topLeft + Offset(20f, 20f)) }
        settle()
        val count = activity.getString(R.string.lyrics_picked, 2, LyricsShare.MOST_LINES)
        assertEquals(1, screen.onAllNodesWithText(count).fetchSemanticsNodes().size)
        fun picked() = words.indices.filter { i -> screen.onAllNodes(hasText(words[i]) and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf(first + 2, first + 3), picked())
        picture("lyrics_turned_upright_${style.name.lowercase()}")
        for (size in listOf(sideways, upright)) {
            change { this.window = size }
            settle()
            picture("lyrics_turned_${if (size == sideways) "sideways" else "back"}_${style.name.lowercase()}")
            val here = part(screen.onAllNodes(hasScrollAction() and hasAnyDescendant(hasText(words[0])), useUnmergedTree = true)).top
            assertTrue("line $first is not on top in $size: ${top(first)}, $here", top(first).top <= here + 1f && top(first).bottom > here)
            assertEquals(listOf(first + 2, first + 3), picked())
            val bar = part(screen.onAllNodesWithText(count))
            val share = part(screen.onAllNodesWithContentDescription(string(R.string.lyrics_pick_cancel)))
            assertTrue("$bar, $share", bar.height > 0f && share.left >= 0f && bar.bottom <= with(screen.density) { size.height.toPx() })
        }
        // Put back sideways, the player's buttons are there again.
        change { this.window = sideways }
        settle()
        screen.onRoot().performTouchInput { click(part(screen.onAllNodesWithContentDescription(string(R.string.lyrics_pick_cancel))).center) }
        settle()
        assertEquals(emptyList<Int>(), picked())
        assertTrue(ui.lyricsOpen)
        change { ui.closeLyrics() }
        settle()
        settle()
        change { ui.openLyrics() }
        settle()
        settle()
        assertTrue("opened anew it is at the start", top(0).top >= 0f)
    }

    /** A new playlist is named over Up next with the keyboard up, which leaves little of the height: the field and both buttons are all there over it. */
    private fun namedOverTheKeyboard(name: String, keyboard: Int = 210) {
        open(queue = songs())
        change { ui.show(Sheet.Queue) }
        settle()
        change { ui.askName(NameAsk(string(R.string.new_playlist), "", string(R.string.create)) {}) }
        val window = screen.onRoot().fetchSemanticsNode().boundsInRoot
        val high = with(screen.density) { keyboard.dp.roundToPx() }
        screen.runOnUiThread {
            val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, high)).setVisible(WindowInsetsCompat.Type.ime(), true).build()
            ViewCompat.dispatchApplyWindowInsets(activity.window.decorView, insets)
        }
        settle()
        settle()
        picture(name)
        val free = window.height - high
        for (button in listOf(R.string.cancel, R.string.create).map { string(it) }) {
            val at = screen.onAllNodes(hasText(button) and hasClickAction()).fetchSemanticsNodes().last()
            assertTrue("$button is squeezed: ${at.size}", at.size.height >= with(screen.density) { 44.dp.roundToPx() })
        }
        for (words in listOf(R.string.new_playlist, R.string.playlist_name, R.string.cancel, R.string.create).map { string(it) }) {
            val node = screen.onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().last()
            val whole = Rect(node.positionInRoot, node.size.toSize())
            assertTrue("$words is cut: ${node.boundsInRoot} of $whole", node.boundsInRoot == whole && whole.height > 0f)
            assertTrue("$words is under the keyboard: $whole, $free", whole.top >= 0f && whole.bottom <= free)
        }
    }

    @Test
    fun aPlaylistIsNamedOverTheKeyboard() = namedOverTheKeyboard("player_sideways_name")

    @Test
    @Config(qualifiers = LOW_PHONE)
    fun aPlaylistIsNamedOverTheKeyboardOnALowPhone() = namedOverTheKeyboard("player_sideways_name_low", keyboard = 190)

    /** Other lyrics can be looked for on this side of the phone too. */
    @Test
    fun aSongWithoutLyricsHasTheSearch() {
        open(queue = songs())
        change { model.lyrics.use("Now this one", Lyrics(emptyList(), LyricsSync.None, LyricsProvider.UnisonRich)) }
        change { ui.openLyrics() }
        settle()
        settle()
        picture("lyrics_none_sideways")
        screen.onRoot().performTouchInput { click(part(screen.onAllNodesWithText(string(R.string.lyrics_search))).center) }
        settle()
        assertEquals(Sheet.Custom, ui.sheet)
    }

    /** The picked lines as a picture: both buttons are whole under it. */
    private fun sharedAsAPicture(name: String, style: LookStyle = LookStyle.Aeri) {
        open(style, queue = songs())
        change { model.lyrics.use("Now this one", Lyrics(List(12) { line(it * 3_000, "Harbor lights over water $it") }, LyricsSync.Word, LyricsProvider.UnisonRich)) }
        change { ui.openLyrics() }
        settle()
        settle()
        screen.onRoot().performTouchInput { longClick(Offset(600.dp.toPx(), 160.dp.toPx())) }
        settle()
        screen.onRoot().performTouchInput { click(part(screen.onAllNodesWithText(string(R.string.share))).center) }
        settle()
        settle()
        picture(name)
        assertEquals(Sheet.Custom, ui.sheet)
        val window = screen.onRoot().fetchSemanticsNode().boundsInRoot
        for (button in listOf(R.string.cancel, R.string.share).map { string(it) }) {
            val at = screen.onAllNodes(hasText(button) and hasClickAction()).fetchSemanticsNodes().last()
            assertTrue("$button is squeezed: ${at.size}", at.size.height >= with(screen.density) { 44.dp.roundToPx() })
            assertTrue("$button is cut: ${at.boundsInRoot}", at.boundsInRoot.height >= at.size.height - 1f && at.boundsInRoot.bottom <= window.bottom)
        }
    }

    @Test
    @Config(qualifiers = LOW_PHONE)
    fun linesAreSharedAsAPictureOnALowPhone() = sharedAsAPicture("lyrics_picture_low")

    @Test
    @Config(qualifiers = LOW_PHONE)
    fun linesAreSharedAsAPictureOnALowPhoneInMaterial() = sharedAsAPicture("lyrics_picture_low_material", LookStyle.Material)

    /** Up next comes up from under the screen each time it is opened, also when it was last closed with the phone held the other way. */
    private fun upNextSlidesInAfterATurn(first: DpSize, then: DpSize) {
        window = first
        open(queue = songs())
        for (size in listOf(first, then)) {
            change { window = size }
            settle()
            val way = mutableListOf<Float>()
            screen.runOnUiThread {
                ui.show(Sheet.Queue)
                Snapshot.sendApplyNotifications()
            }
            repeat(60) {
                screen.mainClock.advanceTimeByFrame()
                screen.onAllNodesWithContentDescription(string(R.string.close_queue)).fetchSemanticsNodes().firstOrNull()?.let { way += it.positionInRoot.y }
            }
            val height = with(screen.density) { size.height.toPx() }
            assertTrue("in $size it starts at ${way.take(6)} of $height", way.first() >= height)
            // And slides: none of its steps is most of the way.
            val steps = way.zipWithNext { a, b -> a - b }
            assertTrue("in $size it jumps: $way", steps.max() < (way.first() - way.last()) * 0.5f)
            change { ui.closeAll() }
            settle()
            settle()
        }
    }

    @Test
    @Config(qualifiers = "w900dp-h900dp-xhdpi")
    fun upNextSlidesInAfterTurningUpright() = upNextSlidesInAfterATurn(DpSize(832.dp, 384.dp), DpSize(384.dp, 832.dp))

    @Test
    @Config(qualifiers = "w900dp-h900dp-xhdpi")
    fun upNextSlidesInAfterTurningSideways() = upNextSlidesInAfterATurn(DpSize(384.dp, 832.dp), DpSize(832.dp, 384.dp))

    /** Lyrics with times: what was picked sideways is picked upright too. */
    @Test
    @Config(qualifiers = "w900dp-h900dp-xhdpi")
    fun turnedTimedLyricsKeepWhatIsPicked() {
        window = DpSize(832.dp, 384.dp)
        open(queue = songs())
        change { model.lyrics.use("Now this one", Lyrics(List(12) { line(it * 3_000, "Harbor lights over water $it") }, LyricsSync.Word, LyricsProvider.UnisonRich)) }
        change { ui.openLyrics() }
        settle()
        settle()
        screen.onRoot().performTouchInput { longClick(Offset(600.dp.toPx(), 160.dp.toPx())) }
        settle()
        val count = activity.getString(R.string.lyrics_picked, 1, LyricsShare.MOST_LINES)
        fun picked() = screen.onAllNodes(isSelected()).fetchSemanticsNodes().size
        assertEquals(1, screen.onAllNodesWithText(count).fetchSemanticsNodes().size)
        val before = picked()
        assertTrue("$before", before > 0)
        picture("lyrics_timed_picked_sideways")
        change { window = DpSize(384.dp, 832.dp) }
        settle()
        picture("lyrics_timed_picked_upright")
        assertEquals(1, screen.onAllNodesWithText(count).fetchSemanticsNodes().size)
        assertEquals(before, picked())
    }

    @Test
    @Config(qualifiers = "w900dp-h900dp-xhdpi")
    fun turnedTheLyricsKeepTheirPlace() = lyricsKeepTheirPlace()

    @Test
    @Config(qualifiers = "w900dp-h900dp-xhdpi")
    fun turnedTheLyricsKeepTheirPlaceInMaterial() = lyricsKeepTheirPlace(LookStyle.Material)

    @Test
    @Config(qualifiers = "w900dp-h900dp-xhdpi")
    fun turnedTheLyricsKeepTheirPlaceInGlass() = lyricsKeepTheirPlace(LookStyle.Glass)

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
            BottomSheet(open = true, onDismiss = {}, tall = true, beside = true) { Text("In the sheet", Modifier.fillMaxSize()) }
        }
        settle()
        val window = screen.onRoot().fetchSemanticsNode().boundsInRoot
        val panel = screen.onAllNodesWithText("In the sheet").fetchSemanticsNodes().single().boundsInRoot
        assertTrue("$panel in $window", panel.left > window.width * 0.4f && panel.right == window.right)
        assertTrue("$panel in $window", panel.top < window.height * 0.2f && panel.bottom <= window.bottom)
    }

    /** Held on the mini player of a tablet, Up next is over the page and not beside the player: it is in the middle, the page is dimmed, and no tap gets to it. */
    private fun upNextOverAPage(style: LookStyle = LookStyle.Aeri) {
        var taps = 0
        open(style, queue = songs(), page = { Box(Modifier.fillMaxSize().background(Color.White).clickable { taps++ }) })
        // Opened over the player once: nothing of that is left.
        change { ui.show(Sheet.Queue) }
        settle()
        val landed = geo.thrown.landing
        change { ui.closeAll() }
        settle()
        change { ui.np.snapTo(0f) }
        change { ui.show(Sheet.Queue) }
        settle()
        settle()
        picture("tablet_up_next_over_a_page_${style.name.lowercase()}")
        val window = screen.onRoot().fetchSemanticsNode().boundsInRoot
        val title = part(screen.onAllNodesWithText(string(R.string.up_next)))
        val close = part(screen.onAllNodesWithContentDescription(string(R.string.close_queue)))
        assertEquals("$title and $close in $window", window.center.x, (title.left + close.right) / 2f, window.width * 0.03f)
        val page = screen.onRoot().captureToImage().toPixelMap()[10, window.center.y.toInt()]
        assertTrue("the page is not dimmed: $page", page.red < 0.9f)
        screen.onRoot().performTouchInput { click(Offset(landed.left + 10f, landed.center.y)) }
        settle()
        assertEquals("the page was tapped", 0, taps)
    }

    @Test
    @Config(qualifiers = TABLET)
    fun upNextOverAPageOnATablet() = upNextOverAPage()

    @Test
    @Config(qualifiers = TABLET)
    fun upNextOverAPageOnATabletInMaterial() = upNextOverAPage(LookStyle.Material)

    @Test
    @Config(qualifiers = TABLET)
    fun upNextOverAPageOnATabletInGlass() = upNextOverAPage(LookStyle.Glass)

    private fun buttons() = listOf(R.string.previous, R.string.play, R.string.next).map { part(screen.onAllNodesWithContentDescription(string(it))) }

    /** Up next opened and closed again: the buttons are under the cover meanwhile, go past their place both ways, and are back after it. */
    private fun thrownAndBack(name: String, rtl: Boolean = false) {
        val before = buttons()
        val big = geo.bigCover
        val way = mutableListOf<Float>()
        fun watch(flight: String, what: () -> Unit) {
            way.clear()
            screen.runOnUiThread {
                what()
                Snapshot.sendApplyNotifications()
            }
            repeat(90) {
                screen.mainClock.advanceTimeByFrame()
                way += buttons()[0].center.x
                if (it == 9) picture(name + flight)
            }
            settle()
        }
        watch("_flying") { ui.show(Sheet.Queue) }
        picture(name)
        val window = screen.onRoot().fetchSemanticsNode().boundsInRoot
        val cover = geo.cover(0f, Rect.Zero)
        val under = buttons()
        // The sheet's own width, on this side of which it all is; a tablet has room for the cover as it was.
        val free = window.width - minOf(window.width * 0.55f, with(screen.density) { 560.dp.toPx() })
        assertTrue("$cover, was $big", cover.width <= big.width && cover.top >= 0f && if (rtl) cover.left >= window.width - free else cover.right <= free)
        for (b in under) assertTrue("$b is not under $cover", b.top >= cover.bottom && b.bottom <= window.bottom && if (rtl) b.left >= window.width - free && b.right <= window.width else b.left >= 0f && b.right <= free)
        assertTrue("$under", under[0].right <= under[1].left && under[1].right <= under[2].left)
        assertEquals(cover.center.x, (under[0].left + under[2].right) / 2f, 2f)
        assertTrue("it did not go past its place: ${way.min()} to ${way.max()}, ${under[0].center.x}", if (rtl) way.max() > under[0].center.x + 20f else way.min() < under[0].center.x - 20f)

        // They can be tapped there, and a tap elsewhere closes it.
        screen.onRoot().performTouchInput { click(under[1].center) }
        settle()
        assertEquals(Sheet.Queue, ui.sheet)
        // A finger that goes down from one doesn't take the player along.
        screen.onRoot().performTouchInput {
            down(under[0].center - Offset(0f, 20f))
            repeat(5) { moveBy(Offset(0f, 15f)) }
        }
        assertEquals(1f, ui.np.value)
        screen.onRoot().performTouchInput { up() }
        settle()
        watch("_flying_back") { ui.closeAll() }
        assertTrue("it did not go past its place on the way back: ${way.min()} to ${way.max()}, ${before[0].center.x}", if (rtl) way.min() < before[0].center.x - 20f else way.max() > before[0].center.x + 20f)
        assertEquals(before, buttons())
        assertEquals(big, geo.cover(0f, Rect.Zero))
        change { ui.show(Sheet.Queue) }
        settle()
        screen.onRoot().performTouchInput { click(cover.center) }
        settle()
        assertEquals(Sheet.None, ui.sheet)
    }

    @Test
    fun upNextThrowsTheButtonsUnderTheCover() {
        open()
        thrownAndBack("player_sideways_up_next")
    }

    @Test
    fun upNextThrowsMaterialsButtonsToo() {
        open(LookStyle.Material)
        thrownAndBack("player_sideways_up_next_material")
    }

    @Test
    fun upNextThrowsGlassButtonsToo() {
        open(LookStyle.Glass)
        thrownAndBack("player_sideways_up_next_glass")
    }

    /** The cover is on the right there, and the buttons are from left to right as in every language. */
    @Test
    fun upNextThrowsTheButtonsRightToLeft() {
        open(direction = LayoutDirection.Rtl)
        thrownAndBack("player_sideways_up_next_right_to_left", rtl = true)
    }

    @Test
    fun upNextThrowsMaterialsButtonsRightToLeft() {
        open(LookStyle.Material, LayoutDirection.Rtl)
        thrownAndBack("player_sideways_up_next_material_right_to_left", rtl = true)
    }

    @Test
    @Config(qualifiers = LOW_PHONE)
    fun upNextThrowsTheButtonsOnALowPhone() {
        open()
        thrownAndBack("player_sideways_up_next_low")
    }

    @Test
    @Config(qualifiers = TABLET)
    fun upNextThrowsTheButtonsOnATablet() {
        open()
        thrownAndBack("player_sideways_up_next_tablet")
    }

    /** What is said after a song is removed is in the panel: the buttons under the cover can be tapped meanwhile, and so can its Undo. */
    private fun toastInThePanel(name: String, style: LookStyle = LookStyle.Aeri, rtl: Boolean = false) {
        open(style, if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr, queue = songs())
        change { ui.show(Sheet.Queue) }
        settle()
        settle()
        var undone = false
        val words = "Removed a song with quite a long name, longer than there is room for on one line of it"
        screen.runOnUiThread {
            ui.toast(words) { undone = true }
            Snapshot.sendApplyNotifications()
        }
        // Long enough for it to come, and not for it to go.
        screen.mainClock.advanceTimeBy(1_000)
        picture(name)
        val window = screen.onRoot().fetchSemanticsNode().boundsInRoot
        val panel = minOf(window.width * 0.55f, with(screen.density) { 560.dp.toPx() })
        val undo = part(screen.onAllNodesWithText(string(R.string.undo)))
        for (at in listOf(part(screen.onAllNodesWithText(words)), undo)) {
            assertTrue("$at is not in the panel", if (rtl) at.right <= panel && at.left >= 0f else at.left >= window.width - panel && at.right <= window.width)
        }
        for (b in buttons()) assertTrue("$b is in the panel", if (rtl) b.left >= panel else b.right <= window.width - panel)
        screen.onRoot().performTouchInput { click(undo.center) }
        assertTrue(undone)
        assertEquals(Sheet.Queue, ui.sheet)
    }

    @Test
    fun aToastIsInThePanel() = toastInThePanel("player_sideways_toast")

    @Test
    fun aToastIsInThePanelInMaterial() = toastInThePanel("player_sideways_toast_material", LookStyle.Material)

    @Test
    fun aToastIsInThePanelInGlass() = toastInThePanel("player_sideways_toast_glass", LookStyle.Glass)

    @Test
    fun aToastIsInThePanelRightToLeft() = toastInThePanel("player_sideways_toast_right_to_left", rtl = true)

    @Test
    @Config(qualifiers = LOW_PHONE)
    fun aToastIsInThePanelOnALowPhone() = toastInThePanel("player_sideways_toast_low")

    /** What is said over Lyrics is under the lines: the picked ones can be copied and shared meanwhile. */
    private fun toastUnderTheLines(name: String, style: LookStyle = LookStyle.Aeri, rtl: Boolean = false) {
        open(style, if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr, queue = songs())
        change { model.lyrics.use("Now this one", Lyrics(List(12) { line(it * 3_000, "Harbor lights over water $it") }, LyricsSync.Word, LyricsProvider.UnisonRich)) }
        change { ui.openLyrics() }
        settle()
        settle()
        val window = screen.onRoot().fetchSemanticsNode().boundsInRoot
        screen.onRoot().performTouchInput { longClick(Offset(window.width * (if (rtl) 0.25f else 0.75f), 160.dp.toPx())) }
        settle()
        val words = "A picture takes up to 5 lines"
        screen.runOnUiThread {
            ui.toast(words)
            Snapshot.sendApplyNotifications()
        }
        screen.mainClock.advanceTimeBy(1_000)
        picture(name)
        val at = part(screen.onAllNodesWithText(words))
        assertTrue("$at is over the cover's side", if (rtl) at.right <= window.width / 2 else at.left >= window.width / 2)
        assertTrue("$at is not at the bottom", at.top > window.height * 0.7f && at.bottom <= window.height)
        for (button in listOf(R.string.lyrics_copy, R.string.share)) {
            val b = part(screen.onAllNodesWithText(string(button)))
            assertFalse("$b is under it", b.overlaps(at))
        }
    }

    @Test
    fun aToastIsUnderTheLines() = toastUnderTheLines("lyrics_sideways_toast")

    @Test
    fun aToastIsUnderTheLinesInGlass() = toastUnderTheLines("lyrics_sideways_toast_glass", LookStyle.Glass)

    @Test
    fun aToastIsUnderTheLinesRightToLeft() = toastUnderTheLines("lyrics_sideways_toast_right_to_left", rtl = true)

    /** What TalkBack gets to, by its words: Compose leaves out what lies under something else. */
    private fun read(): List<String> {
        fun find(view: View): View? = if (view.accessibilityNodeProvider != null) view else (view as? ViewGroup)?.children?.firstNotNullOfOrNull { find(it) }
        val reader = find(activity.window.decorView)!!.accessibilityNodeProvider!!
        return screen.onAllNodes(SemanticsMatcher("any") { true }).fetchSemanticsNodes().filter { reader.createAccessibilityNodeInfo(it.id)?.isVisibleToUser == true }
            .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription) ?: it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { words -> words.text } }
    }

    /** Beside Up next screen readers get to the three buttons and to nothing else of the player, upright only to Up next. */
    private fun readBesideUpNext(sideways: Boolean, style: LookStyle = LookStyle.Aeri) {
        open(style, queue = songs())
        val buttons = listOf(R.string.previous, R.string.play, R.string.next).map { string(it) }
        val others = listOf(R.string.close_now_playing, R.string.lyrics, R.string.repeat, R.string.more_options).map { string(it) }
        val before = read()
        assertTrue("$before", before.containsAll(buttons + others))
        change { ui.show(Sheet.Queue) }
        settle()
        settle()
        val beside = read()
        assertTrue("$beside", "Now this one" in beside && string(R.string.close_queue) in beside)
        assertEquals("$beside", if (sideways) buttons else emptyList<String>(), buttons.filter { it in beside })
        assertEquals("$beside", emptyList<String>(), others.filter { it in beside })
        change { ui.closeAll() }
        settle()
        settle()
        assertEquals(before, read())
    }

    @Test
    fun screenReadersGetToTheThrownButtons() = readBesideUpNext(sideways = true)

    @Test
    fun screenReadersGetToTheThrownButtonsInGlass() = readBesideUpNext(sideways = true, LookStyle.Glass)

    @Test
    fun screenReadersGetToTheThrownButtonsInMaterial() = readBesideUpNext(sideways = true, LookStyle.Material)

    @Test
    @Config(qualifiers = PHONE)
    fun uprightScreenReadersGetToUpNextAlone() = readBesideUpNext(sideways = false)

    @Test
    @Config(qualifiers = PHONE)
    fun uprightUpNextMovesNoButton() {
        open()
        val before = buttons()
        val big = geo.cover(0f, Rect.Zero)
        change { ui.show(Sheet.Queue) }
        repeat(3) {
            settle()
            assertEquals(before, buttons())
            assertEquals(big, geo.cover(0f, Rect.Zero))
        }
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
