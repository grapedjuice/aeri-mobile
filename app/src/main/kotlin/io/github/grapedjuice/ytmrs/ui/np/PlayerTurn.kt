package io.github.grapedjuice.ytmrs.ui.np

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.grapedjuice.ytmrs.ui.Ui

/** A window at least this wide, and wider than tall, has the cover and the controls side by side. */
private val SIDE_BY_SIDE = 600.dp

/** A window lower than this has no room to spare for the phone's own bars. */
private val LOW = 480.dp

/** Whether Now Playing is laid out for a phone on its side: the cover beside the controls. */
@Composable
internal fun heldSideways(): Boolean {
    val window = LocalWindowInfo.current.containerSize
    return window.width > window.height && window.width >= with(LocalDensity.current) { SIDE_BY_SIDE.toPx() }
}

/** Whether the controls fit beside the cover on a phone whose shorter side is [shortest] dp, with text [fontScale] as big. */
internal fun fitsSideways(shortest: Int, fontScale: Float): Boolean = shortest >= 340 + 60 * (fontScale - 1f).coerceAtLeast(0f)

/**
 * Whether the phone may turn, when it could until [now]: once Now Playing is all the way [open], and until it is all the way
 * closed, so that nothing turns under a finger.
 */
internal fun mayTurn(now: Boolean, open: Float): Boolean = when {
    open <= 0f -> false
    open >= 1f -> true
    else -> now
}

/** Whether turning the phone turns Now Playing with it: its auto-rotate is on, and the controls fit. Followed as that is switched. */
@Composable
internal fun turnsWithThePhone(): Boolean {
    val resolver = LocalContext.current.contentResolver
    fun on() = Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
    var rotates by remember(resolver) { mutableStateOf(on()) }
    DisposableEffect(resolver) {
        val watch = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                rotates = on()
            }
        }
        resolver.registerContentObserver(Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, watch)
        rotates = on()
        onDispose { resolver.unregisterContentObserver(watch) }
    }
    val config = LocalConfiguration.current
    return rotates && fitsSideways(config.smallestScreenWidthDp, config.fontScale)
}

/**
 * Lets the phone turn while Now Playing is open, as far as its own auto-rotate setting does, and has it upright again after.
 * On its side a phone's bars are put away: a swipe from the edge shows them for a moment.
 */
@SuppressLint("SourceLockedOrientationActivity")
@Composable
internal fun PlayerTurns(ui: Ui) {
    val activity = LocalActivity.current ?: return
    val config = LocalConfiguration.current
    val fits = fitsSideways(config.smallestScreenWidthDp, config.fontScale)
    var free by remember { mutableStateOf(false) }
    LaunchedEffect(ui) { snapshotFlow { mayTurn(free, ui.np.value) }.collect { free = it } }
    LaunchedEffect(activity, free, fits) {
        activity.requestedOrientation = if (free && fits) ActivityInfo.SCREEN_ORIENTATION_USER else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
    val low = LocalWindowInfo.current.containerSize.height < with(LocalDensity.current) { LOW.toPx() }
    val hide = free && heldSideways() && low
    DisposableEffect(activity, hide) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (hide) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (hide) bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
