package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.cast.RemoteError
import io.github.grapedjuice.ytmrs.cast.SongProblem
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/** The player's error for a song that failed on a receiver. In English it reads as the cast module's own message does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class CastWordsTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun everyReasonIsPutInWords() {
        val says = listOf(
            SongProblem.CouldNotPlay("Test TV") to "Test TV could not play it",
            SongProblem.CouldNotPlay("Test TV", "error 104") to "Test TV could not play it (error 104)",
            SongProblem.StoppedWithoutPlaying("TV") to "TV stopped without playing it",
            SongProblem.NotPlayed to "The song could not be played",
            SongProblem.NotSent to "the song could not be sent",
            SongProblem.Lost("TV") to "Lost TV",
            SongProblem.HungUp("TV") to "TV hung up",
            SongProblem.StoppedAnswering("TV") to "TV stopped answering",
            SongProblem.NotConnected("TV") to "Not connected to TV",
            SongProblem.NoPlayer("TV") to "TV did not open its media player",
            SongProblem.PlayerRefused("TV", "NOT_ALLOWED") to "TV would not open its media player (NOT_ALLOWED)",
            SongProblem.ActionRefused("Play", null) to "Play was refused",
            SongProblem.ActionRefused("Seek", "710, Seek mode not supported") to "Seek was refused (710, Seek mode not supported)",
            SongProblem.TypeNotPlayed("audio/webm", null) to "It does not play audio/webm",
            SongProblem.TypeNotPlayed("audio/webm", "audio/mpeg") to "It does not play audio/webm (it lists audio/mpeg)",
            SongProblem.OnlyInPieces to "this network only lets the song through in pieces",
            SongProblem.NoAacFile to "the song has no AAC file",
            SongProblem.NotFound("IOException") to "the song could not be found (IOException)",
            SongProblem.NotRead("IOException") to "the song could not be read (IOException)",
        )
        for ((problem, words) in says) assertEquals(words, context.castWords(problem))
    }

    @Test
    fun wordsWithoutAReasonAreShownAsTheyCame() {
        assertEquals("Source error: 503", context.castWords(RemoteError("Source error: 503")))
        assertEquals("Lost TV", context.castWords(RemoteError("for the log", SongProblem.Lost("TV"))))
    }
}
