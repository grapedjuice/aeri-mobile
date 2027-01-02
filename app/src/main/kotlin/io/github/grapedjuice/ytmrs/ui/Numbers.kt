package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.icu.util.ULocale
import android.text.TextUtils
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.BuildConfig
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Parse
import java.util.Locale

/**
 * The language of the words on screen, to write numbers and capitals in: the app's when the build
 * has its words, else US English, as the words are then English. [translated] is as
 * [BuildConfig.TRANSLATED] writes it ("de=99,pt-BR=91"). English is never in it, so every English
 * writes the US way too: a phone's own ("12L" in India) would not match the rest.
 */
internal fun numberLocale(context: Context, translated: String = BuildConfig.TRANSLATED): Locale {
    val locale = context.resources.configuration.locales[0]
    val has = translated.split(',').filter { it.isNotEmpty() }.any { sameWords(Locale.forLanguageTag(it.substringBefore('=')), locale) }
    return if (has) locale else Locale.US
}

/** Whether words in [a] are read by who asks for [b]: the same language, and for Chinese the same script too. */
private fun sameWords(a: Locale, b: Locale): Boolean =
    a.language == b.language && (a.language != "zh" || script(a) == script(b))

private fun script(locale: Locale): String = ULocale.addLikelySubtags(ULocale.forLocale(locale)).script

/** [numberLocale] as it is now. */
@Composable
internal fun rememberNumberLocale(translated: String = BuildConfig.TRANSLATED): Locale {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    return remember(context, config, translated) { numberLocale(context, translated) }
}

/** The lyrics' offset as it is shown: [LyricsTiming.offsetLabel] in the app's words. */
@Composable
internal fun lyricsOffsetLabel(ms: Int): String {
    val locale = rememberNumberLocale()
    val rightToLeft = TextUtils.getLayoutDirectionFromLocale(locale) == View.LAYOUT_DIRECTION_RTL
    return LyricsTiming.offsetLabel(ms, locale, stringResource(R.string.lyrics_offset_seconds), rightToLeft)
}

/** [n] as the quantity that picks a plural's form. Past an Int, a smaller one with the same form. */
internal fun quantity(n: Long): Int = if (n <= Int.MAX_VALUE) n.toInt() else (n % 1_000_000).toInt() + 1_000_000

/**
 * The quantity for a count that is only known as it is written ("73K", "1,204"). One that can't
 * be read takes the form of a thousand, as the counts written short are thousands and more. So
 * does one under a thousand with letters after it ("1 тис."): a unit [Parse] doesn't know.
 */
internal fun quantity(written: String): Int {
    // Any script's digits and marks, and no space between the thousands.
    val plain = written.map { c -> c.digitToIntOrNull()?.let { '0' + it } ?: if (c == '\u066B') '.' else if (c == '\u066C') ',' else c }
        .joinToString("").replace(Regex("(?<=[0-9])[ \u00A0\u202F](?=[0-9]{3})"), "")
    val n = Parse.count(plain)
    val unknownUnit = n != null && n < 1_000 && plain.dropWhile { it !in '0'..'9' }.any { it.isLetter() }
    return quantity(if (n == null || unknownUnit) 1_000 else n)
}
