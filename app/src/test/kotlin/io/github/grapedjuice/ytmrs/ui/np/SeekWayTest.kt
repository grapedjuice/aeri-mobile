package io.github.grapedjuice.ytmrs.ui.np

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekWayTest {
    private val width = 900f

    @Test
    fun `a finger finds the place in the song`() {
        assertEquals(0.25f, SeekWay.share(225f, width), 0.0001f)
        // Past the ends it is the end, and a bar without a width has only a start.
        assertEquals(0f, SeekWay.share(-40f, width), 0f)
        assertEquals(1f, SeekWay.share(2000f, width), 0f)
        assertEquals(0f, SeekWay.share(10f, 0f), 0f)
    }

    @Test
    fun `the knob is where the finger was let go`() {
        for (x in listOf(100f, 450f, 700f)) {
            assertEquals(x, SeekWay.knob(SeekWay.share(x, width), width, 20f), 0.01f)
        }
    }

    @Test
    fun `the knob starts at the left and stays on the bar`() {
        assertEquals(20f, SeekWay.knob(0f, width, 20f), 0f)
        assertEquals(880f, SeekWay.knob(1f, width, 20f), 0f)
        for (i in 0..100) {
            assertTrue(SeekWay.knob(i / 100f, width, 20f) in 20f..880f)
            // A bar narrower than its knob.
            assertEquals(5f, SeekWay.knob(i / 100f, 10f, 20f), 0f)
        }
    }
}
