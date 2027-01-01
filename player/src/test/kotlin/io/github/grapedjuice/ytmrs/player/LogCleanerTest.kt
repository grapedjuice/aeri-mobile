package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What a shared log must not hold, and what it is read for. */
class LogCleanerTest {
    private fun cleans(vararg cases: Pair<String, String>) = cases.forEach { (text, clean) -> assertEquals(clean, cleanLog(text), text) }

    private fun keeps(vararg texts: String) = cleans(*texts.map { it to it }.toTypedArray())

    @Test
    fun addressesOfPages() = cleans(
        "GET https://rr1.googlevideo.com/videoplayback?sig=abc&ip=1.2.3.4 failed" to "GET <url> failed",
        "unexpected end of stream on http://10.0.0.2:8080/..." to "unexpected end of stream on <url>",
        "cannot open content://media/external/audio/42 or file:///storage/emulated/0/a.m4a" to "cannot open <uri> or <uri>",
        "asked /videoplayback?expire=1&ip=1.2.3.4 again" to "asked <url> again",
    )

    @Test
    fun internetAddresses() = cleans(
        "from 192.168.1.20:51234 to 8.8.8.8" to "from <ip> to <ip>",
        "peer 255.255.255.0." to "peer <ip>.",
        "at 2001:0db8:85a3:0000:0000:8a2e:0370:7334 now" to "at <ip> now",
        "bound to [fe80::1ff:fe23:4567:890a%wlan0]:443" to "bound to [<ip>]:443",
        "::1 and 2001:db8:: and ::ffff:10.1.2.3" to "<ip> and <ip> and <ip>",
        "from fe80::1: refused" to "from <ip>: refused",
        "device aa:bb:cc:dd:ee:ff" to "device <ip>",
    )

    @Test
    fun timesVersionsAndFramesStay() = keeps(
        "14:03:22",
        "2026-12-31 14:03:22.123 W aeri: at 00:00:05",
        "version 0.0.3 and 18.20.35, client 2.20240101.01.00",
        "version 1.2.3.4",
        "Chrome/122.0.0.0 Safari",
        "300.1.1.1 and 1.2.3.4.5",
        "\tat a.b.C.d(Foo.kt:12)",
        "\tat io.github.grapedjuice.ytmrs.player.ChunkedDataSource.open(ChunkedDataSource.kt:140)",
        "java.io.IOException: Canceled",
        "androidx.media3.exoplayer.ExoPlaybackException: Source error",
        "Foo::bar and MainKt::main",
        "video dQw4w9WgXcQ itag 251 at byte 1048576 of 3145728",
        "a1B2-c3_D4e: ok, signature timestamp 20250",
    )

    @Test
    fun hostNames() = cleans(
        "java.net.UnknownHostException: Unable to resolve host \"music.home.example\": No address associated with hostname" to
            "java.net.UnknownHostException: Unable to resolve host \"<host>\": No address associated with hostname",
        "java.net.ConnectException: Failed to connect to my.server.example/203.0.113.7:443" to "java.net.ConnectException: Failed to connect to <host>",
        "failed to connect to /192.168.1.5 (port 80) from /192.168.1.9 (port 4)" to "failed to connect to <host> (port 80) from /<ip> (port 4)",
        "java.net.UnknownHostException: nas.local" to "java.net.UnknownHostException: <host>",
        "Hostname music.home.example not verified:" to "Hostname <host> not verified:",
    )

    @Test
    fun emails() {
        cleans("signed in as some.one+x@mail.example.co.uk." to "signed in as <email>.")
        keeps("java.lang.Object@4f2e1a", "a @ b")
    }

    @Test
    fun paths() = cleans(
        "/data/user/0/app/files/queue.json (No such file or directory)" to "<path> (No such file or directory)",
        "/storage/emulated/0/Music/A Song (Live).m4a: open failed: EACCES" to "<path>: open failed: EACCES",
        "could not read '/sdcard/Music/x y.mp3'" to "could not read '<path>'",
        "#00 pc 0001 /data/app/~~a==/pkg==/lib/arm64/libx.so (offset 0x1000)" to "#00 pc 0001 <path>/libx.so (offset 0x1000)",
    )

    @Test
    fun songNamesInPathsGoAndWhatTheErrorSaysStays() = cleans(
        "/storage/emulated/0/Music/Aeri/Don't Stop Me Now.m4a: open failed: ENOENT (No such file or directory)" to
            "<path>: open failed: ENOENT (No such file or directory)",
        "java.io.FileNotFoundException: /storage/emulated/0/Music/Aeri/Artist - Song: Part 2 (Live).m4a: open failed: EACCES (Permission denied)" to
            "java.io.FileNotFoundException: <path>: open failed: EACCES (Permission denied)",
        "/storage/emulated/0/Music/Jane's Playlist/song.m3u" to "<path>",
        "/storage/emulated/0/Music/Aeri/\"Heroes\" - David Bowie.m4a" to "<path>",
        "/storage/emulated/0/Music/Song (offset by you).mp3" to "<path>",
        "/storage/emulated/0/Music/Song: EPIC (x.y+1).mp3 (No such file or directory)" to "<path> (No such file or directory)",
        "could not read '/sdcard/Music/Jane's songs/x.mp3'" to "could not read '<path>'",
        "path \"/sdcard/Music/The \"Best\" Of.mp3\" is gone" to "path \"<path>\" is gone",
        "/data/data/app.aerimusic.android/files/Jane Doe.so" to "<path>",
    )

    @Test
    fun librariesOfANativeTraceKeepTheirName() = cleans(
        "#05 pc 12  /data/app/~~Ab1==/app.aerimusic.android-x==/base.apk!libfoo.so (offset 1000) (Java_a_b+12) (BuildId: abcdef)" to
            "#05 pc 12  <path>/libfoo.so (offset 1000) (Java_a_b+12) (BuildId: abcdef)",
        "#02 pc 01  /data/app/~~a==/pkg==/oat/arm64/base.odex (art_jni_trampoline+96)" to "#02 pc 01  <path> (art_jni_trampoline+96)",
        "dlopen failed: library \"/data/app/~~a==/pkg==/lib/arm64/libx.so\" not found" to "dlopen failed: library \"<path>/libx.so\" not found",
    )

    @Test
    fun whatATlsErrorSaysOfTheCertificate() = cleans(
        "javax.net.ssl.SSLPeerUnverifiedException: Hostname my-nas.home.lan not verified:\n    certificate: sha256/AAAA=\n" +
            "    DN: CN=john-smith.duckdns.org\n    subjectAltNames: [john-smith.duckdns.org, *.x]\n\tat a.b.C.d(Foo.kt:12)" to
            "javax.net.ssl.SSLPeerUnverifiedException: Hostname <host> not verified:\n    certificate: <hidden>\n" +
            "    DN: <hidden>\n    subjectAltNames: <hidden>\n\tat a.b.C.d(Foo.kt:12)",
        "    sha256/AbCd=: CN=my-nas.home.lan,O=Jane Doe" to "    sha256/AbCd=: CN=<hidden>",
        "  Pinned certificates for my-nas.home.lan:" to "  Pinned certificates for <host>:",
    )

    @Test
    fun serverNamesInNetworkErrors() {
        cleans(
            "java.net.UnknownHostException: Host is unresolved: my-nas.home.lan" to "java.net.UnknownHostException: Host is unresolved: <host>",
            "rr3---sn-abc.googlevideo.com refused" to "<host> refused",
            "rr3---sn-abc.googlevideo.com/videoplayback?expire=1&ip=81.2.69.142" to "<host><url>",
            "CLEARTEXT communication to my-nas.home.lan not permitted by network security policy" to
                "CLEARTEXT communication to <host> not permitted by network security policy",
            "java.io.IOException: Cleartext HTTP traffic to my-nas.home.lan not permitted" to "java.io.IOException: Cleartext HTTP traffic to <host> not permitted",
            "Connect to my-nas.home.lan:443 timed out" to "Connect to <host>:443 timed out",
            "failed to connect to my-nas.home.lan (port 443) after 10000ms" to "failed to connect to <host> (port 443) after 10000ms",
            "Failed to connect to my-nas.home.lan:443" to "Failed to connect to <host>:443",
            "failed to connect to my-nas.home.lan/2a02:c7c:1234:5600::1 (port 443) from /:: (port 0)" to "failed to connect to <host> (port 443) from /:: (port 0)",
            "Address{my-nas.home.lan:443, proxy=null}" to "Address{<host>:443, proxy=null}",
            "Connection{my-nas.home.lan:443, proxy=DIRECT hostAddress=my-nas.home.lan/81.2.69.142:443 protocol=http/1.1}" to
                "Connection{<host>:443, proxy=DIRECT hostAddress=<host> protocol=http/1.1}",
            "ECONNREFUSED; host my-nas/192.168.1.2" to "ECONNREFUSED; host <host>/<ip>",
            "peer my-nas.home.lan/[2001:db8::1]:443" to "peer <host>/[<ip>]:443",
            "Connection refused: my-nas.home.lan/<unresolved>:443" to "Connection refused: <host>/<unresolved>:443",
            "Cannot verify hostname: my-nas.home.lan" to "Cannot verify hostname: <host>",
            "No subject alternative DNS name matching my-nas.home.lan found." to "No subject alternative DNS name matching <host> found.",
        )
        keeps(
            "failed to connect to decoder c2.android.opus.decoder",
            "failed to connect to MediaBrowserService, retrying/again",
            "java.net.UnknownHostException: null",
        )
    }

    @Test
    fun addressesOfEightGroupsWithPortsAndLabels() {
        cleans(
            "failed: /2a02:c7c:1234:5600:1111:2222:3333:4444:443" to "failed: /<ip>",
            "/2a02:c7c:1234:5600:1111:2222::4444:443" to "/<ip>",
            "ip:2a02:c7c:1234:5600:1111:2222:3333:4444" to "ip:<ip>",
            "addr:fe80::1c2b:3dff:fe4e:5f60" to "addr:<ip>",
            "src:2a02:c7c:1234:5600::1." to "src:<ip>.",
            "from /2a02:c7c:1234:5600:1111:2222:3333:4444 (port 53212)" to "from /<ip> (port 53212)",
            "addr_192.168.1.5" to "addr_<ip>",
        )
        keeps(
            "Foo::bar",
            "std::__ndk1::vector",
            "ns::a::b::c",
            "art::ConditionVariable::WaitHoldingLocks+140",
            "14:03:22",
            "duration 01:02:03:04",
            "ratio 16:9 and 4:3:2",
        )
    }

    @Test
    fun aJsonQuoteOverSeveralLines() = cleans(
        "Unexpected JSON token\nJSON input: .....{\n  \"accountName\": \"Jane Doe\"\n}\n\tat a.b.C.d(Foo.kt:12)\nCaused by: java.io.IOException: x" to
            "Unexpected JSON token\nJSON input: <hidden>\n\tat a.b.C.d(Foo.kt:12)\nCaused by: java.io.IOException: x",
        "JSON input: {\"a\":\n\"Jane Doe\"}\nCaused by: java.io.IOException: x" to "JSON input: <hidden>\nCaused by: java.io.IOException: x",
        "JSON input: {\n  \"name\": \"Jane Doe\"\n}" to "JSON input: <hidden>",
    )

    @Test
    fun emailsInOtherShapes() = cleans(
        "as jane%40example.com now" to "as <email> now",
        "as jose.núñez@exämple.com now" to "as <email> now",
        "as o'brien@example.com now" to "as <email> now",
    )

    @Test
    fun addressesWrittenWithPercentSigns() {
        cleans(
            "url=https%3A%2F%2Fmy-nas.home.lan%2Fmusic failed" to "url=<url> failed",
            "https%3a%2f%2fmy-nas.home.lan%2fmusic" to "<url>",
            "continue=https%253A%252F%252Fmy-nas.home.lan" to "continue=<url>",
        )
        keeps("progress 50%3A done")
    }

    @Test
    fun wordsAfterAKeyAndVersionsStay() {
        keeps(
            "signature: function not found",
            "could not solve signature: TypeError",
            "Failed to read key: java.io.IOException",
            "key: null",
            "app version: 8.9.0.1",
        )
        cleans(
            "sig=AOq0" to "sig=<hidden>",
            "signature: AOq0zzz" to "signature: <hidden>",
            "{\"access_token\":\"abc123secret\"}" to "{\"access_token\":\"<hidden>\"}",
            "password: hunter2" to "password: <hidden>",
            "server 8.9.0.1" to "server <ip>",
        )
    }

    @Test
    fun videoIdsFramesAndTracesStay() = keeps(
        "song dQw4w9SIDcQ (aac): HTTP 403",
        "video abc_pot-sig (auto)",
        "\tat io.github.grapedjuice.ytmrs.player.PlaybackService\$onPlayerError\$1.invokeSuspend(PlaybackService.kt:843)",
        "    at a.b.c\$\$ExternalSyntheticLambda0.run(R8\$\$SyntheticClass:0)",
        "Caused by: java.lang.IllegalStateException: boom",
        "    Suppressed: kotlinx.coroutines.internal.DiagnosticCoroutineContextException: [StandaloneCoroutine{Cancelling}@7a3d, Dispatchers.Main]",
        "  native: #00 pc 000000000004a1b8  /apex/com.android.runtime/lib64/bionic/libc.so (syscall+32)",
        "2026-12-31T14:03:22.123Z",
        "com.google.android.youtube/19.29.37 (Linux; U; Android 14)",
        "webview 131.0.6778.135",
    )

    /** Texts that once overflowed the stack or cost their length squared. The bound is generous on purpose. */
    @Test
    fun hostileTextsAreCleanedInTime() {
        val texts = listOf(
            "PSID".repeat(16_000),
            "PSID".repeat(16_000) + "=",
            "SAPISID".repeat(9_000) + "-=x",
            "a@" + "a.".repeat(32_000),
            "a@".repeat(32_000),
            "a.".repeat(32_000) + "googlevideo",
            "0:".repeat(32_000),
            "'/data ".repeat(9_000),
            "JSON input: " + "\n".repeat(64_000),
        )
        val start = System.nanoTime()
        texts.forEach { assertNotNull(cleanLogOrNull(it), it.take(20)) }
        assertTrue((System.nanoTime() - start) / 1_000_000 < 20_000)
    }

    @Test
    fun aSongsFormat() = cleans(
        "error, format=Format(1, A Song, null, audio/opus, null, -1, en, [-1, -1, -1.0, null], [2, 48000]), format_supported=YES" to
            "error, format=Format(…, audio/opus, 48000 Hz), format_supported=YES",
        // Cleaned twice, and one whose end is missing: the stack stays.
        "Format(…, audio/opus, 48000 Hz) then\n\tat a.b.C.d(Foo.kt:12)" to "Format(…, audio/opus, 48000 Hz) then\n\tat a.b.C.d(Foo.kt:12)",
        "failed: Format(1, A Song\n\tat a.b.C.d(Foo.kt:12)" to "failed: Format(…)\n\tat a.b.C.d(Foo.kt:12)",
    )

    @Test
    fun whatAJsonErrorQuotes() = cleans(
        "Unexpected JSON token at offset 1\nJSON input: {\"title\":\"A Song\"}" to "Unexpected JSON token at offset 1\nJSON input: <hidden>",
    )

    @Test
    fun signIns() = cleans(
        "Authorization: SAPISIDHASH 123_abcdef" to "Authorization: <hidden>",
        "Cookie: SID=abc; HSID=def" to "Cookie: <hidden>",
        "got Bearer ya29.a0Af-x_y and more" to "got Bearer <hidden> and more",
        "had __Secure-3PSID=g.a000xyz; SAPISID=abc/def" to "had __Secure-3PSID=<hidden>; SAPISID=<hidden>",
        "?key=AIzaSyAbc&token=t0k&sig=AOq0&n=1" to "?key=<hidden>&token=<hidden>&sig=<hidden>&n=1",
        "access_token: \"abc.def\", visitorData=CgtXyz%3D" to "access_token: \"<hidden>\", visitorData=<hidden>",
    )
}
