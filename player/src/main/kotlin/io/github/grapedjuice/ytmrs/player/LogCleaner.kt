package io.github.grapedjuice.ytmrs.player

// What may not be in a log someone shares: addresses, paths, sign-ins and emails. Video ids,
// stack frames, times and version numbers stay, as they are what the log is read for.
//
// Android's regex engine takes every alphabet's letters for \w and \b, so the classes are
// spelled out. No group is repeated without a bound: that can overflow the stack.

/** The part of an answer that a JSON error quotes, which can be anything that was in it. It can run over lines. */
private val JSON = Regex("""(JSON input: )[\s\S]*?(?=\r?\n\tat |\r?\n[ \t]*Caused by: |\r?\n[ \t]*Suppressed: |(?![\s\S]))""")

/** What a TLS error says about the certificate it was shown, a line each. */
private val CERTIFICATE = Regex("""(?m)^([ \t]*(?:certificate|DN|subjectAltNames|CN):)[^\r\n]*""")
private val COMMON_NAME = Regex("""(?<![A-Za-z0-9])CN=[^\r\n]*""")

private val HEADERS = Regex("""(?i)(?<![A-Za-z0-9_])(Proxy-Authorization|Authorization|Set-Cookie|Cookie)("?\s*[:=]\s*)[^\r\n]+""")
private val BEARER = Regex("""(?i)(?<![A-Za-z0-9_])(Bearer|SAPISIDHASH|SAPISID1PHASH|SAPISID3PHASH)\s+[A-Za-z0-9._~+/=-]+""")

/** The "=" and a value are looked for first: a long run of names with none would cost its length squared. */
private val COOKIES = Regex(
    """(?<![A-Za-z0-9_-])((?:__Secure-|__Host-)[A-Za-z0-9_-]+|(?=[A-Za-z0-9_]*=[^\s;,"'])[A-Za-z0-9_]*(?:SAPISID|APISID|PSID|SIDCC|SIDTS)[A-Za-z0-9_]*|SID|HSID|SSID|LOGIN_INFO|VISITOR_INFO1_LIVE|VISITOR_PRIVACY_METADATA|YSC)=[^\s;,"']+""",
)
private val SECRETS = Regex(
    """(?i)(?<![A-Za-z0-9_])((?:(?:api|access|refresh|id|auth|session|client)[_-]?)?(?:key|token|sig|signature|secret|password)|api_sig|lsig|pot|visitor_?data|X-Goog-Visitor-Id)("?\s*[=:]\s*"?)(?!<)([^\s&;,"'\}]+)""",
)

/** What an error says after "key:" or "signature:" that is no key. */
private val PLAIN_WORDS = setOf("expired", "failed", "false", "function", "invalid", "missing", "none", "not", "null", "timestamp", "true", "undefined", "unknown")

/** An address that is itself part of another one, with its ":" and "/" written as %3A and %2F. */
private val ENCODED = Regex("""(?i)(?:https?|wss?|file|content)%(?:25)?3A(?:%(?:25)?2F|/){1,3}[^\s"'<>&]*""")
private val WEB = Regex("""(?i)(?<![A-Za-z0-9_])(?:https?|wss?):/{1,3}[^\s"'<>]+""")
private val URIS = Regex("""(?i)(?<![A-Za-z0-9_])(?:content|file)://[^\s"'<>]*""")
private val PLAYBACK = Regex("""/(?:videoplayback|api/manifest)[^\s"'<>]*""")

// The names of servers, where the network's errors put them.
private val RESOLVE = Regex("""(Unable to resolve host\s*)"[^"\r\n]*"""")
private val CONNECT = Regex("""(?i)(failed to connect to )(?:[^\s/]*/[^\s,]+|[^\s/,()<>]{1,253}(?= \(port |:[0-9]| after [0-9]))""")
private val CONNECT_TO = Regex("""(?i)((?<![A-Za-z])connect(?:ion)? to )[^\s/,()<>]{1,253}(?=:[0-9])""")
private val HOSTNAME = Regex("""(Hostname )\S+( not verified)""")
private val CLEARTEXT = Regex("""(?i)(cleartext (?:communication|HTTP traffic) to )\S+( not permitted)""")
private val UNRESOLVED = Regex("""(Host is unresolved: )[^\s<]+""")
private val UNKNOWN_HOST = Regex("""(UnknownHostException: )(?!Unable |Host is |null(?![A-Za-z0-9_.-])|<)[^\s:]+""")
private val NAMED_HOST = Regex("""(Cannot verify hostname: |name matching |Pinned certificates for )[^\s:<]+""")
private val OKHTTP = Regex("""((?:Address|Connection)\{)[^\s,:\{\}<]+""")
private val HOST_ADDRESS = Regex("""(hostAddress=)[^\s,\{\}<]+""")
private val GOOGLEVIDEO = Regex("""(?i)(?<![\p{L}\p{N}_.-])[\p{L}\p{N}_.-]+\.googlevideo\.com(?::[0-9]{1,5})?""")

/** A name before an address that was hidden, as in "name/1.2.3.4". */
private val HOST_OF_IP = Regex("""(?<![\p{L}\p{N}_./-])[\p{L}\p{N}_][\p{L}\p{N}_.-]*(?=/(?:\[?<ip>|<unresolved>))""")

private val EMAIL = Regex("""(?<![\p{L}\p{M}\p{N}._%+'-])[\p{L}\p{M}\p{N}._%+'-]+(?:@|%40)[\p{L}\p{M}\p{N}.-]+\.[\p{L}\p{M}]{2,}""")

/** A library in the app's own folders, as a native trace names it: its name stays. One start per word, so it costs little. */
private val NATIVE_LIB = Regex(
    """(?<![^\s'"])/data/(?:app|data)/[^\s'"]*[/!]([A-Za-z0-9_.+-]+\.so)(?=(?![^\r\n])| \((?:offset |BuildId: |[^\s()]+\+[0-9]+\))|["':)\]])""",
)

private const val ROOT = """/(?:data|storage|sdcard|mnt)(?![A-Za-z0-9_.-])"""

// What an error or a native trace puts after a path. Anything else counts as part of the name.
private const val CALL_FAILED = """: (?:open|read|write|stat|lstat|fstat|rename|unlink|remove|mkdir|rmdir|chmod|access|close|fsync|ftruncate|statvfs) failed: E"""
private const val ERRNO = """: E(?:ACCES|NOENT|PERM|EXIST|ISDIR|NOTDIR|NOSPC|IO|ROFS|BADF|NOTEMPTY|NAMETOOLONG|BUSY|INVAL|NOMEM|MFILE)(?= \(|(?![^\r\n]))"""
private const val REASON = """: (?:Permission denied|No such file or directory)(?![^\r\n])"""
private const val IN_BRACKETS =
    """ \((?:No such file or directory|Permission denied|Is a directory|Not a directory|Read-only file system|No space left on device|File name too long|Operation not permitted|Input/output error|File exists|Directory not empty|No such device)\)(?=(?![^\r\n])|[:,\]])"""
private const val AT_OFFSET = """ \(offset (?:0x)?[0-9a-fA-F]+\)(?=(?![^\r\n])| \(|:)"""
private const val IN_TRACE = """(?<=\.(?:so|oat|art|apk|jar|dex|odex|vdex))(?= \((?:offset |BuildId: |[A-Za-z0-9_$.<>~:]+\+[0-9]+\)))"""

/**
 * A path on the phone. File names hold spaces, quotes and colons (and song titles), so it goes on
 * to the end of its line unless what follows is surely the error's. In quotes it goes on to the
 * last quote of the line.
 */
private val PATH = Regex(
    """(?<=')$ROOT(?:[^\r\n]*(?='(?![\p{L}\p{N}]))|[^\r\n]*)|(?<=")$ROOT(?:[^\r\n]*(?="(?![\p{L}\p{N}]))|[^\r\n]*)|(?<![A-Za-z0-9_.'"-])$ROOT[^\r\n]*?(?=(?![^\r\n])|$CALL_FAILED|$ERRNO|$REASON|$IN_BRACKETS|$AT_OFFSET|$IN_TRACE)""",
)

/** Anything with two colons or more, as a whole word: [hideV6] looks for addresses in it. */
private val COLONS = Regex("""(?<![A-Za-z0-9_.%:])[A-Za-z0-9_.%]*:[A-Za-z0-9_.%]*:[A-Za-z0-9_.%:]*""")
private val DOTTED = Regex("""(?:[0-9]{1,3}\.){3}[0-9]{1,3}""")
private const val HEX = "0123456789abcdefABCDEF"

private const val OCTET = """(?:25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])"""

/** Four numbers up to 255, with a port or not. Not the version a browser or an app calls itself. */
private val V4 = Regex(
    """(?<![A-Za-z0-9.])(?<![Vv]ersion |[Vv]ersion=|[Vv]ersion: |[Vv]ersion:|Chrome/|Version/)(?:$OCTET\.){3}$OCTET(?::[0-9]{1,5})?(?![A-Za-z0-9_]|\.[0-9])""",
)

/** One of the parts of an address between its colons: a group (with a zone or not), or the IPv4 at its end. */
private fun isGroup(part: String): Boolean {
    val group = part.substringBefore('%')
    return (group.length <= 4 && group.all { it in HEX }) || DOTTED.matches(group)
}

/** A time has two colons and no "::"; an address is eight groups, or has a "::", and a device's has five colons. */
private fun hideAddress(run: String): String {
    // A single colon at either end belongs to the sentence.
    val head = if (run.startsWith(":") && !run.startsWith("::")) ":" else ""
    val tail = if (run.endsWith(":") && !run.endsWith("::")) ":" else ""
    val address = run.removePrefix(head).removeSuffix(tail)
    val isV6 = address.any { it in HEX } && ("::" in address || address.count { it == ':' } >= 5)
    return if (isV6) "$head<ip>$tail" else run
}

/** [word] with each IPv6 (or device) address in it hidden. A label before one, as in "ip:", stays. */
private fun hideV6(word: String): String {
    val parts = word.trim('.').split(':')
    val out = ArrayList<String>()
    var i = 0
    while (i < parts.size) {
        var end = i
        while (end < parts.size && isGroup(parts[end])) end++
        if (end == i) {
            out.add(parts[i])
            i++
            continue
        }
        val run = parts.subList(i, end).joinToString(":")
        // "Foo::bar" is a name in code, not an address.
        val name = i > 0 && parts[i].isEmpty()
        out.add(if (name) run else hideAddress(run))
        i = end
    }
    return word.takeWhile { it == '.' } + out.joinToString(":") + word.takeLastWhile { it == '.' }
}

private fun scrub(text: String): String {
    // First: a song's title in it can look like any of what follows.
    var t = withoutFormats(text)
    t = JSON.replace(t, "$1<hidden>")
    t = CERTIFICATE.replace(t, "$1 <hidden>")
    t = COMMON_NAME.replace(t, "CN=<hidden>")
    t = HEADERS.replace(t, "$1$2<hidden>")
    t = BEARER.replace(t, "$1 <hidden>")
    t = ENCODED.replace(t, "<url>")
    t = WEB.replace(t, "<url>")
    t = URIS.replace(t, "<uri>")
    t = PLAYBACK.replace(t, "<url>")
    t = COOKIES.replace(t, "$1=<hidden>")
    t = SECRETS.replace(t) { m ->
        val (key, between, value) = m.destructured
        val word = value.trimEnd(':', '.', ')', ']')
        val plain = ':' in between && (word in PLAIN_WORDS || word.endsWith("Exception") || word.endsWith("Error"))
        if (plain) m.value else "$key$between<hidden>"
    }
    t = RESOLVE.replace(t, "$1\"<host>\"")
    t = CONNECT.replace(t, "$1<host>")
    t = CONNECT_TO.replace(t, "$1<host>")
    t = HOSTNAME.replace(t, "$1<host>$2")
    t = CLEARTEXT.replace(t, "$1<host>$2")
    t = UNRESOLVED.replace(t, "$1<host>")
    t = UNKNOWN_HOST.replace(t, "$1<host>")
    t = NAMED_HOST.replace(t, "$1<host>")
    t = OKHTTP.replace(t, "$1<host>")
    t = HOST_ADDRESS.replace(t, "$1<host>")
    t = GOOGLEVIDEO.replace(t, "<host>")
    if ('@' in t || "%40" in t) t = EMAIL.replace(t, "<email>")
    t = NATIVE_LIB.replace(t, "<path>/$1")
    t = PATH.replace(t, "<path>")
    t = COLONS.replace(t) { m -> hideV6(m.value) }
    t = V4.replace(t, "<ip>")
    return HOST_OF_IP.replace(t, "<host>")
}

/** [text] as it may be written to the log, or null when cleaning it fails, out of memory or stack too. */
internal fun cleanLogOrNull(text: String): String? = try {
    scrub(text)
} catch (_: Throwable) {
    null
}

/** [text] as it may be written to the log. Never [text] itself when cleaning fails. */
internal fun cleanLog(text: String): String = cleanLogOrNull(text) ?: "<text removed: could not be cleaned>"
