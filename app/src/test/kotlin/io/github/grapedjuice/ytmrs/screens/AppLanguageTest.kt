package io.github.grapedjuice.ytmrs.screens

import android.app.Application
import android.app.LocaleManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.LocaleChanged
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.player.phoneLocale
import io.github.grapedjuice.ytmrs.player.renameNotificationChannels
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.ChoiceSheet
import io.github.grapedjuice.ytmrs.ui.Likes
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.PageData
import io.github.grapedjuice.ytmrs.ui.Sheet
import io.github.grapedjuice.ytmrs.ui.rememberUi
import io.github.grapedjuice.ytmrs.ui.settings.AppLanguage
import io.github.grapedjuice.ytmrs.ui.settings.ContentPage
import io.github.grapedjuice.ytmrs.ui.settings.appLanguages
import io.github.grapedjuice.ytmrs.ui.settings.pickedLanguage
import io.github.grapedjuice.ytmrs.ui.uiFont
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLocaleManager
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** Settings › App language. The languages here are made up, so the tests don't go by which ones the app has. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE, sdk = [33])
class AppLanguageTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val android = context.getSystemService(LocaleManager::class.java)

    @After
    fun tidy() {
        uiFont = null
        for (c in listOf(AppModel::class.java, Likes::class.java, YtmServices::class.java)) {
            c.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        }
    }

    /** The words of the screen as it is composed: a translation in the build may turn them. */
    private lateinit var words: Resources

    private val phoneDefault get() = words.getString(R.string.phone_default)

    private fun page(languages: List<AppLanguage>) {
        val model = AppModel.get(context)
        val player = PlayerController(context)
        rule.show {
            words = LocalContext.current.resources
            val ui = rememberUi(model, player)
            CompositionLocalProvider(LocalUi provides ui) {
                // The list in place of the page while it is up, as its sheet covers it.
                val menu = ui.choice.takeIf { ui.sheet == Sheet.Choice }
                if (menu != null) ChoiceSheet(ui, menu) else Column(Modifier.verticalScroll(rememberScrollState())) { ContentPage(model, languages) }
            }
        }
    }

    private fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()

    private fun there(text: String, times: Int = 1) = rule.onAllNodesWithText(text).assertCountEquals(times)

    @Test
    fun theLanguagesGoByTheirOwnNamesInTheirOwnOrder() {
        val listed = appLanguages("pt-BR=91,fr=5,de=99")
        assertEquals(listOf("de", "en-US", "fr", "pt-BR"), listed.map { it.tag })
        assertEquals(listOf(99, null, 5, 91), listed.map { it.percent })
        assertEquals("Português (Brasil)", listed.last().name)
    }

    @Test
    fun withEnglishOnlyThereIsNoList() = assertTrue(appLanguages("").isEmpty())

    @Test
    @Config(sdk = [32])
    fun beforeAndroid13ThereIsNoListAndNoRow() {
        assertTrue(appLanguages("de=99").isEmpty())
        // What androidx asks for before Android 13 to listen to the system, which the app grants itself on a phone.
        shadowOf(context as Application).grantPermissions("${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        page(appLanguages("de=99"))
        there(words.getString(R.string.app_language), 0)
    }

    @Test
    fun withNoLanguageTheRowIsNotThere() {
        page(emptyList())
        there(words.getString(R.string.app_language), 0)
    }

    @Test
    fun aLanguageIsPickedAndThenTheSystemsAgain() {
        page(appLanguages("de=99,pt-BR=91"))
        // The row, and Language's below it.
        there("$phoneDefault · English", 2)
        tap(words.getString(R.string.app_language))
        there(phoneDefault)
        there("Deutsch")
        // Under "Phone's", and in the list itself.
        there("English", 2)
        there("Português (Brasil)")
        there(words.getString(R.string.app_language_percent, 99))
        there(words.getString(R.string.app_language_percent, 91))

        tap("Deutsch")
        assertEquals("de", android.applicationLocales.toLanguageTags())
        there("Deutsch")
        there("$phoneDefault · English")

        tap(words.getString(R.string.app_language))
        tap(phoneDefault)
        assertTrue(android.applicationLocales.isEmpty)
        there("$phoneDefault · English", 2)
    }

    @Test
    fun appLanguageComesBeforeWhatYouTubeMusicShows() {
        page(appLanguages("de=99"))
        fun top(text: Int) = rule.onNodeWithText(words.getString(text)).fetchSemanticsNode().positionInRoot.y
        assertTrue(top(R.string.app_language) < top(R.string.content_language))
        assertTrue(top(R.string.content_language) < top(R.string.content_country))
    }

    /** The system resources' languages, which are the phone's in these tests unless [PhoneLanguages.given] says otherwise. */
    private fun systemIn(languages: String) {
        val system = Resources.getSystem()
        val own = Configuration(system.configuration).apply { setLocales(LocaleList.forLanguageTags(languages)) }
        @Suppress("DEPRECATION")
        system.updateConfiguration(own, system.displayMetrics)
    }

    /** What the row says on a phone in [phone], with the app in [translated]; the Language row below names the phone's own. */
    private fun follows(phone: String, translated: String, name: String) {
        systemIn(phone)
        page(appLanguages(translated))
        there("$phoneDefault · $name")
    }

    @Test
    fun followingThePhoneNamesTheFirstOfItsLanguagesTheAppHas() = follows("fi-FI,de-AT", "de=99", "Deutsch")

    @Test
    fun followingAPhoneWithNoneOfThemIsEnglish() = follows("fi-FI", "de=99", "English")

    @Test
    fun portugueseInPortugalGetsBrazils() = follows("pt-PT", "de=99,pt-BR=91", "Português (Brasil)")

    @Test
    fun simplifiedChineseDoesNotGetTraditional() = follows("zh-CN", "zh-TW=5", "English")

    @Test
    fun theRowSaysWhatWasSetInAndroidsSettings() {
        android.applicationLocales = LocaleList.forLanguageTags("pt-BR")
        page(appLanguages("de=99,pt-BR=91"))
        there("Português (Brasil)")
    }

    @Test
    fun aCountryAndroidAddedIsStillThatLanguage() {
        val listed = appLanguages("de=99,pt-BR=91,zh-TW=5,zh-CN=5")
        fun picked(tag: String) = pickedLanguage(listed, Locale.forLanguageTag(tag))?.tag
        assertEquals("de", picked("de-AT"))
        assertEquals("pt-BR", picked("pt-PT"))
        assertEquals("en-US", picked("en-GB"))
        assertEquals("zh-TW", picked("zh-TW"))
        assertNull(pickedLanguage(listed, Locale.forLanguageTag("fi")))
        assertEquals("zh-CN", picked("zh-SG"))
        assertEquals("zh-TW", picked("zh-HK"))
        // One script only: the other is not a match.
        assertNull(pickedLanguage(appLanguages("zh-TW=5"), Locale.forLanguageTag("zh-CN")))
        assertNull(pickedLanguage(appLanguages("zh-CN=5"), Locale.forLanguageTag("zh-HK")))
    }

    /** Runs [test] as under an app language of German on a phone in US English. */
    private fun inGerman(test: () -> Unit) {
        // What an app language does to the process: its default locale and its system resources are that one.
        val before = Locale.getDefault()
        try {
            PhoneLanguages.given = LocaleList.forLanguageTags("en-US")
            Locale.setDefault(Locale.GERMANY)
            android.applicationLocales = LocaleList.forLanguageTags("de-DE")
            systemIn("de-DE")
            test()
        } finally {
            Locale.setDefault(before)
            PhoneLanguages.given = null
        }
    }

    @Test
    fun whatYouTubeMusicIsAskedForStaysThePhones() = inGerman {
        assertEquals("en", phoneLocale(context).language)
        assertEquals("en", AppModel.get(context).contentPrefs.system().hl)
    }

    @Test
    fun theChartsAreThePhonesCountrys() = inGerman {
        val asked = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.encodedPath.endsWith("/browse")) asked += Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("")
                .body("""{"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"made-up","INNERTUBE_CLIENT_VERSION":"1.0"}""".toResponseBody("text/plain".toMediaType()))
                .build()
        }.build()
        val pages = AppModel.get(context).pages
        // The app's own pages, asking a made-up YouTube Music.
        PageData::class.java.getDeclaredField("api").apply { isAccessible = true }.set(pages, InnerTube(client))
        pages.charts()
        val end = System.currentTimeMillis() + 10_000
        while (asked.isEmpty() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(asked.toString(), asked.single().contains(""""selectedValues":["US"]"""))
    }

    @Test
    fun anotherLanguageWhileTheAppWasAwayRenamesTheChannels() {
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel("uploads", "In another language", NotificationManager.IMPORTANCE_LOW))
        context.sendBroadcast(Intent(Intent.ACTION_LOCALE_CHANGED).setClass(context, LocaleChanged::class.java))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Uploads", notifications.getNotificationChannel("uploads").name.toString())
    }

    @Test
    fun channelsAreNamedAgainAndNoneIsMade() {
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel("uploads", "In another language", NotificationManager.IMPORTANCE_LOW))
        renameNotificationChannels(context)
        assertEquals("Uploads", notifications.getNotificationChannel("uploads").name.toString())
        assertNull(notifications.getNotificationChannel("updates"))
    }
}

/**
 * LocaleManager with the phone's languages a test gives it, apart from the system resources' as on a
 * real phone; until one is given, Robolectric's own answer, which is theirs. robolectric.properties
 * puts it in for every test: a shadow only some tests have can stay bound in the ones after them.
 */
@Implements(value = LocaleManager::class, minSdk = 33)
class PhoneLanguages : ShadowLocaleManager() {
    @Implementation
    override fun getSystemLocales(): LocaleList = given ?: super.getSystemLocales()

    companion object {
        var given: LocaleList? = null
    }
}
