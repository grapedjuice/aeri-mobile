package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.cast.CastLinkException
import io.github.grapedjuice.ytmrs.cast.LinkProblem
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** What the playback log says: nothing that names a speaker or a song, and how long a song played. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class PlaybackLogTest {
    @Test
    fun aSpeakersErrorIsToldByItsKindsAlone() {
        val causes = listOf(IllegalStateException("Anna's bedroom speaker could not play it"), RuntimeException("Anna's bedroom speaker"))
        assertEquals("IllegalStateException <- RuntimeException", errorText(PlaybackException.ERROR_CODE_REMOTE_ERROR, causes))
        assertEquals("CastLinkException (UNREACHABLE)", castFailure(CastLinkException("Could not reach Anna's bedroom speaker", problem = LinkProblem.UNREACHABLE)))
    }

    @Test
    fun aFormatKeepsItsTypeAndRateButNotItsLabel() {
        val format = Format.Builder().setId("1").setLabel("1) Some (Song").setSampleMimeType("audio/opus").setSampleRate(48000).setChannelCount(2).build()
        assertEquals("error, format=Format(…, audio/opus, 48000 Hz), format_supported=YES", withoutFormats("error, format=$format, format_supported=YES"))
        assertFalse("Song" in withoutFormats("$format and $format"))
    }

    @Test
    fun aFormatWithoutItsEndTakesTheRestWithIt() = assertEquals("failed: Format(…)", withoutFormats("failed: Format(1, Some (Song"))

    @Test
    fun theLineSaysHowLongTheOneBeforePlayed() {
        var now = 0L
        var position = 0L
        val lines = ArrayList<String>()
        val player = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Player::class.java)) { _, m, _ ->
            when (m.name) {
                "getDuration" -> 213_000L
                "getCurrentPosition" -> position
                "getPlaybackState" -> Player.STATE_READY
                "getCurrentTimeline" -> Timeline.EMPTY
                else -> error(m.name)
            }
        } as Player
        val log = PlaybackLog(player, clock = { now }, log = { lines += it })
        fun song(id: String) = MediaItem.Builder().setMediaId(id).setMediaMetadata(MediaMetadata.EMPTY).build()
        log.onMediaItemTransition(song("a"), Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        log.onIsPlayingChanged(true)
        now = 40_000
        log.onIsPlayingChanged(false)
        // Paused: not counted.
        now = 100_000
        log.onIsPlayingChanged(true)
        now = 121_000
        position = 90_000
        log.onMediaItemTransition(song("b"), Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
        now = 131_000
        log.onMediaItemTransition(song("c"), Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        assertEquals(
            listOf(
                "song a (playlist changed)",
                "song b (seek, the one before played 61 s of 213 s)",
                "song c (auto, the one before played 10 s of 213 s, started at 90 s)",
            ),
            lines,
        )
    }
}
