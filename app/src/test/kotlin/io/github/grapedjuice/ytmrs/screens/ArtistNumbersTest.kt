package io.github.grapedjuice.ytmrs.screens

import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.ui.ArtistScreen
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.Route
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The counts on an artist's page on a phone in a language the app has no words in: the numbers
 * stay as English writes them. The language is Azerbaijani, whose own are unlike them ("8,5 mlrd").
 * Everything is made up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "az-rAZ-$PHONE")
class ArtistNumbersTest : OfflineScreens() {
    private fun artistPage(subscribers: String) {
        app(downloads = false)
        online(true)
        val ann = Link("Ann Example", "UC5")
        val song = Track("s1", "Blue Kettle", listOf(ann), plays = 8_500_000_000, thumbs = art("Blue Kettle"))
        val state = flow<Load<Any>>(model.pages.artist("UC5"), "_state")
        until("The page did not fail") { state.value is Load.Failed }
        state.value = Load.Ready(
            ArtistPage(
                id = "UC5", name = "Ann Example", banner = emptyList(), bannerUrl = null, description = null, subscribers = null, subscribersText = subscribers,
                monthlyAudience = null, channelId = "UC5", play = null, shuffle = null, radio = null, topSongs = listOf(song), topSongsMore = null,
                shelves = emptyList(),
            ),
        )
        val route = Route.Artist("UC5", "Ann Example")
        model.nav.push(route)
        val entry = model.nav.top
        show { ArtistScreen(entry, route, model) }
    }

    @Test
    fun oneSubscriberAndBillionsOfPlays() {
        artistPage("1")
        assertTrue(there("1 subscriber"))
        assertTrue(there("8.5B plays"))
    }

    @Test
    fun aShortCountGetsItsWord() {
        artistPage("73K")
        assertTrue(there("73K subscribers"))
    }
}
