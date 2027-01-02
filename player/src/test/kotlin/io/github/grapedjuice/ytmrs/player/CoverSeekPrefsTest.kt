package io.github.grapedjuice.ytmrs.player

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class CoverSeekPrefsTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun read(): Int = runBlocking { PlayingPrefs(context).also { it.loaded.await() }.coverSeekSecs.value }

    @Test
    fun offByDefaultAndEveryChoicePersists() {
        assertEquals(0, CoverSeek.DEFAULT_SECS)
        assertEquals(listOf(0, 5, 10, 15, 30), CoverSeek.CHOICES)
        assertEquals(0, read())

        val prefs = PlayingPrefs(context)
        runBlocking { prefs.loaded.await() }
        for (secs in CoverSeek.CHOICES) {
            prefs.setCoverSeekSecs(secs)
            assertEquals(secs, prefs.coverSeekSecs.value)
            runBlocking { assertTrue(prefs.flush()) }
            assertEquals(secs, read())
        }
    }

    @Test
    fun unexpectedSavedValuesSnapToNearestChoice() {
        assertEquals(0, CoverSeek.nearest(-5))
        assertEquals(5, CoverSeek.nearest(7))
        assertEquals(15, CoverSeek.nearest(20))
        assertEquals(30, CoverSeek.nearest(60))

        context.getSharedPreferences("playing", Context.MODE_PRIVATE).edit().putInt("cover_seek_secs", 14).commit()
        assertEquals(15, read())
    }

    @Test
    fun backupKindAcceptsOnlyNumbers() {
        assertTrue(SettingsKinds.fits("playing", "cover_seek_secs", 10, null))
        assertFalse(SettingsKinds.fits("playing", "cover_seek_secs", "10", null))
        assertFalse(SettingsKinds.fits("playing", "cover_seek_secs", true, null))
    }
}
