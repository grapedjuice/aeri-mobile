package io.github.grapedjuice.ytmrs.ui.np

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalConfiguration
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

/** Whether the window has no height to spare, as a phone's on its side. */
@Composable
internal fun lowWindow(): Boolean = LocalWindowInfo.current.containerSize.height < with(LocalDensity.current) { LOW.toPx() }

/** Whether Up next is a panel beside the cover: on its side, and over Now Playing. Over a page it is the sheet it is upright. */
@Composable
internal fun queueBeside(ui: Ui): Boolean = heldSideways() && ui.queueOverPlayer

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
    var free by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ui) { snapshotFlow { mayTurn(free, ui.np.value) }.collect { free = it } }
    LaunchedEffect(activity, free, fits) {
        activity.requestedOrientation = if (free && fits) ActivityInfo.SCREEN_ORIENTATION_USER else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
    val hide = free && heldSideways() && lowWindow()
    DisposableEffect(activity, hide) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (hide) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (hide) bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
