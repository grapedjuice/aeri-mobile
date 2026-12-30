package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.ui.geometry.Offset
import io.github.grapedjuice.ytmrs.player.PlayerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverSeekTest {
    private val song = PlayerState(mediaId = "song-1", durationMs = 200_000L)

    @Test
    fun leftHalfGoesBackAndRightHalfGoesAhead() {
        assertEquals(-1, coverTapDir(0f, 400f))
        assertEquals(-1, coverTapDir(199.9f, 400f))
        assertEquals(1, coverTapDir(200f, 400f))
        assertEquals(1, coverTapDir(400f, 400f))
        assertEquals(0, coverTapDir(50f, 0f))
    }

    @Test
    fun doubleTapOnSameSideSeeksAndOppositeSideDoesNot() {
        val tracker = CoverTapTracker(minGapMs = 40L, maxGapMs = 300L, burstGapMs = 650L)

        // First tap does not seek.
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 1000, upMs = 1040, burstActive = false))
        // Tapping the opposite side starts over instead of seeking.
        assertEquals(0, tracker.onTap(100f, 400f, downMs = 1180, upMs = 1220, burstActive = false))
        // Second tap on the left side within timeout seeks back.
        assertEquals(-1, tracker.onTap(80f, 400f, downMs = 1360, upMs = 1400, burstActive = false))
    }

    @Test
    fun tapsTooFastOrTooSlowDoNotSeek() {
        val tracker = CoverTapTracker(minGapMs = 40L, maxGapMs = 300L, burstGapMs = 650L)

        assertEquals(0, tracker.onTap(300f, 400f, downMs = 1000, upMs = 1040, burstActive = false))
        // Bounce under minGapMs does not seek; updates last tap time.
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 1050, upMs = 1070, burstActive = false))
        // Gap over maxGapMs does not seek.
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 1450, upMs = 1490, burstActive = false))
        // Timely second tap does seek.
        assertEquals(1, tracker.onTap(310f, 400f, downMs = 1620, upMs = 1660, burstActive = false))
    }

    @Test
    fun quickFollowUpTapsExtendBurstOnSameSideOnly() {
        val tracker = CoverTapTracker(minGapMs = 40L, maxGapMs = 300L, burstGapMs = 650L)

        assertEquals(0, tracker.onTap(300f, 400f, downMs = 1000, upMs = 1040, burstActive = false))
        assertEquals(1, tracker.onTap(300f, 400f, downMs = 1180, upMs = 1220, burstActive = false))
        // Third tap 450 ms later (> maxGapMs, <= burstGapMs) keeps seeking forward while burst is active.
        assertEquals(1, tracker.onTap(320f, 400f, downMs = 1670, upMs = 1710, burstActive = true))
        // Single tap on the opposite side ends the burst and waits for a second tap on that side.
        assertEquals(0, tracker.onTap(80f, 400f, downMs = 1900, upMs = 1940, burstActive = true))
        assertEquals(-1, tracker.onTap(90f, 400f, downMs = 2080, upMs = 2120, burstActive = true))
        // Once the burst fades out, a tap past maxGapMs does not seek even within burstGapMs.
        assertEquals(0, tracker.onTap(90f, 400f, downMs = 2600, upMs = 2640, burstActive = false))
    }

    @Test
    fun seekUpdatesPlayerSeekHoldAndAccumulatesBurst() {
        var playerPos = 45_000L
        val seeks = mutableListOf<Long>()
        val hold = SeekHold()
        val state = CoverSeekState(
            canSeek = { true },
            positionMs = { playerPos },
            seekTo = { to ->
                seeks += to
                playerPos = to
            },
            hold = hold,
        )

        // First double-tap forward by 15s.
        assertTrue(state.seek(1, 15, song, Offset(300f, 200f), nowMs = 100))
        assertEquals(listOf(60_000L), seeks)
        assertEquals(60_000L, hold.shown(45_000L))
        assertEquals(1, state.dir)
        assertEquals(15, state.secs)
        assertTrue(state.active)
        assertEquals(1, state.count)

        // Second tap forward in burst even if player has not reported the new position yet.
        playerPos = 45_000L
        assertTrue(state.seek(1, 15, song, Offset(310f, 210f), nowMs = 300))
        assertEquals(listOf(60_000L, 75_000L), seeks)
        assertEquals(75_000L, hold.shown(45_000L))
        assertEquals(30, state.secs)
        assertEquals(2, state.count)

        // Switching to backward starts a fresh negative burst.
        assertTrue(state.seek(-1, 15, song, Offset(80f, 200f), nowMs = 500))
        assertEquals(listOf(60_000L, 75_000L, 60_000L), seeks)
        assertEquals(-1, state.dir)
        assertEquals(-15, state.secs)

        // Finishing the burst keeps dir/secs for fade-out, then clear resets them.
        state.finishBurst()
        assertFalse(state.active)
        assertEquals(-15, state.secs)
        state.clear()
        assertEquals(0, state.dir)
        assertEquals(0, state.secs)
    }

    @Test
    fun refusedJamGuestDoesNotMoveSeekHoldOrShowOverlay() {
        val seeks = mutableListOf<Long>()
        val hold = SeekHold()
        val state = CoverSeekState(
            canSeek = { false },
            positionMs = { 30_000L },
            seekTo = { seeks += it },
            hold = hold,
        )

        assertFalse(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 100))
        assertEquals(listOf(30_000L), seeks)
        assertFalse(hold.on)
        assertFalse(state.active)
        assertEquals(0, state.secs)
    }

    @Test
    fun stopsAtSongBoundsAndIgnoresDisabledOrEmptySongs() {
        var pos = 0L
        val seeks = mutableListOf<Long>()
        val hold = SeekHold()
        val state = CoverSeekState({ true }, { pos }, { pos = it; seeks += it }, hold)

        // Already at start: going back does nothing.
        assertFalse(state.seek(-1, 10, song, Offset(80f, 200f), nowMs = 100))
        assertTrue(seeks.isEmpty())
        assertFalse(state.active)

        // Disabled or missing song duration: does nothing.
        pos = 30_000L
        assertFalse(state.seek(1, 0, song, Offset(300f, 200f), nowMs = 200))
        assertFalse(state.seek(1, 10, PlayerState(mediaId = null, durationMs = 200_000L), Offset(300f, 200f), nowMs = 300))
        assertFalse(state.seek(1, 10, PlayerState(mediaId = "a", durationMs = 0L), Offset(300f, 200f), nowMs = 400))
        assertTrue(seeks.isEmpty())

        // Near end: seeks up to 1s before the end, then stops incrementing.
        pos = 195_000L
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 500))
        assertEquals(listOf(199_000L), seeks)
        assertEquals(10, state.secs)
        assertFalse(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 700))
        assertEquals(10, state.secs)
    }
}
