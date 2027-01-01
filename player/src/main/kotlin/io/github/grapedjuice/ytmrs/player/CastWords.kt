package io.github.grapedjuice.ytmrs.player

import android.content.Context
import io.github.grapedjuice.ytmrs.cast.RemoteError
import io.github.grapedjuice.ytmrs.cast.SongProblem

/** What the player's error says of [error]: the app's words for it, or else the words it came with. */
internal fun Context.castWords(error: RemoteError): String = error.problem?.let(::castWords) ?: error.message

/** Why a song could not be played on a receiver, in words. */
internal fun Context.castWords(problem: SongProblem): String = when (problem) {
    is SongProblem.CouldNotPlay -> problem.code
        ?.let { getString(R.string.cast_song_could_not_play_code, problem.device, it) }
        ?: getString(R.string.cast_song_could_not_play, problem.device)
    is SongProblem.StoppedWithoutPlaying -> getString(R.string.cast_song_stopped, problem.device)
    SongProblem.NotPlayed -> getString(R.string.cast_song_not_played)
    SongProblem.NotSent -> getString(R.string.cast_song_not_sent)
    is SongProblem.Lost -> getString(R.string.cast_song_lost, problem.device)
    is SongProblem.HungUp -> getString(R.string.cast_song_hung_up, problem.device)
    is SongProblem.StoppedAnswering -> getString(R.string.cast_song_stopped_answering, problem.device)
    is SongProblem.NotConnected -> getString(R.string.cast_song_not_connected, problem.device)
    is SongProblem.NoPlayer -> getString(R.string.cast_song_no_player, problem.device)
    is SongProblem.PlayerRefused -> getString(R.string.cast_song_player_refused, problem.device, problem.reason)
    is SongProblem.ActionRefused -> problem.detail
        ?.let { getString(R.string.cast_song_refused_detail, problem.action, it) }
        ?: getString(R.string.cast_song_refused, problem.action)
    is SongProblem.TypeNotPlayed -> problem.listed
        ?.let { getString(R.string.cast_song_type_listed, problem.mimeType, it) }
        ?: getString(R.string.cast_song_type, problem.mimeType)
    SongProblem.OnlyInPieces -> getString(R.string.cast_song_pieces)
    SongProblem.NoAacFile -> getString(R.string.cast_song_no_aac)
    is SongProblem.NotFound -> getString(R.string.cast_song_not_found, problem.kind)
    is SongProblem.NotRead -> getString(R.string.cast_song_not_read, problem.kind)
}
