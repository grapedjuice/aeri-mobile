package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.OwnList
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.R as PlayerR

/**
 * What "Playing from" names. A list of Aeri's own is named in the language of now, not in the one
 * the queue was started in, which its saved name is in.
 */
@Composable
internal fun sourceName(source: PlaySource): String = when (source.own) {
    null -> source.name
    OwnList.Liked -> stringResource(R.string.liked_songs)
    OwnList.Downloads -> stringResource(R.string.shortcut_downloads)
    OwnList.Downloaded -> stringResource(R.string.lib_downloaded)
    OwnList.Uploads -> stringResource(R.string.lib_uploads)
    OwnList.History -> stringResource(R.string.history)
    OwnList.Recent -> stringResource(PlayerR.string.car_recent)
    OwnList.SpeedDial -> stringResource(R.string.speed_dial)
    OwnList.TopSongs -> stringResource(R.string.stats_top_songs)
    OwnList.TopSongsWeek -> stringResource(R.string.top_songs_week)
    OwnList.Charts -> stringResource(R.string.charts)
    OwnList.Forgotten -> stringResource(R.string.forgotten_favorites)
    OwnList.Recap -> source.year?.let { stringResource(R.string.recap_playlist, it) } ?: source.name
}
