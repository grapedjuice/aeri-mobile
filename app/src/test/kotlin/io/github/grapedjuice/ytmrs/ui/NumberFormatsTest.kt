package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.icu.text.PluralRules
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.ui.settings.dbShort
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Numbers and plural forms in the app's language. Which languages the app has words in is said by
 * each test, so none depends on those of the build.
 */
@RunWith(RobolectricTestRunner::class)
class NumberFormatsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun on(qualifiers: String, translated: String): Locale {
        RuntimeEnvironment.setQualifiers("+$qualifiers")
        return numberLocale(context, translated)
    }

    private fun spaced(text: String) = text.replace('\u00A0', ' ')

    private fun form(language: String, quantity: Int) = PluralRules.forLocale(Locale.forLanguageTag(language)).select(quantity.toDouble())

    @Test
    fun everyEnglishWritesNumbersTheUsWay() {
        for (english in listOf("en-rUS", "en-rGB", "en-rIN")) assertEquals(english, Locale.US, on(english, "de=99,pt-BR=91"))
    }

    @Test
    fun aLanguageWithoutWordsKeepsTheEnglishNumbers() {
        for (phone in listOf("sw-rTZ", "zu-rZA")) {
            assertEquals(phone, Locale.US, on(phone, "de=99,pt-BR=91"))
            assertEquals(phone, Locale.US, on(phone, ""))
        }
    }

    @Test
    fun aLanguageWithWordsHasItsOwnNumbers() {
        // Asked anew each time: the language can change while the app runs.
        assertEquals("sw-TZ", on("sw-rTZ", "sw=100,zu=40").toLanguageTag())
        assertEquals("zu-ZA", on("zu-rZA", "sw=100,zu=40").toLanguageTag())
        // Another country's words are read too, and written the phone's way.
        assertEquals("pt-PT", on("pt-rPT", "pt-BR=91").toLanguageTag())
        // Java can know a language by an older code than the build's tag.
        assertNotEquals(Locale.US, on("in-rID", "id=90"))
    }

    @Test
    fun chineseIsHadInOneScriptAtATime() {
        assertEquals("zh-SG", on("zh-rSG", "zh-CN=90").toLanguageTag())
        for (traditional in listOf("zh-rTW", "zh-rHK")) assertEquals(traditional, Locale.US, on(traditional, "zh-CN=90"))
        assertEquals("zh-HK", on("zh-rHK", "zh-TW=90").toLanguageTag())
        assertEquals(Locale.US, on("zh-rCN", "zh-TW=90"))
    }

    @Test
    fun capitalsAreThoseOfTheWordsOnScreen() {
        // Turkish words get its dotted capital, English ones on a Turkish phone don't.
        assertEquals("L\u0130STES\u0130", "listesi".uppercase(on("tr-rTR", "tr=99")))
        assertEquals("LISTENING", "listening".uppercase(on("tr-rTR", "de=99")))
    }

    @Test
    fun aPlayCountIsWrittenShortInTheLanguage() {
        assertEquals("73K", compact(73_000, Locale.US))
        assertEquals("8.5B", compact(8_500_000_000, Locale.US))
        assertEquals("1,2 Mio.", spaced(compact(1_200_000, Locale.GERMANY)))
        assertEquals("1,2 mln", spaced(compact(1_200_000, Locale.forLanguageTag("pl-PL"))))
    }

    @Test
    fun aGainHasTheLanguagesDecimals() {
        assertEquals("0", dbShort(0f, Locale.US))
        assertEquals("+6", dbShort(6f, Locale.US))
        assertEquals("−2.5", dbShort(-2.5f, Locale.US))
        assertEquals("+2.0", dbShort(1.96f, Locale.US))
        assertEquals("−2,5", dbShort(-2.5f, Locale.GERMANY))
    }

    @Test
    fun aCountWrittenShortPicksTheFormOfItsNumber() {
        assertEquals(1, quantity("1"))
        assertEquals(73_000, quantity("73K"))
        assertEquals(1_200_000, quantity("1.2M"))
        assertEquals(1_204, quantity("1,204"))
        assertEquals(1_204, quantity("1\u00A0204"))
        assertEquals(12_000, quantity("12 mil"))
        // Arabic's digits.
        assertEquals(1, quantity("\u0661"))
        assertEquals(12, quantity("\u0661\u0662"))
        // What can't be read goes by the thousands.
        assertEquals(1_000, quantity("—"))

        // A 2 in its place gave these the form for a few.
        for (language in listOf("pl", "ru")) assertEquals(language, "many", form(language, quantity("73K")))
        assertEquals("other", form("ar", quantity("73K")))
        assertEquals("one", form("ru", quantity("21")))
        assertEquals("few", form("ar", quantity("7")))
    }

    @Test
    fun aThousandInAUnitNotKnownIsNotOne() {
        // Ukrainian, Czech and Arabic for a thousand: taken for a 1, they got its singular.
        for (written in listOf("1 тис.", "2 tis.", "\u0661 \u0623\u0644\u0641")) assertEquals(written, 1_000, quantity(written))
        assertEquals("many", form("uk", quantity("1 тис.")))
        assertEquals("other", form("cs", quantity("2 tis.")))
        assertEquals("other", form("ar", quantity("\u0661 \u0623\u0644\u0641")))
    }

    @Test
    fun aCountPastAnIntKeepsItsForm() {
        // The form goes by the last digits. Holding it at an Int's largest made it "a few".
        assertEquals("many", form("ru", quantity(8_500_000_000)))
        assertEquals("one", form("ru", quantity(3_000_000_001)))
        assertEquals("few", form("ru", quantity(5_000_000_022)))
        assertEquals("many", form("ar", quantity(5_000_000_022)))
        assertEquals("other", form("en", quantity(8_500_000_000)))
        assertEquals(Int.MAX_VALUE, quantity(Int.MAX_VALUE.toLong()))
    }
}
