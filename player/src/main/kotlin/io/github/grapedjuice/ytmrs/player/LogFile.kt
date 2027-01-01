package io.github.grapedjuice.ytmrs.player

import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The log on disk in [dir]: the current file and the one before it, each at most [limit] bytes.
 * Everything is cleaned ([cleanLog]) before it is written. Not safe from two threads at once
 * ([LogWriter] sees to that).
 */
internal class LogFile(private val dir: File, val clock: () -> Long, val limit: Long = LIMIT) {
    private val current = File(dir, "log.txt")
    private val old = File(dir, "log.old.txt")
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    /** Writes one entry of at most [most] bytes: a line, with further lines of it indented. */
    fun write(level: Char, tag: String, text: String, error: Throwable? = null, time: Long = clock(), most: Int = ENTRY) {
        append(format(level, tag, text, error, time, most))
    }

    /** The bytes of the entry [write] adds. */
    fun format(level: Char, tag: String, text: String, error: Throwable?, time: Long, most: Int = ENTRY): ByteArray {
        val all = if (error == null) text else "$text\n${error.stackTraceToString()}"
        return entry(level, tag, cleaned(all) { cleanLog(it) }.orEmpty(), time, most)
    }

    /** The crash with its whole trace: null when it could not be cleaned. */
    fun crashEntry(thread: String, error: Throwable, time: Long): ByteArray? {
        val all = "uncaught exception on thread \"$thread\"\n${error.stackTraceToString()}"
        val clean = cleaned(all) { cleanLogOrNull(it) } ?: return null
        return entry('E', "crash", clean, time, CRASH)
    }

    /**
     * For when [crashEntry] fails, out of memory or otherwise: the thread, the error's class and
     * where it was. Never asks the error for its text.
     */
    fun bareEntry(thread: String, error: Throwable, time: Long): ByteArray {
        val s = StringBuilder(4096)
        s.append(runCatching { at(time) }.getOrNull() ?: time.toString()).append(" E crash: uncaught exception")
        // Left out when it can't be cleaned.
        val name = runCatching { cleanLogOrNull(thread)?.take(100)?.replace('\n', ' ')?.replace('\r', ' ') }.getOrNull()
        if (name != null) s.append(" on thread \"").append(name).append('"')
        s.append(", its full trace could not be written\n    ").append(error.javaClass.name).append('\n')
        runCatching {
            val frames = error.stackTrace
            for (i in 0 until minOf(frames.size, BARE_FRAMES)) {
                val f = frames[i]
                s.append("    \tat ").append(f.className).append('.').append(f.methodName)
                    .append('(').append(f.fileName).append(':').append(f.lineNumber).append(")\n")
            }
        }
        return s.toString().toByteArray()
    }

    private fun at(time: Long): String = stamp.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))

    private fun entry(level: Char, tag: String, clean: String, time: Long, most: Int): ByteArray {
        val body = clean.trimEnd().replace("\r", "").replace("\n", "\n    ")
        return (cut("${at(time)} $level $tag: $body", most - 1) + "\n").toByteArray()
    }

    /**
     * All of [text] through [clean], so that nothing is cut in half before it is cleaned; of a huge
     * one, the [pieces] that are safe to clean. Null when [clean] gives up.
     */
    private fun cleaned(text: String, clean: (String) -> String?): String? {
        if (text.length <= HUGE) return clean(text)
        return pieces(text).map { if (it == null) MARK else clean(it) ?: return null }.joinToString("\n")
    }

    /**
     * A text too long to clean whole, as the parts to keep (null where something was left out).
     * Nothing the cleaner would hide may show because of the cutting: only whole lines are kept,
     * the end starts at a stack frame or a cause (never inside a quote whose start is gone), and
     * of a line that is itself huge no half of a word stays.
     */
    private fun pieces(text: String): List<String?> {
        var headEnd = text.lastIndexOf('\n', HUGE_HEAD)
        val head = if (HUGE_HEAD - headEnd > HUGE_HEAD / 2) {
            // One huge line.
            headEnd = HUGE_HEAD
            words(text, 0, HUGE_HEAD)
        } else {
            text.substring(0, headEnd)
        }
        var tail = -1
        var newline = text.indexOf('\n', text.length - HUGE_TAIL)
        while (newline >= 0 && tail < 0) {
            if (restarts(text, newline + 1)) tail = newline + 1
            newline = text.indexOf('\n', newline + 1)
        }
        // The causes between the two: the first ones and the last ones.
        val causes = ArrayList<String>()
        val end = if (tail < 0) text.length else tail
        newline = text.indexOf('\n', headEnd)
        while (newline >= 0 && newline + 1 < end) {
            val from = newline + 1
            newline = text.indexOf('\n', from)
            var i = from
            while (i < text.length && text[i] == '\t') i++
            if (!text.startsWith("Caused by:", i)) continue
            val to = if (newline < 0) text.length else newline
            if (causes.size == MOST_CAUSES) causes.removeAt(MOST_CAUSES / 2)
            causes.add(if (to - from <= CAUSE_CHARS) text.substring(from, to) else words(text, from, from + CAUSE_CHARS))
        }
        val parts = ArrayList<String?>()
        parts.add(head)
        parts.add(null)
        parts.addAll(causes)
        if (tail >= 0) {
            if (causes.isNotEmpty()) parts.add(null)
            parts.add(text.substring(tail))
        }
        return parts
    }

    /** [text] from [from] to before [to], less a last word that may be only part of one. */
    private fun words(text: String, from: Int, to: Int): String {
        var end = to
        while (end > from && !text[end - 1].isWhitespace()) end--
        return text.substring(from, end)
    }

    /** Whether the line at [at] is a stack frame or a cause, which no quoted text goes past. */
    private fun restarts(text: String, at: Int): Boolean {
        var i = at
        while (i < text.length && text[i] == '\t') i++
        return (i > at && text.startsWith("at ", i)) || text.startsWith("Caused by", i)
    }

    /**
     * [entry] in at most [most] bytes: its start, its end and the causes between them, marked
     * where something was left out. Only for what is clean already.
     */
    private fun cut(entry: String, most: Int): String {
        if (size(entry) <= most) return entry
        if ('\n' !in entry) return shorten(entry, most)
        // So that one huge line (a message) doesn't take the room of all the others.
        val lines = entry.split('\n').map { shorten(it, most / 4) }
        var causes = (1 until lines.size).filter { lines[it].trimStart().startsWith("Caused by:") }
        if (causes.size > MOST_CAUSES) causes = causes.take(MOST_CAUSES / 2) + causes.takeLast(MOST_CAUSES / 2)
        val each = minOf(CAUSE_CHARS, most / 4 / maxOf(causes.size, 1))
        val kept = sortedMapOf<Int, String>()
        // Room is put by for the marks: one before and after each cause.
        var room = most - (causes.size + 2) * size("    $MARK\n")
        for (i in causes) {
            val line = shorten(lines[i], each)
            kept[i] = line
            room -= size(line) + 1
        }
        var head = room / 2
        var first = 0
        while (first < lines.size) {
            if (first !in kept) {
                val bytes = size(lines[first]) + 1
                if (bytes > head) break
                kept[first] = lines[first]
                head -= bytes
                room -= bytes
            }
            first++
        }
        var last = lines.lastIndex
        while (last >= first) {
            if (last !in kept) {
                val bytes = size(lines[last]) + 1
                if (bytes > room) break
                kept[last] = lines[last]
                room -= bytes
            }
            last--
        }
        val out = StringBuilder()
        var next = 0
        for ((i, line) in kept) {
            if (out.isNotEmpty()) out.append('\n')
            if (i > next) out.append("    ").append(MARK).append('\n')
            out.append(line)
            next = i + 1
        }
        if (next < lines.size) out.append("\n    ").append(MARK)
        return out.toString()
    }

    private fun size(text: String): Int = text.toByteArray().size

    /** [line] in at most [most] bytes, saying so when it was cut. */
    private fun shorten(line: String, most: Int): String {
        val bytes = line.toByteArray()
        if (bytes.size <= most) return line
        var end = maxOf(most - CUT.length, 0)
        // Not inside a character.
        while (end > 0 && bytes[end].toInt() and 0xC0 == 0x80) end--
        return String(bytes, 0, end) + CUT
    }

    /** Adds [bytes] to the current file, first making it the old one if it is full and [rotate]. */
    fun append(bytes: ByteArray, rotate: Boolean = true) {
        dir.mkdirs()
        if (rotate && current.length() > 0 && current.length() + bytes.size > limit) {
            old.delete()
            if (!current.renameTo(old)) current.delete()
        }
        FileOutputStream(current, true).use { it.write(bytes) }
    }

    /** [header], a blank line, then what is kept, oldest first. */
    fun export(into: File, header: List<String>) {
        FileOutputStream(into).use { out ->
            for (line in header) out.write((cleanLog(line) + "\n").toByteArray())
            out.write("\n".toByteArray())
            for (f in listOf(old, current)) if (f.exists()) f.inputStream().use { it.copyTo(out) }
        }
    }

    companion object {
        const val LIMIT = 256L * 1024
        const val ENTRY = 8 * 1024
        const val CRASH = 32 * 1024
        private const val CUT = " [cut]"
        private const val MARK = "[cut]"

        /** Longer texts, in characters, are not cleaned whole: only so much of their start and end. */
        private const val HUGE = 128 * 1024
        private const val HUGE_HEAD = 64 * 1024
        private const val HUGE_TAIL = 48 * 1024
        private const val MOST_CAUSES = 16
        private const val CAUSE_CHARS = 512
        private const val BARE_FRAMES = 20
    }
}

/**
 * Takes lines from any thread without holding it up, and writes them to [file] in order on one
 * background thread ([start]). Lines that come faster than they are written are dropped, and
 * counted.
 */
internal class LogWriter(private val file: LogFile, capacity: Int = 512) {
    private class Entry(val time: Long, val level: Char, val tag: String, val text: () -> String, val error: Throwable?)

    private class Crash(val thread: String, val error: Throwable, val time: Long, val waitMs: Long) {
        val done = CountDownLatch(1)
    }

    private val queue = ArrayBlockingQueue<Entry>(capacity)
    private val waiting = Semaphore(0)
    private val lock = ReentrantLock()
    private val dropped = AtomicInteger()
    private val crashes = ArrayBlockingQueue<Crash>(4)

    /** Set by a crash, for good: the process ends, and nothing may push the crash out of the files. */
    @Volatile
    private var crashing = false

    /** Whether a line could not be written. */
    @Volatile
    private var failed = false

    @Volatile
    private var helper: Thread? = null

    fun start() {
        // Waits from the start: at a crash there may be no memory left for a new thread.
        helper = loop("aeri-log-crash", Thread.NORM_PRIORITY) { record(crashes.take()) }
        loop("aeri-log", Thread.MIN_PRIORITY) {
            waiting.acquire()
            waiting.drainPermits()
            lock.withLock { drain() }
        }
    }

    private fun loop(name: String, rank: Int, step: () -> Unit): Thread = Thread({
        while (true) {
            try {
                step()
            } catch (_: Throwable) {
                // Nothing that goes wrong here ends the log.
            }
        }
    }, name).apply {
        isDaemon = true
        priority = rank
        start()
    }

    /** [text] is asked for on the writing thread. False when there was no room. */
    fun add(level: Char, tag: String, error: Throwable? = null, text: () -> String): Boolean {
        if (queue.offer(Entry(file.clock(), level, tag, text, error))) {
            waiting.release()
            return true
        }
        dropped.incrementAndGet()
        return false
    }

    /**
     * Writes all that waits, unless there is a crash, which goes first. Only with [lock] held. A
     * disk that is full or broken is nobody's trouble.
     */
    private fun drain() {
        while (!crashing) {
            val e = queue.poll() ?: break
            runCatching { file.write(e.level, e.tag, e.text(), e.error, e.time) }.onFailure { failed = true }
        }
        if (!crashing) noteDropped()
    }

    private fun noteDropped() {
        val lost = dropped.getAndSet(0)
        if (lost > 0) runCatching { file.write('W', "aeri", "$lost lines dropped: they came faster than they could be written") }
    }

    /** Writes what waits. False when not all of it is known to be on disk. */
    fun flush(): Boolean = lock.withLock {
        drain()
        !failed && !crashing
    }

    fun export(into: File, header: List<String>) = lock.withLock {
        drain()
        file.export(into, header)
    }

    /**
     * Writes the crash, then what waited, before returning: the process ends right after. On
     * another thread, so a disk that hangs holds the crash up for [waitMs] at most.
     */
    fun crash(thread: String, error: Throwable, waitMs: Long = CRASH_WAIT_MS) {
        crashing = true
        // An interrupt would end the wait at once: it is put back afterwards.
        var interrupted = Thread.interrupted()
        try {
            val crash = Crash(thread, error, file.clock(), waitMs)
            if (!handOver(crash)) {
                lastResort(crash)
                return
            }
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs)
            while (true) {
                try {
                    crash.done.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
                    break
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    /** Gives [crash] to the waiting thread, or to a new one. False when there is neither. */
    private fun handOver(crash: Crash): Boolean = try {
        if (helper?.isAlive != true || !crashes.offer(crash)) {
            Thread({ record(crash) }, "aeri-log-crash").apply {
                isDaemon = true
                start()
            }
        }
        true
    } catch (_: Throwable) {
        false
    }

    private fun record(crash: Crash) {
        try {
            val entry = runCatching { file.crashEntry(crash.thread, crash.error, crash.time) }.getOrNull()
                ?: file.bareEntry(crash.thread, crash.error, crash.time)
            val locked = runCatching { lock.tryLock(crash.waitMs / 2, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            try {
                // Without the lock another thread may be at the files: added to, not moved.
                file.append(entry, rotate = locked)
                if (locked) backlog()
            } finally {
                if (locked) lock.unlock()
            }
        } catch (_: Throwable) {
        } finally {
            crash.done.countDown()
        }
    }

    /**
     * No thread waits and none can be made: the bare entry only, written by the crashing thread,
     * with no backlog. The lock is waited for a quarter of the time at most; the one short write
     * itself can't be timed, so here alone a disk that hangs would hold the crash up.
     */
    private fun lastResort(crash: Crash) {
        runCatching {
            val entry = file.bareEntry(crash.thread, crash.error, crash.time)
            val locked = lock.tryLock(crash.waitMs / 4, TimeUnit.MILLISECONDS)
            try {
                file.append(entry, rotate = locked)
            } finally {
                if (locked) lock.unlock()
            }
        }
    }

    /**
     * After a crash, the newest of what waited: at most half a file of it, which moves the files
     * once at most, so the crash stays in one of them. Only with [lock] held.
     */
    private fun backlog() {
        val waited = ArrayList<Entry>()
        queue.drainTo(waited)
        var room = file.limit / 2
        val newest = ArrayDeque<ByteArray>()
        for (e in waited.asReversed()) {
            val bytes = runCatching { file.format(e.level, e.tag, e.text(), e.error, e.time) }.getOrNull() ?: continue
            if (bytes.size > room) break
            room -= bytes.size
            newest.addFirst(bytes)
        }
        for (bytes in newest) file.append(bytes)
        noteDropped()
    }

    private companion object {
        const val CRASH_WAIT_MS = 2000L
    }
}

/** Writes an uncaught exception to the log, then hands it to [previous], whatever happened. */
internal class CrashLog(private val writer: LogWriter, private val previous: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(t: Thread, e: Throwable) {
        try {
            writer.crash(t.name, e)
        } catch (_: Throwable) {
        } finally {
            previous?.uncaughtException(t, e)
        }
    }
}
