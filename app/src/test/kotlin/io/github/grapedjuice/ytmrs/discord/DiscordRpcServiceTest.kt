package io.github.grapedjuice.ytmrs.discord

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class DiscordRpcServiceTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun componentUrlUsesFixedTag() {
        assertEquals(
            "https://github.com/grapedjuice/aeri-mobile/releases/download/discord-component-1/discord-rpc-arm64-v8a.zip",
            DiscordRuntimeManager.componentUrl("arm64-v8a"),
        )
        assertEquals(4, DiscordRuntimeManager.COMPONENT_HASHES.size)
    }


    @Test
    fun settingsPersistAcrossServiceInstances() {
        val prefs = context.getSharedPreferences("discord_rpc", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val first = DiscordRpcService(context, applicationId = 12345L)
        assertFalse(first.state.value.showWhenPaused)
        assertFalse(first.state.value.hideDetails)

        first.setHideDetails(true)
        first.setShowWhenPaused(true)
        first.setAppName("MyPlayer")
        first.setStatusText(DiscordStatusText.BOTH)
        first.setLine1(DiscordLineField.ARTIST)
        first.setBadge(DiscordBadge.APP_ICON)
        first.setSecondButton(DiscordButton.YOUTUBE)

        val second = DiscordRpcService(context, applicationId = 12345L)
        assertTrue(second.state.value.hideDetails)
        assertTrue(second.state.value.showWhenPaused)
        assertEquals("MyPlayer", second.state.value.appName)
        assertEquals(DiscordStatusText.BOTH, second.state.value.statusText)
        assertEquals(DiscordLineField.ARTIST, second.state.value.line1)
        assertEquals(DiscordBadge.APP_ICON, second.state.value.badge)
        assertEquals(DiscordButton.YOUTUBE, second.state.value.secondButton)

        second.resetPreferences()
        assertFalse(second.state.value.hideDetails)
        assertFalse(second.state.value.showWhenPaused)
        assertEquals("", second.state.value.appName)
    }

    @Test
    fun updatePresenceHandlesPlayingPausedStoppedErrorUploadedAndHideDetails() {
        val prefs = context.getSharedPreferences("discord_rpc", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val service = DiscordRpcService(context, applicationId = 12345L)

        // Playing
        service.updatePresence(
            title = "Song A",
            artist = "Artist A",
            album = "Album A",
            artworkUrl = "https://example.com/a.jpg",
            mediaId = "dQw4w9WgXcQ",
            positionMs = 10_000L,
            durationMs = 180_000L,
            isPlaying = true,
        )
        assertEquals("Song A", service.state.value.previewTitle)
        assertEquals("Artist A", service.state.value.previewArtist)

        // Paused
        service.updatePresence(
            title = "Song A",
            artist = "Artist A",
            album = "Album A",
            artworkUrl = "https://example.com/a.jpg",
            mediaId = "dQw4w9WgXcQ",
            positionMs = 10_000L,
            durationMs = 180_000L,
            isPlaying = false,
        )

        // Uploaded song
        service.updatePresence(
            title = "Uploaded Track",
            artist = "Me",
            album = null,
            artworkUrl = null,
            mediaId = "dQw4w9WgXcQ",
            positionMs = 0L,
            durationMs = 60_000L,
            isPlaying = true,
            uploaded = true,
        )

        // Hidden details
        service.setHideDetails(true)
        assertTrue(service.state.value.hideDetails)

        // Stopped & Error
        service.updatePresence(
            title = "Song A",
            artist = "Artist A",
            album = null,
            artworkUrl = null,
            mediaId = "dQw4w9WgXcQ",
            positionMs = 0L,
            durationMs = 0L,
            isPlaying = false,
            stopped = true,
        )
        service.updatePresence(
            title = "Song A",
            artist = "Artist A",
            album = null,
            artworkUrl = null,
            mediaId = "dQw4w9WgXcQ",
            positionMs = 0L,
            durationMs = 0L,
            isPlaying = false,
            error = true,
        )
    }
}
