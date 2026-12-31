package io.github.grapedjuice.ytmrs.player

import android.app.LocaleManager
import android.app.NotificationManager
import android.content.Context
import android.content.res.Resources
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import io.github.grapedjuice.ytmrs.player.releases.ReleaseNotice
import java.util.Locale

// From Android 13 on the app can have a language of its own, apart from the phone's.

/**
 * The phone's own first language and country. Not the app's resources or the process's default
 * locale, which both go by the app's language when it has one.
 */
fun phoneLocale(context: Context): Locale {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val system = context.getSystemService(LocaleManager::class.java)?.systemLocales
        if (system != null && !system.isEmpty) return system[0]
    }
    return Resources.getSystem().configuration.locales[0]
}

/**
 * Says the notification channels' names again, in the app's language now: Android keeps a name
 * until it is given anew, and Media3 only names the playback channel when it makes it. A channel
 * that was never made stays unmade.
 */
@OptIn(UnstableApi::class)
fun renameNotificationChannels(context: Context) {
    val nm = context.getSystemService(NotificationManager::class.java) ?: return
    val names = listOf(
        DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID to DefaultMediaNotificationProvider.DEFAULT_CHANNEL_NAME_RESOURCE_ID,
        DownloadsService.CHANNEL to R.string.downloads_channel,
        UploadNotice.CHANNEL to R.string.uploads_channel,
        ReleaseNotice.CHANNEL to R.string.releases_channel,
        UpdateNotice.CHANNEL to R.string.updates_channel,
    )
    for ((id, name) in names) {
        val channel = nm.getNotificationChannel(id) ?: continue
        channel.name = context.getString(name)
        nm.createNotificationChannel(channel)
    }
}
