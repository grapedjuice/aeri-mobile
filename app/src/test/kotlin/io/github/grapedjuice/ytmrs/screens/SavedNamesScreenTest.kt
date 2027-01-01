package io.github.grapedjuice.ytmrs.screens

import android.content.res.Resources
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.onNodeWithText
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.OwnList
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.player.ShownComputer
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.np.TopBar
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Now Playing's top bar, where a saved name is said in the listener's language. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class SavedNamesScreenTest : OfflineScreens() {
    @Test
    fun aListOfAerisOwnIsNotNamedAsItWasSaved() {
        app(downloads = false)
        services.queueSettings.source.value = PlaySource(SourceKind.Songs, "as saved", own = OwnList.History)
        show { TopBar(PlayerState(mediaId = "one"), LocalUi.current, QueueView()) }
        screen.onNodeWithText("History").assertExists()
        screen.onNodeWithText("as saved").assertDoesNotExist()
    }

    @Test
    fun aComputerThatGaveNoNameIsNamedByTheStringResource() {
        app(downloads = false)
        val computer = ShownComputer("id", "Computer", connected = true, liked = false)
        show {
            // The English word is the saved one too: only another word shows where it was read from.
            val base = LocalResources.current
            val other = remember(base) {
                @Suppress("DEPRECATION")
                object : Resources(base.assets, base.displayMetrics, base.configuration) {
                    override fun getString(id: Int): String = if (id == R.string.link_unnamed) "Rechner" else super.getString(id)
                }
            }
            CompositionLocalProvider(LocalResources provides other) { TopBar(PlayerState(computer = computer), LocalUi.current, QueueView()) }
        }
        screen.onNodeWithText("Rechner").assertExists()
        screen.onNodeWithText("Computer").assertDoesNotExist()
    }
}
