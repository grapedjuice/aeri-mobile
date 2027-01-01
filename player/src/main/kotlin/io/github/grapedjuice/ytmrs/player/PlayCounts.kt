package io.github.grapedjuice.ytmrs.player

/**
 * How many counted plays ([Play.counts]) each song has over the whole history, and each album's
 * and artist's songs together. Songs never played aren't in it. A music video played as its song
 * version counts for the video's id too, as lists hold it under that one.
 */
class PlayCounts private constructor(
    /** By song id, and by the id a list listed a music video by when it played as its song. */
    val songs: Map<String, Int>,

    /** By album id. */
    val albums: Map<String, Int>,

    /** By artist channel id. */
    val artists: Map<String, Int>,
) {
    constructor(plays: List<Play>) : this(bySong(plays), byAlbum(plays), byArtist(plays))

    /** [this] with one more counted play [p], without reading the history again. */
    fun plus(p: Play): PlayCounts {
        if (!p.counts) return this
        val s = HashMap(songs)
        s.merge(p.song.id, 1, Int::plus)
        p.listedId?.let { s.merge(it, 1, Int::plus) }
        val a = HashMap(albums)
        p.song.album?.id?.let { a.merge(it, 1, Int::plus) }
        val r = HashMap(artists)
        for (id in p.song.artists.mapNotNull { it.id }.distinct()) r.merge(id, 1, Int::plus)
        return PlayCounts(s, a, r)
    }

    companion object {
        /** Nothing played yet. */
        val NONE = PlayCounts(emptyMap(), emptyMap(), emptyMap())

        private fun bySong(plays: List<Play>): Map<String, Int> {
            val m = HashMap<String, Int>()
            for (p in plays) {
                if (!p.counts) continue
                m.merge(p.song.id, 1, Int::plus)
                p.listedId?.let { m.merge(it, 1, Int::plus) }
            }
            return m
        }

        private fun byAlbum(plays: List<Play>): Map<String, Int> {
            val m = HashMap<String, Int>()
            for (p in plays) {
                if (!p.counts) continue
                p.song.album?.id?.let { m.merge(it, 1, Int::plus) }
            }
            return m
        }

        private fun byArtist(plays: List<Play>): Map<String, Int> {
            val m = HashMap<String, Int>()
            for (p in plays) {
                if (!p.counts) continue
                // A song credited to the same channel twice counts once for it.
                for (id in p.song.artists.mapNotNull { it.id }.distinct()) m.merge(id, 1, Int::plus)
            }
            return m
        }
    }
}
