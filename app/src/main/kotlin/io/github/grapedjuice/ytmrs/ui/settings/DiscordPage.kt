package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.BuildConfig
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.discord.DiscordBadge
import io.github.grapedjuice.ytmrs.discord.DiscordButton
import io.github.grapedjuice.ytmrs.discord.DiscordLineField
import io.github.grapedjuice.ytmrs.discord.DiscordStatusText
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Choice
import io.github.grapedjuice.ytmrs.ui.ChoiceMenu
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.Ytm

/** Settings > Connect > Discord. */
internal val discordSection = SettingsSection(
    page = SettingsPage.Discord,
    group = R.string.grp_connect,
    icon = Icons.Discord,
    title = R.string.discord,
    detail = { stringResource(R.string.discord_detail) },
    words = "discord rich presence rpc status card buttons artwork time",
    shown = { BuildConfig.DISCORD_APP_ID != 0L },
) { DiscordPage(it) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiscordPage(model: AppModel) {
    val c = model.connections
    val ui = LocalUi.current
    val discordState by c.discordState.collectAsState()
    val playerState by ui.player.state.collectAsState()
    val art = rememberSmallCover(playerState.artworkUri)
    val appIcon = rememberSmallCover("https://raw.githubusercontent.com/grapedjuice/aeri-mobile/main/docs/readme/icon.png")
    val artistArt = rememberSmallCover(discordState.artistPicUrl)
    val accountState by model.account.state.collectAsState()
    val accountInfo = (accountState as? io.github.grapedjuice.ytmrs.ui.AccountState.SignedIn)?.info
    val userPhoto = rememberSmallCover(discordState.accountAvatar ?: accountInfo?.photo)
    val userName = discordState.accountName ?: accountInfo?.name?.takeIf { it.isNotBlank() } ?: "Aeri"
    var confirmDownload by remember { mutableStateOf(false) }
    if (confirmDownload) {
        ModalBottomSheet(
            onDismissRequest = { confirmDownload = false },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.discord_download_title), color = Ytm.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.discord_download_body), color = Ytm.dim, fontSize = 14.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        SheetButton(stringResource(android.R.string.cancel), filled = false, enabled = true) { confirmDownload = false }
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        SheetButton(stringResource(R.string.discord_download_action), filled = true, enabled = true) {
                            confirmDownload = false
                            if (discordState.authenticated) {
                                c.setDiscordEnabled(true)
                            } else {
                                c.discord.downloadComponent { c.discord.startOAuth() }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
    Column {
        Group(stringResource(R.string.discord)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.discord), color = Ytm.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        if (discordState.authenticated) {
                            discordState.accountName?.let { stringResource(R.string.discord_connected_as, it) }
                                ?: stringResource(R.string.discord_connected)
                        } else {
                            stringResource(R.string.discord_sign_in_detail)
                        },
                        color = Ytm.dim,
                        fontSize = 13.sp,
                    )
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (discordState.authenticated) Ytm.menu else Ytm.accent)
                        .clickable {
                            if (discordState.authenticated) {
                                c.discord.disconnect()
                            } else if (!discordState.runtimeInstalled) {
                                confirmDownload = true
                            } else {
                                c.discord.startOAuth()
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (discordState.authenticated) stringResource(R.string.discord_disconnect) else stringResource(R.string.discord_connect),
                        color = if (discordState.authenticated) Ytm.text else Color.Black,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Divider()
            val detail = when {
                discordState.busy -> stringResource(R.string.discord_downloading)
                discordState.error != null -> discordState.error
                !discordState.authenticated -> stringResource(R.string.discord_sign_in_detail)
                else -> stringResource(R.string.discord_detail)
            }
            Toggle(stringResource(R.string.discord_rich_presence), detail, discordState.enabled) { on ->
                if (on && !discordState.authenticated) {
                    if (!discordState.runtimeInstalled) confirmDownload = true else c.discord.startOAuth()
                } else if (on && !discordState.runtimeInstalled) {
                    confirmDownload = true
                } else {
                    c.setDiscordEnabled(on)
                }
            }
            if (discordState.busy) {
                val p = discordState.downloadProgress
                if (p != null) {
                    LinearProgressIndicator(
                        progress = { p },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        color = Ytm.accent,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        color = Ytm.accent,
                    )
                }
            }
            Divider()
            Toggle(stringResource(R.string.discord_show_when_paused), null, discordState.showWhenPaused) { c.discord.setShowWhenPaused(it) }
            Divider()
            Toggle(stringResource(R.string.discord_hide_details), null, discordState.hideDetails) { c.discord.setHideDetails(it) }
            Divider()
            NavRow(Icons.Refresh, stringResource(R.string.discord_reset), stringResource(R.string.discord_reset_detail)) { c.discord.resetPreferences() }
        }
        Group(stringResource(R.string.discord_preview)) {
                val sampleTitle = playerState.title ?: stringResource(R.string.discord_field_song_title)
                val sampleArtist = playerState.artist ?: stringResource(R.string.discord_field_artist)
                val sampleAlbum = discordState.previewAlbum?.ifBlank { null } ?: stringResource(R.string.discord_field_album)
                fun fieldText(field: DiscordLineField): String? = when (field) {
                    DiscordLineField.NONE -> null
                    DiscordLineField.SONG_TITLE -> sampleTitle
                    DiscordLineField.ARTIST -> sampleArtist
                    DiscordLineField.ALBUM -> sampleAlbum
                }
                val line1Text = fieldText(discordState.line1)
                val line2Text = fieldText(discordState.line2)
                val line3Text = fieldText(discordState.line3)
                val appLabel = discordState.appName.ifBlank { stringResource(R.string.app_name) }
                val headerText = stringResource(R.string.discord_listening_to, appLabel)
                var posMs by remember(playerState.mediaId, playerState.isPlaying) { mutableStateOf(ui.player.positionMs().coerceAtLeast(0L)) }
                LaunchedEffect(playerState.mediaId, playerState.isPlaying) {
                    while (true) {
                        posMs = ui.player.positionMs().coerceAtLeast(0L)
                        if (!playerState.isPlaying) break
                        kotlinx.coroutines.delay(1000L)
                    }
                }
                val posSec = posMs / 1000L
                val timeLabel = if (playerState.durationMs > 0L || posMs > 0L) {
                    "♫ ${posSec / 60}:${(posSec % 60).toString().padStart(2, '0')}"
                } else {
                    "♫ 1:19"
                }
                val green = Color(0xFF23A55A)
                val innerCard = Color(0xFF1E1F22)
                val buttonBg = Color(0xFF35373C)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(stringResource(R.string.discord_profile_card), color = Ytm.dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(innerCard)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                headerText,
                                color = Ytm.dim,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text("•••", color = Ytm.dim, fontSize = 12.sp)
                        }
                        if (!discordState.hideDetails) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(64.dp)) {
                                    if (discordState.showArtwork && art != null) {
                                        Image(
                                            bitmap = art,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(64.dp)
                                                .clip(RoundedCornerShape(8.dp)),
                                        )
                                    } else if (appIcon != null) {
                                        Image(
                                            bitmap = appIcon,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(64.dp)
                                                .clip(CircleShape),
                                        )
                                    } else {
                                        Box(
                                            Modifier
                                                .size(64.dp)
                                                .clip(CircleShape)
                                                .background(Ytm.accent.copy(alpha = 0.25f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text("A", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    if (discordState.badge.name != "NONE") {
                                        Box(
                                            Modifier
                                                .align(Alignment.BottomEnd)
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFF111214))
                                                .padding(2.dp),
                                        ) {
                                            if (discordState.badge.name == "APP_ICON" && appIcon != null) {
                                                Image(
                                                    bitmap = appIcon,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.size(18.dp).clip(CircleShape),
                                                )
                                            } else if (discordState.badge.name == "APP_ICON") {
                                                Box(
                                                    Modifier
                                                        .size(18.dp)
                                                        .clip(CircleShape)
                                                        .background(Ytm.accent),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Text("A", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                }
                                            } else if (artistArt != null || art != null) {
                                                Image(
                                                    bitmap = artistArt ?: art!!,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.size(18.dp).clip(CircleShape),
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    line1Text?.let {
                                        Text(
                                            it,
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    line2Text?.let {
                                        Text(
                                            it,
                                            color = Ytm.dim,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    line3Text?.let {
                                        Text(
                                            it,
                                            color = Ytm.dim,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (discordState.showTimestamps) {
                                        Text(timeLabel, color = green, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                            if (discordState.showButtons && discordState.firstButton != DiscordButton.NONE) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(buttonBg)
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        stringResource(discordState.firstButton.previewLabelRes),
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            if (discordState.showButtons && discordState.secondButton != DiscordButton.NONE) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(buttonBg)
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        stringResource(discordState.secondButton.previewLabelRes),
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                    Text(stringResource(R.string.discord_member_list), color = Ytm.dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(innerCard)
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(34.dp)) {
                            if (userPhoto != null) {
                                Image(
                                    bitmap = userPhoto,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape),
                                )
                            } else {
                                Box(
                                    Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Ytm.accent.copy(alpha = 0.35f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        userName.firstOrNull()?.uppercase() ?: "A",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                    )
                                }
                            }
                            Box(
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(green),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(userName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            if (!discordState.hideDetails) {
                                val memberText = when (discordState.statusText) {
                                    DiscordStatusText.APP_NAME -> appLabel
                                    DiscordStatusText.LINE_1 -> "♫ ${line1Text ?: appLabel}"
                                    DiscordStatusText.LINE_2 -> "♫ ${line2Text ?: appLabel}"
                                    DiscordStatusText.BOTH -> "♫ ${
                                        listOfNotNull(line1Text, line2Text)
                                            .joinToString(" - ")
                                            .ifEmpty { appLabel }
                                    }"
                                }
                                Text(
                                    memberText,
                                    color = Ytm.dim,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Text(stringResource(R.string.discord_buttons_note), color = Ytm.dim, fontSize = 12.sp)
                }
            }
            Group(stringResource(R.string.discord_status_group)) {
                NavRow(Icons.Link, stringResource(R.string.discord_status_text), stringResource(discordState.statusText.labelRes)) {
                    val items = DiscordStatusText.entries
                    ui.openChoice(ChoiceMenu(ui.string(R.string.discord_status_text), items.map { Choice(ui.string(it.labelRes), null, it == discordState.statusText) }) { c.discord.setStatusText(items[it]) })
                }
                Divider()
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.discord_app_name), color = Ytm.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        stringResource(R.string.discord_app_name_hint),
                        color = Ytm.dim,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                    )
                    Box(Modifier.fillMaxWidth().fieldBox(high = 44.dp, side = 12.dp), contentAlignment = Alignment.CenterStart) {
                        if (discordState.appName.isEmpty()) {
                            Text("Aeri", color = Ytm.faint, fontSize = 14.sp)
                        }
                        val appNameState = androidx.compose.foundation.text.input.rememberTextFieldState(discordState.appName)
                        LaunchedEffect(discordState.appName) {
                            if (appNameState.text.toString() != discordState.appName) {
                                appNameState.edit { replace(0, length, discordState.appName) }
                            }
                        }
                        LaunchedEffect(appNameState.text) {
                            val t = appNameState.text.toString()
                            if (t != discordState.appName) c.discord.setAppName(t)
                        }
                        BasicTextField(
                            state = appNameState,
                            lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                            textStyle = androidx.compose.ui.text.TextStyle(color = Ytm.text, fontSize = 14.sp),
                            cursorBrush = SolidColor(Ytm.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Group(stringResource(R.string.discord_card_group)) {
                NavRow(Icons.Link, stringResource(R.string.discord_line_1), stringResource(discordState.line1.labelRes)) {
                    val items = DiscordLineField.entries
                    ui.openChoice(ChoiceMenu(ui.string(R.string.discord_line_1), items.map { Choice(ui.string(it.labelRes), null, it == discordState.line1) }) { c.discord.setLine1(items[it]) })
                }
                Divider()
                NavRow(Icons.Link, stringResource(R.string.discord_line_2), stringResource(discordState.line2.labelRes)) {
                    val items = DiscordLineField.entries
                    ui.openChoice(ChoiceMenu(ui.string(R.string.discord_line_2), items.map { Choice(ui.string(it.labelRes), null, it == discordState.line2) }) { c.discord.setLine2(items[it]) })
                }
                Divider()
                Toggle(stringResource(R.string.discord_show_artwork), null, discordState.showArtwork) { c.discord.setShowArtwork(it) }
                Divider()
                NavRow(Icons.Link, stringResource(R.string.discord_badge), stringResource(discordState.badge.labelRes)) {
                    val items = DiscordBadge.entries
                    ui.openChoice(ChoiceMenu(ui.string(R.string.discord_badge), items.map { Choice(ui.string(it.labelRes), null, it == discordState.badge) }) { c.discord.setBadge(items[it]) })
                }
                Divider()
                NavRow(Icons.Link, stringResource(R.string.discord_line_3), stringResource(discordState.line3.labelRes)) {
                    val items = DiscordLineField.entries
                    ui.openChoice(ChoiceMenu(ui.string(R.string.discord_line_3), items.map { Choice(ui.string(it.labelRes), null, it == discordState.line3) }) { c.discord.setLine3(items[it]) })
                }
                Divider()
                Toggle(stringResource(R.string.discord_show_timestamps), null, discordState.showTimestamps) { c.discord.setShowTimestamps(it) }
                Divider()
                Toggle(stringResource(R.string.discord_link_line_1), stringResource(R.string.discord_link_line_1_detail), discordState.linkLine1) { c.discord.setLinkLine1(it) }
                Divider()
                Toggle(stringResource(R.string.discord_link_line_2), stringResource(R.string.discord_link_line_2_detail), discordState.linkLine2) { c.discord.setLinkLine2(it) }
                Divider()
                Toggle(stringResource(R.string.discord_link_artwork), stringResource(R.string.discord_link_artwork_detail), discordState.linkArtwork) { c.discord.setLinkArtwork(it) }
            }
            Group(stringResource(R.string.discord_buttons_group)) {
                Toggle(stringResource(R.string.discord_show_buttons), null, discordState.showButtons) { c.discord.setShowButtons(it) }
                Divider()
                NavRow(Icons.Link, stringResource(R.string.discord_first_button), stringResource(discordState.firstButton.labelRes)) {
                    val items = DiscordButton.entries
                    ui.openChoice(ChoiceMenu(ui.string(R.string.discord_first_button), items.map { Choice(ui.string(it.labelRes), if (it == DiscordButton.LISTEN_TOGETHER) ui.string(R.string.discord_listen_together_note) else null, it == discordState.firstButton) }) { c.discord.setFirstButton(items[it]) })
                }
                Divider()
                NavRow(Icons.Link, stringResource(R.string.discord_second_button), stringResource(discordState.secondButton.labelRes)) {
                    val items = DiscordButton.entries
                    ui.openChoice(ChoiceMenu(ui.string(R.string.discord_second_button), items.map { Choice(ui.string(it.labelRes), if (it == DiscordButton.LISTEN_TOGETHER) ui.string(R.string.discord_listen_together_note) else null, it == discordState.secondButton) }) { c.discord.setSecondButton(items[it]) })
                }
            }
    }
}
