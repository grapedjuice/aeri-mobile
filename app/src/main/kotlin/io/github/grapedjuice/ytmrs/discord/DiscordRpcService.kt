package io.github.grapedjuice.ytmrs.discord

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import io.github.grapedjuice.ytmrs.BuildConfig
import io.github.grapedjuice.ytmrs.player.PlayingNow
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
    SONG("Listen on YouTube Music", "Listen on YouTube Music"),
    YOUTUBE("Watch on YouTube", "Watch on YouTube"),
}

data class DiscordRpcState(
    val configured: Boolean = false,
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
    )

    private var callbackJob: Job? = null
    private var downloadJob: Job? = null
    private var refreshJob: Job? = null
    private var retryJob: Job? = null
    private var retryDelayMs = 1_000L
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
        if (now == null) {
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
    ) {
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
        )
        refreshPresence()
    }

    private fun refreshPresence() {
        refreshJob?.cancel()
        retryJob?.cancel()
        retryDelayMs = 1_000L
        refreshJob = scope.launch { refreshPresenceInternal() }
    }

    private suspend fun clearAndStopCallbacks() {
        sdk.clearActivity()
        repeat(3) {
            sdk.runCallbacks()
            delay(100L)
        }
        callbackJob?.cancel()
        callbackJob = null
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
        fun clamp(s: String?): String? = s?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_FIELD_LEN)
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
        val now = System.currentTimeMillis()
        val startMs = if (!current.hideDetails && current.showTimestamps && snap.moving) now - effectivePosMs else null
        val endMs = if (!current.hideDetails && current.showTimestamps && snap.moving && snap.durationMs > 0L) startMs!! + snap.durationMs else null

        val isPublicYouTube = snap.mediaId != null && YOUTUBE_ID_RE.matches(snap.mediaId)
        fun resolveButton(btn: DiscordButton): Pair<String, String>? {
            if (current.hideDetails || !current.showButtons || btn == DiscordButton.NONE || !isPublicYouTube) {
                return null
            }
            val url = when (btn) {
                DiscordButton.SONG -> "https://music.youtube.com/watch?v=${snap.mediaId}"
                DiscordButton.YOUTUBE -> "https://youtu.be/${snap.mediaId}"
                DiscordButton.NONE -> return null
            }
            return btn.label to url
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
        sdk.setActivity(
            title = line1Text.orEmpty(),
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
        if (!sdk.load(app) || !sdk.initialize(applicationId)) return false
        _state.update { it.copy(runtimeInstalled = true) }
        if (callbackJob?.isActive != true) {
            callbackJob = scope.launch {
                while (isActive) {
                    sdk.runCallbacks()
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
                    YtmServices.get(app).api.search(artist)
                        .artists
                        .firstOrNull { it.thumbs.isNotEmpty() }
                        ?.thumbs
                        ?.lastOrNull()
                        ?.url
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
        private const val CALLBACK_INTERVAL_MS = 250L
        private const val MAX_FIELD_LEN = 128
        private val YOUTUBE_ID_RE = Regex("^[A-Za-z0-9_-]{11}$")
        private const val DEFAULT_APP_NAME = "Aeri"
        private const val APP_ICON_URL = "https://raw.githubusercontent.com/grapedjuice/aeri-mobile/main/docs/readme/icon.png"
    }
}
