package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnChangeTest {
    @Test
    fun onlyAnotherThanTheLastOrTheFirstAfterAResetCounts() {
        val line = OnChange()
        assertTrue(line.changed("a"))
        assertFalse(line.changed("a"))
        assertTrue(line.changed("b"))
        assertTrue(line.changed("a"))
        line.reset()
        assertTrue(line.changed("a"))
    }
}
