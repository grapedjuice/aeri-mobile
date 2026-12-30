package io.github.grapedjuice.ytmrs.discord

import android.app.Activity
import android.content.Context
import android.util.Log
import dalvik.system.DexClassLoader
import java.lang.ref.WeakReference
import java.lang.reflect.Method

/**
 * Thin wrapper around the Discord Social SDK native library (`libdiscord_partner_sdk.so`).
 * Loads the component dynamically from [DiscordRuntimeManager] only when Discord RPC is enabled.
 */
open class DiscordSocialSdk {
    @Volatile
    private var loaded = false

    @Volatile
    private var initialized = false

    private var mInit: Method? = null
    private var mUpdateToken: Method? = null
    private var mIsReady: Method? = null
    private var mSetActivity: Method? = null
    private var mClearActivity: Method? = null
    private var mConsumePresenceResult: Method? = null
    private var mRunCallbacks: Method? = null
    private var mDispose: Method? = null

    open fun load(context: Context): Boolean {
        if (loaded) return true
        val manager = DiscordRuntimeManager(context)
        if (!manager.isInstalled()) return false
        return try {
            val loader = DexClassLoader(
                manager.dexFile.absolutePath,
                manager.dexOptDir.absolutePath,
                manager.runtimeDir.absolutePath,
                context.classLoader,
            )
            val bridge = Class.forName("com.discord.socialsdk.DiscordJniBridge", true, loader)
            mInit = bridge.getMethod("nativeInit", Long::class.javaPrimitiveType)
            mSetActivity = bridge.getMethod(
                "nativeSetActivity",
                ByteArray::class.java, ByteArray::class.java, ByteArray::class.java, ByteArray::class.java,
                ByteArray::class.java, ByteArray::class.java, ByteArray::class.java, ByteArray::class.java, ByteArray::class.java, ByteArray::class.java,
                ByteArray::class.java, ByteArray::class.java, ByteArray::class.java, ByteArray::class.java,
                Long::class.javaPrimitiveType, Long::class.javaPrimitiveType,
                Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
            )
            mClearActivity = bridge.getMethod("nativeClearActivity")
            mConsumePresenceResult = runCatching { bridge.getMethod("nativeConsumePresenceResult") }.getOrNull()
            mUpdateToken = runCatching { bridge.getMethod("nativeUpdateToken", ByteArray::class.java) }.getOrNull()
            mIsReady = runCatching { bridge.getMethod("nativeIsReady") }.getOrNull()
            mRunCallbacks = bridge.getMethod("nativeRunCallbacks")
            mDispose = bridge.getMethod("nativeDispose")
            activityRef?.get()?.let { activity ->
                bridge.getMethod("setEngineActivity", Activity::class.java).invoke(null, activity)
            }
            loaded = true
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to load Discord Social SDK component", t)
            try { manager.removeSync() } catch (_: Throwable) {}
            false
        }
    }

    open fun initialize(applicationId: Long): Boolean {
        if (!loaded) return false
        if (initialized) return true
        initialized = try {
            (mInit?.invoke(null, applicationId) as? Boolean) == true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize Discord Social SDK", t)
            false
        }
        return initialized
    }

    open fun setActivity(
        title: String,
        artist: String?,
        album: String?,
        appName: String? = null,
        largeImageUrl: String?,
        smallImageUrl: String?,
        smallText: String? = null,
        detailsUrl: String? = null,
        stateUrl: String? = null,
        largeUrl: String? = null,
        buttonLabel: String?,
        buttonUrl: String?,
        button2Label: String? = null,
        button2Url: String? = null,
        startTimestampMs: Long?,
        endTimestampMs: Long?,
        statusDisplayType: Int = 2,
        isPlaying: Boolean,
    ) {
        if (!initialized) return
        try {
            mSetActivity?.invoke(
                null,
                title.toByteArray(Charsets.UTF_8),
                artist.orEmpty().toByteArray(Charsets.UTF_8),
                album.orEmpty().toByteArray(Charsets.UTF_8),
                appName.orEmpty().toByteArray(Charsets.UTF_8),
                largeImageUrl.orEmpty().toByteArray(Charsets.UTF_8),
                smallImageUrl.orEmpty().toByteArray(Charsets.UTF_8),
                smallText.orEmpty().toByteArray(Charsets.UTF_8),
                detailsUrl.orEmpty().toByteArray(Charsets.UTF_8),
                stateUrl.orEmpty().toByteArray(Charsets.UTF_8),
                largeUrl.orEmpty().toByteArray(Charsets.UTF_8),
                buttonLabel.orEmpty().toByteArray(Charsets.UTF_8),
                buttonUrl.orEmpty().toByteArray(Charsets.UTF_8),
                button2Label.orEmpty().toByteArray(Charsets.UTF_8),
                button2Url.orEmpty().toByteArray(Charsets.UTF_8),
                startTimestampMs ?: 0L,
                endTimestampMs ?: 0L,
                statusDisplayType,
                isPlaying,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "setActivity failed", t)
        }
    }

    open fun updateToken(token: String) {
        if (!initialized) return
        try { mUpdateToken?.invoke(null, token.toByteArray(Charsets.UTF_8)) } catch (_: Throwable) {}
    }

    open fun isReady(): Boolean {
        if (!initialized) return false
        return runCatching { mIsReady?.invoke(null) as? Boolean ?: false }.getOrDefault(false)
    }

    open fun clearActivity() {
        if (!initialized) return
        try { mClearActivity?.invoke(null) } catch (_: Throwable) {}
    }

    open fun consumePresenceResult(): Int {
        if (!initialized) return 0
        return runCatching { mConsumePresenceResult?.invoke(null) as? Int ?: 0 }.getOrDefault(0)
    }

    open fun runCallbacks() {
        if (!initialized) return
        try { mRunCallbacks?.invoke(null) } catch (_: Throwable) {}
    }

    open fun dispose() {
        if (!initialized) return
        try { mDispose?.invoke(null) } catch (_: Throwable) {}
        initialized = false
    }

    companion object {
        private const val TAG = "DiscordSocialSdk"

        @Volatile
        private var activityRef: WeakReference<Activity>? = null

        fun rememberActivity(activity: Activity) {
            activityRef = WeakReference(activity)
        }
    }
}
