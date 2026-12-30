package io.github.grapedjuice.ytmrs.discord

import android.content.Context
import android.os.Build
import android.os.Process
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Manages the on-demand Discord Social SDK component (`libdiscord_partner_sdk.so`,
 * `libdiscord_jni.so`, and `classes.dex`) outside the base APK.
 */
open class DiscordRuntimeManager(context: Context) {
    private val app = context.applicationContext
    private val abi: String = detectProcessAbi()
    val runtimeDir = File(app.filesDir, "discord/$abi")
    val dexOptDir = File(app.codeCacheDir, "discord/$abi")
    val sdkLibraryFile = File(runtimeDir, LIB_SDK_NAME)
    val jniLibraryFile = File(runtimeDir, LIB_JNI_NAME)
    val dexFile = File(runtimeDir, DEX_NAME)
    private val hashFile = File(runtimeDir, HASH_FILE_NAME)

    fun isSupportedAbi(): Boolean = abi in COMPONENT_HASHES

    fun expectedSha256(): String? = COMPONENT_HASHES[abi]

    open fun isInstalled(): Boolean {
        val expected = expectedSha256() ?: return false
        if (!sdkLibraryFile.exists() || sdkLibraryFile.length() <= 0L) return false
        if (!jniLibraryFile.exists() || jniLibraryFile.length() <= 0L) return false
        if (!dexFile.exists() || dexFile.length() <= 0L) return false
        val saved = runCatching { hashFile.readText().trim() }.getOrNull() ?: return false
        return saved.equals(expected, ignoreCase = true)
    }

    fun componentAbi(): String = abi

    fun removeSync() {
        runtimeDir.deleteRecursively()
        dexOptDir.deleteRecursively()
    }

    suspend fun remove(): Boolean = withContext(Dispatchers.IO) {
        removeSync()
        true
    }

    suspend fun downloadAndInstall(
        url: String = componentUrl(abi),
        expectedSha256: String = requireNotNull(expectedSha256()) { "Unsupported ABI: $abi" },
        onProgress: (Float?) -> Unit = {},
    ): Boolean =
        withContext(Dispatchers.IO) {
            require(url.startsWith("https://")) { "Discord component URL must use HTTPS" }
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
                instanceFollowRedirects = true
            }
            try {
                val code = conn.responseCode
                check(code in 200..299) { "HTTP $code" }
                val total = conn.contentLengthLong
                check(total <= MAX_COMPONENT_BYTES) { "Discord component too large ($total bytes)" }
                val buffer = ByteArray(16 * 1024)
                val out = ByteArrayOutputStream()
                var readTotal = 0L
                conn.inputStream.use { input ->
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n <= 0) break
                        readTotal += n
                        check(readTotal <= MAX_COMPONENT_BYTES) { "Discord component exceeded size limit" }
                        out.write(buffer, 0, n)
                        onProgress(if (total > 0L) (readTotal.toFloat() / total).coerceIn(0f, 1f) else null)
                    }
                }
                installFromZipBytes(out.toByteArray(), expectedSha256)
            } finally {
                conn.disconnect()
            }
        }

    /**
     * Verifies [expectedSha256] over the downloaded component archive, extracts the
     * runtime files, records the hash, and marks them read-only before loading.
     */
    suspend fun installFromZipBytes(bytes: ByteArray, expectedSha256: String): Boolean =
        withContext(Dispatchers.IO) {
            val actual = sha256Hex(bytes)
            require(actual.equals(expectedSha256.trim(), ignoreCase = true)) {
                "Discord component checksum mismatch"
            }
            runtimeDir.mkdirs()
            dexOptDir.mkdirs()
            val targets = mapOf(
                LIB_SDK_NAME to sdkLibraryFile,
                LIB_JNI_NAME to jniLibraryFile,
                DEX_NAME to dexFile,
            )
            targets.values.forEach { if (it.exists()) it.setWritable(true) }
            if (hashFile.exists()) hashFile.setWritable(true)
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory) {
                        val name = entry.name.substringAfterLast('/')
                        val dest = targets[name]
                        if (dest != null) {
                            val tmp = File(runtimeDir, "$name.tmp")
                            tmp.outputStream().use { out -> zis.copyTo(out) }
                            if (!tmp.renameTo(dest)) {
                                tmp.copyTo(dest, overwrite = true)
                                tmp.delete()
                            }
                            dest.setReadOnly()
                        }
                    }
                    zis.closeEntry()
                }
            }
            hashFile.writeText(actual)
            hashFile.setReadOnly()
            isInstalled()
        }

    private fun detectProcessAbi(): String {
        val candidates = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        return candidates.firstOrNull { it in COMPONENT_HASHES }
            ?: if (Process.is64Bit()) "arm64-v8a" else "armeabi-v7a"
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val COMPONENT_TAG = "discord-component-1"
        const val LIB_SDK_NAME = "libdiscord_partner_sdk.so"
        const val LIB_JNI_NAME = "libdiscord_jni.so"
        const val DEX_NAME = "classes.dex"
        private const val HASH_FILE_NAME = "component.sha256"
        private const val MAX_COMPONENT_BYTES = 20L * 1024 * 1024

        val COMPONENT_HASHES = mapOf(
            "arm64-v8a" to "57f17d36c76aa62a625cbe8088db13b6265365d681910d4f5bcc4f398e4b2cc9",
            "armeabi-v7a" to "479bcae7eb08b54ae142bb74abe5697918ae5c19b8493c671b86cf27adffdb9a",
            "x86_64" to "11d9c5f7c5834e1125a75f4f330c26d8f916049ff586f715177ff25d2ef01160",
            "x86" to "853f7de82dff50fcd897a5190a0a46161e9a4284fd8027437eb0a09d88f4cbd5",
        )

        fun componentUrl(abi: String): String =
            "https://github.com/grapedjuice/aeri-mobile/releases/download/$COMPONENT_TAG/discord-rpc-$abi.zip"
    }
}
