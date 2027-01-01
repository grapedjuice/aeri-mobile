package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import io.github.grapedjuice.ytmrs.innertube.Track
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Covers [PlayerController] song-turn and skip tracking used by cover double-tap guards. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class CoverSeekPlayerTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var phone: LinkedPhone
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var media: MediaController
    private lateinit var player: PlayerController
    private lateinit var listener: Player.Listener

    @Before
    fun start() {
        phone = LinkedPhone(context)
        service = Robolectric.buildService(PlaybackService::class.java).create()
        val session = LinkedPhone.field(service.get(), "session").get(service.get()) as MediaSession
        val connecting = MediaController.Builder(context, session.token).buildAsync()
        while (!connecting.isDone) {
            phone.pass(20)
            Thread.sleep(5)
        }
        media = connecting.get()
        player = PlayerController(context)
        LinkedPhone.field(player, "controller").set(player, media)
        listener = LinkedPhone.field(player, "listener").get(player) as Player.Listener
        media.addListener(listener)
    }

    @After
    fun stop() {
        media.removeListener(listener)
        media.release()
        service.destroy()
        phone.idle()
        phone.close()
    }

    private fun events(event: Int) = Player.Events(androidx.media3.common.FlagSet.Builder().add(event).build())

    @Test
    fun songTransitionsRepeatsAndEndsAdvanceTurnsEvenWhenSongIdStaysTheSame() {
        val before = player.state.value.turns
        val sameItem = MediaItem.Builder().setMediaId("same-song").build()

        listener.onMediaItemTransition(sameItem, Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
        listener.onEvents(media, events(Player.EVENT_MEDIA_ITEM_TRANSITION))
        val afterRepeat = player.state.value.turns
        assertTrue(afterRepeat > before)

        listener.onPlaybackStateChanged(Player.STATE_ENDED)
        listener.onEvents(media, events(Player.EVENT_PLAYBACK_STATE_CHANGED))
        val afterEnd = player.state.value.turns
        assertTrue(afterEnd > afterRepeat)

        listener.onMediaItemTransition(MediaItem.Builder().setMediaId("other-song").build(), Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        listener.onEvents(media, events(Player.EVENT_MEDIA_ITEM_TRANSITION))
        assertTrue(player.state.value.turns > afterEnd)
    }

    @Test
    fun nextPreviousJumpAndQueueJumpAdvanceSkipsWhileSameSongSeekDoesNot() {
        assertEquals(0, player.skips.value)

        player.seekTo(25_000L)
        assertEquals(0, player.skips.value)

        player.jumpBy(0)
        assertEquals(0, player.skips.value)

        player.next()
        assertEquals(1, player.skips.value)

        player.previousSong()
        assertEquals(2, player.skips.value)

        player.jumpBy(1)
        assertEquals(3, player.skips.value)

        player.jumpBy(-1)
        assertEquals(4, player.skips.value)

        player.skipTo(2)
        assertEquals(5, player.skips.value)

        player.play(Track("other-id", "Other Song"))
        assertEquals(6, player.skips.value)
    }
}
