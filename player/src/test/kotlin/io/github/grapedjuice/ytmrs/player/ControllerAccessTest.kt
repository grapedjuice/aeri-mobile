package io.github.grapedjuice.ytmrs.player

import androidx.media3.common.Player
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ControllerAccessTest {
    private val car = "com.google.android.projection.gearhead"
    private val assistant = "com.google.android.googlequicksearchbox"

    @Test
    fun whatTheSystemTrustsGetsEverything() {
        // Aeri itself, the system's own controls, an app allowed to control media.
        assertTrue(hasFullAccess(trusted = true, "io.github.grapedjuice.ytmrs", nameVerified = true) { false })
        assertTrue(hasFullAccess(trusted = true, "com.android.systemui", nameVerified = false) { true })
    }

    @Test
    fun theCarAndTheAssistantAsTheyCameWithThePhone() {
        assertTrue(hasFullAccess(trusted = false, car, nameVerified = true) { true })
        assertTrue(hasFullAccess(trusted = false, assistant, nameVerified = true) { true })
    }

    @Test
    fun anAppThatOnlyTakesTheirNameDoesNot() {
        assertFalse(hasFullAccess(trusted = false, car, nameVerified = true) { false })
        assertFalse(hasFullAccess(trusted = false, car, nameVerified = false) { true })
    }

    @Test
    fun anyOtherAppMayOnlyLook() {
        assertFalse(hasFullAccess(trusted = false, "com.example.remote", nameVerified = true) { false })
        // One that came with the phone too, when the system does not trust it with media.
        assertFalse(hasFullAccess(trusted = false, "com.vendor.weather", nameVerified = true) { true })
        assertFalse(hasFullAccess(trusted = false, "android.media.session.MediaController", nameVerified = false) { false })
        assertFalse(hasFullAccess(trusted = false, "", nameVerified = false) { false })
    }

    @Test
    fun externalControllersCanControlPlaybackWithoutEditingQueue() {
        val commands = EXTERNAL_TRANSPORT_COMMANDS.toSet()
        assertTrue(Player.COMMAND_PLAY_PAUSE in commands)
        assertTrue(Player.COMMAND_STOP in commands)
        assertTrue(Player.COMMAND_SEEK_TO_NEXT in commands)
        assertTrue(Player.COMMAND_SEEK_TO_PREVIOUS in commands)
        assertTrue(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM in commands)
        assertFalse(Player.COMMAND_SET_MEDIA_ITEM in commands)
        assertFalse(Player.COMMAND_CHANGE_MEDIA_ITEMS in commands)
    }
}
