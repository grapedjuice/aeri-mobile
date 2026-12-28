package io.github.grapedjuice.ytmrs.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.YtmTheme
import io.github.grapedjuice.ytmrs.ui.rememberUi
import io.github.grapedjuice.ytmrs.ui.settings.DiscordPage
import io.github.grapedjuice.ytmrs.ui.uiFont
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class DiscordPageTest {
    @get:Rule
    val rule = createComposeRule()

    @After
    fun tidy() {
        uiFont = null
    }

    @Test
    fun rendersTogglesPreviewAndDownloadSheet() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val model = AppModel.get(context)
        val player = PlayerController(context)
        rule.setContent {
            YtmTheme(Palette.tokens(null, LocalSpec.current)) {
                CompositionLocalProvider(LocalUi provides rememberUi(model, player)) {
                    DiscordPage(model = model)
                }
            }
        }

        rule.onNodeWithText("Rich Presence").assertIsDisplayed()
        rule.onNodeWithText("Show when paused").assertIsDisplayed()
        rule.onNodeWithText("Hide details").assertIsDisplayed()

        // Tapping Rich Presence when component is not installed opens the download confirmation sheet.
        rule.onNodeWithText("Rich Presence").performClick()
        rule.onNodeWithText("Download Discord component?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").assertIsDisplayed()
        rule.onNodeWithText("Download").assertIsDisplayed()
    }
}
