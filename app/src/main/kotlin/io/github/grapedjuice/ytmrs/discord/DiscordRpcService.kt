package io.github.grapedjuice.ytmrs.discord

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.annotation.StringRes
import io.github.grapedjuice.ytmrs.BuildConfig
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayingNow
import io.github.grapedjuice.ytmrs.player.SecretVault
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.openInBrowser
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
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

enum class DiscordStatusText(@StringRes val labelRes: Int) {
    APP_NAME(R.string.discord_status_app_name),
    LINE_1(R.string.discord_status_line_1),
    LINE_2(R.string.discord_status_line_2),
    BOTH(R.string.discord_status_both),
}

enum class DiscordLineField(@StringRes val labelRes: Int) {
    NONE(R.string.discord_field_none),
    SONG_TITLE(R.string.discord_field_song_title),
    ARTIST(R.string.discord_field_artist),
    ALBUM(R.string.discord_field_album),
}

enum class DiscordBadge(@StringRes val labelRes: Int) {
    NONE(R.string.discord_badge_none),
    ARTIST_PICTURE(R.string.discord_badge_artist),
    APP_ICON(R.string.discord_badge_app),
}

enum class DiscordButton(@StringRes val labelRes: Int, @StringRes val previewLabelRes: Int) {
    NONE(R.string.discord_button_none, 0),
    SONG(R.string.discord_button_song, R.string.discord_button_song_label),
    ARTIST(R.string.discord_button_artist, R.string.discord_button_artist_label),
    ALBUM(R.string.discord_button_album, R.string.discord_button_album_label),
    LISTEN_TOGETHER(R.string.discord_button_listen_together, R.string.discord_button_listen_together),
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
    val previewAlbum: String? = null,
    val artistPicUrl: String? = null,
)

/**
 * Coordinates the on-demand Discord Social SDK component and Rich Presence updates.
 * Does not load any Discord code unless [DiscordRpcState.enabled] is turned on.
 */
class DiscordRpcService(
    context: Context,
    private val applicationId: Long = BuildConfig.DISCORD_APP_ID,
    private val runtimeManager: DiscordRuntimeManager = DiscordRuntimeManager(context.applicationContext),
    private val sdk: DiscordSocialSdk = DiscordSocialSdk(),
    private val secretReader: ((String) -> String?)? = null,
) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val vault = SecretVault(app)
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

    private data class SentActivity(
        val title: String,
        val artist: String?,
        val album: String?,
        val appName: String?,
        val largeImageUrl: String?,
        val smallImageUrl: String?,
        val smallText: String?,
        val detailsUrl: String?,
        val stateUrl: String?,
        val largeUrl: String?,
        val buttonLabel: String?,
        val buttonUrl: String?,
        val button2Label: String?,
        val button2Url: String?,
        val startTimestampMs: Long?,
        val endTimestampMs: Long?,
        val statusDisplayType: Int,
        val isPlaying: Boolean,
    ) {
        fun same(other: SentActivity): Boolean {
            fun near(a: Long?, b: Long?): Boolean = when {
                a == null && b == null -> true
                a != null && b != null -> kotlin.math.abs(a - b) < 2000L
                else -> false
            }
            return title == other.title &&
                artist == other.artist &&
                album == other.album &&
                appName == other.appName &&
                largeImageUrl == other.largeImageUrl &&
                smallImageUrl == other.smallImageUrl &&
                smallText == other.smallText &&
                detailsUrl == other.detailsUrl &&
                stateUrl == other.stateUrl &&
                largeUrl == other.largeUrl &&
                buttonLabel == other.buttonLabel &&
                buttonUrl == other.buttonUrl &&
                button2Label == other.button2Label &&
                button2Url == other.button2Url &&
                near(startTimestampMs, other.startTimestampMs) &&
                near(endTimestampMs, other.endTimestampMs) &&
                statusDisplayType == other.statusDisplayType &&
                isPlaying == other.isPlaying
        }
    }

    private var callbackJob: Job? = null
    private var downloadJob: Job? = null
    private var downloadRetryJob: Job? = null
    private var refreshJob: Job? = null
    private var retryJob: Job? = null
    private var retryDelayMs = INITIAL_RETRY_DELAY_MS
    private var downloadRetryDelayMs = INITIAL_DOWNLOAD_RETRY_MS
    private var reconnectDelayMs = INITIAL_RECONNECT_DELAY_MS
    private var nextReconnectAtMs = 0L
    private var tokenRetryDelayMs = INITIAL_TOKEN_RETRY_MS
    private var nextTokenCheckAtMs = 0L
    private var nextTokenRenewalAttemptAtMs = 0L
    @Volatile
    private var sessionGeneration = 0L
    private var lastPlayback: PlaybackSnapshot? = null
    private var lastSentActivity: SentActivity? = null

    val isConfigured: Boolean get() = applicationId != 0L

    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<DiscordRpcState> = _state.asStateFlow()

    init {
        if (isConfigured) {
            scope.launch {
                val authenticated = readSecret(VAULT_ACCESS_TOKEN) != null
                val enabled = authenticated && prefs.getBoolean(KEY_ENABLED, false)
                _state.update {
                    it.copy(
                        authenticated = authenticated,
                        enabled = enabled,
                        runtimeInstalled = runtimeManager.isInstalled(),
                    )
                }
                if (enabled) {
                    ensureComponentAndStart()
                }
            }
        }
    }

    private fun loadState(): DiscordRpcState {
        return DiscordRpcState(
            configured = isConfigured,
            authenticated = false,
            accountName = prefs.getString(KEY_USER_NAME, null)?.takeIf { it.isNotBlank() && it != "null" },
            accountAvatar = prefs.getString(KEY_USER_AVATAR, null)?.takeIf { it.isNotBlank() && it != "null" },
            enabled = false,
            runtimeInstalled = false,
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
    }

    private inline fun <reified T : Enum<T>> readEnum(key: String, default: T): T {
        val name = prefs.getString(key, null) ?: return default
        return runCatching { enumValueOf<T>(name) }.getOrDefault(default)
    }

    fun setEnabled(enabled: Boolean) {
        if (!isConfigured) return
        if (!enabled) {
            downloadJob?.cancel()
            downloadJob = null
            downloadRetryJob?.cancel()
            downloadRetryJob = null
            prefs.edit().putBoolean(KEY_ENABLED, false).apply()
            _state.update { it.copy(enabled = false, busy = false, downloadProgress = null, error = null) }
            stop()
            return
        }
        if (!_state.value.authenticated) return
        if (downloadJob?.isActive == true) return
        sessionGeneration++
        downloadRetryJob?.cancel()
        downloadRetryJob = null
        downloadRetryDelayMs = INITIAL_DOWNLOAD_RETRY_MS
        prefs.edit().putBoolean(KEY_ENABLED, true).apply()
        _state.update { it.copy(enabled = true, error = null) }
        ensureComponentAndStart()
    }

    fun downloadComponent(onInstalled: () -> Unit = {}) {
        if (!isConfigured || downloadJob?.isActive == true) return
        if (runtimeManager.isInstalled()) {
            onInstalled()
            return
        }
        val gen = sessionGeneration
        downloadJob = scope.launch {
            _state.update { it.copy(busy = true, downloadProgress = null, error = null) }
            val installed = runCatching {
                runtimeManager.downloadAndInstall { p ->
                    _state.update { it.copy(downloadProgress = p) }
                }
            }.getOrElse { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update {
                    it.copy(
                        busy = false,
                        downloadProgress = null,
                        error = e.message ?: app.getString(R.string.discord_error_download_failed),
                    )
                }
                false
            }
            _state.update { it.copy(busy = false, downloadProgress = null, runtimeInstalled = runtimeManager.isInstalled()) }
            if (installed && sessionGeneration == gen) {
                onInstalled()
            }
        }
    }

    private fun ensureComponentAndStart() {
        if (downloadJob?.isActive == true) return
        val gen = sessionGeneration
        downloadJob = scope.launch {
            if (!runtimeManager.isInstalled()) {
                _state.update { it.copy(busy = true, downloadProgress = null, error = null) }
                val installed = runCatching {
                    runtimeManager.downloadAndInstall { p ->
                        _state.update { it.copy(downloadProgress = p) }
                    }
                }.getOrElse { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    _state.update {
                        it.copy(
                            busy = false,
                            downloadProgress = null,
                            error = e.message ?: app.getString(R.string.discord_error_download_failed),
                        )
                    }
                    false
                }
                _state.update { it.copy(busy = false, downloadProgress = null, runtimeInstalled = runtimeManager.isInstalled()) }
                if (!installed) {
                    if (sessionGeneration == gen && _state.value.enabled) {
                        scheduleComponentRetry(gen)
                    }
                    return@launch
                }
                downloadRetryDelayMs = INITIAL_DOWNLOAD_RETRY_MS
                if (sessionGeneration != gen) return@launch
            }
            if (startIfReady()) {
                refreshPresenceInternal()
                delay(1500L)
                refreshPresenceInternal()
            } else if (_state.value.error == null && _state.value.enabled && sessionGeneration == gen) {
                prefs.edit().putBoolean(KEY_ENABLED, false).apply()
                _state.update {
                    it.copy(
                        enabled = false,
                        error = app.getString(R.string.discord_error_load_failed),
                    )
                }
            }
        }
    }

    private fun scheduleComponentRetry(gen: Long) {
        if (downloadRetryJob?.isActive == true) return
        val delayMs = downloadRetryDelayMs
        downloadRetryDelayMs = (downloadRetryDelayMs * 2L).coerceAtMost(MAX_RETRY_DELAY_MS)
        downloadRetryJob = scope.launch {
            delay(delayMs)
            downloadRetryJob = null
            if (sessionGeneration == gen && _state.value.enabled) {
                ensureComponentAndStart()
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
        val prev = _state.value
        val savedName = prefs.getString(KEY_USER_NAME, null)
        val savedAvatar = prefs.getString(KEY_USER_AVATAR, null)
        prefs.edit().clear().apply {
            putBoolean(KEY_ENABLED, prev.enabled)
            if (savedName != null) putString(KEY_USER_NAME, savedName)
            if (savedAvatar != null) putString(KEY_USER_AVATAR, savedAvatar)
        }.apply()
        _state.value = loadState().copy(
            authenticated = prev.authenticated,
            enabled = prev.enabled,
            runtimeInstalled = prev.runtimeInstalled,
            previewTitle = prev.previewTitle,
            previewArtist = prev.previewArtist,
            previewAlbum = prev.previewAlbum,
            artistPicUrl = prev.artistPicUrl,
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
        _state.update { it.copy(previewTitle = title, previewArtist = artist, previewAlbum = album) }
        refreshPresence()
    }

    private fun refreshPresence() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            delay(300L)
            refreshPresenceInternal()
        }
    }

    private fun saveSecret(key: String, value: String): Boolean =
        vault.set(key, value.toByteArray(Charsets.UTF_8))

    private fun readSecret(key: String): String? =
        secretReader?.invoke(key) ?: when (val s = vault.get(key)) {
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
        scope.launch {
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
            val opened = withContext(Dispatchers.Main) { openInBrowser(app, url) }
            if (!opened) {
                _state.update { it.copy(error = app.getString(R.string.discord_error_no_browser)) }
            }
        }
    }

    private enum class TokenExchangeResult {
        OK,
        UNAUTHORIZED,
        STORAGE_ERROR,
        NETWORK_ERROR,
    }

    fun handleOAuthCallback(uri: android.net.Uri) {
        val code = uri.getQueryParameter("code") ?: return
        val returnedState = uri.getQueryParameter("state") ?: return
        scope.launch {
            val expectedState = readSecret(VAULT_PKCE_STATE)
            val verifier = readSecret(VAULT_PKCE_VERIFIER)
            if (expectedState == null || verifier == null || returnedState != expectedState) {
                _state.update { it.copy(error = app.getString(R.string.discord_error_state_mismatch)) }
                return@launch
            }
            val gen = sessionGeneration
            _state.update { it.copy(busy = true, error = null) }
            val result = exchangeToken(
                "client_id=$applicationId" +
                    "&grant_type=authorization_code" +
                    "&code=${java.net.URLEncoder.encode(code, "UTF-8")}" +
                    "&redirect_uri=${java.net.URLEncoder.encode("discord-$applicationId://authorize/callback", "UTF-8")}" +
                    "&code_verifier=${java.net.URLEncoder.encode(verifier, "UTF-8")}",
                expectedGen = gen,
            )
            if (sessionGeneration != gen) return@launch
            if (result != TokenExchangeResult.OK) {
                _state.update { it.copy(busy = false, error = app.getString(R.string.discord_error_sign_in_failed)) }
                return@launch
            }
            vault.delete(VAULT_PKCE_VERIFIER)
            vault.delete(VAULT_PKCE_STATE)
            sessionGeneration++
            prefs.edit().putBoolean(KEY_ENABLED, true).apply()
            _state.update {
                it.copy(
                    authenticated = true,
                    accountName = prefs.getString(KEY_USER_NAME, null)?.takeIf { n -> n.isNotBlank() && n != "null" },
                    accountAvatar = prefs.getString(KEY_USER_AVATAR, null)?.takeIf { a -> a.isNotBlank() && a != "null" },
                    enabled = true,
                    busy = false,
                    error = null,
                )
            }
            ensureComponentAndStart()
        }
    }

    private fun exchangeToken(formBody: String, expectedGen: Long? = null): TokenExchangeResult {
        var conn: java.net.HttpURLConnection? = null
        return try {
            conn = (java.net.URL("https://discord.com/api/oauth2/token").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connectTimeout = 15_000
                readTimeout = 15_000
            }
            conn.outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code == 400 || code == 401) {
                android.util.Log.w("DiscordRpcService", "Token exchange refused HTTP $code")
                return TokenExchangeResult.UNAUTHORIZED
            }
            if (code !in 200..299) {
                android.util.Log.w("DiscordRpcService", "Token exchange HTTP $code")
                return TokenExchangeResult.NETWORK_ERROR
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            if (expectedGen != null && sessionGeneration != expectedGen) {
                return TokenExchangeResult.NETWORK_ERROR
            }
            val json = org.json.JSONObject(body)
            val accessToken = json.optString("access_token").takeIf { it.isNotBlank() && it != "null" }
                ?: return TokenExchangeResult.UNAUTHORIZED
            val refreshToken = json.optString("refresh_token").takeIf { it.isNotBlank() && it != "null" }
            val expiresInSec = json.optLong("expires_in", 7L * 24L * 3600L)
            if (!saveSecret(VAULT_ACCESS_TOKEN, accessToken) ||
                !saveSecret(VAULT_EXPIRES_AT, (System.currentTimeMillis() + expiresInSec * 1000L).toString()) ||
                (refreshToken != null && !saveSecret(VAULT_REFRESH_TOKEN, refreshToken))
            ) {
                clearTokens()
                return TokenExchangeResult.STORAGE_ERROR
            }
            if (expectedGen != null && sessionGeneration != expectedGen) {
                clearTokens()
                return TokenExchangeResult.NETWORK_ERROR
            }
            fetchDiscordUser(accessToken, expectedGen)
            TokenExchangeResult.OK
        } catch (_: Throwable) {
            TokenExchangeResult.NETWORK_ERROR
        } finally {
            conn?.disconnect()
        }
    }

    private fun fetchDiscordUser(accessToken: String, expectedGen: Long? = null) {
        try {
            val conn = (java.net.URL("https://discord.com/api/users/@me").openConnection() as java.net.HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $accessToken")
                connectTimeout = 15_000
                readTimeout = 15_000
            }
            if (conn.responseCode in 200..299) {
                val json = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                if (expectedGen != null && sessionGeneration != expectedGen) {
                    conn.disconnect()
                    return
                }
                fun optText(key: String): String? =
                    if (json.isNull(key)) null else json.optString(key).takeIf { it.isNotBlank() && it != "null" }
                val id = optText("id")
                val avatarHash = optText("avatar")
                val avatarUrl = if (id != null && avatarHash != null) {
                    "https://cdn.discordapp.com/avatars/$id/$avatarHash.png"
                } else {
                    null
                }
                val name = optText("global_name") ?: optText("username")
                prefs.edit().apply {
                    if (name != null) putString(KEY_USER_NAME, name) else remove(KEY_USER_NAME)
                    if (avatarUrl != null) putString(KEY_USER_AVATAR, avatarUrl) else remove(KEY_USER_AVATAR)
                }.apply()
            }
            conn.disconnect()
        } catch (_: Throwable) {
        }
    }

    private fun renewTokenIfNeeded(expectedGen: Long? = null): Boolean {
        val access = readSecret(VAULT_ACCESS_TOKEN) ?: return false
        val expiresAt = readSecret(VAULT_EXPIRES_AT)?.toLongOrNull() ?: 0L
        val nowMs = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        if (expiresAt - nowMs > TOKEN_RENEW_WINDOW_MS) {
            tokenRetryDelayMs = INITIAL_TOKEN_RETRY_MS
            nextTokenRenewalAttemptAtMs = 0L
            nextTokenCheckAtMs = nowElapsed + TOKEN_CHECK_INTERVAL_MS
            return true
        }
        val refresh = readSecret(VAULT_REFRESH_TOKEN) ?: return expiresAt > nowMs
        if (nowElapsed < nextTokenRenewalAttemptAtMs) {
            return expiresAt > nowMs
        }
        return when (
            exchangeToken(
                "client_id=$applicationId" +
                    "&grant_type=refresh_token" +
                    "&refresh_token=${java.net.URLEncoder.encode(refresh, "UTF-8")}",
                expectedGen = expectedGen,
            )
        ) {
            TokenExchangeResult.OK -> {
                tokenRetryDelayMs = INITIAL_TOKEN_RETRY_MS
                nextTokenRenewalAttemptAtMs = 0L
                nextTokenCheckAtMs = SystemClock.elapsedRealtime() + TOKEN_CHECK_INTERVAL_MS
                true
            }
            TokenExchangeResult.UNAUTHORIZED, TokenExchangeResult.STORAGE_ERROR -> {
                if (expectedGen != null && sessionGeneration != expectedGen) return false
                clearTokens()
                _state.update {
                    it.copy(
                        authenticated = false,
                        accountName = null,
                        accountAvatar = null,
                        enabled = false,
                        error = app.getString(R.string.discord_error_session_expired),
                    )
                }
                false
            }
            TokenExchangeResult.NETWORK_ERROR -> {
                // Offline or transient error: keep tokens and retry with backoff.
                val backoff = tokenRetryDelayMs
                tokenRetryDelayMs = (tokenRetryDelayMs * 2L).coerceAtMost(TOKEN_CHECK_INTERVAL_MS)
                val retryAt = SystemClock.elapsedRealtime() + backoff
                nextTokenRenewalAttemptAtMs = retryAt
                nextTokenCheckAtMs = retryAt
                expiresAt > nowMs
            }
        }
    }

    fun disconnect() {
        val gen = ++sessionGeneration
        downloadJob?.cancel()
        downloadJob = null
        downloadRetryJob?.cancel()
        downloadRetryJob = null
        refreshJob?.cancel()
        refreshJob = null
        retryJob?.cancel()
        retryJob = null
        callbackJob?.cancel()
        callbackJob = null
        lastPlayback = null
        lastSentActivity = null
        prefs.edit()
            .putBoolean(KEY_ENABLED, false)
            .remove(KEY_USER_NAME)
            .remove(KEY_USER_AVATAR)
            .apply()
        _state.update {
            it.copy(
                authenticated = false,
                accountName = null,
                accountAvatar = null,
                enabled = false,
                busy = false,
                downloadProgress = null,
                error = null,
            )
        }
        CoroutineScope(Dispatchers.IO).launch {
            val access = readSecret(VAULT_ACCESS_TOKEN)
            clearTokens()
            if (access != null) {
                var conn: java.net.HttpURLConnection? = null
                try {
                    conn = (java.net.URL("https://discord.com/api/oauth2/token/revoke").openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                        connectTimeout = 10_000
                        readTimeout = 10_000
                    }
                    val body = "client_id=$applicationId&token=${java.net.URLEncoder.encode(access, "UTF-8")}"
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    conn.responseCode
                } catch (_: Throwable) {
                } finally {
                    conn?.disconnect()
                }
            }
        }
        scope.launch {
            if (sessionGeneration == gen) {
                sdk.clearActivity()
                repeat(3) {
                    if (sessionGeneration != gen) return@repeat
                    sdk.runCallbacks()
                    delay(100L)
                }
                if (sessionGeneration == gen) {
                    sdk.dispose()
                }
            }
        }
    }

    private suspend fun clearAndStopCallbacks() {
        lastSentActivity = null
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
        _state.update { it.copy(previewTitle = snap.title, previewArtist = snap.artist, previewAlbum = snap.album) }
        if (!isConfigured || !current.enabled || !current.runtimeInstalled) return
        if (snap.title.isNullOrBlank() || (!snap.isPlaying && !current.showWhenPaused)) {
            clearAndStopCallbacks()
            return
        }
        if (callbackJob?.isActive != true) {
            startCallbackLoop()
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
            return app.getString(btn.previewLabelRes) to url
        }
        val b1 = resolveButton(current.firstButton)
        val b2 = resolveButton(current.secondButton)
        val smallImg = if (!snap.isPlaying && !current.hideDetails) {
            PAUSED_ICON_URL
        } else if (current.hideDetails) {
            null
        } else {
            when (current.badge) {
                DiscordBadge.NONE -> null
                DiscordBadge.ARTIST_PICTURE -> resolveArtistPic(snap) ?: snap.artworkUrl
                DiscordBadge.APP_ICON -> APP_ICON_URL
            }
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
        if (!sdk.isReady()) {
            lastSentActivity = null
            scheduleRetry()
            return
        }
        retryJob?.cancel()
        retryJob = null
        val titleToSend = if (!current.hideDetails && current.statusText == DiscordStatusText.BOTH) {
            clamp(listOfNotNull(line1Text, line2Text).joinToString(" - ")) ?: line1Text.orEmpty()
        } else {
            line1Text.orEmpty()
        }
        val smallText = when {
            current.hideDetails -> null
            !snap.isPlaying -> app.getString(R.string.discord_paused)
            current.badge == DiscordBadge.ARTIST_PICTURE -> clamp(snap.artist)
            current.badge == DiscordBadge.APP_ICON -> clamp(current.appName) ?: DEFAULT_APP_NAME
            else -> null
        }
        val candidate = SentActivity(
            title = titleToSend,
            artist = line2Text,
            album = if (current.hideDetails) null else resolveField(current.line3),
            appName = clamp(current.appName) ?: DEFAULT_APP_NAME,
            largeImageUrl = if (!current.hideDetails && current.showArtwork) snap.artworkUrl else null,
            smallImageUrl = smallImg,
            smallText = smallText,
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
        if (lastSentActivity?.same(candidate) == true) return
        lastSentActivity = candidate
        sdk.setActivity(
            title = candidate.title,
            artist = candidate.artist,
            album = candidate.album,
            appName = candidate.appName,
            largeImageUrl = candidate.largeImageUrl,
            smallImageUrl = candidate.smallImageUrl,
            smallText = candidate.smallText,
            detailsUrl = candidate.detailsUrl,
            stateUrl = candidate.stateUrl,
            largeUrl = candidate.largeUrl,
            buttonLabel = candidate.buttonLabel,
            buttonUrl = candidate.buttonUrl,
            button2Label = candidate.button2Label,
            button2Url = candidate.button2Url,
            startTimestampMs = candidate.startTimestampMs,
            endTimestampMs = candidate.endTimestampMs,
            statusDisplayType = candidate.statusDisplayType,
            isPlaying = candidate.isPlaying,
        )
        sdk.runCallbacks()
    }

    private fun scheduleRetry() {
        if (retryJob?.isActive == true) return
        val delayMs = retryDelayMs
        retryDelayMs = (retryDelayMs * 2L).coerceAtMost(MAX_RETRY_DELAY_MS)
        retryJob = scope.launch {
            delay(delayMs)
            retryJob = null
            if (_state.value.enabled && lastPlayback != null) {
                refreshPresenceInternal()
            }
        }
    }

    private fun startCallbackLoop() {
        if (callbackJob?.isActive == true) return
        callbackJob = scope.launch {
            var wasReady = false
            nextTokenCheckAtMs = SystemClock.elapsedRealtime() + TOKEN_CHECK_INTERVAL_MS
            nextReconnectAtMs = SystemClock.elapsedRealtime() + INITIAL_RECONNECT_DELAY_MS
            reconnectDelayMs = INITIAL_RECONNECT_DELAY_MS
            while (isActive) {
                sdk.runCallbacks()
                when (sdk.consumePresenceResult()) {
                    1 -> {
                        retryDelayMs = INITIAL_RETRY_DELAY_MS
                        retryJob?.cancel()
                        retryJob = null
                    }
                    -1 -> {
                        lastSentActivity = null
                        scheduleRetry()
                    }
                }
                val nowElapsed = SystemClock.elapsedRealtime()
                if (nowElapsed >= nextTokenCheckAtMs) {
                    nextTokenCheckAtMs = nowElapsed + TOKEN_CHECK_INTERVAL_MS
                    val gen = sessionGeneration
                    val prevAccess = readSecret(VAULT_ACCESS_TOKEN)
                    if (_state.value.authenticated && renewTokenIfNeeded(gen) && sessionGeneration == gen) {
                        val nextAccess = readSecret(VAULT_ACCESS_TOKEN)
                        if (nextAccess != null && nextAccess != prevAccess) {
                            sdk.updateToken(nextAccess)
                        }
                    }
                }
                val ready = sdk.isReady()
                if (ready) {
                    reconnectDelayMs = INITIAL_RECONNECT_DELAY_MS
                    nextReconnectAtMs = nowElapsed + INITIAL_RECONNECT_DELAY_MS
                    if (!wasReady && lastPlayback != null) {
                        lastSentActivity = null
                        retryDelayMs = INITIAL_RETRY_DELAY_MS
                        refreshPresenceInternal()
                    }
                } else if (_state.value.authenticated && nowElapsed >= nextReconnectAtMs) {
                    val gen = sessionGeneration
                    val delayMs = reconnectDelayMs
                    reconnectDelayMs = (reconnectDelayMs * 2L).coerceAtMost(MAX_RETRY_DELAY_MS)
                    nextReconnectAtMs = nowElapsed + delayMs
                    if (renewTokenIfNeeded(gen) && sessionGeneration == gen) {
                        readSecret(VAULT_ACCESS_TOKEN)?.let { sdk.updateToken(it) }
                    }
                }
                wasReady = ready
                delay(CALLBACK_INTERVAL_MS)
            }
        }
    }

    private fun startIfReady(): Boolean {
        val current = _state.value
        val gen = sessionGeneration
        if (!isConfigured || !current.enabled) return false
        if (current.authenticated && !renewTokenIfNeeded(gen)) return false
        if (sessionGeneration != gen) return false
        if (!sdk.load(app) || !sdk.initialize(applicationId)) return false
        _state.update { it.copy(runtimeInstalled = true) }
        readSecret(VAULT_ACCESS_TOKEN)?.let { token ->
            sdk.updateToken(token)
            if (prefs.getString(KEY_USER_AVATAR, null)?.takeIf { it.isNotBlank() && it != "null" } == null) {
                val gen = sessionGeneration
                CoroutineScope(Dispatchers.IO).launch {
                    fetchDiscordUser(token, gen)
                    if (sessionGeneration == gen) {
                        _state.update {
                            it.copy(
                                accountName = prefs.getString(KEY_USER_NAME, null)?.takeIf { n -> n.isNotBlank() && n != "null" },
                                accountAvatar = prefs.getString(KEY_USER_AVATAR, null)?.takeIf { a -> a.isNotBlank() && a != "null" },
                            )
                        }
                    }
                }
            }
        }
        startCallbackLoop()
        return true
    }

    private fun stop() {
        val gen = ++sessionGeneration
        lastSentActivity = null
        refreshJob?.cancel()
        refreshJob = null
        retryJob?.cancel()
        retryJob = null
        callbackJob?.cancel()
        callbackJob = null
        scope.launch {
            if (sessionGeneration != gen) return@launch
            sdk.clearActivity()
            repeat(4) {
                if (sessionGeneration != gen) return@launch
                sdk.runCallbacks()
                delay(100L)
            }
            if (sessionGeneration != gen) return@launch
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
                    scope.launch {
                        val current = lastPlayback
                        if (current != null && current.artist?.trim() == artist) {
                            _state.update { it.copy(artistPicUrl = url) }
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
        private const val INITIAL_TOKEN_RETRY_MS = 30_000L
        private const val TOKEN_CHECK_INTERVAL_MS = 15L * 60L * 1000L
        private const val CALLBACK_INTERVAL_MS = 250L
        private const val INITIAL_RETRY_DELAY_MS = 1_000L
        private const val INITIAL_DOWNLOAD_RETRY_MS = 5_000L
        private const val INITIAL_RECONNECT_DELAY_MS = 5_000L
        private const val MAX_RETRY_DELAY_MS = 60_000L
        private const val MAX_FIELD_LEN = 128
        private const val DEFAULT_APP_NAME = "Aeri"
        private const val APP_ICON_URL = "https://raw.githubusercontent.com/grapedjuice/aeri-mobile/main/docs/readme/icon.png"
        private const val PAUSED_ICON_URL = "https://raw.githubusercontent.com/grapedjuice/aeri-mobile/main/docs/readme/pause.png"
    }
}
