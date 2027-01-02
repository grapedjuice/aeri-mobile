package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.grapedjuice.ytmrs.player.OwnList
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Names that are saved as they are, and said in the listener's language where they are shown. */
@RunWith(RobolectricTestRunner::class)
class SavedNamesTest {
    @get:Rule
    val screen = createComposeRule()

    @Test
    fun aListOfAerisOwnIsNamedAsItIsNowNotAsItWasSaved() {
        val names = LinkedHashMap<OwnList?, String>()
        screen.setContent {
            for (own in OwnList.entries + listOf(null)) names[own] = sourceName(PlaySource(SourceKind.Songs, "as saved", own = own, year = 2026))
        }
        screen.waitForIdle()
        assertEquals(
            mapOf(
                OwnList.Liked to "Liked songs",
                OwnList.Downloads to "Downloads",
                OwnList.Downloaded to "Downloaded",
                OwnList.Uploads to "Uploads",
                OwnList.History to "History",
                OwnList.Recent to "Recently played",
                OwnList.SpeedDial to "Speed dial",
                OwnList.TopSongs to "Top songs",
                OwnList.TopSongsWeek to "Top songs this week",
                OwnList.Charts to "Charts",
                OwnList.Forgotten to "Forgotten favorites",
                OwnList.Recap to "Your top songs 2026",
                null to "as saved",
            ),
            names.toMap(),
        )
    }

    @Test
    fun onlyAComputerThatGaveNoNameIsNamedForIt() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals("Computer", context.computerName("Computer"))
        assertEquals("STUDIO-PC", context.computerName("STUDIO-PC"))
    }
}
