package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.ui.geometry.Offset
import io.github.grapedjuice.ytmrs.player.PlayerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure unit checks for [coverTapDir], tap gap thresholds, song bounds, and external hold/control edges. */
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
    fun tapGapsRequireSameSideWithinWindowAndFollowUpWithinBurst() {
        val tracker = CoverTapTracker(minGapMs = 40L, maxGapMs = 300L, burstGapMs = 650L)

        // First tap does not seek; opposite side starts over.
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 1000, upMs = 1040, burstActive = false))
        assertEquals(0, tracker.onTap(100f, 400f, downMs = 1180, upMs = 1220, burstActive = false))
        // Bounce under minGapMs does not seek; updates last tap time.
        assertEquals(0, tracker.onTap(100f, 400f, downMs = 1230, upMs = 1250, burstActive = false))
        // Gap over maxGapMs does not seek; timely next tap starts burst.
        assertEquals(0, tracker.onTap(100f, 400f, downMs = 1650, upMs = 1690, burstActive = false))
        assertEquals(-1, tracker.onTap(90f, 400f, downMs = 1820, upMs = 1860, burstActive = false))

        // Follow-up within burstGapMs extends burst while active, not after overlay fades.
        assertEquals(-1, tracker.onTap(80f, 400f, downMs = 2310, upMs = 2350, burstActive = true))
        assertEquals(0, tracker.onTap(80f, 400f, downMs = 2800, upMs = 2840, burstActive = false))
    }

    @Test
    fun stopsAtSongBoundsAndIgnoresDisabledOrEmptySongs() {
        var pos = 0L
        val seeks = mutableListOf<Long>()
        val state = CoverSeekState({ true }, { pos }, { pos = it; seeks += it }, SeekHold())

        // Already at start: going back does nothing.
        assertFalse(state.seek(-1, 10, song, Offset(80f, 200f), nowMs = 100))
        assertTrue(seeks.isEmpty())
        assertFalse(state.active)

        // Disabled step or missing song/duration: does nothing.
        pos = 30_000L
        assertFalse(state.seek(1, 0, song, Offset(300f, 200f), nowMs = 200))
        assertFalse(state.seek(1, 10, PlayerState(mediaId = null, durationMs = 200_000L), Offset(300f, 200f), nowMs = 300))
        assertFalse(state.seek(1, 10, PlayerState(mediaId = "a", durationMs = 0L), Offset(300f, 200f), nowMs = 400))
        assertTrue(seeks.isEmpty())

        // Near end: seeks up to 1s before the end, then stops incrementing.
        pos = 195_000L
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 500))
        assertEquals(listOf(199_000L), seeks)
        assertFalse(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 700))
    }

    @Test
    fun refusedGuestSeekBarOverrideAndControlLossBehaveSafely() {
        var guestControl = true
        val seeks = mutableListOf<Long>()
        val hold = SeekHold()
        val state = CoverSeekState(
            canSeek = { guestControl },
            positionMs = { 60_000L },
            seekTo = { seeks += it },
            hold = hold,
            isGuest = { true },
        )

        // Dismissing on the same song sends net jump (switching direction within burst).
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 100))
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 220))
        assertTrue(state.seek(-1, 10, song, Offset(100f, 200f), nowMs = 360))
        state.clear(commitForSong = "song-1", nowMs = 500)
        assertEquals(listOf(70_000L), seeks)

        // Dragging the seek bar mid-burst supersedes the pending cover seek.
        seeks.clear()
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 1000))
        hold.letGo(120_000L, "song-1", now = 1100)
        state.finishBurst(songId = "song-1", nowMs = 1750)
        assertTrue(seeks.isEmpty())
        hold.clear()

        // Losing Jam control mid-burst clears SeekHold and reports refusal at current position.
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 2000))
        guestControl = false
        state.finishBurst(songId = "song-1", nowMs = 2750)
        assertFalse(hold.on)
        assertEquals(listOf(60_000L), seeks)

        // Denied upfront leaves SeekHold and overlay inactive.
        seeks.clear()
        assertFalse(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 3000))
        assertFalse(hold.on)
        assertFalse(state.active)
        assertEquals(listOf(60_000L), seeks)
    }
}
