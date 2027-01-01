package io.github.grapedjuice.ytmrs.ui.settings

import android.app.LocaleManager
import android.icu.util.ULocale
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.BuildConfig
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.Choice
import io.github.grapedjuice.ytmrs.ui.ChoiceMenu
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import java.text.Collator
import java.util.Locale

/** A language the app is in: its BCP 47 [tag], and how much of the app is in it (null for English, which all of it is). */
internal class AppLanguage(val tag: String, val percent: Int?) {
    /** Its name, in itself. */
    val name: String = languageName(tag)
}

/** What English is picked as: what res/resources.properties says the app is written in. */
private const val ENGLISH = "en-US"

/**
 * English and the languages the build found ([translated], as "de=99,pt-BR=91"), by their own
 * names. None when English is the only one, and none before Android 13, which keeps no language
 * for one app: those phones follow their own.
 */
internal fun appLanguages(translated: String = BuildConfig.TRANSLATED): List<AppLanguage> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || translated.isEmpty()) return emptyList()
    val others = translated.split(',').map { AppLanguage(it.substringBefore('='), it.substringAfter('=').toInt()) }
    val english = AppLanguage(ENGLISH, null)
    val order = Collator.getInstance(Locale.ROOT)
    return (others + english).sortedWith { a, b -> order.compare(a.label, b.label) }
}

/** The name it goes by in the list: English without the country it is picked with. */
private val AppLanguage.label: String get() = if (tag == ENGLISH) languageName("en") else name

/**
 * The one of [languages] that is [picked], which Android's own settings may have given a country
 * the list does not have (de-AT for de); null when none of them is in that language.
 */
internal fun pickedLanguage(languages: List<AppLanguage>, picked: Locale): AppLanguage? {
    // Chinese in one script is not Chinese in another: only those written the same way count.
    val script = script(picked)
    val same = languages.map { it to Locale.forLanguageTag(it.tag) }
        .filter { (_, l) -> l.language == picked.language && script(l) == script }
    return (
        same.firstOrNull { it.second == picked }
            ?: same.firstOrNull { it.second.country.isEmpty() }
            ?: same.firstOrNull { it.second.country == picked.country }
            ?: same.firstOrNull()
        )?.first
}

/** The script [locale] is written in, said or not: Hans for zh-CN, Hant for zh-TW and zh-HK. */
private fun script(locale: Locale): String = ULocale.addLikelySubtags(ULocale.forLocale(locale)).script

/** The one of [languages] the app is in when it follows a [phone] in these: the first it has, null for none of them. */
private fun phonesLanguage(languages: List<AppLanguage>, phone: LocaleList): AppLanguage? =
    (0 until phone.size()).firstNotNullOfOrNull { pickedLanguage(languages, phone[it]) }

/** Settings › Filters and language › App language. Android keeps the choice: it is read from there, and not stored here. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
internal fun AppLanguageRow(languages: List<AppLanguage>) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(LocaleManager::class.java) }
    // Read again after a change here or in Android's own settings, which gives a new configuration.
    val configuration = LocalConfiguration.current
    var picked by remember(configuration) { mutableStateOf(manager.applicationLocales) }
    // The phone's languages, and the one of the app's it gets by them.
    val system = remember(configuration) { manager.systemLocales }
    val phones = phonesLanguage(languages, system)?.label ?: languageName("en")
    val now = if (picked.isEmpty) null else pickedLanguage(languages, picked[0])
    val phone = stringResource(R.string.phone_default)
    // A language set in Android's settings that the app is not in shows English.
    val shown = if (picked.isEmpty) "$phone · $phones" else now?.label ?: languageName("en")
    NavRow(Icons.Languages, stringResource(R.string.app_language), shown) {
        val choices = listOf(Choice(phone, phones, picked.isEmpty)) +
            languages.map { l -> Choice(l.label, l.percent?.let { ui.string(R.string.app_language_percent, it) }, l === now) }
        ui.openChoice(
            ChoiceMenu(ui.string(R.string.app_language), choices) { i ->
                val locales = if (i == 0) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(languages[i - 1].tag)
                picked = locales
                manager.applicationLocales = locales
            },
        )
    }
}
