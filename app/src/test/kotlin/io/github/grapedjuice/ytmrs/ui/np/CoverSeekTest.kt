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

    @Test
    fun songChangeIgnoresFastTapsUntilPauseAndIgnoresOldSeekHold() {
        val tracker = CoverTapTracker(minGapMs = 40L, maxGapMs = 300L, burstGapMs = 650L, pauseGapMs = 650L)

        // Active burst on song-1.
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 1000, upMs = 1040, burstActive = false, song = "song-1"))
        assertEquals(1, tracker.onTap(300f, 400f, downMs = 1180, upMs = 1220, burstActive = false, song = "song-1"))

        // Keeping up rapid taps across song-2 stays ignored (neither seeks nor starts a double-tap).
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 1340, upMs = 1380, burstActive = true, song = "song-2"))
        assertEquals(0, tracker.onTap(310f, 400f, downMs = 1520, upMs = 1560, burstActive = false, song = "song-2"))
        assertEquals(0, tracker.onTap(305f, 400f, downMs = 1760, upMs = 1800, burstActive = false, song = "song-2"))

        // Only after a 650 ms pause does tapping start a fresh double-tap on song-2.
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 2450, upMs = 2490, burstActive = false, song = "song-2"))
        assertEquals(1, tracker.onTap(310f, 400f, downMs = 2630, upMs = 2670, burstActive = false, song = "song-2"))

        // CoverSeekState switching songs must not carry over old song's SeekHold or burst secs.
        var pos = 180_000L
        val seeks = mutableListOf<Long>()
        val hold = SeekHold()
        val state = CoverSeekState({ true }, { pos }, { pos = it; seeks += it }, hold)
        assertTrue(state.seek(1, 15, song, Offset(300f, 200f), nowMs = 100))
        assertEquals(195_000L, hold.shown(pos))

        pos = 2_000L
        val song2 = PlayerState(mediaId = "song-2", durationMs = 210_000L, turns = 1)
        assertTrue(state.seek(1, 15, song2, Offset(300f, 200f), nowMs = 250))
        assertEquals(listOf(195_000L, 17_000L), seeks)
        assertEquals(15, state.secs)
    }

    @Test
    fun repeatOneAndSongEndIgnoreTapsUntilPauseEvenWithSameSongId() {
        val tracker = CoverTapTracker(minGapMs = 40L, maxGapMs = 300L, burstGapMs = 650L, pauseGapMs = 650L)

        // Initial burst on song-1 at turn 0.
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 1000, upMs = 1040, burstActive = false, song = "song-1", turn = 0))
        assertEquals(1, tracker.onTap(300f, 400f, downMs = 1180, upMs = 1220, burstActive = false, song = "song-1", turn = 0))

        // Repeat One increments turn while keeping mediaId identical; fast taps must stay ignored.
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 1350, upMs = 1390, burstActive = true, song = "song-1", turn = 1))
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 1540, upMs = 1580, burstActive = false, song = "song-1", turn = 1))
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 2000, upMs = 2040, burstActive = false, song = "song-1", turn = 1))

        // Once 650 ms passes with no taps, double-tap works again.
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 2690, upMs = 2730, burstActive = false, song = "song-1", turn = 1))
        assertEquals(1, tracker.onTap(300f, 400f, downMs = 2870, upMs = 2910, burstActive = false, song = "song-1", turn = 1))

        // Song running out (turn 2 signaled cleanly via onTurn) blocks immediate taps and keeps blocking
        // until a full 650 ms pause passes after the latest ignored tap.
        assertTrue(tracker.onTurn(song = "song-1", turn = 2))
        val seqAfterEnd = tracker.coolSeq
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 3000, upMs = 3040, burstActive = false, song = "song-1", turn = 2))
        tracker.finishCoolDown(seqAfterEnd) // Stale timer before the tap at 3040 must not end cooldown early.
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 3190, upMs = 3230, burstActive = false, song = "song-1", turn = 2))
        assertTrue(tracker.coolingDown)
        tracker.finishCoolDown(tracker.coolSeq)
        assertFalse(tracker.coolingDown)

        // Quiet 650 ms end waits cleanly when finishCoolDown matches without taps in between.
        assertTrue(tracker.onTurn(song = "song-1", turn = 3))
        tracker.finishCoolDown(tracker.coolSeq)
        assertEquals(0, tracker.onTap(300f, 400f, downMs = 4000, upMs = 4040, burstActive = false, song = "song-1", turn = 3))
        assertEquals(1, tracker.onTap(300f, 400f, downMs = 4180, upMs = 4220, burstActive = false, song = "song-1", turn = 3))
    }

    @Test
    fun jamGuestWithControlSendsOneSeekAtEndOfBurst() {
        var playerPos = 45_000L
        val seeks = mutableListOf<Long>()
        val hold = SeekHold()
        val state = CoverSeekState(
            canSeek = { true },
            positionMs = { playerPos },
            seekTo = { seeks += it },
            hold = hold,
            isGuest = { true },
        )

        // Multiple extra taps update SeekHold and overlay secs, without calling seekTo.
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 100))
        assertEquals(55_000L, hold.shown(playerPos, "song-1"))
        assertEquals(10, state.secs)
        assertTrue(seeks.isEmpty())

        assertTrue(state.seek(1, 10, song, Offset(310f, 200f), nowMs = 250))
        assertEquals(65_000L, hold.shown(playerPos, "song-1"))
        assertEquals(20, state.secs)
        assertTrue(seeks.isEmpty())

        assertTrue(state.seek(1, 10, song, Offset(320f, 200f), nowMs = 400))
        assertEquals(75_000L, hold.shown(playerPos, "song-1"))
        assertEquals(30, state.secs)
        assertTrue(seeks.isEmpty())

        // Finishing the burst on the same song sends one seek with the final target.
        state.finishBurst(songId = "song-1", nowMs = 1150)
        assertEquals(listOf(75_000L), seeks)
        assertFalse(state.active)
        assertEquals(75_000L, hold.shown(playerPos, "song-1"))
    }

    @Test
    fun jamGuestBurstCommitsOnSameSongDismissDropsOnSongChangeAndRespectsControlOrSeekBar() {
        var playerPos = 60_000L
        var guestControl = true
        val seeks = mutableListOf<Long>()
        val hold = SeekHold()
        val state = CoverSeekState(
            canSeek = { guestControl },
            positionMs = { playerPos },
            seekTo = { seeks += it },
            hold = hold,
            isGuest = { true },
        )

        // Switching sides mid-burst still sends only the net target when dismissed on the same song.
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 100))
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 220))
        assertTrue(state.seek(-1, 10, song, Offset(100f, 200f), nowMs = 360))
        assertEquals(-10, state.secs)
        assertTrue(seeks.isEmpty())
        state.clear(commitForSong = "song-1", nowMs = 500)
        assertEquals(listOf(70_000L), seeks)

        // Song changing before finishBurst discards the pending guest seek so the next song is untouched.
        seeks.clear()
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 1000))
        state.finishBurst(songId = "song-2", nowMs = 1750)
        assertTrue(seeks.isEmpty())

        // Dragging the seek bar mid-burst supersedes the pending cover seek.
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 2000))
        hold.letGo(120_000L, "song-1", now = 2100)
        state.finishBurst(songId = "song-1", nowMs = 2750)
        assertTrue(seeks.isEmpty())

        // Losing control mid-burst clears SeekHold and reports refusal instead of moving to the pending spot.
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 3000))
        guestControl = false
        state.finishBurst(songId = "song-1", nowMs = 3750)
        assertFalse(hold.on)
        assertEquals(listOf(60_000L), seeks)
    }

    @Test
    fun jamGuestDropsPendingSeekWhenSkipSwipeOrQueueJumpOccurs() {
        val seeks = mutableListOf<Long>()
        val hold = SeekHold()
        var skips = 0
        val state = CoverSeekState(
            canSeek = { true },
            positionMs = { 60_000L },
            seekTo = { seeks += it },
            hold = hold,
            isGuest = { true },
            skipCount = { skips },
        )

        // Pending guest seek followed immediately by a synchronous skip/queue-jump count change is dropped
        // even if finishBurst runs on the same song ID (e.g., Previous restarting the song).
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 100))
        assertTrue(seeks.isEmpty())
        skips++
        state.finishBurst(songId = "song-1", nowMs = 850)
        assertTrue(seeks.isEmpty())

        // Even dismiss-commit on the same song drops a superseded seek after skipCount changed.
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 1000))
        skips++
        state.clear(commitForSong = "song-1", nowMs = 1100)
        assertTrue(seeks.isEmpty())

        // Explicit clear() on swipe start or Transport press drops the pending seek and clears the hold.
        assertTrue(state.seek(1, 10, song, Offset(300f, 200f), nowMs = 2000))
        assertTrue(hold.on)
        state.clear()
        assertFalse(hold.on)
        state.finishBurst(songId = "song-1", nowMs = 2750)
        assertTrue(seeks.isEmpty())
    }
}
