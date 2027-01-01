package io.github.grapedjuice.ytmrs.screens

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.settings.LogGroup
import io.github.grapedjuice.ytmrs.ui.settings.saveLog
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class AboutLogsTest {
    @get:Rule
    val rule = createComposeRule()

    private var shared = 0
    private var saved = 0

    @After
    fun tidy() {
        uiFont = null
    }

    private fun picture(style: LookStyle, name: String) {
        rule.show(style) { LogGroup(busy = false, onShare = {}, onSave = {}) }
        rule.onNodeWithText("Share logs").assertIsDisplayed()
        rule.onNodeWithText("Save logs").assertIsDisplayed()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test
    fun theRowsInTheAeriLook() = picture(LookStyle.Aeri, "about_logs")

    @Test
    fun theRowsInMaterialYou() = picture(LookStyle.Material, "about_logs_material")

    @Test
    fun theRowsInLiquidGlass() = picture(LookStyle.Glass, "about_logs_glass")

    @Test
    fun eachRowDoesItsOwnThingAndNothingWhileBusy() {
        var busy by mutableStateOf(false)
        rule.show { LogGroup(busy, onShare = { shared++ }, onSave = { saved++ }) }

        rule.onNodeWithText("Share logs").performClick()
        rule.waitForIdle()
        assertEquals(1 to 0, shared to saved)
        rule.onNodeWithText("Save logs").performClick()
        rule.waitForIdle()
        assertEquals(1 to 1, shared to saved)

        busy = true
        rule.onNodeWithText("Share logs").performClick()
        rule.onNodeWithText("Save logs").performClick()
        rule.waitForIdle()
        assertEquals(1 to 1, shared to saved)
    }

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val document: Uri = DocumentsContract.buildDocumentUri(PICKER, "log")

    /** The file behind [document], holding [text], as a made-up picker hands it out. */
    private fun picked(text: String, saysSize: Boolean = true): File {
        val info = ProviderInfo().apply {
            authority = PICKER
            exported = true
            grantUriPermissions = true
        }
        val picker = Robolectric.buildContentProvider(Picker::class.java).create(info).get()
        picker.file = File(context.filesDir, "picked.txt").apply { writeText(text) }
        picker.saysSize = saysSize
        return picker.file
    }

    private fun temps() = context.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("log") && it.name.endsWith(".txt") }

    @Test
    fun aSavedLogTakesThePlaceOfWhatWasThere() {
        val file = picked("#".repeat(10_000))
        runBlocking { saveLog(context, document, listOf("Aeri 1.2.3")) }

        val written = file.readText()
        assertTrue(written, written.startsWith("Aeri 1.2.3\n\n"))
        assertFalse(written, "##" in written)
        assertEquals(emptyList<File>(), temps())
    }

    @Test
    fun aFailedSaveLeavesADocumentThatHeldSomething() {
        val file = picked("an older log")
        assertThrows(IOException::class.java) {
            runBlocking {
                saveLog(context, document, emptyList()) { into, _ ->
                    into.writeText("half")
                    throw IOException("full")
                }
            }
        }

        assertEquals("an older log", file.readText())
        assertEquals(emptyList<File>(), temps())
    }

    @Test
    fun aFailedSaveTakesANewEmptyDocumentAway() {
        val file = picked("")
        assertThrows(IOException::class.java) {
            runBlocking { saveLog(context, document, emptyList()) { _, _ -> throw IOException("full") } }
        }

        assertFalse(file.exists())
        assertEquals(emptyList<File>(), temps())
    }

    @Test
    fun aDocumentThatDoesNotSayItsSizeIsLeft() {
        val file = picked("", saysSize = false)
        assertThrows(IOException::class.java) {
            runBlocking { saveLog(context, document, emptyList()) { _, _ -> throw IOException("full") } }
        }

        assertTrue(file.exists())
    }

    @Test
    fun aCancelledSaveStaysCancelledAndLeavesTheDocument() {
        val file = picked("an older log")
        assertThrows(CancellationException::class.java) {
            runBlocking { saveLog(context, document, emptyList()) { _, _ -> throw CancellationException("left") } }
        }

        assertEquals("an older log", file.readText())
        assertEquals(emptyList<File>(), temps())
    }

    /** One document, in [file]. Robolectric asks a provider for it the way from before Android 8. */
    class Picker : ContentProvider() {
        lateinit var file: File
        var saysSize = true

        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? =
            MatrixCursor(arrayOf(OpenableColumns.SIZE)).apply { addRow(arrayOf<Any?>(if (saysSize) file.length() else null)) }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            // What DocumentsContract.deleteDocument asks.
            if (method == "android:deleteDocument") file.delete()
            return Bundle()
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private companion object {
        const val PICKER = "test.picker"
    }
}
