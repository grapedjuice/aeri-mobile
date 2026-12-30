package io.github.grapedjuice.ytmrs.discord

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.player.SecretVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class DiscordRpcServiceTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private data class RecordedActivity(
        val title: String,
        val artist: String?,
        val album: String?,
        val appName: String?,
        val largeImageUrl: String?,
        val smallImageUrl: String?,
        val smallText: String?,
        val detailsUrl: String?,
        val stateUrl: String?,
        val largeUrl: String?,
        val buttonLabel: String?,
        val buttonUrl: String?,
        val button2Label: String?,
        val button2Url: String?,
        val startTimestampMs: Long?,
        val endTimestampMs: Long?,
        val statusDisplayType: Int,
        val isPlaying: Boolean,
    )

    private class FakeDiscordSdk : DiscordSocialSdk() {
        val activities = CopyOnWriteArrayList<RecordedActivity>()
        val clearCalls = AtomicInteger(0)
        @Volatile var ready = true

        override fun load(context: Context): Boolean = true
        override fun initialize(applicationId: Long): Boolean = true
        override fun isReady(): Boolean = ready
        override fun updateToken(token: String) {}
        override fun runCallbacks() {}
        override fun consumePresenceResult(): Int = 1
        override fun dispose() {}

        override fun clearActivity() {
            clearCalls.incrementAndGet()
        }

        override fun setActivity(
            title: String,
            artist: String?,
            album: String?,
            appName: String?,
            largeImageUrl: String?,
            smallImageUrl: String?,
            smallText: String?,
            detailsUrl: String?,
            stateUrl: String?,
            largeUrl: String?,
            buttonLabel: String?,
            buttonUrl: String?,
            button2Label: String?,
            button2Url: String?,
            startTimestampMs: Long?,
            endTimestampMs: Long?,
            statusDisplayType: Int,
            isPlaying: Boolean,
        ) {
            activities += RecordedActivity(
                title = title,
                artist = artist,
                album = album,
                appName = appName,
                largeImageUrl = largeImageUrl,
                smallImageUrl = smallImageUrl,
                smallText = smallText,
                detailsUrl = detailsUrl,
                stateUrl = stateUrl,
                largeUrl = largeUrl,
                buttonLabel = buttonLabel,
                buttonUrl = buttonUrl,
                button2Label = button2Label,
                button2Url = button2Url,
                startTimestampMs = startTimestampMs,
                endTimestampMs = endTimestampMs,
                statusDisplayType = statusDisplayType,
                isPlaying = isPlaying,
            )
        }
    }

    private fun newEnabledService(fakeSdk: FakeDiscordSdk): DiscordRpcService {
        val prefs = context.getSharedPreferences("discord_rpc", Context.MODE_PRIVATE)
        prefs.edit().clear()
            .putBoolean("enabled", true)
            .putString("user_name", "TestUser")
            .putString("user_avatar", "https://example.com/avatar.png")
            .commit()
        val secrets = mapOf(
            "discord_access_token" to "test-token",
            "discord_token_expires_at" to (System.currentTimeMillis() + 7L * 24L * 3600L * 1000L).toString(),
        )
        val fakeRuntime = object : DiscordRuntimeManager(context) {
            override fun isInstalled(): Boolean = true
        }
        return DiscordRpcService(
            context,
            applicationId = 12345L,
            runtimeManager = fakeRuntime,
            sdk = fakeSdk,
            secretReader = { secrets[it] },
        )
    }

    private fun waitUntil(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(25L)
        }
        assertTrue("Timed out waiting for condition", predicate())
    }

    @Test
    fun componentUrlUsesFixedTag() {
        assertEquals(
            "https://github.com/grapedjuice/aeri-mobile/releases/download/discord-component-1/discord-rpc-arm64-v8a.zip",
            DiscordRuntimeManager.componentUrl("arm64-v8a"),
        )
        assertEquals(4, DiscordRuntimeManager.COMPONENT_HASHES.size)
        val sha256Regex = Regex("^[0-9a-f]{64}$")
        DiscordRuntimeManager.COMPONENT_HASHES.forEach { (abi, hash) ->
            assertTrue("Invalid SHA-256 for $abi: $hash", sha256Regex.matches(hash))
        }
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
        first.setSecondButton(DiscordButton.ARTIST)

        val second = DiscordRpcService(context, applicationId = 12345L)
        assertTrue(second.state.value.hideDetails)
        assertTrue(second.state.value.showWhenPaused)
        assertEquals("MyPlayer", second.state.value.appName)
        assertEquals(DiscordStatusText.BOTH, second.state.value.statusText)
        assertEquals(DiscordLineField.ARTIST, second.state.value.line1)
        assertEquals(DiscordBadge.APP_ICON, second.state.value.badge)
        assertEquals(DiscordButton.ARTIST, second.state.value.secondButton)

        second.resetPreferences()
        assertFalse(second.state.value.hideDetails)
        assertFalse(second.state.value.showWhenPaused)
        assertEquals("", second.state.value.appName)
    }

    @Test
    fun updatePresenceHandlesPlayingPausedStoppedErrorUploadedAndHideDetails() {
        val fakeSdk = FakeDiscordSdk()
        val service = newEnabledService(fakeSdk)
        service.setBadge(DiscordBadge.APP_ICON)
        service.setLinkLine2(true)
        service.setLinkArtwork(true)
        service.setSecondButton(DiscordButton.ARTIST)

        // 1. Playing
        service.updatePresence(
            title = "Song A",
            artist = "Artist A",
            album = "Album A",
            artworkUrl = "https://example.com/a.jpg",
            mediaId = "dQw4w9WgXcQ",
            positionMs = 10_000L,
            durationMs = 180_000L,
            isPlaying = true,
            moving = true,
            speed = 2f,
            artistId = "UC123",
        )
        waitUntil { fakeSdk.activities.isNotEmpty() }
        val playing = fakeSdk.activities.last()
        assertEquals("Song A", playing.title)
        assertEquals("Artist A", playing.artist)
        assertEquals("Aeri", playing.appName)
        assertEquals("https://example.com/a.jpg", playing.largeImageUrl)
        assertNotNull(playing.smallImageUrl)
        assertEquals("Aeri", playing.smallText)
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", playing.detailsUrl)
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", playing.stateUrl)
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", playing.largeUrl)
        assertEquals("Listen on YouTube Music", playing.buttonLabel)
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", playing.buttonUrl)
        assertEquals("View Artist", playing.button2Label)
        assertEquals("https://music.youtube.com/channel/UC123", playing.button2Url)
        assertNotNull(playing.startTimestampMs)
        assertNotNull(playing.endTimestampMs)
        assertEquals(90_000L, (playing.endTimestampMs!! - playing.startTimestampMs!!))
        assertEquals(2, playing.statusDisplayType)
        assertTrue(playing.isPlaying)

        // 2. Paused with showWhenPaused = false -> clears card
        val clearsBeforePause = fakeSdk.clearCalls.get()
        service.updatePresence(
            title = "Song A",
            artist = "Artist A",
            album = "Album A",
            artworkUrl = "https://example.com/a.jpg",
            mediaId = "dQw4w9WgXcQ",
            positionMs = 10_000L,
            durationMs = 180_000L,
            isPlaying = false,
            moving = false,
        )
        waitUntil { fakeSdk.clearCalls.get() > clearsBeforePause }

        // 3. Paused with showWhenPaused = true -> far-future timer + paused badge
        service.setShowWhenPaused(true)
        val countBeforePausedShow = fakeSdk.activities.size
        waitUntil { fakeSdk.activities.size > countBeforePausedShow }
        val paused = fakeSdk.activities.last()
        assertFalse(paused.isPlaying)
        assertEquals(4_102_444_800_000L, paused.startTimestampMs)
        assertEquals(4_102_444_800_000L + 180_000L, paused.endTimestampMs)
        assertNotNull(paused.smallImageUrl)

        // 4. Uploaded song -> no YouTube links or buttons
        val countBeforeUploaded = fakeSdk.activities.size
        service.updatePresence(
            title = "Uploaded Track",
            artist = "Me",
            album = null,
            artworkUrl = null,
            mediaId = "dQw4w9WgXcQ",
            positionMs = 0L,
            durationMs = 60_000L,
            isPlaying = true,
            moving = true,
            uploaded = true,
        )
        waitUntil { fakeSdk.activities.size > countBeforeUploaded }
        val uploaded = fakeSdk.activities.last()
        assertEquals("Uploaded Track", uploaded.title)
        assertNull(uploaded.detailsUrl)
        assertNull(uploaded.stateUrl)
        assertNull(uploaded.largeUrl)
        assertNull(uploaded.buttonLabel)
        assertNull(uploaded.buttonUrl)
        assertNull(uploaded.button2Label)
        assertNull(uploaded.button2Url)

        // 5. Hidden details -> publish a populated normal track first, then verify hideDetails clears all fields
        val countBeforePopulated = fakeSdk.activities.size
        service.updatePresence(
            title = "Song B",
            artist = "Artist B",
            album = "Album B",
            artworkUrl = "https://example.com/b.jpg",
            mediaId = "dQw4w9WgXcQ",
            positionMs = 5_000L,
            durationMs = 120_000L,
            isPlaying = true,
            moving = true,
            artistId = "UC123",
        )
        waitUntil { fakeSdk.activities.size > countBeforePopulated }
        val populated = fakeSdk.activities.last()
        assertEquals("https://example.com/b.jpg", populated.largeImageUrl)
        assertNotNull(populated.detailsUrl)
        assertNotNull(populated.buttonLabel)
        assertNotNull(populated.button2Label)

        val countBeforeBoth = fakeSdk.activities.size
        service.setStatusText(DiscordStatusText.BOTH)
        waitUntil { fakeSdk.activities.size > countBeforeBoth }
        assertEquals("Song B - Artist B", fakeSdk.activities.last().title)
        service.setStatusText(DiscordStatusText.LINE_1)

        val countBeforeHide = fakeSdk.activities.size
        service.setHideDetails(true)
        waitUntil { fakeSdk.activities.size > countBeforeHide }
        val hidden = fakeSdk.activities.last()
        assertEquals("", hidden.title)
        assertNull(hidden.artist)
        assertNull(hidden.album)
        assertNull(hidden.largeImageUrl)
        assertNull(hidden.smallImageUrl)
        assertNull(hidden.detailsUrl)
        assertNull(hidden.stateUrl)
        assertNull(hidden.largeUrl)
        assertNull(hidden.buttonLabel)
        assertNull(hidden.buttonUrl)
        assertNull(hidden.button2Label)
        assertNull(hidden.button2Url)
        assertNull(hidden.startTimestampMs)
        assertNull(hidden.endTimestampMs)
        assertEquals(0, hidden.statusDisplayType)

        // 6. Stopped & Error -> clear card even with showWhenPaused = true
        val clearsBeforeStop = fakeSdk.clearCalls.get()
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
        waitUntil { fakeSdk.clearCalls.get() > clearsBeforeStop }

        val clearsBeforeError = fakeSdk.clearCalls.get()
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
        waitUntil { fakeSdk.clearCalls.get() > clearsBeforeError }
    }
}
