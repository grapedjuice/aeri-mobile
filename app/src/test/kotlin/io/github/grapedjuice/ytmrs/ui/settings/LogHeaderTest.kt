package io.github.grapedjuice.ytmrs.ui.settings

import io.github.grapedjuice.ytmrs.player.Quality
import io.github.grapedjuice.ytmrs.ui.LookStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class LogHeaderTest {
    /** The whole header is compared: there is no line, and no way in, for an account's name or email. */
    @Test
    fun saysTheVersionThePhoneAndWhetherSignedInAndNothingAboutWho() {
        assertEquals(
            listOf(
                "Aeri 1.2.3", "Android 16 (API 36)", "Phone: Maker Model 5", "ABI: arm64-v8a", "Signed in: yes", "Premium: unknown",
                "Look: Material You", "Audio quality: High, on mobile data: Standard", "Audio sources in use: no",
            ),
            logHeader("1.2.3", "16", 36, "Maker", "Model 5", "arm64-v8a", true, null, LookStyle.Material, Quality.High, Quality.Standard, false),
        )
    }

    @Test
    fun signedOutWithSourcesAndOneQualityForEveryNetwork() {
        val header = logHeader("1.2.3", "8.0.0", 26, "Maker", "Model", "armeabi-v7a", false, false, LookStyle.Glass, Quality.Standard, null, true)
        assertEquals(
            listOf("Signed in: no", "Premium: no", "Look: Liquid Glass", "Audio quality: Standard", "Audio sources in use: yes"),
            header.drop(4),
        )
    }
}
