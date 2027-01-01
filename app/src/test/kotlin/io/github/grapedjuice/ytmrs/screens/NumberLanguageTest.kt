package io.github.grapedjuice.ytmrs.screens

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import io.github.grapedjuice.ytmrs.ui.SheetGroupTitle
import io.github.grapedjuice.ytmrs.ui.compact
import io.github.grapedjuice.ytmrs.ui.rememberNumberLocale
import io.github.grapedjuice.ytmrs.ui.settings.Group
import io.github.grapedjuice.ytmrs.ui.uiFont
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The language of numbers and capitals on a screen that is open. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-$PHONE")
class NumberLanguageTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @After
    fun tidy() {
        uiFont = null
    }

    /** The phone's language changes while the screen is open: its activity stays, and its views are told. */
    private fun switchTo(language: String) = rule.runOnUiThread {
        val resources = rule.activity.resources
        val config = Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        @Suppress("DEPRECATION")
        resources.updateConfiguration(config, resources.displayMetrics)
        rule.activity.window.decorView.dispatchConfigurationChanged(config)
        Snapshot.sendApplyNotifications()
    }

    @Test
    fun numbersFollowALanguageChangedWhileTheScreenIsOpen() {
        val azerbaijani = compact(1_200_000, Locale.forLanguageTag("az-AZ"))
        assertNotEquals("1.2M", azerbaijani)
        rule.setContent { Text(compact(1_200_000, rememberNumberLocale("az=100"))) }
        rule.onNodeWithText("1.2M").assertExists()

        switchTo("az-AZ")
        rule.onNodeWithText(azerbaijani).assertExists()

        switchTo("en-US")
        rule.onNodeWithText("1.2M").assertExists()
    }

    /** Azerbaijani's capital of "i" has a dot, as Turkish's has: English words must not get it. */
    @Test
    @Config(qualifiers = "az-rAZ-$PHONE")
    fun englishHeadingsKeepEnglishCapitals() {
        rule.show {
            Column {
                Group("Listening history") {}
                SheetGroupTitle("Listening history")
            }
        }
        rule.onAllNodesWithText("LISTENING HISTORY").assertCountEquals(2)
    }
}
