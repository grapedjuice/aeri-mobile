package io.github.grapedjuice.ytmrs.player

import android.media.AudioManager
import android.os.Looper
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A cover's clip as it comes and goes, and that it leaves the music alone. Nothing is decoded: its file isn't there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class CoverLoopTest {
    private val context = RuntimeEnvironment.getApplication()
    private val told = mutableListOf<String>()

    private val loop = CoverLoop(
        context, File(context.cacheDir, "no-such-clip.mp4"),
        object : CoverLoop.Events {
            override fun sized(ratio: Float) { told += "sized" }
            override fun rendered() { told += "rendered" }
            override fun failed() { told += "failed" }
        },
    )

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @After
    fun stop() = loop.release()

    @Test
    fun releasedTwiceItSaysNothingMore() {
        loop.start()
        loop.release()
        loop.release()
        told.clear()
        pass(1_000)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun releasedBeforeItsStartItNeverStarts() {
        loop.release()
        loop.start()
        pass(1_000)
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun playingMayBeSetAfterItsRelease() {
        loop.start()
        loop.release()
        loop.playing = true
        loop.playing = false
        pass(1_000)
    }

    @Test
    fun itAsksForNoAudioFocus() {
        loop.playing = true
        loop.start()
        pass(1_000)
        assertNull(shadowOf(context.getSystemService(AudioManager::class.java)).lastAudioFocusRequest)
    }
}
