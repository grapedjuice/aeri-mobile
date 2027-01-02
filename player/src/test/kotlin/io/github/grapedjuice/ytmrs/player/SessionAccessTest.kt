package io.github.grapedjuice.ytmrs.player

import android.Manifest
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What [SessionButtons.onConnect] lets an app do that Media3 does not trust, as one that Android hides from this app. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SessionAccessTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val player = ExoPlayer.Builder(app).build()
    private val session = MediaSession.Builder(app, player).build()
    private val access = SessionButtons(emptyList(), Handler(Looper.getMainLooper()), { controlsMedia(app, it) }) { isSystemApp(app, it) }

    @After
    fun release() {
        session.release()
        player.release()
    }

    @Test
    fun aWatchsAppThatTheSystemLetsControlMediaMayPauseAndSkip() {
        shadowOf(app).grantPermissions(-1, WATCH, Manifest.permission.MEDIA_CONTENT_CONTROL)
        val may = commands("com.samsung.android.waterplugin", WATCH)
        for (command in listOf(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS)) assertTrue(may.contains(command))
    }

    @Test
    fun anAppWithItsNameAloneMayOnlyLook() {
        shadowOf(app).grantPermissions(-1, WATCH, Manifest.permission.MEDIA_CONTENT_CONTROL)
        val may = commands("com.samsung.android.waterplugin", OTHER)
        assertTrue(may.contains(Player.COMMAND_GET_CURRENT_MEDIA_ITEM))
        assertFalse(may.containsAny(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS))
    }

    private fun commands(name: String, uid: Int): Player.Commands {
        val controller = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            name, /* pid= */ 1, uid, /* libraryVersion= */ 0, /* interfaceVersion= */ 0, /* trusted= */ false, Bundle.EMPTY, /* isPackageNameVerified= */ true,
        )
        return access.onConnect(session, controller).availablePlayerCommands
    }

    private companion object {
        const val WATCH = 10_288
        const val OTHER = 10_999
    }
}
