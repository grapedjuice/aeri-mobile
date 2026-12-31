package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class HistoryTest {
    private fun t(id: String) = Track(id, "song $id")

    @Test
    fun newestFirstEachOnce() {
        var h = emptyList<Track>()
        for (id in listOf("a", "b", "c", "a")) h = HistoryList.record(h, t(id))
        assertEquals(listOf("a", "c", "b"), h.map { it.id })
    }

    @Test
    fun keptToItsBound() {
        var h = emptyList<Track>()
        for (i in 0 until HistoryList.MAX + 50) h = HistoryList.record(h, t("s$i"))
        assertEquals(HistoryList.MAX, h.size)
        assertEquals("s${HistoryList.MAX + 49}", h.first().id)
        assertEquals("s50", h.last().id)
        assertEquals(listOf("x", "s249"), HistoryList.record(h, t("x"), max = 2).map { it.id })
    }

    /** The count file an older version kept is deleted too when the history is cleared. */
    @Test
    fun clearingAlsoDeletesTheOldCountFile() {
        val dir = kotlin.io.path.createTempDirectory("history").toFile()
        try {
            val old = java.io.File(dir, "play_counts.json").apply { writeText("""{"a":2}""") }
            val h = History { java.io.File(dir, "history.json") }
            h.clear()
            val until = System.currentTimeMillis() + 5_000
            while (old.exists() && System.currentTimeMillis() < until) Thread.sleep(10)
            assertFalse(old.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun normalizationTurnsLoudSongsDownAndQuietOnesUp() {
        assertEquals(1f, Normalization.Off.gain(6f))
        assertEquals(1f, Normalization.Off.raise(-6f))
        assertEquals(1f, Normalization.Normal.gain(-4f))
        assertEquals(1f, Normalization.Normal.gain(null))
        assertEquals(0.5012f, Normalization.Normal.gain(6f), 0.001f)
        // Up is the sound chain's to do, and 6 dB at most.
        assertEquals(1.5849f, Normalization.Normal.raise(-4f), 0.001f)
        assertEquals(1.9953f, Normalization.Normal.raise(-15f), 0.001f)
        assertEquals(1f, Normalization.Normal.raise(3f))
        assertEquals(1f, Normalization.Normal.raise(null))
        // Quiet: to a level 5 dB lower.
        assertEquals(0.2818f, Normalization.Quiet.gain(6f), 0.001f)
        assertEquals(0.7079f, Normalization.Quiet.gain(-2f), 0.001f)
        assertEquals(0.5623f, Normalization.Quiet.gain(null), 0.001f)
        assertEquals(1.2589f, Normalization.Quiet.raise(-7f), 0.001f)
        assertEquals(-3f, Normalization.Quiet.db(-2f))
    }

    @Test
    fun playsAreCountedAndTheLeastPlayedGoFirst() {
        val t = { id: String -> Track(id, "song $id", listOf(Link("Artist", "UC1"))) }
        fun play(id: String, heard: Long = 150_000, length: Long? = 200_000) =
            Play(t(id), startedMs = 1_000, utcOffsetMin = 0, heardMs = heard, lengthMs = length, ended = PlayEnd.Done)
        // a: two plays that count and a skip; b: one that counts; c: heard too little; d: never played.
        val counts = PlayCounts(listOf(play("a"), play("a"), play("a", heard = 10_000), play("b"), play("c", heard = 20_000)))
        assertEquals(2, counts.songs["a"])
        assertEquals(1, counts.songs["b"])
        assertEquals(null, counts.songs["c"])
        assertEquals(null, counts.songs["d"])
        assertEquals(3, counts.artists["UC1"])
        // A music video played as its song version counts for the video's id too, as lists hold it.
        val video = Play(t("s1"), startedMs = 1_000, utcOffsetMin = 0, heardMs = 150_000, lengthMs = 200_000, ended = PlayEnd.Done, listedId = "v1")
        val both = PlayCounts(listOf(video))
        assertEquals(1, both.songs["s1"])
        assertEquals(1, both.songs["v1"])
        // A play of the song itself, not from a video listing, counts for its own id only.
        assertEquals(1, PlayCounts(listOf(play("s1"))).songs["s1"])
        // One song credited to the same channel twice counts once for it.
        val twice = Track("d1", "Duet", listOf(Link("Ann", "UC1"), Link("Ann alias", "UC1")))
        assertEquals(1, PlayCounts(listOf(Play(twice, 1_000, 0, 150_000, 200_000, PlayEnd.Done))).artists["UC1"])
    }
}
