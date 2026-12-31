package io.github.grapedjuice.ytmrs.ui.settings

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.BuildConfig
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.AppLog
import io.github.grapedjuice.ytmrs.player.Quality
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Notice
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.ShareFiles
import io.github.grapedjuice.ytmrs.ui.Tab
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.openInBrowser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.NumberFormat

/** Settings › About. */
internal val aboutSection = SettingsSection(
    page = SettingsPage.About,
    group = R.string.grp_app,
    icon = Icons.Info,
    title = R.string.set_about,
    detail = { stringResource(R.string.set_about_detail, BuildConfig.VERSION_NAME) },
    words = "version license source github first steps",
) { AboutPage(it) }

@Composable
private fun AboutPage(model: AppModel) {
    val context = LocalContext.current
    val ui = LocalUi.current
    val updates = model.services.updates
    val downloads by updates.downloads.collectAsState()
    LaunchedEffect(updates) { updates.countDownloads() }
    Column {
        Group(stringResource(R.string.app_name)) {
            NavRow(Icons.Info, stringResource(R.string.version), BuildConfig.VERSION_NAME, chevron = false) {}
            Divider()
            NavRow(Icons.Shield, stringResource(R.string.license), stringResource(R.string.license_name)) { ui.go(Route.Settings(SettingsPage.Licenses)) }
            Divider()
            NavRow(Icons.Code, stringResource(R.string.source_code), REPO.removePrefix("https://"), trailing = Icons.External) {
                openInBrowser(context, REPO)
            }
            Divider()
            NavRow(Icons.CirclePlay, stringResource(R.string.steps_again), stringResource(R.string.steps_again_detail), chevron = false) {
                model.firstSteps.start()
                ui.nav.select(Tab.Home)
            }
        }
        Note(stringResource(R.string.about_note))
        Logs(model)
        DownloadCounter(downloads)
    }
}

/** Settings › About: the app's log, for a bug report. */
@Composable
private fun Logs(model: AppModel) {
    val context = LocalContext.current
    val ui = LocalUi.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    val name = "aeri-log-${BuildConfig.VERSION_NAME}.txt"

    /** One at a time, and dropped if the page is left: no share sheet comes up over another one. */
    fun share() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { ShareFiles.make(context, name) }
                AppLog.export(file, logHeader(model))
                ShareFiles.send(context, file, "text/plain", ui.string(R.string.logs_share))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ui.toast(ui.string(R.string.toast_logs_failed))
            } finally {
                busy = false
            }
        }
    }
    val app = context.applicationContext
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { to ->
        // In the app's scope: a picked file is written even if this page is left.
        if (to != null) model.launch {
            val said = try {
                saveLog(app, to, logHeader(model))
                R.string.toast_logs_saved
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                R.string.toast_logs_failed
            }
            model.notices.tryEmit(Notice(said))
        }
    }
    LogGroup(busy = busy, onShare = { share() }, onSave = { pick(ui, save, name) })
}

/** The rows for sharing and saving the log; neither does anything while [busy]. Saving is for a share sheet with no way to keep a file. */
@Composable
internal fun LogGroup(busy: Boolean, onShare: () -> Unit, onSave: () -> Unit) {
    Group(stringResource(R.string.log_group)) {
        NavRow(Icons.Share, stringResource(R.string.logs_share), stringResource(R.string.logs_share_detail), chevron = false) { if (!busy) onShare() }
        Divider()
        NavRow(Icons.Download, stringResource(R.string.logs_save), stringResource(R.string.logs_save_detail), chevron = false) { if (!busy) onSave() }
    }
}

/**
 * Writes the log into the document picked at [to], which is not touched until the log is whole.
 * If anything fails, [to] is deleted only when it was surely empty before, as a new one is: one
 * that held something, or may have, stays, even half written.
 */
internal suspend fun saveLog(
    context: Context,
    to: Uri,
    header: List<String>,
    export: suspend (File, List<String>) -> Unit = { into, lines -> AppLog.export(into, lines) },
): Unit = withContext(Dispatchers.IO) {
    val empty = documentSize(context, to) == 0L
    var own: File? = null
    try {
        val log = File.createTempFile("log", ".txt", context.cacheDir).also { own = it }
        export(log, header)
        // "wt": a file that was there already is cut to its new length.
        (context.contentResolver.openOutputStream(to, "wt") ?: throw IOException("no stream")).use { out -> log.inputStream().use { it.copyTo(out) } }
    } catch (e: Throwable) {
        if (empty) {
            try {
                DocumentsContract.deleteDocument(context.contentResolver, to)
            } catch (_: Exception) {
            }
        }
        throw e
    } finally {
        own?.delete()
    }
}

/** The size in bytes of the document at [uri], or null when it can't be told. */
private fun documentSize(context: Context, uri: Uri): Long? = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
        val at = c.getColumnIndex(OpenableColumns.SIZE)
        // Read as text: getLong makes a 0 of what is no number.
        if (at >= 0 && c.moveToFirst()) c.getString(at)?.toLongOrNull() else null
    }
} catch (_: Exception) {
    null
}

/** What stands at the top of a shared log, from what the app knows right now. */
private fun logHeader(model: AppModel): List<String> {
    val services = model.services
    val prefs = services.playbackPrefs
    val signedIn = services.api.account != null
    return logHeader(
        version = BuildConfig.VERSION_NAME,
        android = Build.VERSION.RELEASE,
        api = Build.VERSION.SDK_INT,
        maker = Build.MANUFACTURER,
        model = Build.MODEL,
        abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
        signedIn = signedIn,
        premium = when {
            !signedIn -> false
            services.resolver.premiumByHand() || services.resolver.premiumKnown() -> true
            !services.resolver.mayHavePremium() -> false
            else -> null
        },
        look = model.look.look.value?.style ?: LookStyle.Aeri,
        quality = prefs.quality.value,
        mobileQuality = prefs.mobileQuality.value,
        sources = services.sources.asked,
    )
}

/** The lines above a shared log. It takes no names or addresses, so none can get in. [premium] is null while it isn't known. */
internal fun logHeader(
    version: String,
    android: String,
    api: Int,
    maker: String,
    model: String,
    abi: String,
    signedIn: Boolean,
    premium: Boolean?,
    look: LookStyle,
    quality: Quality,
    mobileQuality: Quality?,
    sources: Boolean,
): List<String> {
    fun yes(it: Boolean) = if (it) "yes" else "no"
    val looks = when (look) {
        LookStyle.Aeri -> "Aeri"
        LookStyle.Material -> "Material You"
        LookStyle.Glass -> "Liquid Glass"
    }
    return listOf(
        "Aeri $version",
        "Android $android (API $api)",
        "Phone: $maker $model",
        "ABI: $abi",
        "Signed in: ${yes(signedIn)}",
        "Premium: ${premium?.let(::yes) ?: "unknown"}",
        "Look: $looks",
        "Audio quality: ${quality.name}" + mobileQuality?.let { ", on mobile data: ${it.name}" }.orEmpty(),
        "Audio sources in use: ${yes(sources)}",
    )
}

/** The last thing on the page: the app icon, its name and its download count, null while it is counted. */
@Composable
internal fun DownloadCounter(downloads: Long?) {
    val locale = LocalConfiguration.current.locales[0]
    val text = if (downloads == null) {
        stringResource(R.string.counting_downloads)
    } else {
        val count = downloads.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        pluralStringResource(R.plurals.downloads_and_counting, count, NumberFormat.getIntegerInstance(locale).format(downloads))
    }
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The app's ghost on its own, as on the desktop.
        Image(painterResource(R.drawable.ghost), contentDescription = null, modifier = Modifier.size(44.dp))
        Text(stringResource(R.string.app_name), color = Ytm.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(text, color = Ytm.dim, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

/** This app's own code. */
private const val REPO = "https://github.com/grapedjuice/aeri-mobile"
