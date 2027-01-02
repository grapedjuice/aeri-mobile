package io.github.grapedjuice.ytmrs

import io.github.grapedjuice.ytmrs.innertube.ApiError
import io.github.grapedjuice.ytmrs.innertube.NotSignedIn
import io.github.grapedjuice.ytmrs.innertube.Session
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInTest {
    @Test
    fun onlyTheMusicOriginCanFinishGoogleSignIn() {
        for (url in listOf(SignInSite.YouTube.done, "https://music.youtube.com", "https://music.youtube.com?authuser=1",
            "https://MUSIC.YouTube.com:443/library", "https://music.youtube.com/#home")) assertTrue(url, onMusic(url))
        for (url in listOf(null, SignInSite.YouTube.start, "http://music.youtube.com/", "https://music.youtube.com:8443/",
            "https://music.youtube.com.example.org/", "https://music.youtube.com@other.example/",
            "https://other.example/?next=https://music.youtube.com/")) assertFalse(url, onMusic(url))
    }

    @Test
    fun aLateNavigationCanStartVerificationAndAnEarlyTapExplainsWhatToDo() {
        for (url in listOf(null, SignInSite.YouTube.start, "https://music.youtube.com.example.org/")) {
            assertEquals(MusicCheck.Wait, musicCheck(url, manual = false, running = false))
            assertEquals(MusicCheck.ShowInstructions, musicCheck(url, manual = true, running = false))
        }
        for (manual in listOf(false, true)) {
            assertEquals(MusicCheck.Wait, musicCheck(SignInSite.YouTube.done, manual, running = true))
            assertEquals(MusicCheck.Start, musicCheck(SignInSite.YouTube.done, manual, running = false))
        }
    }

    @Test
    fun lateMusicCookiesArePickedUpWithoutAnotherPageLoad() = runBlocking {
        val valid = "SID=x; __Secure-3PAPISID=ready"
        val lines = listOf("SAPISID=; SID=x", valid).iterator()
        assertEquals(valid, awaitMusicCookie { lines.next() })
    }

    @Test
    fun pageFinishingDuringARejectedCheckDoesNotNeedAnotherCallback() = runBlocking {
        var line = "SAPISID=before"
        val seen = mutableListOf<String>()
        val session = verifyMusicSession({ line }, { candidate ->
            seen += candidate
            if (seen.size == 1) {
                line = "SAPISID=after"
                throw NotSignedIn()
            }
            Session(candidate)
        }, pause = {})
        assertEquals(listOf("SAPISID=before", "SAPISID=after"), seen)
        assertEquals(line, session?.cookie)
    }

    @Test
    fun changedCookiesAreVerifiedAgainBeforeSavingAndServerUpdatesSurvive() = runBlocking {
        var line = "SAPISID=old"
        val latest = Session("SAPISID=new; SID=rotated", user = "2")
        val result = verifyMusicSession({ line }, { candidate ->
            if (candidate == "SAPISID=old") {
                line = "SAPISID=new"
                Session(candidate, user = "1")
            } else {
                assertEquals(line, candidate)
                latest
            }
        }, pause = {})
        assertSame(latest, result)
    }

    @Test
    fun rotatingSidccDoesNotDiscardAVerifiedSession() = runBlocking {
        for (name in listOf("SIDCC", "__Secure-1PSIDCC", "__Secure-3PSIDCC")) {
            var line = "SAPISID=x; $name=before"
            val verified = Session("SAPISID=x; $name=server", user = "1")
            val result = verifyMusicSession({ line }, {
                line = "SAPISID=x; $name=after"
                verified
            }, pause = { error("Unexpected retry for $name") })
            assertSame(verified, result)
        }
    }

    @Test
    fun changesToLoginCookiesRequireAnotherCheck() = runBlocking {
        for (name in listOf("__Secure-1PAPISID", "__Secure-3PAPISID", "SID", "LOGIN_INFO",
            "__Secure-1PSID", "__Secure-3PSID", "__Secure-1PSIDTS", "__Secure-3PSIDTS")) {
            var line = "SAPISID=x; $name=before"
            val result = verifyMusicSession({ line }, { candidate ->
                line = "SAPISID=x; $name=after"
                Session(candidate)
            }, pause = {})
            assertEquals(name, line, result?.cookie)
        }
    }

    @Test
    fun leavingMusicWhileVerifyingDiscardsTheResult() {
        var line: String? = "SAPISID=x"
        assertThrows(NotSignedIn::class.java) {
            runBlocking {
                verifyMusicSession({ line }, { candidate ->
                    line = null
                    Session(candidate)
                }, pause = {})
            }
        }
    }

    @Test
    fun redirectsAreRetriedBrieflyButRateLimitsAreNotRetried() {
        for (code in listOf(302, 429)) {
            val waits = mutableListOf<Long>()
            var requests = 0
            val error = assertThrows(ApiError::class.java) {
                runBlocking {
                    verifyMusicSession({ "SAPISID=x" }, { requests++; throw ApiError(code, "") }, pause = { waits += it })
                }
            }
            assertEquals(code, error.status)
            assertEquals(if (code == 302) 4 else 1, requests)
            assertEquals(if (code == 302) listOf(500L, 1_000L, 1_500L) else emptyList(), waits)
        }
    }

    @Test
    fun closingDuringARetryStopsVerification() = runBlocking {
        var requests = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            verifyMusicSession({ "SAPISID=x" }, { requests++; throw NotSignedIn() })
        }
        job.cancelAndJoin()
        assertEquals(1, requests)
    }

    @Test
    fun closingDuringTheWaitStopsFurtherReads() = runBlocking {
        var reads = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitMusicCookie { reads++; null }
        }
        job.cancelAndJoin()
        assertEquals(1, reads)
    }

    private fun goes(way: SpotifyWay, vararg urls: String) = urls.forEach { assertEquals(it, way, spotifyWay(it)) }

    @Test
    fun spotifysOwnPagesOpenHere() = goes(
        SpotifyWay.Here,
        SignInSite.Spotify.start,
        SignInSite.Spotify.done,
        "https://open.spotify.com/?flow_ctx=1:2",
        "https://challenge.spotify.com/c/abc/recaptcha",
        "https://spotify.com",
        "HTTPS://Accounts.Spotify.com/en/login",
        // Not what a strict reader takes, but a browser does.
        "https://accounts.spotify.com/en/login?continue=a|b {c}^[d]",
    )

    @Test
    fun otherAccountsAreStopped() = goes(
        SpotifyWay.OtherAccount,
        "https://accounts.google.com/o/oauth2/v2/auth?client_id=1&redirect_uri=https%3A%2F%2Faccounts.spotify.com%2F",
        "https://www.facebook.com/v23.0/dialog/oauth",
        "https://m.facebook.com/login",
        "https://facebook.com/",
        "https://appleid.apple.com/auth/authorize?response_mode=form_post",
    )

    @Test
    fun otherPagesAreForTheBrowser() = goes(
        SpotifyWay.Browser,
        "https://policies.google.com/privacy",
        "https://www.apple.com/",
        // Only look like the ones above.
        "https://spotify.com.evil.example/login",
        "https://evilspotify.com/",
        "https://accounts-spotify.com/",
        "https://notfacebook.com/",
        "https://accounts.google.com.evil.example/",
        "https://evil.example/https://accounts.spotify.com/",
        "https://evil.example?https://accounts.spotify.com/",
        "https://evil.example#@accounts.spotify.com/",
    )

    @Test
    fun theRestGoesNowhere() = goes(
        SpotifyWay.Nowhere,
        "http://accounts.spotify.com/en/login",
        "http://accounts.google.com/",
        "https://accounts.spotify.com@evil.example/",
        "https://accounts.spotify.com:443@evil.example/",
        "https://someone@accounts.spotify.com/",
        "https://evil.example\\@accounts.spotify.com/",
        "https://evil.example\\.spotify.com/",
        "ftp://spotify.com/",
        "spotify:playlist:1",
        "spotify://playlist/1",
        "intent://accounts.spotify.com/#Intent;scheme=https;end",
        "javascript:alert(1)//https://spotify.com/",
        "file:///data/spotify.com",
        "about:blank",
        "data:text/html,https://spotify.com/",
        "https://",
        "https:///spotify.com/",
        "https:spotify.com",
        "://spotify.com",
        "https://spot ify.com/",
        "spotify.com",
        "",
    )

    @Test
    fun anAddressIsFilledInOnGooglesPageOnly() {
        assertEquals(SignInSite.YouTube.start + "&Email=some.one%2Btag%40gmail.com", SignInSite.YouTube.startFor("some.one+tag@gmail.com"))
        // It stays one value of the address it is put in.
        assertEquals(SignInSite.YouTube.start + "&Email=a%26continue%3Dhttps%3A%2F%2Fevil.example%23", SignInSite.YouTube.startFor("a&continue=https://evil.example#"))
        for (none in listOf(null, "", " ")) assertEquals(SignInSite.YouTube.start, SignInSite.YouTube.startFor(none))
        assertEquals(SignInSite.Spotify.start, SignInSite.Spotify.startFor("some.one@gmail.com"))
    }

    @Test
    fun oneCookieIsTakenOutOfTheLine() {
        assertEquals("AQ-b_c", cookieValue("sp_t=1; sp_dc=AQ-b_c; sp_key=2", "sp_dc"))
        assertEquals("AQ", cookieValue("sp_dc=AQ", "sp_dc"))
        assertEquals("a=b==", cookieValue("x=1;sp_dc=a=b==", "sp_dc"))
        // An empty one is as good as none, but not in another's place.
        assertEquals("AQ", cookieValue("sp_dc=; sp_dc=AQ", "sp_dc"))
        for (line in listOf(null, "", "sp_t=1", "sp_dc", "sp_dc=", "sp_dc=; sp_t=1", "xsp_dc=1", "sp_dcx=1", "sp_t=sp_dc=1")) assertNull(line, cookieValue(line, "sp_dc"))
    }
}
