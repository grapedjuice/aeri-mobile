package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder

/** A solved stream challenge: the new `n` value and the signature, each null when not asked for. */
data class Solved(val n: String?, val sig: String?)

/** [playerId]'s prepared script is gone (the system cleared the cache): it has to be prepared again. */
class NotPrepared(val playerId: String) : IOException("player $playerId isn't prepared")

/**
 * Runs the player script's own transforms on a stream URL's challenges (the throttling `n`
 * value and a `signatureCipher`'s signature). The JavaScript engine lives on the platform
 * side; this module only hands it the script and the values.
 */
interface ChallengeSolver {
    /** The signature timestamp of [playerId] when its script is prepared and kept already, else null. */
    suspend fun prepared(playerId: String): Int?

    /** Prepares [playerId] from its script [source] (signature timestamp [sts]) and keeps it. */
    suspend fun prepare(playerId: String, source: String, sts: Int)

    /** Solves [n] and [sig] with [playerId]'s prepared script; [NotPrepared] when that is gone. */
    suspend fun solve(playerId: String, n: String?, sig: String?): Solved

    companion object {
        /** How long one run of JavaScript may take: far longer than preparing a player or a solve does, even on a slow phone. */
        const val JS_LIMIT_MS = 60_000L
    }
}

/**
 * [e] for the log: its kind and message, then what caused it. A JavaScript stack is cut to its
 * first lines, a cause that only repeats the message is named alone, and a script the engine
 * stopped at its time limit is said to have timed out.
 */
internal fun why(e: Throwable): String {
    val said = mutableListOf<String>()
    val messages = StringBuilder()
    var timedOut = false
    var next: Throwable? = e
    while (next != null && said.size < 4) {
        val message = next.message.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .take(3).joinToString(" | ") { it.take(200) }
        if ("InternalError: interrupted" in message) timedOut = true
        said += next.javaClass.simpleName + if (message.isEmpty() || message in messages) "" else ": $message"
        messages.append(message).append('\n')
        next = next.cause
    }
    val chain = said.joinToString("; caused by ")
    return if (timedOut) "JavaScript timed out after ${ChallengeSolver.JS_LIMIT_MS} ms, $chain" else chain
}

/**
 * The current version of YouTube's player script, prepared by [solver]: its id comes from
 * `iframe_api`, and a new version is downloaded (the TV script, else the desktop one) only
 * when the solver does not have it yet. The version is checked again every hour, by [warm]
 * only: a prepared player is used at once, and until a newer one is prepared. A failure to
 * get the script is not retried for ten minutes, so each song does not download the ~2.5 MB
 * script again. One of the small `iframe_api` page is retried after fifteen seconds, as that is
 * what a phone started offline runs into. A check that fails while a player is prepared already
 * goes on with that one, and is made again ten minutes later.
 */
class PlayerScript(
    private val http: OkHttpClient,
    private val solver: ChallengeSolver,
    /** Told which version is prepared, and why preparing or solving failed. */
    private val log: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** A prepared player version and its signature timestamp. */
    data class Player(val id: String, val sts: Int)

    private val lock = Mutex()
    @Volatile private var current: Pair<Player, Long>? = null

    /** When preparing last failed, and how long to wait before trying again. */
    private var failed: Pair<Long, Long>? = null

    /** `iframe_api` could not say which version is current: nothing large was asked for. */
    private class NoVersion(cause: IOException) : IOException(cause.message, cause)

    /** Whether a player version is prepared already, so solving needs no wait for a download. */
    val ready: Boolean get() = current != null

    /** Whether the prepared player is due for its check, which [warm] makes. */
    val stale: Boolean get() = current?.let { clock() - it.second >= CHECK_EVERY_MS } == true

    /**
     * Prepares the current player version now, or checks a [stale] one (a failure is only
     * remembered, see [check]).
     */
    suspend fun warm() {
        try {
            check()
        } catch (_: IOException) {
        }
    }

    /**
     * A player version prepared and ready to solve with: the one there is, at once, even when
     * it is [stale] or being checked, else the current one.
     */
    suspend fun current(): Player = current?.first ?: check()

    /** The current player version: asked for again when the one there is is [stale], prepared when there is none. */
    private suspend fun check(): Player = lock.withLock {
        val kept = current
        if (kept != null && clock() - kept.second < CHECK_EVERY_MS) return@withLock kept.first
        failed?.let { (at, wait) -> if (clock() - at < wait) throw IOException("the player script couldn't be prepared a moment ago") }
        try {
            val prepared = prepare()
            // The same version stays the same object, which [solve] tells a fresh one from.
            val player = kept?.first?.takeIf { it == prepared } ?: prepared
            current = player to clock()
            failed = null
            player
        } catch (e: IOException) {
            if (kept != null) {
                current = kept.first to clock() - CHECK_EVERY_MS + RETRY_AFTER_MS
                return@withLock kept.first
            }
            failed = clock() to if (e is NoVersion) VERSION_RETRY_MS else RETRY_AFTER_MS
            throw e
        }
    }

    /**
     * Solves [n] and [sig] with [player]'s script. When the solver no longer has it (the
     * system cleared its cache), the same version is prepared again and asked once more.
     */
    suspend fun solve(player: Player, n: String?, sig: String?): Solved {
        if (n == null && sig == null) return Solved(null, null)
        return try {
            try {
                solver.solve(player.id, n, sig)
            } catch (e: NotPrepared) {
                log("player script ${player.id}: gone, prepared again")
                lock.withLock { if (current?.first === player) current = null }
                val again = current()
                // A newer version since: the URL's challenges belong to the old one.
                if (again.id != player.id) throw e
                solver.solve(player.id, n, sig)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("player script ${player.id} (signature timestamp ${player.sts}): solving failed: ${why(e)}")
            throw e
        }
    }

    private suspend fun prepare(): Player {
        val id = try {
            playerId(get(IFRAME_API)) ?: throw IOException("no player version in iframe_api")
        } catch (e: IOException) {
            log("player script: no version to be had: ${why(e)}")
            throw NoVersion(e)
        }
        solver.prepared(id)?.let {
            log("player script $id ready, signature timestamp $it (kept)")
            return Player(id, it)
        }
        var failure: IOException? = null
        for (url in scriptUrls(id)) {
            try {
                val source = get(url)
                val sts = signatureTimestamp(source) ?: throw IOException("no signatureTimestamp in player $id")
                solver.prepare(id, source, sts)
                log("player script $id ready, signature timestamp $sts")
                return Player(id, sts)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                log("player script $id: preparing failed: ${why(e)}")
                failure = e
            } catch (e: Exception) {
                log("player script $id: preparing failed: ${why(e)}")
                throw e
            }
        }
        throw failure ?: IOException("player $id couldn't be prepared")
    }

    private suspend fun get(url: String): String {
        val req = Request.Builder().url(url).build()
        return http.newCall(req).await(30_000).use { r ->
            if (!r.isSuccessful) throw ApiError(r.code, "")
            r.body.wholeText()
        }
    }

    companion object {
        const val IFRAME_API = "https://www.youtube.com/iframe_api"
        const val CHECK_EVERY_MS = 60 * 60 * 1000L
        const val RETRY_AFTER_MS = 10 * 60 * 1000L
        const val VERSION_RETRY_MS = 15 * 1000L

        /** The TV player script first (the solver reads newer desktop scripts less reliably), then the desktop one. */
        fun scriptUrls(id: String): List<String> = listOf(
            "https://www.youtube.com/s/player/$id/tv-player-ias.vflset/tv-player-ias.js",
            "https://www.youtube.com/s/player/$id/player_ias.vflset/en_US/base.js",
        )

        /** `player\/5203c085\/` (or with plain slashes) in iframe_api's script. */
        fun playerId(iframe: String): String? {
            var i = iframe.indexOf("player")
            while (i >= 0) {
                val rest = iframe.substring(i + 6).trimStart('\\', '/')
                if (rest.length > 8 && rest.take(8).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } && (rest[8] == '\\' || rest[8] == '/')) {
                    return rest.take(8)
                }
                i = iframe.indexOf("player", i + 6)
            }
            return null
        }

        private val STS = Regex("""(?:signatureTimestamp|sts)\s*:\s*(\d{5})(?!\d)""")

        /** `signatureTimestamp:20732` (or `sts:20732`) in the player script. */
        fun signatureTimestamp(script: String): Int? = STS.find(script)?.groupValues?.get(1)?.toInt()
    }
}

/**
 * A format's stream URL before its challenges are solved: the [url] (with its `n` value, when
 * it has one), and for a `signatureCipher` the signature [s] to solve and the query
 * parameter [sp] it goes in.
 */
data class StreamUrl(val url: String, val s: String?, val sp: String) {
    /** The `n` value in [url]'s query, when there is one. */
    val n: String? get() = query(url).firstOrNull { it.first == "n" }?.second

    /** [url] with [solved]'s `n` in place of the old one and its signature added as [sp]. */
    fun finish(solved: Solved): String {
        val base = url.substringBefore('?')
        val pairs = url.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.map { kv ->
            val key = kv.substringBefore('=')
            if (key == "n" && solved.n != null) "n=${enc(solved.n)}" else kv
        }.toMutableList()
        if (s != null) {
            val sig = solved.sig ?: throw IOException("the signature wasn't solved")
            pairs += "${enc(sp)}=${enc(sig)}"
        }
        return if (pairs.isEmpty()) base else "$base?${pairs.joinToString("&")}"
    }

    companion object {
        /** A format's `url`, or its `signatureCipher` (`s=…&sp=…&url=…`) taken apart. Null when it has neither. */
        fun of(format: JsonElement?): StreamUrl? {
            format["url"].str?.let { return StreamUrl(it, null, "signature") }
            val cipher = format["signatureCipher"].str ?: format["cipher"].str ?: return null
            val parts = query("?$cipher")
            fun get(k: String) = parts.firstOrNull { it.first == k }?.second
            val url = get("url") ?: return null
            return StreamUrl(url, get("s") ?: return null, get("sp") ?: "signature")
        }

        /** The decoded key/value pairs of [url]'s query. */
        private fun query(url: String): List<Pair<String, String>> =
            url.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.map { kv ->
                dec(kv.substringBefore('=')) to dec(kv.substringAfter('=', ""))
            }

        // The encoding by name: Android has these calls with a Charset only from 13 on.
        private fun dec(s: String): String = URLDecoder.decode(s, "UTF-8")
        private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    }
}
