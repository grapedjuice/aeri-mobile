package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.jam.Cmd
import kotlinx.coroutines.flow.MutableStateFlow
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

/** Covers [PlayerController.state] turns and [JamSession.skips] across UI and headset/notification paths. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class CoverSeekPlayerTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var phone: LinkedPhone
    private lateinit var service: ServiceController<PlaybackService>
    private lateinit var sessionPlayer: Player
    private lateinit var media: MediaController
    private lateinit var player: PlayerController
    private lateinit var listener: Player.Listener

    @Before
    fun start() {
        phone = LinkedPhone(context)
        service = Robolectric.buildService(PlaybackService::class.java).create()
        val session = LinkedPhone.field(service.get(), "session").get(service.get()) as MediaSession
        sessionPlayer = session.player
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

    private fun events(event: Int) = Player.Events(FlagSet.Builder().add(event).build())

    @Suppress("UNCHECKED_CAST")
    private fun setJam(state: JamState) {
        (LinkedPhone.field(phone.services.jam, "_state").get(phone.services.jam) as MutableStateFlow<JamState>).value = state
    }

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
    fun jamSessionCountsGuestSkipsFromNotificationHeadsetAndQueueJumpButNotSeeks() {
        val jam = phone.services.jam
        setJam(JamState(active = true, code = "ROOM", welcomed = true, host = false, control = true, playNow = true))
        assertEquals(0, jam.skips.value)

        // Same-song seek, play/pause toggle, and queueing do not count as leaving the song.
        jam.request(Cmd.Seek(25_000L))
        jam.guestToggle()
        jam.request(Cmd.Add(Track("queued-id", "Queued")))
        assertEquals(0, jam.skips.value)

        // Notification / headset skips go through JamGuardPlayer (MediaSession's player) -> JamSession.request.
        sessionPlayer.seekToNext()
        assertEquals(1, jam.skips.value)

        sessionPlayer.seekToPrevious()
        assertEquals(2, jam.skips.value)

        // Queue jump (Up Next / Auto / notification index jump) and Play Now count too.
        player.skipTo(2)
        assertEquals(3, jam.skips.value)

        jam.guestPlay(Track("other-id", "Other Song"), card = true)
        assertEquals(4, jam.skips.value)

        // A guest without control cannot skip, so skips does not move.
        setJam(JamState(active = true, code = "ROOM", welcomed = true, host = false, control = false))
        sessionPlayer.seekToNext()
        assertEquals(4, jam.skips.value)
    }
}
