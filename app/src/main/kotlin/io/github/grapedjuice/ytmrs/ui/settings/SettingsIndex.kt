package io.github.grapedjuice.ytmrs.ui.settings

import androidx.annotation.StringRes
import io.github.grapedjuice.ytmrs.BuildConfig
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AccountState
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.SettingsPage

/** One setting, for the search in Settings to find. */
internal class SettingEntry(
    /** The page to open for it. */
    val page: SettingsPage,
    /** What its row there is called, which is also how the page knows the row to ring. */
    @StringRes val title: Int,
    /** What else people may call it: lowercase words, in strings_settings_search.xml. */
    @StringRes val words: Int,
    /** The heading it is under, said after the page when its title alone does not say enough. */
    @StringRes val under: Int? = null,
    /** The page it is said to be on, when [page] is what its row opens. */
    val on: SettingsPage = page,
    /** The row to ring when its own is not there right now. */
    @StringRes val or: Int? = null,
    /** False while the phone or the account has no such setting. */
    val shown: (AppModel) -> Boolean = { true },
) {
    /** Whether this goes by the name of [section], which has a row of its own in the list. */
    fun isFor(section: SettingsSection): Boolean = section.group != null && page == section.page && title == section.title
}

private fun signedOut(model: AppModel) = model.account.state.value is AccountState.SignedOut

private fun severalChannels(model: AppModel) = ((model.account.state.value as? AccountState.SignedIn)?.channels?.size ?: 0) > 1

/** Aeri Link is not there on an Android that can't do it. */
internal fun hasLink(model: AppModel) = model.services.link.available

/** Discord is only in a build that has an app ID for it. */
internal fun hasDiscord(@Suppress("UNUSED_PARAMETER") model: AppModel) = BuildConfig.DISCORD_APP_ID != 0L

/** Android 13 and later, in a build with a language besides English. */
internal fun hasAppLanguage(@Suppress("UNUSED_PARAMETER") model: AppModel) = appLanguages().isNotEmpty()

/**
 * Every setting there is, in the order of the pages. A new row on a page of Settings goes in
 * here too (SettingsIndexTest reads the pages and says which one is missing), with its words in
 * strings_settings_search.xml.
 */
internal val settingEntries: List<SettingEntry> = listOf(
    // Account
    SettingEntry(SettingsPage.Account, R.string.sign_in, R.string.search_words_sign_in, shown = ::signedOut),
    SettingEntry(SettingsPage.Account, R.string.sign_in_phone_account, R.string.search_words_sign_in_phone_account, or = R.string.sign_in, shown = ::signedOut),
    SettingEntry(SettingsPage.Account, R.string.sign_out, R.string.search_words_sign_out, shown = { !signedOut(it) }),
    SettingEntry(SettingsPage.Account, R.string.grp_channels, R.string.search_words_grp_channels, shown = ::severalChannels),

    // Audio quality
    SettingEntry(SettingsPage.AudioQuality, R.string.audio_quality, R.string.search_words_audio_quality),
    SettingEntry(SettingsPage.AudioQuality, R.string.music_premium, R.string.search_words_music_premium, shown = { !signedOut(it) }),
    SettingEntry(SettingsPage.AudioQuality, R.string.audio_quality_mobile, R.string.search_words_audio_quality_mobile),
    SettingEntry(SettingsPage.AudioQuality, R.string.normalization, R.string.search_words_normalization),

    // Playback
    SettingEntry(SettingsPage.Playback, R.string.skip_silence, R.string.search_words_skip_silence),
    SettingEntry(SettingsPage.Playback, R.string.fade_when_pausing, R.string.search_words_fade_when_pausing),
    SettingEntry(SettingsPage.Playback, R.string.between_songs, R.string.search_words_between_songs),
    SettingEntry(SettingsPage.Playback, R.string.fade_length, R.string.search_words_fade_length, under = R.string.grp_between_songs, or = R.string.between_songs),
    SettingEntry(SettingsPage.Playback, R.string.fade_style, R.string.search_words_fade_style, under = R.string.grp_between_songs, or = R.string.between_songs),
    SettingEntry(SettingsPage.Playback, R.string.crossfade_skips, R.string.search_words_crossfade_skips, or = R.string.between_songs),
    SettingEntry(SettingsPage.Playback, R.string.gapless, R.string.search_words_gapless),
    SettingEntry(SettingsPage.Playback, R.string.skip_parts, R.string.search_words_skip_parts),
    SettingEntry(SettingsPage.Playback, R.string.pause_unplugged, R.string.search_words_pause_unplugged),
    SettingEntry(SettingsPage.Playback, R.string.resume_plugged, R.string.search_words_resume_plugged),
    SettingEntry(SettingsPage.Playback, R.string.autoplay, R.string.search_words_autoplay),
    SettingEntry(SettingsPage.Playback, R.string.pick_up_queue, R.string.search_words_pick_up_queue),
    SettingEntry(SettingsPage.Playback, R.string.resume_on_open, R.string.search_words_resume_on_open),
    SettingEntry(SettingsPage.Playback, R.string.stop_when_closed, R.string.search_words_stop_when_closed),
    SettingEntry(SettingsPage.Playback, R.string.skip_on_dislike, R.string.search_words_skip_on_dislike),
    SettingEntry(SettingsPage.Playback, R.string.shuffle_unplayed_albums, R.string.search_words_shuffle_unplayed_albums),
    SettingEntry(SettingsPage.Playback, R.string.smart_shuffle, R.string.search_words_smart_shuffle),
    SettingEntry(SettingsPage.Playback, R.string.cover_seek, R.string.search_words_cover_seek),
    SettingEntry(SettingsPage.Playback, R.string.notification_buttons, R.string.search_words_notification_buttons),
    SettingEntry(SettingsPage.Playback, R.string.played_songs, R.string.search_words_played_songs),
    SettingEntry(SettingsPage.Playback, R.string.played_songs_space, R.string.search_words_played_songs_space),

    // Sources
    SettingEntry(SettingsPage.Sources, R.string.sources, R.string.search_words_sources),
    SettingEntry(SettingsPage.Sources, R.string.sources_add, R.string.search_words_sources_add),
    SettingEntry(SettingsPage.Sources, R.string.sources_download, R.string.search_words_sources_download),
    SettingEntry(SettingsPage.Sources, R.string.sources_mobile, R.string.search_words_sources_mobile),

    // Equalizer
    SettingEntry(SettingsPage.Equalizer, R.string.equalizer, R.string.search_words_equalizer),
    SettingEntry(SettingsPage.Equalizer, R.string.eq_preset, R.string.search_words_eq_preset),
    SettingEntry(SettingsPage.Equalizer, R.string.prevent_clipping, R.string.search_words_prevent_clipping),
    SettingEntry(SettingsPage.Equalizer, R.string.save_preset, R.string.search_words_save_preset),
    SettingEntry(SettingsPage.Equalizer, R.string.paste_preset, R.string.search_words_paste_preset),
    SettingEntry(SettingsPage.Equalizer, R.string.keep_for_output, R.string.search_words_keep_for_output, or = R.string.equalizer),
    SettingEntry(SettingsPage.Headphones, R.string.headphone_presets, R.string.search_words_headphone_presets, on = SettingsPage.Equalizer),
    SettingEntry(SettingsPage.Equalizer, R.string.night, R.string.search_words_night),
    SettingEntry(SettingsPage.Equalizer, R.string.crossfeed, R.string.search_words_crossfeed),
    SettingEntry(SettingsPage.Equalizer, R.string.mono_audio, R.string.search_words_mono_audio),
    SettingEntry(SettingsPage.Equalizer, R.string.balance, R.string.search_words_balance),

    // Speed and effects
    SettingEntry(SettingsPage.Speed, R.string.speed_and_effects, R.string.search_words_speed_and_effects),
    SettingEntry(SettingsPage.Speed, R.string.speed, R.string.search_words_speed),
    SettingEntry(SettingsPage.Speed, R.string.transpose, R.string.search_words_transpose),
    SettingEntry(SettingsPage.Speed, R.string.keep_pitch, R.string.search_words_keep_pitch),
    SettingEntry(SettingsPage.Speed, R.string.reverb, R.string.search_words_reverb),
    SettingEntry(SettingsPage.SongSounds, R.string.remembered_songs, R.string.search_words_remembered_songs, on = SettingsPage.Speed),

    // Lyrics
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_text_size, R.string.search_words_lyrics_text_size),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_weight, R.string.search_words_lyrics_weight),
    SettingEntry(SettingsPage.Lyrics, R.string.alignment_label, R.string.search_words_alignment_label),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_spacing, R.string.search_words_lyrics_spacing),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_motion, R.string.search_words_lyrics_motion),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_dim_far, R.string.search_words_lyrics_dim_far),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_hide_controls, R.string.search_words_lyrics_hide_controls),
    SettingEntry(SettingsPage.Lyrics, R.string.word_sync, R.string.search_words_word_sync),
    SettingEntry(SettingsPage.Lyrics, R.string.global_timing_offset, R.string.search_words_global_timing_offset),
    SettingEntry(SettingsPage.Lyrics, R.string.keep_screen_on, R.string.search_words_keep_screen_on),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_np_line, R.string.search_words_lyrics_np_line),
    SettingEntry(SettingsPage.Lyrics, R.string.translation, R.string.search_words_translation),
    SettingEntry(SettingsPage.Lyrics, R.string.translate_into, R.string.search_words_translate_into),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_fallback_lang, R.string.search_words_lyrics_fallback_lang),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_leave_langs, R.string.search_words_lyrics_leave_langs),
    SettingEntry(SettingsPage.Lyrics, R.string.romanization, R.string.search_words_romanization),
    SettingEntry(SettingsPage.Lyrics, R.string.lyrics_romanized_only, R.string.search_words_lyrics_romanized_only),
    SettingEntry(SettingsPage.LyricsSources, R.string.lyrics_sources, R.string.search_words_lyrics_sources, on = SettingsPage.Lyrics),

    // Home sections, and what is hidden
    SettingEntry(SettingsPage.HomeSections, R.string.home_sections, R.string.search_words_home_sections),
    SettingEntry(SettingsPage.HomeSections, R.string.sections_reset, R.string.search_words_sections_reset),
    SettingEntry(SettingsPage.Hidden, R.string.set_hidden, R.string.search_words_set_hidden),

    // Filters and language
    SettingEntry(SettingsPage.Content, R.string.hide_explicit, R.string.search_words_hide_explicit),
    SettingEntry(SettingsPage.Content, R.string.restricted_mode, R.string.search_words_restricted_mode),
    SettingEntry(SettingsPage.Content, R.string.play_songs, R.string.search_words_play_songs),
    SettingEntry(SettingsPage.Content, R.string.hide_videos, R.string.search_words_hide_videos),
    SettingEntry(SettingsPage.Content, R.string.hide_shorts, R.string.search_words_hide_shorts),
    SettingEntry(SettingsPage.Content, R.string.dim_disliked, R.string.search_words_dim_disliked),
    SettingEntry(SettingsPage.Content, R.string.show_podcasts, R.string.search_words_show_podcasts),
    SettingEntry(SettingsPage.Content, R.string.tell_releases, R.string.search_words_tell_releases),
    SettingEntry(SettingsPage.Content, R.string.found_lately, R.string.search_words_found_lately, or = R.string.tell_releases),
    SettingEntry(SettingsPage.Content, R.string.app_language, R.string.search_words_app_language, shown = ::hasAppLanguage),
    SettingEntry(SettingsPage.Content, R.string.content_language, R.string.search_words_content_language),
    SettingEntry(SettingsPage.Content, R.string.content_country, R.string.search_words_content_country),
    SettingEntry(SettingsPage.Content, R.string.youtube_links, R.string.search_words_youtube_links),

    // Theme
    SettingEntry(SettingsPage.Theme, R.string.set_theme, R.string.search_words_set_theme),
    SettingEntry(SettingsPage.Theme, R.string.look_mode, R.string.search_words_look_mode, or = R.string.grp_look),
    SettingEntry(SettingsPage.Theme, R.string.color_source, R.string.search_words_color_source),
    SettingEntry(SettingsPage.Theme, R.string.color_wallpaper, R.string.search_words_color_wallpaper, under = R.string.color_source, or = R.string.color_source),
    SettingEntry(SettingsPage.Theme, R.string.color_cover, R.string.search_words_color_cover, under = R.string.color_source),
    SettingEntry(SettingsPage.Theme, R.string.color_fixed, R.string.search_words_color_fixed, under = R.string.color_source),
    SettingEntry(SettingsPage.CommunityThemes, R.string.community_themes, R.string.search_words_community_themes, on = SettingsPage.Theme),
    SettingEntry(SettingsPage.Theme, R.string.corner_size, R.string.search_words_corner_size),
    SettingEntry(SettingsPage.Theme, R.string.text_size, R.string.search_words_text_size),
    SettingEntry(SettingsPage.Theme, R.string.grp_background, R.string.search_words_grp_background),
    SettingEntry(SettingsPage.Theme, R.string.theme_motion, R.string.search_words_theme_motion),
    SettingEntry(SettingsPage.Theme, R.string.dim_bright, R.string.search_words_dim_bright),
    SettingEntry(SettingsPage.Theme, R.string.hide_covers, R.string.search_words_hide_covers),
    SettingEntry(SettingsPage.Theme, R.string.player_cover, R.string.search_words_player_cover),
    SettingEntry(SettingsPage.Theme, R.string.animated_covers, R.string.search_words_animated_covers),
    SettingEntry(SettingsPage.Theme, R.string.clips_on_wifi, R.string.search_words_clips_on_wifi, under = R.string.animated_covers, or = R.string.animated_covers),

    // Motion
    SettingEntry(SettingsPage.Motion, R.string.animation_speed, R.string.search_words_animation_speed),
    SettingEntry(SettingsPage.Motion, R.string.reduce_motion, R.string.search_words_reduce_motion),
    SettingEntry(SettingsPage.Motion, R.string.effects, R.string.search_words_effects),

    // The computer, and scrobbling
    SettingEntry(SettingsPage.Connections, R.string.lastfm, R.string.search_words_lastfm),
    SettingEntry(SettingsPage.Connections, R.string.listenbrainz, R.string.search_words_listenbrainz),
    SettingEntry(SettingsPage.Discord, R.string.discord_rich_presence, R.string.search_words_discord_rich_presence, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_show_when_paused, R.string.search_words_discord_show_when_paused, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_hide_details, R.string.search_words_discord_hide_details, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_reset, R.string.search_words_discord_reset, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_status_text, R.string.search_words_discord_status_text, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_app_name, R.string.search_words_discord_app_name, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_line_1, R.string.search_words_discord_card, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_line_2, R.string.search_words_discord_card, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_show_artwork, R.string.search_words_discord_show_artwork, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_badge, R.string.search_words_discord_badge, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_line_3, R.string.search_words_discord_card, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_show_timestamps, R.string.search_words_discord_show_timestamps, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_link_line_1, R.string.search_words_discord_link, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_link_line_2, R.string.search_words_discord_link, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_link_artwork, R.string.search_words_discord_link, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_show_buttons, R.string.search_words_discord_show_buttons, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_first_button, R.string.search_words_discord_button, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Discord, R.string.discord_second_button, R.string.search_words_discord_button, shown = ::hasDiscord),
    SettingEntry(SettingsPage.Computer, R.string.link_page, R.string.search_words_link_page, shown = ::hasLink),
    SettingEntry(SettingsPage.Computer, R.string.link_pair, R.string.search_words_link_pair, shown = ::hasLink),
    SettingEntry(SettingsPage.Computer, R.string.find_share_settings, R.string.search_words_find_share_settings, or = R.string.link_pair, shown = ::hasLink),
    SettingEntry(SettingsPage.Computer, R.string.find_share_sources, R.string.search_words_find_share_sources, or = R.string.link_pair, shown = ::hasLink),
    SettingEntry(SettingsPage.Computer, R.string.find_share_plays, R.string.search_words_find_share_plays, or = R.string.link_pair, shown = ::hasLink),

    // Storage
    SettingEntry(SettingsPage.Storage, R.string.downloads_storage, R.string.search_words_downloads_storage),
    SettingEntry(SettingsPage.Storage, R.string.download_wifi_only, R.string.search_words_download_wifi_only),
    SettingEntry(SettingsPage.Storage, R.string.download_format, R.string.search_words_download_format),
    SettingEntry(SettingsPage.Storage, R.string.download_quality, R.string.search_words_download_quality),
    SettingEntry(SettingsPage.Storage, R.string.download_liked, R.string.search_words_download_liked),
    SettingEntry(SettingsPage.Storage, R.string.smart_downloads, R.string.search_words_smart_downloads),
    SettingEntry(SettingsPage.Storage, R.string.smart_downloads_count, R.string.search_words_smart_downloads_count, or = R.string.smart_downloads),
    SettingEntry(SettingsPage.Storage, R.string.download_files, R.string.search_words_download_files),
    SettingEntry(SettingsPage.Storage, R.string.image_cache, R.string.search_words_image_cache, under = R.string.grp_cache),
    SettingEntry(SettingsPage.Storage, R.string.lyrics_cache, R.string.search_words_lyrics_cache, under = R.string.grp_cache),

    // History and stats, and backups
    SettingEntry(SettingsPage.History, R.string.keep_history, R.string.search_words_keep_history),
    SettingEntry(SettingsPage.History, R.string.stats, R.string.search_words_stats),
    SettingEntry(SettingsPage.History, R.string.history_data, R.string.search_words_history_data),
    SettingEntry(SettingsPage.Backup, R.string.backup_save, R.string.search_words_backup_save),
    SettingEntry(SettingsPage.Backup, R.string.backup_sign_ins, R.string.search_words_backup_sign_ins, or = R.string.backup_save),
    SettingEntry(SettingsPage.Backup, R.string.backup_restore, R.string.search_words_backup_restore),
    SettingEntry(SettingsPage.Backup, R.string.backup_undo, R.string.search_words_backup_undo, or = R.string.backup_restore),
    SettingEntry(SettingsPage.Backup, R.string.backup_auto, R.string.search_words_backup_auto),
    SettingEntry(SettingsPage.Backup, R.string.backup_now, R.string.search_words_backup_now, or = R.string.backup_auto),
    SettingEntry(SettingsPage.Backup, R.string.backup_change_folder, R.string.search_words_backup_change_folder, or = R.string.backup_auto),

    // Updates
    SettingEntry(SettingsPage.Updates, R.string.check_for_updates, R.string.search_words_check_for_updates),
    SettingEntry(SettingsPage.Updates, R.string.automatic_updates, R.string.search_words_automatic_updates),
    SettingEntry(SettingsPage.Updates, R.string.update_wifi_only, R.string.search_words_update_wifi_only),
    SettingEntry(SettingsPage.Updates, R.string.update_channel, R.string.search_words_update_channel),

    // About
    SettingEntry(SettingsPage.About, R.string.version, R.string.search_words_version),
    SettingEntry(SettingsPage.About, R.string.license, R.string.search_words_license),
    SettingEntry(SettingsPage.Licenses, R.string.licenses, R.string.search_words_licenses),
    SettingEntry(SettingsPage.About, R.string.source_code, R.string.search_words_source_code),
    SettingEntry(SettingsPage.About, R.string.steps_again, R.string.search_words_steps_again),
    SettingEntry(SettingsPage.About, R.string.logs_share, R.string.search_words_logs_share),
    SettingEntry(SettingsPage.About, R.string.logs_save, R.string.search_words_logs_save),
)
