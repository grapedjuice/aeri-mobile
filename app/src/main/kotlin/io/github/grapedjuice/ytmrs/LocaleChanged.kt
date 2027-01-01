package io.github.grapedjuice.ytmrs

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.grapedjuice.ytmrs.player.renameNotificationChannels
import io.github.grapedjuice.ytmrs.widget.Widgets

/**
 * The phone's language or the app's own changed while the process was not running: Android sends
 * this, and starts the app for it, so channels and widgets are not left in the old language. A
 * running app hears of it in [YtmApp.onConfigurationChanged].
 */
class LocaleChanged : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_LOCALE_CHANGED) return
        renameNotificationChannels(context.applicationContext)
        // Held open until they are drawn, so the process is not ended half way.
        val pending = goAsync()
        Widgets.refresh(context).invokeOnCompletion { pending.finish() }
    }
}
