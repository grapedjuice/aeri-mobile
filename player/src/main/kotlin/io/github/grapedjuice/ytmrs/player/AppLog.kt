package io.github.grapedjuice.ytmrs.player

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

/**
 * The app's log: to Logcat, and once [start]ed to a file the listener can share. Never put a
 * cookie, token, address, name or title in it; what can be told by its shape is taken out
 * anyway ([cleanLog]).
 */
object AppLog {
    @Volatile
    private var writer: LogWriter? = null

    /** Once, first thing as the app starts. */
    @Synchronized
    fun start(context: Context) {
        if (writer != null) return
        runCatching {
            val app = context.applicationContext ?: context
            val dir = File(app.noBackupFilesDir, "logs")
            val log = LogWriter(LogFile(dir, System::currentTimeMillis))
            log.add('I', TAG) { sessionLine(app) }
            Thread.setDefaultUncaughtExceptionHandler(CrashLog(log, Thread.getDefaultUncaughtExceptionHandler()))
            log.start()
            writer = log
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Thread({ runCatching { pastExits(app, dir, log) } }, "aeri-log-exits").apply { isDaemon = true }.start()
            }
        }
    }

    fun i(tag: String, text: String) {
        runCatching { Log.i(tag, text) }
        writer?.add('I', tag) { text }
    }

    fun w(tag: String, text: String, error: Throwable? = null) {
        runCatching { if (error == null) Log.w(tag, text) else Log.w(tag, text, error) }
        writer?.add('W', tag, error) { text }
    }

    fun e(tag: String, text: String, error: Throwable? = null) {
        runCatching { if (error == null) Log.e(tag, text) else Log.e(tag, text, error) }
        writer?.add('E', tag, error) { text }
    }

    /** [header] and everything kept, into [into]. Throws an [IOException] when it can't be written. */
    suspend fun export(into: File, header: List<String>): Unit = withContext(Dispatchers.IO) {
        val w = writer
        if (w != null) {
            w.export(into, header)
        } else {
            into.writeText(header.joinToString("") { cleanLog(it) + "\n" } + "\n")
        }
    }

    private const val TAG = "aeri"

    private fun sessionLine(app: Context): String {
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
        val kind = if (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) "debug" else "release"
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.now()).id.let { if (it == "Z") "+00:00" else it }
        return "session start: version $version ($kind), Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), " +
            "${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SUPPORTED_ABIS.firstOrNull()}, times are UTC$offset"
    }

    /** How the app's processes ended since the last look, which only the system knows. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun pastExits(app: Context, dir: File, log: LogWriter) {
        val am = app.getSystemService(ActivityManager::class.java) ?: return
        val seen = File(dir, "exit.seen")
        // The times of those already logged, not only the last: the phone's clock may have been far ahead.
        val logged = runCatching { seen.readLines().mapNotNull { it.toLongOrNull() }.toSet() }.getOrDefault(emptySet())
        val history = am.getHistoricalProcessExitReasons(app.packageName, 0, MOST_EXITS)
        val exits = unloggedExits(history, logged) { it.timestamp }
        if (exits.isEmpty()) return
        var queued = true
        for (exit in exits) {
            val at = Instant.ofEpochMilli(exit.timestamp).atZone(ZoneId.systemDefault()).toLocalDateTime()
            var text = "ended before: at $at, ${exitReason(exit.reason)}"
            if (exit.reason != ApplicationExitInfo.REASON_USER_REQUESTED && exit.reason != ApplicationExitInfo.REASON_USER_STOPPED) {
                text += ", status ${exit.status}, importance ${exit.importance}, ${exit.description}"
            }
            if (exit.reason == ApplicationExitInfo.REASON_ANR) {
                val trace = runCatching { exit.traceInputStream?.bufferedReader()?.useLines { mainThreadBlock(it) } }.getOrNull()
                if (!trace.isNullOrEmpty()) text += "\n$trace"
            }
            runCatching { Log.i(TAG, text) }
            if (!log.add('I', TAG) { text }) queued = false
        }
        // Marked as logged only once on disk: a crash right after the start would lose them for good.
        if (!log.flush() || !queued) return
        dir.mkdirs()
        seen.writeText(history.joinToString("\n") { it.timestamp.toString() })
    }

    private const val MOST_EXITS = 16
}

/** Those of the system's [history] whose [time] is not among the [logged] ones, oldest first. */
internal fun <T> unloggedExits(history: List<T>, logged: Set<Long>, time: (T) -> Long): List<T> =
    history.filter { time(it) !in logged }.sortedBy { time(it) }

/** The reason of an [ApplicationExitInfo] as a word. */
internal fun exitReason(reason: Int): String = when (reason) {
    ApplicationExitInfo.REASON_ANR -> "not responding"
    ApplicationExitInfo.REASON_CRASH -> "crash"
    ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
    ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency died"
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive resource use"
    ApplicationExitInfo.REASON_EXIT_SELF -> "exited by itself"
    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "failed to start"
    ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission change"
    ApplicationExitInfo.REASON_SIGNALED -> "signal"
    ApplicationExitInfo.REASON_USER_REQUESTED -> "closed by the user"
    ApplicationExitInfo.REASON_USER_STOPPED -> "user stopped"
    ApplicationExitInfo.REASON_OTHER -> "other"
    14 -> "frozen"
    15 -> "package state change"
    16 -> "package updated"
    else -> "unknown ($reason)"
}

/** The "main" thread's part of the trace of an app that did not respond, at most [most] lines. */
internal fun mainThreadBlock(lines: Sequence<String>, most: Int = 60): String =
    lines.dropWhile { !it.startsWith("\"main\" ") }.takeWhile { it.isNotBlank() }.take(most).joinToString("\n")
