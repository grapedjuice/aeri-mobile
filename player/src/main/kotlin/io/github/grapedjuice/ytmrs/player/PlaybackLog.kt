package io.github.grapedjuice.ytmrs.player

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import io.github.grapedjuice.ytmrs.cast.CastLinkException
import io.github.grapedjuice.ytmrs.cast.CastUnavailableException
import io.github.grapedjuice.ytmrs.cast.UpnpFault
import java.io.IOException

private const val TAG = "aeri"

/**
 * Writes to the log which song the player goes to and why, how long the one before played, why
 * it pauses or holds back, and when it stalls.
 */
internal class PlaybackLog(
    private val player: Player,
    /** Whether songs fade into each other: one then has played less than it is long by the fade. */
    private val crossfades: () -> Boolean = { false },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val log: (String) -> Unit = { AppLog.i(TAG, it) },
) : Player.Listener {
    /** The song the counts below are of, and how long it is. */
    private var song: MediaItem? = null
    private var length = C.TIME_UNSET

    /** How much of the song went by while it was heard, and since when it is heard now. */
    private var played = 0L
    private var since: Long? = null
    private var speed = 1f

    /** Where the song was begun, and whether it was moved in: less then plays than it is long. */
    private var startedAt = 0L
    private var seeked = false

    /** It was ready to play and hasn't been moved in since: loading now is a stall, told once a song. */
    private var ready = false
    private var stalled = false

    // Comes before onMediaItemTransition.
    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        val seek = reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
        if (seek || reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
            // Of the song left, while the queue still has it at its place.
            val timeline = player.currentTimeline
            if (oldPosition.mediaItemIndex < timeline.windowCount) {
                timeline.getWindow(oldPosition.mediaItemIndex, Timeline.Window()).durationMs.takeIf { it != C.TIME_UNSET }?.let { length = it }
            }
        }
        if (!seek) return
        ready = player.playbackState == Player.STATE_READY
        if (oldPosition.mediaItemIndex == newPosition.mediaItemIndex) seeked = true
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        count()
        since = if (isPlaying) clock() else null
        readLength()
    }

    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
        count()
        speed = playbackParameters.speed
    }

    /** Adds what was heard up to now. */
    private fun count() {
        val from = since ?: return
        val now = clock()
        played += ((now - from) * speed).toLong()
        since = now
    }

    private fun readLength() {
        player.duration.takeIf { it != C.TIME_UNSET }?.let { length = it }
    }

    /** How much of [item] was heard. */
    private fun heard(item: MediaItem): String {
        val of = length.takeIf { it != C.TIME_UNSET } ?: item.mediaMetadata.durationMs?.takeIf { it > 0 }
        return "played ${seconds(played)} s of ${of?.let { "${seconds(it)} s" } ?: "unknown"}" +
            (if (startedAt >= 1000) ", started at ${seconds(startedAt)} s" else "") +
            (if (seeked) ", after a seek" else "")
    }

    private fun seconds(ms: Long): Long = (ms + 500) / 1000

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        count()
        val fade = if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && crossfades()) ", crossfade on" else ""
        val before = song?.let { "the one before ${heard(it)}$fade" }
        song = mediaItem
        length = C.TIME_UNSET
        played = 0
        seeked = false
        stalled = false
        ready = player.playbackState == Player.STATE_READY
        if (mediaItem == null) return
        readLength()
        startedAt = player.currentPosition
        val word = when (reason) {
            Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> "auto"
            Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> "seek"
            Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> "repeat"
            else -> "playlist changed"
        }
        log("song ${mediaItem.mediaId} ($word${before?.let { ", $it" }.orEmpty()})")
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        when (playbackState) {
            Player.STATE_READY -> {
                ready = true
                readLength()
            }
            Player.STATE_BUFFERING -> if (ready && !stalled) {
                stalled = true
                log("buffering again at ${player.currentPosition} ms")
            }
            else -> {
                ready = false
                if (playbackState == Player.STATE_ENDED) queueEnded()
            }
        }
    }

    /** The queue ran out: a last song that stopped early shows here. */
    private fun queueEnded() {
        count()
        val of = player.duration.takeIf { it != C.TIME_UNSET } ?: "unknown"
        log("queue ended at ${player.currentPosition} ms of $of${song?.let { ", this one ${heard(it)}" }.orEmpty()}")
        played = 0
        startedAt = 0
        seeked = false
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        val word = when (reason) {
            Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "asked for"
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "audio focus lost"
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "headphones gone"
            Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "remote"
            Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "end of the song"
            Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "held back too long"
            else -> "reason $reason"
        }
        log("${if (playWhenReady) "play" else "pause"}: $word")
    }

    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
        if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) log("held back: audio focus lost for a moment")
    }
}

/**
 * What a playback error's causes say, for the log. A speaker's or TV's can say its name, or
 * anything it likes, so of one only the kinds are told; likewise of what a source's server
 * answered ([fromSource]), which can say where it is.
 */
@OptIn(UnstableApi::class)
internal fun errorText(errorCode: Int, causes: List<Throwable>, fromSource: Boolean = false): String {
    if (errorCode == PlaybackException.ERROR_CODE_REMOTE_ERROR) return causes.joinToString(" <- ") { it.javaClass.simpleName }
    val source = fromSource || causes.any { it is ExternalFailed }
    return causes.joinToString(" <- ") { e ->
        if (source && e is IOException && e !is SongIOException) {
            e.javaClass.simpleName + (e as? HttpDataSource.InvalidResponseCodeException)?.let { " ${it.responseCode}" }.orEmpty()
        } else {
            withoutFormats(e.toString())
        }
    }
}

/**
 * What went wrong with a cast, for the log. A receiver's errors can say its name, or anything it
 * likes: only the kinds are told, with the app's own codes, and what the app itself says of a
 * song it can't serve.
 */
internal fun castFailure(error: Throwable): String = generateSequence(error) { it.cause }.take(5).joinToString(" <- ") { e ->
    e.javaClass.simpleName + when (e) {
        is UpnpFault -> " (${e.action}, ${e.code ?: "no code"})"
        is CastLinkException -> " (${e.problem})"
        // Without what the receiver listed that it plays.
        is CastUnavailableException -> ": ${e.message?.substringBefore(" (it lists")}"
        else -> ""
    }
}

/** Not one that [withoutFormats] has been through already. */
private val FORMAT = Regex("""\bFormat\((?!…)""")

/** How a [Format]'s text ends: its channels, their mask and the sample rate. */
private val FORMAT_END = Regex(""", \[(?:-?\d+, ){1,8}(-?\d+)\]\)""")

/** The stack after a message, which stays when a [Format]'s end is not found. */
private val STACK = Regex("""\r?\n[ \t]*(?:at [A-Za-z0-9_$.<>]+\(|Caused by: |Suppressed: )""")
private val AUDIO_MIME = Regex("""\baudio/[a-z0-9.+-]+""")

/**
 * [text] without what a [Format] in it says of the song: its label can be the title. The mime
 * type and sample rate stay. Its end is told by its shape, not by brackets, which a title has
 * too; without one, the rest of the text goes, up to a stack that follows it.
 */
internal fun withoutFormats(text: String): String {
    var start = FORMAT.find(text) ?: return text
    val out = StringBuilder()
    var kept = 0
    while (true) {
        out.append(text, kept, start.range.first).append("Format(…")
        val end = FORMAT_END.find(text, start.range.last + 1)
        if (end == null) {
            out.append(')')
            return STACK.find(text, start.range.last)?.let { out.append(withoutFormats(text.substring(it.range.first))).toString() } ?: out.toString()
        }
        AUDIO_MIME.findAll(text.substring(start.range.first, end.range.first)).lastOrNull()?.let { out.append(", ").append(it.value) }
        end.groupValues[1].toIntOrNull()?.takeIf { it > 0 }?.let { out.append(", ").append(it).append(" Hz") }
        out.append(')')
        kept = end.range.last + 1
        start = FORMAT.find(text, kept) ?: break
    }
    return out.append(text, kept, text.length).toString()
}

/** [error]'s stack and its causes', the messages without a song's [Format]. */
internal fun cleanTrace(error: Throwable): String = generateSequence(error) { it.cause }.take(5).joinToString("\ncaused by: ") { e ->
    "${e.javaClass.name}: ${withoutFormats(e.message.orEmpty())}" + e.stackTrace.take(20).joinToString("") { "\n  at $it" }
}

/** Writes to the log which audio decoder a player uses, for what, and how it fails. */
@OptIn(UnstableApi::class)
internal object DecoderLog : AnalyticsListener {
    override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) =
        AppLog.i(TAG, "audio decoder $decoderName started")

    override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) =
        AppLog.i(TAG, "audio ${format.sampleMimeType}, ${format.sampleRate} Hz")

    override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) =
        failed("audio decoder failed", audioCodecError)

    override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) =
        failed("audio output failed", audioSinkError)

    /** The failures whose stack was written already: after that, one line says it. */
    private val traced = HashSet<String>()

    private fun failed(what: String, error: Exception) {
        if (traced.add("$what ${error.javaClass.name}")) {
            AppLog.w(TAG, "$what: ${cleanTrace(error)}")
        } else {
            AppLog.w(TAG, "$what again: ${error.javaClass.simpleName}: ${withoutFormats(error.message.orEmpty())}")
        }
    }
}
