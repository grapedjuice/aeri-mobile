package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.transfer.ImportProblem
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Likes
import io.github.grapedjuice.ytmrs.ui.Notice
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.pluralString
import io.github.grapedjuice.ytmrs.ui.rememberUi
import io.github.grapedjuice.ytmrs.ui.transfer.problemWords
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A translation's "100 %" with nothing to fill in is read as it is, not as a format. */
@RunWith(RobolectricTestRunner::class)
class LonePercentTest {
    @get:Rule
    val rule = createComposeRule()

    @After
    fun tidy() {
        for (c in listOf(AppModel::class.java, Likes::class.java, YtmServices::class.java)) {
            c.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        }
    }

    /** Every text and plural of the app as "100 %". */
    @Suppress("DEPRECATION")
    private class Percent(base: Context) : ContextWrapper(base) {
        private val words = base.resources.let { r ->
            object : Resources(r.assets, r.displayMetrics, r.configuration) {
                override fun getText(id: Int): CharSequence = TEXT
                override fun getQuantityText(id: Int, quantity: Int): CharSequence = TEXT
            }
        }

        override fun getResources(): Resources = words
    }

    @Test
    fun aLonePercentIsReadAsItIs() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val percent = Percent(context)
        val model = AppModel.get(context)
        val player = PlayerController(context)
        lateinit var ui: Ui
        val composed = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalContext provides percent, LocalResources provides percent.resources) {
                ui = rememberUi(model, player)
                composed += pluralString(R.plurals.stats_plays, 2)
                composed += problemWords(ImportProblem.Empty, null)
            }
        }
        rule.waitForIdle()
        assertEquals(TEXT, ui.string(R.string.retry))
        assertEquals(TEXT, ui.plural(R.plurals.recap_minutes, 2))
        assertEquals(TEXT, Notice(R.string.retry).words(percent))
        assertEquals(listOf(TEXT, TEXT), composed.take(2))
    }

    private companion object {
        const val TEXT = "100 %"
    }
}
