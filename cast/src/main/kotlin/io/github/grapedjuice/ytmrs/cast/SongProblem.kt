package io.github.grapedjuice.ytmrs.cast

/**
 * Why a song could not be played on a receiver, for the app to put in words. It reaches the car and
 * the system's media controls as the player's error; the English messages beside it are for the log.
 * [LinkProblem] is the same for a link that could not be made or went away.
 */
sealed interface SongProblem {
    /** [device] said it could not play the song, with [code], its own word for why, if it gave one. */
    data class CouldNotPlay(val device: String, val code: String? = null) : SongProblem

    /** [device] stopped without an error before the song ever played. */
    data class StoppedWithoutPlaying(val device: String) : SongProblem

    /** The song failed and nothing says why. */
    data object NotPlayed : SongProblem

    /** The song could not be sent and nothing says why. */
    data object NotSent : SongProblem

    /** The connection to [device] broke. */
    data class Lost(val device: String) : SongProblem

    data class HungUp(val device: String) : SongProblem

    data class StoppedAnswering(val device: String) : SongProblem

    data class NotConnected(val device: String) : SongProblem

    /** [device], a Chromecast, did not open the app that plays. */
    data class NoPlayer(val device: String) : SongProblem

    /** [device] would not open the app that plays, giving [reason], its own word for why. */
    data class PlayerRefused(val device: String, val reason: String) : SongProblem

    /** A DLNA device refused [action], UPnP's name for it, with [detail]: its error code and words. */
    data class ActionRefused(val action: String, val detail: String?) : SongProblem

    /** The receiver does not play [mimeType]; [listed] is what it says it plays. */
    data class TypeNotPlayed(val mimeType: String, val listed: String?) : SongProblem

    /** The network only gives the song in pieces, which a receiver cannot be sent. */
    data object OnlyInPieces : SongProblem

    data object NoAacFile : SongProblem

    /** Looking the song up failed with [kind], the name of what was thrown. */
    data class NotFound(val kind: String) : SongProblem

    /** Reading the song failed with [kind], the name of what was thrown. */
    data class NotRead(val kind: String) : SongProblem
}

/** A failure that knows its [songProblem]. */
interface Explained {
    val songProblem: SongProblem?
}
