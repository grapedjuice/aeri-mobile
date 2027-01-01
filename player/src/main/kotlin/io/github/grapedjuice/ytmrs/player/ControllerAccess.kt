package io.github.grapedjuice.ytmrs.player

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/** Android Auto and the Google Assistant. Phones trust them already; this is for one that does not say so. */
internal val CAR_AND_VOICE = setOf(
    "com.google.android.projection.gearhead",
    "com.google.android.googlequicksearchbox",
    "com.google.android.carassistant",
)

/**
 * Whether an app that connects to the media session may control playback and read the library.
 * Any app on the phone can connect, so only these may: Aeri itself, the system and apps it lets
 * control media (all [trusted]), and Android Auto and the Assistant as they came with the phone.
 * A name alone is not enough, since any app can take the name of one that is not installed.
 */
internal fun hasFullAccess(trusted: Boolean, packageName: String, nameVerified: Boolean, isSystemApp: () -> Boolean): Boolean =
    trusted || (packageName in CAR_AND_VOICE && nameVerified && isSystemApp())

/**
 * Whether the system lets the app with this [uid] control media. Media3 looks the app up by name first and
 * trusts none that Android hides from this one. Asked by uid, the system answers for those too from Android 15
 * on. On 11 to 14 it says no for them, so an app that is to control media there has to be in the manifest's
 * queries, as the one that Samsung's watches press Pause and Next through is.
 */
internal fun controlsMedia(context: Context, uid: Int): Boolean =
    context.checkPermission(Manifest.permission.MEDIA_CONTENT_CONTROL, -1, uid) == PackageManager.PERMISSION_GRANTED

/** Whether [packageName] came with the phone's system. */
internal fun isSystemApp(context: Context, packageName: String): Boolean = try {
    context.packageManager.getApplicationInfo(packageName, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0
} catch (_: PackageManager.NameNotFoundException) {
    false
}
