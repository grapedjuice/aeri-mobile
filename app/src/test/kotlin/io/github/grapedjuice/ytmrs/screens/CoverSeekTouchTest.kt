package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueItem
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.ui.CoverSwipe
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.coverSwipe
import io.github.grapedjuice.ytmrs.ui.np.CoverSeekOverlay
import io.github.grapedjuice.ytmrs.ui.np.CoverSeekState
import io.github.grapedjuice.ytmrs.ui.np.PlayerGeometry
import io.github.grapedjuice.ytmrs.ui.np.SeekHold
import io.github.grapedjuice.ytmrs.ui.np.coverDoubleTap
import io.github.grapedjuice.ytmrs.ui.settings.playbackSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class CoverSeekTouchTest : OfflineScreens() {
    private val appContext: Context = ApplicationProvider.getApplicationContext()
    private val state = PlayerState(mediaId = "song-1", title = "Paper Kite Parade", durationMs = 200_000L)

    private fun tap(xFraction: Float, downHoldMs: Long = 20L) {
        screen.onNodeWithTag("coverSlot").performTouchInput {
            val pt = Offset(width * xFraction, height * 0.5f)
            down(pt)
            advanceEventTime(downHoldMs)
            up()
        }
        screen.waitForIdle()
    }

    /** Average red channel near ([xFrac], 0.25) on the cover node, away from centered text. */
    private fun coverRedAt(xFrac: Float): Float {
        val map = screen.onNodeWithTag("coverSlot").captureToImage().toPixelMap()
        return map[(map.width * xFrac).toInt(), (map.height * 0.25f).toInt()].red
    }

    private fun coverStage(
        step: Int,
        rtl: Boolean = false,
        guest: Boolean = false,
        initialPosMs: Long = 60_000L,
        initialState: PlayerState = state,
        onReady: (updateSong: (PlayerState, Long) -> Unit, SeekHold) -> Unit = { _, _ -> },
    ): Pair<MutableList<Long>, CoverSeekState> {
        var pos = initialPosMs
        val seeks = mutableListOf<Long>()
        var stepState by mutableIntStateOf(step)
        var currentState by mutableStateOf(initialState)
        lateinit var coverSeek: CoverSeekState
        lateinit var hold: SeekHold
        var swipeRef: CoverSwipe? = null
        app(signedIn = false, downloads = false)
        show { player ->
            val ui = LocalUi.current
            val scope = rememberCoroutineScope()
            val geo = remember { PlayerGeometry({ ui.np.value }, dropped = { 0f }, away = { 0f }) }
            val swipe = remember { CoverSwipe(player, scope, null).also { swipeRef = it } }
            hold = remember { SeekHold() }
            coverSeek = remember {
                CoverSeekState(
                    canSeek = { true },
                    positionMs = { pos },
                    seekTo = { to ->
                        seeks += to
                        if (!guest) pos = to
                    },
                    hold = hold,
                    isGuest = { guest },
                )
            }
            val queue = QueueView(
                rest = listOf(
                    QueueItem(
                        index = 1,
                        id = "song-2",
                        title = "Next",
                        artist = "Band",
                        artwork = null,
                        origin = Origin.Auto,
                        explicit = false,
                        item = MediaItem.Builder().setMediaId("song-2").build(),
                    ),
                ),
            )
            LaunchedEffect(ui) { ui.np.snapTo(1f) }
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                Box(
                    Modifier.fillMaxSize().onSizeChanged { geo.screen = it },
                ) {
                    Box(
                        Modifier.size(300.dp)
                            .testTag("coverSlot")
                            .background(Color.White)
                            .coverSwipe(ui, queue, geo, swipe)
                            .then(if (stepState > 0) Modifier.coverDoubleTap(ui, currentState, swipe, coverSeek, stepState) else Modifier),
                    ) {
                        CoverSeekOverlay(
                            coverSeek,
                            currentState.mediaId,
                            open = true,
                            lyricsOpen = false,
                            swiping = swipeRef?.peek != null,
                            stepSecs = stepState,
                        )
                    }
                }
            }
        }
        onReady({ nextState, nextPos ->
            pos = nextPos
            currentState = nextState
            screen.mainClock.advanceTimeBy(16)
            screen.waitForIdle()
        }, hold)
        return seeks to coverSeek
    }

    @Test
    fun doubleTapSeeksBurstAccumulatesAndSwipesStillWin() {
        val (seeks, coverSeek) = coverStage(step = 10)

        // Single tap does not seek.
        tap(0.8f)
        assertTrue(seeks.isEmpty())
        assertFalse(coverSeek.active)

        // Double-tap on the right side seeks +10s and dims only the right side of the cover.
        screen.mainClock.advanceTimeBy(120)
        tap(0.8f)
        screen.mainClock.advanceTimeBy(160)
        screen.waitForIdle()
        assertEquals(listOf(70_000L), seeks)
        assertTrue(coverSeek.active)
        assertEquals(1, coverSeek.dir)
        assertEquals(10, coverSeek.secs)
        assertTrue(coverRedAt(0.20f) > 0.95f)
        assertTrue(coverRedAt(0.80f) < 0.70f)

        // Quick 3rd tap extends the burst to +20s.
        screen.mainClock.advanceTimeBy(160)
        tap(0.8f)
        assertEquals(listOf(70_000L, 80_000L), seeks)
        assertEquals(20, coverSeek.secs)

        // Waiting past the burst timeout hides the overlay.
        screen.mainClock.advanceTimeBy(1_200)
        screen.waitForIdle()
        assertFalse(coverSeek.active)
        assertTrue(coverRedAt(0.80f) > 0.95f)

        // Double-tap on the left side seeks -10s and dims only the left side.
        tap(0.2f)
        screen.mainClock.advanceTimeBy(120)
        tap(0.2f)
        screen.mainClock.advanceTimeBy(160)
        screen.waitForIdle()
        assertEquals(listOf(70_000L, 80_000L, 70_000L), seeks)
        assertEquals(-1, coverSeek.dir)
        assertEquals(-10, coverSeek.secs)
        assertTrue(coverRedAt(0.20f) < 0.70f)
        assertTrue(coverRedAt(0.80f) > 0.95f)

        // Wait for burst to end, then swipe left: drag must not trigger a tap seek.
        screen.mainClock.advanceTimeBy(1_200)
        screen.waitForIdle()
        screen.onNodeWithTag("coverSlot").performTouchInput { swipeLeft() }
        screen.waitForIdle()
        assertEquals(3, seeks.size)
    }

    @Test
    fun fastTappingAcrossSongChangeResetsCounterInsteadOfSkippingNextSong() {
        lateinit var updateSong: (PlayerState, Long) -> Unit
        val (seeks, coverSeek) = coverStage(
            step = 10,
            initialPosMs = 185_000L,
            onReady = { fn, _ -> updateSong = fn },
        )

        // Fast burst reaches near the end of song-1.
        tap(0.8f)
        screen.mainClock.advanceTimeBy(120)
        tap(0.8f)
        screen.mainClock.advanceTimeBy(120)
        tap(0.8f)
        assertEquals(listOf(195_000L, 199_000L), seeks)
        assertTrue(coverSeek.active)

        // Song ends and song-2 starts at 0:00 while user is tapping rapidly.
        updateSong(PlayerState(mediaId = "song-2", title = "Next Song", durationMs = 220_000L), 0L)
        assertFalse(coverSeek.active)
        screen.mainClock.advanceTimeBy(100)

        // A quick tap on song-2 does NOT continue song-1's burst or count as a double-tap.
        tap(0.8f)
        assertEquals(listOf(195_000L, 199_000L), seeks)
        assertFalse(coverSeek.active)

        // Only a second tap on song-2 triggers a fresh +10s seek from song-2's 0:00.
        screen.mainClock.advanceTimeBy(120)
        tap(0.8f)
        assertEquals(listOf(195_000L, 199_000L, 10_000L), seeks)
        assertTrue(coverSeek.active)
        assertEquals(10, coverSeek.secs)
    }

    @Test
    fun jamGuestSendsOneSeekAtEndOfBurstInsteadOfEveryTap() {
        lateinit var hold: SeekHold
        lateinit var updateSong: (PlayerState, Long) -> Unit
        val (seeks, coverSeek) = coverStage(
            step = 10,
            guest = true,
            initialPosMs = 45_000L,
            onReady = { fn, h ->
                updateSong = fn
                hold = h
            },
        )

        // Double-tap + two extra quick taps move SeekHold locally and emit zero seeks yet.
        tap(0.8f)
        screen.mainClock.advanceTimeBy(120)
        tap(0.8f)
        assertEquals(55_000L, hold.shown(45_000L, "song-1"))
        assertEquals(10, coverSeek.secs)
        assertTrue(seeks.isEmpty())

        screen.mainClock.advanceTimeBy(150)
        tap(0.8f)
        screen.mainClock.advanceTimeBy(150)
        tap(0.8f)
        assertEquals(75_000L, hold.shown(45_000L, "song-1"))
        assertEquals(30, coverSeek.secs)
        assertTrue(seeks.isEmpty())

        // Once the burst finishes, a single seek to 75_000 ms is sent.
        screen.mainClock.advanceTimeBy(1_200)
        screen.waitForIdle()
        assertFalse(coverSeek.active)
        assertEquals(listOf(75_000L), seeks)

        // Another burst aborted by a song change before timeout must not seek the next song.
        tap(0.8f)
        screen.mainClock.advanceTimeBy(120)
        tap(0.8f)
        assertTrue(coverSeek.active)
        assertEquals(listOf(75_000L), seeks)

        updateSong(PlayerState(mediaId = "song-2", title = "Next Song", durationMs = 220_000L), 0L)
        screen.mainClock.advanceTimeBy(1_200)
        screen.waitForIdle()
        assertFalse(coverSeek.active)
        assertEquals(listOf(75_000L), seeks)
    }

    @Test
    fun physicalLeftAndRightStayBackwardAndForwardInRtl() {
        val (seeks, coverSeek) = coverStage(step = 15, rtl = true)

        // Physical left (x = 20% of width) still goes back and dims physical left.
        tap(0.2f)
        screen.mainClock.advanceTimeBy(120)
        tap(0.2f)
        screen.mainClock.advanceTimeBy(160)
        screen.waitForIdle()
        assertEquals(listOf(45_000L), seeks)
        assertEquals(-1, coverSeek.dir)
        assertEquals(-15, coverSeek.secs)
        assertTrue(coverRedAt(0.20f) < 0.70f)
        assertTrue(coverRedAt(0.80f) > 0.95f)

        screen.mainClock.advanceTimeBy(1_200)
        screen.waitForIdle()

        // Physical right (x = 80% of width) still goes ahead and dims physical right.
        tap(0.8f)
        screen.mainClock.advanceTimeBy(120)
        tap(0.8f)
        screen.mainClock.advanceTimeBy(160)
        screen.waitForIdle()
        assertEquals(listOf(45_000L, 60_000L), seeks)
        assertEquals(1, coverSeek.dir)
        assertEquals(15, coverSeek.secs)
        assertTrue(coverRedAt(0.20f) > 0.95f)
        assertTrue(coverRedAt(0.80f) < 0.70f)
    }

    @Test
    fun disabledByDefaultDoesNothingOnDoubleTap() {
        val (seeks, coverSeek) = coverStage(step = 0)
        tap(0.8f)
        screen.mainClock.advanceTimeBy(120)
        tap(0.8f)
        assertTrue(seeks.isEmpty())
        assertFalse(coverSeek.active)
    }

    @Test
    fun playbackSettingsLetsUserPickOffOrDuration() {
        app(signedIn = false, downloads = false)
        show {
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                playbackSection.content(model)
            }
        }
        screen.mainClock.autoAdvance = true
        assertEquals(0, services.playingPrefs.coverSeekSecs.value)

        for (secs in listOf(5, 10, 15, 30)) {
            val label = appContext.getString(R.string.cover_seek_secs, secs)
            screen.onNodeWithText(label).performScrollTo().performClick()
            screen.waitForIdle()
            assertEquals(secs, services.playingPrefs.coverSeekSecs.value)
        }
        screen.onAllNodesWithText(appContext.getString(R.string.off)).onLast().performScrollTo().performClick()
        screen.waitForIdle()
        assertEquals(0, services.playingPrefs.coverSeekSecs.value)
    }
}
