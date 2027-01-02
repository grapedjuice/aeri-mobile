package io.github.grapedjuice.ytmrs.ui

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.LyricsActivity
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.ui.glass.GlassOver
import io.github.grapedjuice.ytmrs.ui.glass.glassSource
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.rememberGlassLayer
import io.github.grapedjuice.ytmrs.ui.np.NowPlayingBackdrop
import io.github.grapedjuice.ytmrs.ui.np.PDim
import io.github.grapedjuice.ytmrs.ui.np.PText
import io.github.grapedjuice.ytmrs.ui.np.PlayerGeometry

/** Opens the lyrics in full screen, with the phone on its side. */
internal fun openLyricsSideways(context: Context) {
    val fade = ActivityOptions.makeCustomAnimation(context, android.R.anim.fade_in, android.R.anim.fade_out)
    context.startActivity(Intent(context, LyricsActivity::class.java), fade.toBundle())
}

/**
 * The lyrics with the phone on its side: the cover, the song's name and the player's buttons on
 * the left, the lines beside them. The buttons and the way out go after a while without a touch,
 * as on the Lyrics screen, and the cover and the names glide to the middle. [onClose] turns the phone upright again.
 */
@Composable
internal fun LyricsLandscape(model: AppModel, player: PlayerController, state: PlayerState, onClose: () -> Unit) {
    val ui = rememberUi(model, player)
    // The seek bar and the lookup of lyrics go by the Lyrics screen being up, and here it is.
    LaunchedEffect(ui) {
        ui.np.snapTo(1f)
        ui.lyr.snapTo(1f)
    }
    val queue by player.queue.collectAsState()
    val song = rememberSongLyrics(ui, queue)
    // The activity stays as the phone's settings change, and each change gives it white icons again: they are set anew after it.
    key(LocalConfiguration.current) { SystemBarIcons(Ytm.light) }
    CompositionLocalProvider(LocalUi provides ui) {
        Box(Modifier.fillMaxSize()) {
            // What the buttons show in the look that has them of glass: the background alone.
            val under = rememberGlassLayer()
            // And what a sheet shows of the page.
            val page = rememberGlassLayer()
            Box(Modifier.fillMaxSize().glassSource(page)) {
                NowPlayingBackdrop(Ytm.theme, moving = state.isPlaying, modifier = Modifier.glassSource(under))
                GlassOver(under) {
                    LyricsBeside(ui, state, queue, song, shown = true) {
                        // As large as the other circles of glass.
                        LyricsIcon(LyricsIcons.Shrink, stringResource(R.string.lyrics_upright), if (isGlass()) 40.dp else 44.dp, onClick = onClose)
                    }
                }
            }
            GlassOver(page) {
                LyricsSheets(ui, state)
                ToastHost(ui, 12.dp)
            }
            LookVeil(Ytm.theme)
        }
    }
}

/** The room at both sides of [LyricsBeside], between its halves, and how wide it gets. */
private val EDGE = 20.dp
private val BETWEEN = 20.dp
private val WIDEST_LYRICS = 1100.dp

/** Clear of the camera and the phone's bars, whichever side they are on now. */
private val clear: WindowInsets
    @Composable get() = WindowInsets.displayCutout.union(WindowInsets.systemBars)

/** The half of [LyricsBeside] with the cover, for what is laid over that and leaves the lines to be seen. */
@Composable
internal fun Modifier.overLyricsCover(): Modifier = overLyricsHalf(Alignment.Start)

/** The other half, with the lines, for what is to leave the buttons under the cover free. */
@Composable
internal fun Modifier.overLyricsLines(): Modifier = fillMaxWidth().wrapContentWidth().overLyricsHalf(Alignment.End)

@Composable
private fun Modifier.overLyricsHalf(side: Alignment.Horizontal): Modifier =
    windowInsetsPadding(clear.only(WindowInsetsSides.Horizontal)).widthIn(max = WIDEST_LYRICS).fillMaxWidth().padding(horizontal = EDGE)
        .wrapContentWidth(side).width(lyricsBesideWidth())

/** How wide the lines of [LyricsBeside] are, to have them laid out before it opens. */
@Composable
internal fun lyricsBesideWidth(): Dp {
    val direction = LocalLayoutDirection.current
    val sides = clear.asPaddingValues().let { it.calculateLeftPadding(direction) + it.calculateRightPadding(direction) }
    return ((windowWidth() - sides).coerceAtMost(WIDEST_LYRICS) - EDGE * 2 - BETWEEN) / 2
}

/**
 * [LyricsLandscape] without its background, also what Now Playing fades over to with the phone on its side. There the
 * cover is the player's own, which flies to its place here: that is kept in [geo], and none is drawn. [wayOut] is the
 * button in the corner; the one for the options is across the cover from it. With what was [kept] upright lines can be
 * picked here too, and the bar for them is in the place of the buttons. Nothing in it goes on while it isn't [shown].
 */
@Composable
internal fun LyricsBeside(ui: Ui, state: PlayerState, queue: QueueView, song: SongLyrics?, shown: Boolean, geo: PlayerGeometry? = null, kept: LyricsKept? = null, wayOut: @Composable () -> Unit) {
    val options = song?.shown ?: LyricsOptions()
    val lyrics = song?.lyrics
    val sync = lyrics?.let { LyricsTiming.shownSync(it, options.wordSync) } ?: LyricsSync.None
    val playing = state.isPlaying && shown
    val clock = lyricsClock(state, playing && sync != LyricsSync.None, ui.player::positionMs)
    val follow = remember(song?.track?.id, lyrics?.provider) { Follow() }
    val picking = kept?.picking
    val texts = remember(lyrics) { lyrics?.lines?.map { shownText(it) }.orEmpty() }
    LaunchedEffect(shown) { if (!shown) picking?.clear() }
    KeepScreenOn(shown && options.keepScreenOn)
    var touches by remember { mutableIntStateOf(0) }
    HidingBars(ui.lyricsBars, stay = !options.hideControls || !playing || sync == LyricsSync.None || picking?.on == true || ui.sheet != Sheet.None, touches = touches)
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(Modifier.fillMaxSize().onPlaced { root = it }.tapsBringBack({ ui.lyricsBars.targetValue < 0.5f }) { touches++ }) {
        Row(
            Modifier.align(Alignment.Center).windowInsetsPadding(clear).widthIn(max = WIDEST_LYRICS).fillMaxSize().padding(horizontal = EDGE),
            horizontalArrangement = Arrangement.spacedBy(BETWEEN),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val side = Modifier.weight(1f).fillMaxHeight()
            Box(side) {
                CoverSide(ui, state, queue.current?.item?.toTrack(), Modifier.fillMaxSize(), geo, { root }) {
                    if (picking?.on == true && song != null) PickBar(ui, picking, song.track, texts) else LyricsBottomBar(ui, state)
                }
                Box(Modifier.align(Alignment.TopEnd).padding(top = 10.dp).graphicsLayer { alpha = ui.lyricsBars.value }) {
                    LyricsIcon(Icons.Sliders, stringResource(R.string.lyrics_options), if (isGlass()) 40.dp else 44.dp, enabled = song != null) { ui.show(Sheet.LyricsOptions) }
                }
            }
            LyricsPane(
                song, sync, options, clock, playing, state.jumps, sheetOpen = false,
                follow = follow, seekTo = ui.player::seekTo, modifier = side.wider(MARK), margin = MARK, picking = picking, texts = texts,
                onFull = { ui.toast(ui.string(R.string.lyrics_pick_full, LyricsShare.MOST_LINES)) }, onSearch = { if (song != null) ui.openLyricsSearch(song.track) }, place = kept?.place,
            )
        }
        Box(
            Modifier.align(Alignment.TopStart).windowInsetsPadding(clear).padding(start = 12.dp, top = 10.dp)
                .graphicsLayer { alpha = ui.lyricsBars.value },
        ) { wayOut() }
    }
}

/** How far what a picked line is marked with goes past it, and so the lines' part past its place on both sides: there it isn't cut off. */
private val MARK = 10.dp

/** As wide as there is room, and [by] more on both sides. */
private fun Modifier.wider(by: Dp): Modifier = layout { measurable, constraints ->
    val more = by.roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = more * 2))
    layout(placeable.width - more * 2, placeable.height) { placeable.place(-more, 0) }
}

/** The names and the buttons under the cover, with large text too. */
private val UNDER_COVER = 132.dp

/**
 * The cover as large as the height lets it be, with the song's names and the player's buttons ([bar]) under it.
 * While the buttons are hidden the cover and the names are in the middle without them: half the buttons'
 * height further down. With a [geo] the cover is the player's, and only its place in [root] is kept there.
 */
@Composable
private fun CoverSide(ui: Ui, state: PlayerState, track: Track?, modifier: Modifier, geo: PlayerGeometry?, root: () -> LayoutCoordinates?, bar: @Composable () -> Unit) {
    val motion = LocalMotion.current
    // Off as the buttons start to go and back as they start to come. With no movement it is one jump, made while they can't be seen.
    val alone by remember(ui, motion.still) { derivedStateOf { if (motion.still) ui.lyricsBars.value == 0f else ui.lyricsBars.targetValue < 0.5f } }
    // Springs that don't bounce, so one that is turned round half way keeps its speed: slow down, quick up.
    val down = animateFloatAsState(if (alone) 1f else 0f, motion.spring(if (alone) 50f else 220f, 1f, 0.002f), label = "coverDown")
    var buttons by remember { mutableIntStateOf(0) }
    if (geo != null) SideEffect { geo.lyricsDown = { buttons / 2f * down.value } }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val edge = if (maxHeight < 440.dp) 12.dp else 28.dp
        val side = minOf(maxWidth, maxHeight - UNDER_COVER - edge * 2).coerceAtLeast(80.dp)
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.graphicsLayer { translationY = buttons / 2f * down.value }, horizontalAlignment = Alignment.CenterHorizontally) {
                if (geo == null) {
                    Cover(track?.thumbs.orEmpty(), side, Modifier.size(side), Ytm.corners.cover(10))
                } else {
                    // Where it is without its glide, which the flying cover adds by itself.
                    Spacer(
                        Modifier.size(side).onGloballyPositioned { slot ->
                            root()?.let { r -> if (r.isAttached) geo.lyricsCover = r.localBoundingBoxOf(slot, clipBounds = false).translate(0f, -geo.lyricsDown()) }
                        },
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(state.title.orEmpty(), color = PText, style = tight(16.sp, FontWeight.ExtraBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(state.artist.orEmpty(), color = PDim, style = tight(13.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.onSizeChanged { buttons = it.height }.graphicsLayer { alpha = ui.lyricsBars.value }) { bar() }
        }
    }
}
