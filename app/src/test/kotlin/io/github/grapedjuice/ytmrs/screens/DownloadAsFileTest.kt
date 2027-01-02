package io.github.grapedjuice.ytmrs.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.PickBar
import io.github.grapedjuice.ytmrs.ui.SongMenu
import io.github.grapedjuice.ytmrs.ui.SongPicks
import io.github.grapedjuice.ytmrs.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Save as file: in the menu of a downloaded song, and for several of them at once. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class DownloadAsFileTest : OfflineScreens() {
    private lateinit var ui: Ui
    private val here = Track("Slow Ferry", "Slow Ferry", emptyList())
    private val also = Track("Harbor Lights", "Harbor Lights", emptyList())
    private val online = Track("Not here", "Not here", emptyList())

    private fun menu(track: Track) = show {
        ui = LocalUi.current
        Column { SongMenu(ui, track) }
    }

    /** With no folder picked yet, that is asked for first. */
    @Test
    fun aDownloadedSongHasItInItsMenu() {
        app()
        menu(here)
        picture("save_as_file_menu")
        screen.onNodeWithText("Save as file").performClick()
        settle()
        assertEquals(listOf(here.id), ui.filesToSave)
    }

    @Test
    fun aSongThatIsNotDownloadedDoesNot() {
        app()
        menu(online)
        screen.onNodeWithText("Download").assertExists()
        screen.onNodeWithText("Save as file").assertDoesNotExist()
    }

    private fun bar(vararg tracks: Track, download: Boolean = true) {
        val picks = SongPicks()
        val ids = tracks.map { it.id }
        picks.start()
        picks.all(ids)
        show {
            ui = LocalUi.current
            PickBar(picks, here = true, tracks.toList(), ids, source = null, download = download, remove = {})
        }
    }

    @Test
    @Config(qualifiers = SMALL)
    fun pickedDownloadsAreSavedAtOnce() {
        app()
        bar(here, also)
        picture("save_as_files_bar")
        screen.onNodeWithContentDescription("Download").assertDoesNotExist()
        screen.onNodeWithContentDescription("Save as files").performClick()
        settle()
        assertEquals(listOf(here.id, also.id), ui.filesToSave)
    }

    /** Library › Downloaded also lists what is still on its way or failed. */
    @Test
    fun onlyFinishedOnesCount() {
        app()
        bar(here, online, download = false)
        screen.onNodeWithContentDescription("Save as files").performClick()
        settle()
        assertEquals(listOf(here.id), ui.filesToSave)
    }

    @Test
    fun withNoneFinishedItSaysSo() {
        app()
        bar(online, download = false)
        screen.onNodeWithContentDescription("Save as files").performClick()
        settle()
        assertNull(ui.filesToSave)
        assertEquals("These songs aren't downloaded yet", ui.toast?.text)
    }

    /** One that isn't here yet: the rest of them can still be downloaded. */
    @Test
    fun pickedWithOneThatIsNotDownloadedTheyDownload() {
        app()
        bar(here, online)
        screen.onNodeWithContentDescription("Download").assertExists()
        screen.onNodeWithContentDescription("Save as files").assertDoesNotExist()
        assertNull(ui.filesToSave)
    }
}
