package io.github.grapedjuice.ytmrs.discord

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import io.github.grapedjuice.ytmrs.BuildConfig
import io.github.grapedjuice.ytmrs.player.PlayingNow
import io.github.grapedjuice.ytmrs.player.SecretVault
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

enum class DiscordStatusText(val label: String) {
    APP_NAME("App name"),
    LINE_1("Line 1 · Song title"),
    LINE_2("Line 2 · Artist"),
    BOTH("Line 1 + Line 2"),
}

enum class DiscordLineField(val label: String) {
    NONE("None"),
    SONG_TITLE("Song title"),
    ARTIST("Artist"),
    ALBUM("Album"),
}

enum class DiscordBadge(val label: String) {
    NONE("None"),
    ARTIST_PICTURE("Artist icon"),
    APP_ICON("App icon"),
}

enum class DiscordButton(val label: String, val previewLabel: String) {
    NONE("None", ""),
    SONG("Song", "Listen on YouTube Music"),
    ARTIST("Artist", "View Artist"),
    ALBUM("Album", "View Album"),
    LISTEN_TOGETHER("Listen together", "Listen together"),
}

data class DiscordRpcState(
    val configured: Boolean = false,
    val authenticated: Boolean = false,
    val accountName: String? = null,
    val accountAvatar: String? = null,
    val enabled: Boolean = false,
    val runtimeInstalled: Boolean = false,
    val showWhenPaused: Boolean = false,
    val hideDetails: Boolean = false,
    val statusText: DiscordStatusText = DiscordStatusText.LINE_1,
    val appName: String = "",
    val line1: DiscordLineField = DiscordLineField.SONG_TITLE,
    val line2: DiscordLineField = DiscordLineField.ARTIST,
    val line3: DiscordLineField = DiscordLineField.NONE,
    val badge: DiscordBadge = DiscordBadge.ARTIST_PICTURE,
    val showTimestamps: Boolean = true,
    val showArtwork: Boolean = true,
    val linkLine1: Boolean = true,
    val linkLine2: Boolean = false,
    val linkArtwork: Boolean = false,
    val showButtons: Boolean = true,
    val firstButton: DiscordButton = DiscordButton.SONG,
    val secondButton: DiscordButton = DiscordButton.NONE,
    val busy: Boolean = false,
    val downloadProgress: Float? = null,
    val error: String? = null,
    val previewTitle: String? = null,
    val previewArtist: String? = null,
    val artistPicUrl: String? = null,
)

/**
 * Coordinates the on-demand Discord Social SDK component and Rich Presence updates.
 * Does not load any Discord code unless [DiscordRpcState.enabled] is turned on.
 */
class DiscordRpcService(
    context: Context,
    private val applicationId: Long = BuildConfig.DISCORD_APP_ID,
) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val vault = SecretVault(app)
    private val runtimeManager = DiscordRuntimeManager(app)
    private val sdk = DiscordSocialSdk()
    private val artistPics = ConcurrentHashMap<String, String>()
    private val pendingArtistPics = ConcurrentHashMap.newKeySet<String>()
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val sdkDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + sdkDispatcher)

    private data class PlaybackSnapshot(
        val title: String?,
        val artist: String?,
        val album: String?,
        val artworkUrl: String?,
        val mediaId: String?,
        val positionMs: Long,
        val durationMs: Long,
        val isPlaying: Boolean,
        val moving: Boolean,
        val speed: Float,
        val atElapsedMs: Long,
        val artistId: String? = null,
        val albumId: String? = null,
        val uploaded: Boolean = false,
        val stopped: Boolean = false,
        val error: Boolean = false,
    )

    private var callbackJob: Job? = null
    private var downloadJob: Job? = null
    private var refreshJob: Job? = null
    private var lastPlayback: PlaybackSnapshot? = null

    val isConfigured: Boolean get() = applicationId != 0L

    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<DiscordRpcState> = _state.asStateFlow()

    init {
        if (isConfigured && _state.value.enabled && runtimeManager.isInstalled()) {
            scope.launch {
                if (startIfReady()) {
                    refreshPresence()
                    delay(1500L)
                    refreshPresence()
                }
            }
        }
    }

    private fun loadState(): DiscordRpcState = DiscordRpcState(
        configured = isConfigured,
        authenticated = isConfigured && readSecret(VAULT_ACCESS_TOKEN) != null,
        accountName = prefs.getString(KEY_USER_NAME, null),
        accountAvatar = prefs.getString(KEY_USER_AVATAR, null),
        enabled = isConfigured && prefs.getBoolean(KEY_ENABLED, false),
        runtimeInstalled = runtimeManager.isInstalled(),
        showWhenPaused = prefs.getBoolean(KEY_SHOW_WHEN_PAUSED, false),
        hideDetails = prefs.getBoolean(KEY_HIDE_DETAILS, false),
        statusText = readEnum(KEY_STATUS_TEXT, DiscordStatusText.LINE_1),
        appName = prefs.getString(KEY_APP_NAME, "") ?: "",
        line1 = readEnum(KEY_LINE_1, DiscordLineField.SONG_TITLE),
        line2 = readEnum(KEY_LINE_2, DiscordLineField.ARTIST),
        line3 = readEnum(KEY_LINE_3, DiscordLineField.NONE),
        badge = readEnum(KEY_BADGE, DiscordBadge.ARTIST_PICTURE),
        showTimestamps = prefs.getBoolean(KEY_SHOW_TIMESTAMPS, true),
        showArtwork = prefs.getBoolean(KEY_SHOW_ARTWORK, true),
        linkLine1 = prefs.getBoolean(KEY_LINK_LINE_1, true),
        linkLine2 = prefs.getBoolean(KEY_LINK_LINE_2, false),
        linkArtwork = prefs.getBoolean(KEY_LINK_ARTWORK, false),
        showButtons = prefs.getBoolean(KEY_SHOW_BUTTONS, true),
        firstButton = readEnum(KEY_FIRST_BUTTON, DiscordButton.SONG),
        secondButton = readEnum(KEY_SECOND_BUTTON, DiscordButton.NONE),
    )

    private inline fun <reified T : Enum<T>> readEnum(key: String, default: T): T {
        val name = prefs.getString(key, null) ?: return default
        return runCatching { enumValueOf<T>(name) }.getOrDefault(default)
    }

    fun setEnabled(enabled: Boolean) {
        if (!isConfigured) return
        if (!enabled) {
            downloadJob?.cancel()
            downloadJob = null
            prefs.edit().putBoolean(KEY_ENABLED, false).apply()
            _state.update { it.copy(enabled = false, busy = false, downloadProgress = null, error = null) }
            stop()
            return
        }
        if (downloadJob?.isActive == true) return
        prefs.edit().putBoolean(KEY_ENABLED, true).apply()
        _state.update { it.copy(enabled = true, error = null) }
        downloadJob = scope.launch {
            if (!runtimeManager.isInstalled()) {
                _state.update { it.copy(busy = true, downloadProgress = null, error = null) }
                val installed = runCatching {
                    runtimeManager.downloadAndInstall { p ->
                        _state.update { it.copy(downloadProgress = p) }
                    }
                }.getOrElse { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    prefs.edit().putBoolean(KEY_ENABLED, false).apply()
                    _state.update { it.copy(enabled = false, busy = false, downloadProgress = null, error = e.message ?: "Download failed") }
                    false
                }
                _state.update { it.copy(busy = false, downloadProgress = null, runtimeInstalled = runtimeManager.isInstalled()) }
                if (!installed) return@launch
            }
            if (startIfReady()) {
                refreshPresenceInternal()
                delay(1500L)
                refreshPresenceInternal()
            } else {
                prefs.edit().putBoolean(KEY_ENABLED, false).apply()
                _state.update { it.copy(enabled = false, error = "Failed to load Discord component") }
            }
        }
    }

    fun setShowWhenPaused(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_WHEN_PAUSED, show).apply()
        _state.update { it.copy(showWhenPaused = show) }
        refreshPresence()
    }

    fun setHideDetails(hide: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_DETAILS, hide).apply()
        _state.update { it.copy(hideDetails = hide) }
        refreshPresence()
    }

    fun setAppName(name: String) {
        prefs.edit().putString(KEY_APP_NAME, name).apply()
        _state.update { it.copy(appName = name) }
        refreshPresence()
    }

    fun setStatusText(value: DiscordStatusText) {
        prefs.edit().putString(KEY_STATUS_TEXT, value.name).apply()
        _state.update { it.copy(statusText = value) }
        refreshPresence()
    }

    fun setLine1(value: DiscordLineField) {
        prefs.edit().putString(KEY_LINE_1, value.name).apply()
        _state.update { it.copy(line1 = value) }
        refreshPresence()
    }

    fun setLine2(value: DiscordLineField) {
        prefs.edit().putString(KEY_LINE_2, value.name).apply()
        _state.update { it.copy(line2 = value) }
        refreshPresence()
    }

    fun setLine3(value: DiscordLineField) {
        prefs.edit().putString(KEY_LINE_3, value.name).apply()
        _state.update { it.copy(line3 = value) }
        refreshPresence()
    }

    fun setBadge(value: DiscordBadge) {
        prefs.edit().putString(KEY_BADGE, value.name).apply()
        _state.update { it.copy(badge = value) }
        refreshPresence()
    }

    fun setFirstButton(value: DiscordButton) {
        prefs.edit().putString(KEY_FIRST_BUTTON, value.name).apply()
        _state.update { it.copy(firstButton = value) }
        refreshPresence()
    }

    fun setSecondButton(value: DiscordButton) {
        prefs.edit().putString(KEY_SECOND_BUTTON, value.name).apply()
        _state.update { it.copy(secondButton = value) }
        refreshPresence()
    }

    fun setShowTimestamps(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_TIMESTAMPS, show).apply()
        _state.update { it.copy(showTimestamps = show) }
        refreshPresence()
    }

    fun setShowArtwork(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_ARTWORK, show).apply()
        _state.update { it.copy(showArtwork = show) }
        refreshPresence()
    }

    fun setLinkLine1(link: Boolean) {
        prefs.edit().putBoolean(KEY_LINK_LINE_1, link).apply()
        _state.update { it.copy(linkLine1 = link) }
        refreshPresence()
    }

    fun setLinkLine2(link: Boolean) {
        prefs.edit().putBoolean(KEY_LINK_LINE_2, link).apply()
        _state.update { it.copy(linkLine2 = link) }
        refreshPresence()
    }

    fun setLinkArtwork(link: Boolean) {
        prefs.edit().putBoolean(KEY_LINK_ARTWORK, link).apply()
        _state.update { it.copy(linkArtwork = link) }
        refreshPresence()
    }

    fun setShowButtons(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_BUTTONS, show).apply()
        _state.update { it.copy(showButtons = show) }
        refreshPresence()
    }

    fun resetPreferences() {
        prefs.edit().clear().putBoolean(KEY_ENABLED, _state.value.enabled).apply()
        _state.value = loadState().copy(
            previewTitle = _state.value.previewTitle,
            previewArtist = _state.value.previewArtist,
        )
        refreshPresence()
    }

    fun clearPresence() {
        lastPlayback = null
        scope.launch { clearAndStopCallbacks() }
    }

    fun updateFromPlayingNow(now: PlayingNow?) {
        if (now == null || now.stopped || now.error) {
            clearPresence()
            return
        }
        updatePresence(
            title = now.title,
            artist = now.artist,
            album = now.album.ifBlank { null },
            artworkUrl = now.cover,
            mediaId = now.id,
            positionMs = now.positionMs,
            durationMs = now.durationMs,
            isPlaying = now.playing,
            moving = now.moving,
            speed = now.speed,
            atElapsedMs = now.at,
            artistId = now.artistId,
            albumId = now.albumId,
            uploaded = now.uploaded,
            stopped = now.stopped,
            error = now.error,
        )
    }

    fun updatePresence(
        title: String?,
        artist: String?,
        album: String?,
        artworkUrl: String?,
        mediaId: String?,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        moving: Boolean = isPlaying,
        speed: Float = 1f,
        atElapsedMs: Long = SystemClock.elapsedRealtime(),
        artistId: String? = null,
        albumId: String? = null,
        uploaded: Boolean = false,
        stopped: Boolean = false,
        error: Boolean = false,
    ) {
        if (stopped || error) {
            clearPresence()
            return
        }
        lastPlayback = PlaybackSnapshot(
            title = title,
            artist = artist,
            album = album,
            artworkUrl = artworkUrl,
            mediaId = mediaId,
            positionMs = positionMs,
            durationMs = durationMs,
            isPlaying = isPlaying,
            moving = moving,
            speed = speed,
            atElapsedMs = atElapsedMs,
            artistId = artistId,
            albumId = albumId,
            uploaded = uploaded,
            stopped = stopped,
            error = error,
        )
        _state.update { it.copy(previewTitle = title, previewArtist = artist) }
        refreshPresence()
    }

    private fun refreshPresence() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            delay(300L)
            refreshPresenceInternal()
        }
    }

    private fun saveSecret(key: String, value: String) {
        vault.set(key, value.toByteArray(Charsets.UTF_8))
    }

    private fun readSecret(key: String): String? =
        when (val s = vault.get(key)) {
            is Stored.Found -> s.value.toString(Charsets.UTF_8)
            else -> null
        }

    private fun clearTokens() {
        vault.delete(VAULT_ACCESS_TOKEN)
        vault.delete(VAULT_REFRESH_TOKEN)
        vault.delete(VAULT_EXPIRES_AT)
        vault.delete(VAULT_PKCE_VERIFIER)
        vault.delete(VAULT_PKCE_STATE)
        prefs.edit()
            .remove(KEY_USER_NAME)
            .remove(KEY_USER_AVATAR)
            .apply()
    }

    fun startOAuth() {
        if (!isConfigured) return
        val bytes = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val verifier = android.util.Base64.encodeToString(
            bytes,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING,
        )
        val stateBytes = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val oauthState = android.util.Base64.encodeToString(
            stateBytes,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING,
        )
        saveSecret(VAULT_PKCE_VERIFIER, verifier)
        saveSecret(VAULT_PKCE_STATE, oauthState)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = android.util.Base64.encodeToString(
            digest,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING,
        )
        val redirect = android.net.Uri.encode("discord-$applicationId://authorize/callback")
        val url = "https://discord.com/oauth2/authorize" +
            "?client_id=$applicationId" +
            "&response_type=code" +
            "&redirect_uri=$redirect" +
            "&scope=sdk.social_layer_presence" +
            "&code_challenge=$challenge" +
            "&code_challenge_method=S256" +
            "&state=$oauthState"
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        app.startActivity(intent)
    }

    fun handleOAuthCallback(uri: android.net.Uri) {
        val code = uri.getQueryParameter("code") ?: return
        val returnedState = uri.getQueryParameter("state") ?: return
        val expectedState = readSecret(VAULT_PKCE_STATE)
        val verifier = readSecret(VAULT_PKCE_VERIFIER)
        if (expectedState == null || verifier == null || returnedState != expectedState) {
            _state.update { it.copy(error = "Discord sign-in state mismatch") }
            return
        }
        scope.launch {
            _state.update { it.copy(busy = true, error = null) }
            val exchanged = exchangeToken(
                "client_id=$applicationId" +
                    "&grant_type=authorization_code" +
                    "&code=${java.net.URLEncoder.encode(code, "UTF-8")}" +
                    "&redirect_uri=${java.net.URLEncoder.encode("discord-$applicationId://authorize/callback", "UTF-8")}" +
                    "&code_verifier=${java.net.URLEncoder.encode(verifier, "UTF-8")}",
            )
            if (!exchanged) {
                _state.update { it.copy(busy = false, error = "Discord sign-in failed") }
                return@launch
            }
            vault.delete(VAULT_PKCE_VERIFIER)
            vault.delete(VAULT_PKCE_STATE)
            prefs.edit().putBoolean(KEY_ENABLED, true).apply()
            _state.update {
                it.copy(
                    authenticated = true,
                    accountName = prefs.getString(KEY_USER_NAME, null),
                    accountAvatar = prefs.getString(KEY_USER_AVATAR, null),
                    enabled = true,
                    busy = false,
                    error = null,
                )
            }
            if (startIfReady()) {
                refreshPresenceInternal()
            }
        }
    }

    private fun exchangeToken(formBody: String): Boolean = runCatching {
        val conn = (java.net.URL("https://discord.com/api/oauth2/token").openConnection() as java.net.HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        conn.outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        if (code !in 200..299) {
            android.util.Log.w("DiscordRpcService", "Token exchange HTTP $code")
            return@runCatching false
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val json = org.json.JSONObject(body)
        val accessToken = json.optString("access_token").takeIf { it.isNotBlank() } ?: return@runCatching false
        val refreshToken = json.optString("refresh_token").takeIf { it.isNotBlank() }
        val expiresInSec = json.optLong("expires_in", 7L * 24L * 3600L)
        saveSecret(VAULT_ACCESS_TOKEN, accessToken)
        if (refreshToken != null) saveSecret(VAULT_REFRESH_TOKEN, refreshToken)
        saveSecret(VAULT_EXPIRES_AT, (System.currentTimeMillis() + expiresInSec * 1000L).toString())
        fetchDiscordUser(accessToken)
        true
    }.getOrDefault(false)

    private fun fetchDiscordUser(accessToken: String) {
        try {
            val conn = (java.net.URL("https://discord.com/api/users/@me").openConnection() as java.net.HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $accessToken")
                connectTimeout = 15_000
                readTimeout = 15_000
            }
            if (conn.responseCode in 200..299) {
                val json = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val id = json.optString("id").takeIf { it.isNotBlank() }
                val avatarHash = json.optString("avatar").takeIf { it.isNotBlank() }
                val avatarUrl = if (id != null && avatarHash != null) {
                    "https://cdn.discordapp.com/avatars/$id/$avatarHash.png"
                } else {
                    null
                }
                val name = json.optString("global_name").takeIf { it.isNotBlank() }
                    ?: json.optString("username").takeIf { it.isNotBlank() }
                prefs.edit().apply {
                    if (name != null) putString(KEY_USER_NAME, name)
                    if (avatarUrl != null) putString(KEY_USER_AVATAR, avatarUrl)
                }.apply()
            }
        } catch (_: Throwable) {
        }
    }

    private fun renewTokenIfNeeded(): Boolean {
        val access = readSecret(VAULT_ACCESS_TOKEN) ?: return false
        val expiresAt = readSecret(VAULT_EXPIRES_AT)?.toLongOrNull() ?: 0L
        if (expiresAt - System.currentTimeMillis() > TOKEN_RENEW_WINDOW_MS) return true
        val refresh = readSecret(VAULT_REFRESH_TOKEN) ?: return true
        val renewed = exchangeToken(
            "client_id=$applicationId" +
                "&grant_type=refresh_token" +
                "&refresh_token=${java.net.URLEncoder.encode(refresh, "UTF-8")}",
        )
        if (!renewed) {
            clearTokens()
            _state.update {
                it.copy(
                    authenticated = false,
                    accountName = null,
                    enabled = false,
                    error = "Discord session expired. Please sign in again.",
                )
            }
            return false
        }
        return access.isNotEmpty()
    }

    fun disconnect() {
        val access = readSecret(VAULT_ACCESS_TOKEN)
        if (access != null) {
            scope.launch {
                try {
                    val conn = (java.net.URL("https://discord.com/api/oauth2/token/revoke").openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    }
                    val body = "client_id=$applicationId&token=${java.net.URLEncoder.encode(access, "UTF-8")}"
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    conn.responseCode
                } catch (_: Throwable) {
                }
            }
        }
        clearTokens()
        clearPresence()
        prefs.edit().putBoolean(KEY_ENABLED, false).apply()
        _state.update { it.copy(authenticated = false, accountName = null, accountAvatar = null, enabled = false, error = null) }
    }

    private suspend fun clearAndStopCallbacks() {
        sdk.clearActivity()
        repeat(3) {
            sdk.runCallbacks()
            delay(100L)
        }
        if (readSecret(VAULT_ACCESS_TOKEN) == null) {
            callbackJob?.cancel()
            callbackJob = null
        }
    }

    private suspend fun refreshPresenceInternal() {
        val snap = lastPlayback ?: run {
            clearAndStopCallbacks()
            return
        }
        val current = _state.value
        _state.update { it.copy(previewTitle = snap.title, previewArtist = snap.artist) }
        if (!isConfigured || !current.enabled || !current.runtimeInstalled) return
        if (snap.title.isNullOrBlank() || (!snap.isPlaying && !current.showWhenPaused)) {
            clearAndStopCallbacks()
            return
        }
        if (callbackJob?.isActive != true) {
            callbackJob = scope.launch {
                while (isActive) {
                    sdk.runCallbacks()
                    delay(CALLBACK_INTERVAL_MS)
                }
            }
        }
        fun clamp(s: String?): String? {
            val trimmed = s?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val padded = if (trimmed.length == 1) "$trimmed " else trimmed
            if (padded.length <= MAX_FIELD_LEN) return padded
            val end = if (Character.isHighSurrogate(padded[MAX_FIELD_LEN - 1])) MAX_FIELD_LEN - 1 else MAX_FIELD_LEN
            return padded.substring(0, end)
        }
        fun resolveField(field: DiscordLineField): String? = when (field) {
            DiscordLineField.NONE -> null
            DiscordLineField.SONG_TITLE -> clamp(snap.title)
            DiscordLineField.ARTIST -> clamp(snap.artist)
            DiscordLineField.ALBUM -> clamp(snap.album)
        }
        val line1Text = if (current.hideDetails) "" else resolveField(current.line1)
        val line2Text = if (current.hideDetails) null else resolveField(current.line2)
        val elapsedSinceSnapshot = if (snap.moving) {
            ((SystemClock.elapsedRealtime() - snap.atElapsedMs).coerceAtLeast(0L) * snap.speed).toLong()
        } else {
            0L
        }
        val effectivePosMs = (snap.positionMs + elapsedSinceSnapshot).let {
            if (snap.durationMs > 0L) it.coerceAtMost(snap.durationMs) else it
        }.coerceAtLeast(0L)
        val startMs: Long?
        val endMs: Long?
        if (current.hideDetails || !current.showTimestamps) {
            startMs = null
            endMs = null
        } else if (snap.moving) {
            val now = System.currentTimeMillis()
            val speed = snap.speed.coerceAtLeast(0.1f)
            startMs = now - (effectivePosMs / speed).toLong()
            endMs = if (snap.durationMs > 0L) {
                now + ((snap.durationMs - effectivePosMs).coerceAtLeast(0L) / speed).toLong()
            } else {
                null
            }
        } else {
            // Far-future start time holds the bar at 0:00 while paused.
            startMs = 4_102_444_800_000L
            endMs = if (snap.durationMs > 0L) startMs + snap.durationMs else null
        }

        val isPublicYouTube = !snap.uploaded && !snap.mediaId.isNullOrBlank()
        fun resolveButton(btn: DiscordButton): Pair<String, String>? {
            if (current.hideDetails || !current.showButtons || btn == DiscordButton.NONE) {
                return null
            }
            val url = when (btn) {
                DiscordButton.SONG -> if (isPublicYouTube) "https://music.youtube.com/watch?v=${snap.mediaId}" else return null
                DiscordButton.ARTIST -> if (isPublicYouTube && !snap.artistId.isNullOrBlank()) {
                    "https://music.youtube.com/channel/${snap.artistId}"
                } else {
                    return null
                }
                DiscordButton.ALBUM -> if (isPublicYouTube && !snap.albumId.isNullOrBlank()) {
                    "https://music.youtube.com/browse/${snap.albumId}"
                } else {
                    return null
                }
                DiscordButton.LISTEN_TOGETHER -> {
                    val jam = YtmServices.get(app).jam.state.value
                    if (jam.active && !jam.code.isNullOrBlank()) {
                        io.github.grapedjuice.ytmrs.jam.JamCodes.shareLink(jam.code!!)
                    } else {
                        return null
                    }
                }
                DiscordButton.NONE -> return null
            }
            return btn.previewLabel to url
        }
        val b1 = resolveButton(current.firstButton)
        val b2 = resolveButton(current.secondButton)
        val smallImg = if (current.hideDetails) null else when (current.badge) {
            DiscordBadge.NONE -> null
            DiscordBadge.ARTIST_PICTURE -> resolveArtistPic(snap) ?: snap.artworkUrl
            DiscordBadge.APP_ICON -> APP_ICON_URL
        }
        val statusDisplayType = when {
            current.hideDetails -> 0
            !snap.isPlaying -> if (line2Text != null) 1 else 0
            else -> when (current.statusText) {
                DiscordStatusText.APP_NAME -> 0
                DiscordStatusText.LINE_1 -> 2
                DiscordStatusText.LINE_2 -> if (line2Text != null) 1 else 0
                DiscordStatusText.BOTH -> 2
            }
        }
        val songUrl = if (isPublicYouTube) "https://music.youtube.com/watch?v=${snap.mediaId}" else null
        val titleToSend = if (!current.hideDetails && current.statusText == DiscordStatusText.BOTH) {
            clamp(listOfNotNull(line1Text, line2Text).joinToString(" - ")) ?: line1Text.orEmpty()
        } else {
            line1Text.orEmpty()
        }
        sdk.setActivity(
            title = titleToSend,
            artist = line2Text,
            album = if (current.hideDetails) null else resolveField(current.line3),
            appName = clamp(current.appName) ?: DEFAULT_APP_NAME,
            largeImageUrl = if (!current.hideDetails && current.showArtwork) snap.artworkUrl else null,
            smallImageUrl = smallImg,
            detailsUrl = if (!current.hideDetails && current.linkLine1) songUrl else null,
            stateUrl = if (!current.hideDetails && current.linkLine2) songUrl else null,
            largeUrl = if (!current.hideDetails && current.showArtwork && current.linkArtwork) songUrl else null,
            buttonLabel = b1?.first,
            buttonUrl = b1?.second,
            button2Label = b2?.first,
            button2Url = b2?.second,
            startTimestampMs = startMs,
            endTimestampMs = endMs,
            statusDisplayType = statusDisplayType,
            isPlaying = snap.isPlaying,
        )
        sdk.runCallbacks()
    }

    private fun startIfReady(): Boolean {
        val current = _state.value
        if (!isConfigured || !current.enabled) return false
        if (current.authenticated && !renewTokenIfNeeded()) return false
        if (!sdk.load(app) || !sdk.initialize(applicationId)) return false
        _state.update { it.copy(runtimeInstalled = true) }
        readSecret(VAULT_ACCESS_TOKEN)?.let { token ->
            sdk.updateToken(token)
            if (prefs.getString(KEY_USER_AVATAR, null) == null) {
                scope.launch {
                    fetchDiscordUser(token)
                    _state.update {
                        it.copy(
                            accountName = prefs.getString(KEY_USER_NAME, null),
                            accountAvatar = prefs.getString(KEY_USER_AVATAR, null),
                        )
                    }
                }
            }
        }
        if (callbackJob?.isActive != true) {
            callbackJob = scope.launch {
                var wasReady = false
                while (isActive) {
                    sdk.runCallbacks()
                    val ready = sdk.isReady()
                    if (ready && !wasReady && lastPlayback != null) {
                        refreshPresenceInternal()
                    }
                    wasReady = ready
                    delay(CALLBACK_INTERVAL_MS)
                }
            }
        }
        return true
    }

    private fun stop() {
        callbackJob?.cancel()
        callbackJob = null
        scope.launch {
            sdk.clearActivity()
            repeat(4) {
                sdk.runCallbacks()
                delay(100L)
            }
            sdk.dispose()
        }
    }

    private fun resolveArtistPic(snap: PlaybackSnapshot): String? {
        val artist = snap.artist?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val cached = artistPics[artist]
        if (cached != null) {
            val resolved = cached.ifEmpty { null }
            if (_state.value.artistPicUrl != resolved) {
                _state.update { it.copy(artistPicUrl = resolved) }
            }
            return resolved
        }
        if (pendingArtistPics.add(artist)) {
            CoroutineScope(Dispatchers.IO).launch {
                val url = runCatching {
                    val api = YtmServices.get(app).api
                    val id = snap.artistId
                    if (!id.isNullOrBlank()) {
                        api.artist(id).bannerUrl
                    } else {
                        null
                    }
                }.getOrNull().orEmpty()
                artistPics[artist] = url
                pendingArtistPics.remove(artist)
                if (url.isNotEmpty()) {
                    _state.update { it.copy(artistPicUrl = url) }
                    scope.launch {
                        val current = lastPlayback
                        if (current != null && current.artist?.trim() == artist) {
                            refreshPresenceInternal()
                        }
                    }
                }
            }
        }
        return null
    }

    companion object {
        @Volatile
        private var instance: DiscordRpcService? = null

        fun get(context: Context): DiscordRpcService =
            instance ?: synchronized(this) {
                instance ?: DiscordRpcService(context).also { instance = it }
            }

        fun componentUrl(abi: String): String =
            "https://github.com/grapedjuice/aeri-mobile/releases/latest/download/discord-rpc-$abi.zip"

        private const val PREFS_NAME = "discord_rpc"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_SHOW_WHEN_PAUSED = "show_when_paused"
        private const val KEY_HIDE_DETAILS = "hide_details"
        private const val KEY_STATUS_TEXT = "status_text"
        private const val KEY_APP_NAME = "app_name"
        private const val KEY_LINE_1 = "line_1"
        private const val KEY_LINE_2 = "line_2"
        private const val KEY_LINE_3 = "line_3"
        private const val KEY_BADGE = "badge"
        private const val KEY_SHOW_TIMESTAMPS = "show_timestamps"
        private const val KEY_SHOW_ARTWORK = "show_artwork"
        private const val KEY_LINK_LINE_1 = "link_line_1"
        private const val KEY_LINK_LINE_2 = "link_line_2"
        private const val KEY_LINK_ARTWORK = "link_artwork"
        private const val KEY_SHOW_BUTTONS = "show_buttons"
        private const val KEY_FIRST_BUTTON = "first_button"
        private const val KEY_SECOND_BUTTON = "second_button"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_USER_AVATAR = "user_avatar"
        private const val VAULT_ACCESS_TOKEN = "discord_access_token"
        private const val VAULT_REFRESH_TOKEN = "discord_refresh_token"
        private const val VAULT_EXPIRES_AT = "discord_token_expires_at"
        private const val VAULT_PKCE_VERIFIER = "discord_pkce_verifier"
        private const val VAULT_PKCE_STATE = "discord_pkce_state"
        private const val TOKEN_RENEW_WINDOW_MS = 24L * 60L * 60L * 1000L
        private const val CALLBACK_INTERVAL_MS = 250L
        private const val MAX_FIELD_LEN = 128
        private val YOUTUBE_ID_RE = Regex("^[A-Za-z0-9_-]{11}$")
        private const val DEFAULT_APP_NAME = "Aeri"
        private const val APP_ICON_URL = "https://raw.githubusercontent.com/grapedjuice/aeri-mobile/main/docs/readme/icon.png"
    }
}
