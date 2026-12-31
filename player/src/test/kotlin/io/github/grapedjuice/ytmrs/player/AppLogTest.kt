package io.github.grapedjuice.ytmrs.player

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The log file, the thread that writes it, and what a crash leaves in it. */
class AppLogTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dir get() = File(folder.root, "logs")
    private fun file(limit: Long = LogFile.LIMIT) = LogFile(dir, { 1_000_000L }, limit)

    private fun exported(write: (File) -> Unit): String = File(folder.root, "out.txt").also(write).readText()

    @Test
    fun linesAreCleanedAndTheirFurtherOnesIndented() {
        val log = file()
        log.write('W', "aeri", "no answer from https://example.com/a\nsecond", IOException("Unable to resolve host \"example.com\""))
        val text = File(dir, "log.txt").readText()
        assertContains(text, " W aeri: no answer from <url>\n    second\n    java.io.IOException: Unable to resolve host \"<host>\"\n")
        assertTrue(text.lines().filter { it.isNotEmpty() }.drop(1).all { it.startsWith("    ") })
    }

    @Test
    fun aHugeEntryIsCut() {
        file().write('I', "aeri", "é".repeat(20_000))
        val written = File(dir, "log.txt")
        assertTrue(written.length() <= LogFile.ENTRY)
        assertTrue(written.readText().endsWith(" [cut]\n"))
    }

    @Test
    fun staysUnderTheLimitAndKeepsTheOrder() {
        val log = file(limit = 500)
        repeat(40) { log.write('I', "aeri", "line $it") }
        assertTrue(File(dir, "log.txt").length() <= 500)
        assertTrue(File(dir, "log.old.txt").length() <= 500)
        val text = exported { log.export(it, listOf("Header", "from 10.0.0.1")) }
        assertTrue(text.startsWith("Header\nfrom <ip>\n\n"))
        val numbers = text.lines().mapNotNull { it.substringAfter("line ", "").toIntOrNull() }
        // The newest, without a gap, from the older file into the current one.
        assertEquals((40 - numbers.size until 40).toList(), numbers)
        assertTrue(numbers.size > 5)
    }

    @Test
    fun linesPastTheQueuesRoomAreCounted() {
        val writer = LogWriter(file(), capacity = 2)
        repeat(5) { n -> writer.add('I', "aeri") { "line $n" } }
        writer.flush()
        val text = File(dir, "log.txt").readText()
        assertContains(text, "line 1")
        assertContains(text, "3 lines dropped")
    }

    @Test
    fun aCrashIsWrittenBeforeWhatWaitedAndHandedOn() {
        val writer = LogWriter(file())
        writer.add('I', "aeri") { "before the crash" }
        var handed: Throwable? = null
        val error = IllegalStateException("outer /data/user/0/x", IOException("inner"))
        CrashLog(writer) { _, e -> handed = e }.uncaughtException(Thread.currentThread(), error)
        val text = File(dir, "log.txt").readText()
        assertContains(text, "before the crash")
        assertTrue(text.indexOf("uncaught exception on thread \"${Thread.currentThread().name}\"") < text.indexOf("before the crash"))
        assertContains(text, "java.lang.IllegalStateException: outer <path>")
        assertContains(text, "Caused by: java.io.IOException: inner")
        assertEquals(error, handed)
    }

    @Test
    fun aCrashIsHandedOnWhenItCannotBeWritten() {
        // A file where the folder would be.
        dir.writeText("in the way")
        var handed = false
        CrashLog(LogWriter(file())) { _, _ -> handed = true }.uncaughtException(Thread.currentThread(), RuntimeException())
        assertTrue(handed)
    }

    /** An error whose text can't be had. */
    private class Unreadable : RuntimeException() {
        override val message: String get() = throw IllegalStateException("no message")
    }

    @Test
    fun aCrashWhoseTextCannotBeHadStillSaysWhere() {
        val error = Unreadable()
        var handed: Throwable? = null
        CrashLog(LogWriter(file())) { _, e -> handed = e }.uncaughtException(Thread("worker 10.0.0.1"), error)
        val text = File(dir, "log.txt").readText()
        assertContains(text, "uncaught exception on thread \"worker <ip>\"")
        assertContains(text, "AppLogTest\$Unreadable")
        assertContains(text, "\tat io.github.grapedjuice.ytmrs.player.AppLogTest.")
        assertFalse("10.0.0.1" in text)
        assertTrue(handed === error)
    }

    @Test
    fun anInterruptedCrashIsWrittenOnceAndStaysInterrupted() {
        val writer = LogWriter(file())
        // With the thread that waits for a crash, as in the app.
        writer.start()
        var handed = false
        Thread.currentThread().interrupt()
        CrashLog(writer) { _, _ -> handed = true }.uncaughtException(Thread.currentThread(), RuntimeException("once"))
        assertTrue(Thread.interrupted())
        assertTrue(handed)
        assertEquals(1, File(dir, "log.txt").readText().split("uncaught exception").size - 1)
    }

    @Test
    fun aHeldLockDoesNotKeepTheCrashOut() {
        val log = file(limit = 100)
        log.write('I', "aeri", "already there, ".repeat(10))
        val writer = LogWriter(log)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        writer.add('I', "aeri") {
            entered.countDown()
            release.await(60, TimeUnit.SECONDS)
            "slow"
        }
        val holder = thread { writer.flush() }
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            val began = System.nanoTime()
            writer.crash("main", IllegalStateException("boom"), waitMs = 4_000)
            assertTrue(System.nanoTime() - began < TimeUnit.SECONDS.toNanos(30))
            val text = File(dir, "log.txt").readText()
            assertContains(text, "already there")
            assertContains(text, "uncaught exception on thread \"main\"")
            // Full, but not moved while another may be writing.
            assertFalse(File(dir, "log.old.txt").exists())
        } finally {
            release.countDown()
            holder.join()
        }
    }

    @Test
    fun whatWaitedCannotPushTheCrashOut() {
        val log = file(limit = 4_000)
        val writer = LogWriter(log)
        repeat(300) { n -> writer.add('I', "aeri") { "waiting $n." } }
        writer.crash("main", IllegalStateException("boom"), waitMs = 20_000)
        val text = exported { log.export(it, emptyList()) }
        assertContains(text, "uncaught exception on thread \"main\"")
        // The newest of what waited, as far as there is room.
        assertContains(text, "waiting 299.")
        assertFalse("waiting 0." in text)
    }

    private fun frames(type: String) = Array(500) { StackTraceElement(type, "f$it", "A.kt", it) }

    @Test
    fun aLongTraceKeepsItsStartItsEndAndTheCauses() {
        val root = IOException("the root")
        val middle = RuntimeException("in between", root)
        val error = IllegalStateException("outer", middle)
        error.stackTrace = frames("a.Outer")
        middle.stackTrace = frames("a.Middle")
        root.stackTrace = frames("a.Root")
        file().write('E', "aeri", "it failed", error)
        val written = File(dir, "log.txt")
        val text = written.readText()
        assertTrue(written.length() <= LogFile.ENTRY)
        assertContains(text, "java.lang.IllegalStateException: outer")
        assertContains(text, "a.Outer.f0(")
        assertContains(text, "Caused by: java.lang.RuntimeException: in between")
        assertContains(text, "Caused by: java.io.IOException: the root")
        assertContains(text, "a.Root.f499(")
        assertContains(text, "[cut]")
        assertFalse("a.Outer.f499(" in text)
    }

    @Test
    fun ofVeryManyCausesTheRootIsStillKept() {
        var error: Throwable = RuntimeException("cause 99 " + "y".repeat(200))
        for (i in 98 downTo 0) error = RuntimeException("cause $i " + "y".repeat(200), error)
        generateSequence(error) { it.cause }.forEach { it.stackTrace = emptyArray() }
        file().write('E', "aeri", "it failed", error)
        val written = File(dir, "log.txt")
        val text = written.readText()
        assertTrue(written.length() <= LogFile.ENTRY)
        assertContains(text, "cause 0 ")
        assertContains(text, "cause 99 ")
        assertContains(text, "[cut]")
    }

    @Test
    fun cuttingLinesNeverSplitsACharacter() {
        file().write('I', "aeri", ("é".repeat(3_000) + "\n").repeat(10))
        val written = File(dir, "log.txt")
        assertTrue(written.length() <= LogFile.ENTRY)
        assertContains(written.readText(), "[cut]")
        assertFalse('\uFFFD' in written.readText())
    }

    @Test
    fun aHugeLineLeavesNoHalfOfAWord() {
        // The email lies where the start of a huge text ends, and the address before it shrinks
        // enough for that place to be seen.
        val text = "see https://h/" + "p".repeat(65_506) + " someone@example.com " + "b".repeat(100_000)
        file().write('I', "aeri", text)
        val written = File(dir, "log.txt").readText()
        assertContains(written, "see <url>")
        assertContains(written, "[cut]")
        assertFalse("someone" in written)
    }

    @Test
    fun theEndOfAHugeTextStartsAtAFrame() {
        val filler = "filler someone@example.com 10.1.2.3\n".repeat(3_000)
        val text = "start\n" + filler + "Caused by: java.io.IOException: in the middle\n" + filler +
            "orphan of a quote\n\tat a.B.c(B.kt:1)\nlast line"
        file().write('I', "aeri", text)
        val written = File(dir, "log.txt")
        val kept = written.readText()
        assertTrue(written.length() <= LogFile.ENTRY)
        assertContains(kept, "start")
        assertContains(kept, "Caused by: java.io.IOException: in the middle")
        assertContains(kept, "\tat a.B.c(B.kt:1)")
        assertContains(kept, "last line")
        assertContains(kept, "[cut]")
        assertFalse("orphan" in kept)
        assertFalse("example.com" in kept)
        assertFalse("10.1.2" in kept)
    }

    @Test
    fun flushSaysWhetherAllIsOnDisk() {
        val writer = LogWriter(file())
        writer.add('I', "aeri") { "ended before" }
        assertTrue(writer.flush())
        assertContains(File(dir, "log.txt").readText(), "ended before")
        // A file where the folder would be.
        val broken = LogWriter(LogFile(folder.newFile("broken"), { 0L }))
        broken.add('I', "aeri") { "lost" }
        assertFalse(broken.flush())
        // After a crash what waits is no longer this one's to write.
        writer.crash("main", RuntimeException())
        assertFalse(writer.flush())
    }

    @Test
    fun exitsAreToldApartByTheirTimeNotByTheClock() {
        // 9000 was logged while the clock was far ahead; what ended since has an earlier time.
        assertEquals(listOf(5L, 7L), unloggedExits(listOf(9_000L, 7L, 5L, 3L), setOf(9_000L, 3L)) { it })
        assertEquals(emptyList<Long>(), unloggedExits(listOf(9_000L, 3L), setOf(9_000L, 3L)) { it })
    }

    @Test
    fun onlyTheMainThreadOfATraceIsKept() {
        val trace = sequenceOf("----- pid 1 -----", "", "\"Signal Catcher\" tid=2", "  at x", "", "\"main\" prio=5 tid=1", "  at a.b(C.java:1)", "  at d.e(F.java:2)", "", "\"other\"")
        assertEquals("\"main\" prio=5 tid=1\n  at a.b(C.java:1)\n  at d.e(F.java:2)", mainThreadBlock(trace))
        assertEquals("\"main\" prio=5 tid=1", mainThreadBlock(trace, most = 1))
    }
}
