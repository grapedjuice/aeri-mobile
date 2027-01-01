package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.link.LinkFail
import io.github.grapedjuice.ytmrs.player.LinkedPhone
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertNotEquals

/** The session with no Network: the phone's own hotspot, and nothing at all. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LinkAloneTest {
    private lateinit var phone: LinkedPhone
    private val desk get() = phone.link.now.value.computers.single()

    @Before
    fun start() {
        phone = LinkedPhone(RuntimeEnvironment.getApplication())
    }

    @After
    fun stop() {
        phone.link.inFront(false)
        phone.close()
    }

    /** Time goes by until [done]: what is read off the main thread takes a moment of its own. */
    private fun until(done: () -> Boolean) {
        repeat(500) {
            if (done()) return
            phone.pass(100)
            Thread.sleep(10)
        }
        error("still $desk")
    }

    @Test
    fun `a computer is tried over the hotspot, until that goes`() {
        phone.link.sharedReader = { listOf(Subnet("192.168.43.1", 24)) }
        phone.link.inFront(true)
        until { desk.trouble == LinkFail.Unreachable }
        assertNotEquals(LinkFail.NoNetwork, desk.trouble)
        phone.link.sharedReader = { emptyList() }
        until { desk.trouble == LinkFail.NoNetwork }
    }

    @Test
    fun `with no network at all that is said`() {
        phone.link.inFront(true)
        until { desk.trouble == LinkFail.NoNetwork }
    }
}
