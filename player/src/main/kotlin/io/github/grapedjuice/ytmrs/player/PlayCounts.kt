package io.github.grapedjuice.ytmrs.player

/**
 * How many counted plays ([Play.counts]) each song has over the whole history, and each album's
 * and artist's songs together. Songs never played aren't in it. A music video played as its song
 * version counts for the video's id too, as lists hold it under that one.
 */
class PlayCounts(plays: List<Play>) {
    /** By song id, and by the id a list listed a music video by when it played as its song. */
    val songs: Map<String, Int>

    /** By album id. */
    val albums: Map<String, Int>

    /** By artist channel id. */
    val artists: Map<String, Int>

    init {
        val bySong = HashMap<String, Int>()
        val byAlbum = HashMap<String, Int>()
        val byArtist = HashMap<String, Int>()
        for (p in plays) {
            if (!p.counts) continue
            bySong.merge(p.song.id, 1, Int::plus)
            p.listedId?.let { bySong.merge(it, 1, Int::plus) }
            p.song.album?.id?.let { byAlbum.merge(it, 1, Int::plus) }
            // A song credited to the same channel twice counts once for it.
            for (a in p.song.artists.mapNotNull { it.id }.distinct()) byArtist.merge(a, 1, Int::plus)
        }
        songs = bySong
        albums = byAlbum
        artists = byArtist
    }

    companion object {
        /** Nothing played yet. */
        val NONE = PlayCounts(emptyList())
    }
}
