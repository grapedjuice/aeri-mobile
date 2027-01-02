package io.github.grapedjuice.ytmrs.ui.settings

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AccentChoice
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.CoverColors
import io.github.grapedjuice.ytmrs.ui.FixedAccents
import io.github.grapedjuice.ytmrs.ui.LocalHideCovers
import io.github.grapedjuice.ytmrs.ui.LocalLook
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Look
import io.github.grapedjuice.ytmrs.ui.LookBackground
import io.github.grapedjuice.ytmrs.ui.LookMode
import io.github.grapedjuice.ytmrs.ui.LookPrefs
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.ThemeSpec
import io.github.grapedjuice.ytmrs.ui.Tokens
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.drawPageFade
import io.github.grapedjuice.ytmrs.ui.drawPageStill
import io.github.grapedjuice.ytmrs.ui.icon
import io.github.grapedjuice.ytmrs.ui.material.withWallpaper
import io.github.grapedjuice.ytmrs.ui.minTouchTarget
import io.github.grapedjuice.ytmrs.ui.rememberPageBlur
import io.github.grapedjuice.ytmrs.ui.opaque
import io.github.grapedjuice.ytmrs.ui.rememberCoverColors
import io.github.grapedjuice.ytmrs.ui.specOf
import io.github.grapedjuice.ytmrs.ui.tight
import kotlin.math.roundToInt

internal val PaletteIcon = icon(
    "palette",
    "M12 22a10 10 0 1 1 10-11 5 5 0 0 1-5 5h-2.2a1.75 1.75 0 0 0-1.4 2.8l.3 .4a1.75 1.75 0 0 1-1.7 2.8z",
    "M13.5 6.5h.01", "M17.5 10.5h.01", "M6.5 12.5h.01", "M8.5 7.5h.01",
)

/** Settings › Theme. */
internal val themeSection = SettingsSection(
    page = SettingsPage.Theme,
    group = R.string.grp_look,
    icon = PaletteIcon,
    title = R.string.set_theme,
    detail = { model -> model.look.look.collectAsState().value?.let { stringResource(it.style.title) }.orEmpty() },
    words = R.string.search_words_page_set_theme,
) { ThemePage(it) }

/** The three looks, each drawn small, then light or dark, where the accent comes from, the way to the community themes, and what goes on top of any look. */
@Composable
private fun ThemePage(model: AppModel) {
    val ui = LocalUi.current
    val prefs = model.look
    val look = LocalLook.current
    Column {
        Group(stringResource(R.string.grp_look)) {
            // Not the one in use again: that would only take away the accent and background picked for it.
            Looks(look) { if (it != look.style) prefs.use(it) }
            // Before Android 12 there are no colors of the phone's to match.
            val old = look.style == LookStyle.Material && Build.VERSION.SDK_INT < Build.VERSION_CODES.S
            Text(
                stringResource(if (old) R.string.look_material_detail_old else look.style.detail), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.4.em, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            )
        }
        Group(stringResource(R.string.grp_colors)) {
            // Aeri is always black.
            if (look.style != LookStyle.Aeri) {
                Opt(stringResource(R.string.look_mode), stringResource(R.string.look_mode_detail)) {
                    Segmented(
                        listOf(R.string.look_mode_system, R.string.look_mode_light, R.string.look_mode_dark, R.string.look_mode_black).map { stringResource(it) },
                        look.mode.ordinal,
                    ) { prefs.setMode(LookMode.entries[it]) }
                }
                Divider()
            }
            ColorSource(look, prefs)
        }
        Group(stringResource(R.string.grp_themes)) {
            NavRow(PaletteIcon, stringResource(R.string.community_themes), stringResource(R.string.coming_soon)) { ui.go(Route.Settings(SettingsPage.CommunityThemes)) }
        }
        AppearanceGroups(model)
    }
}

/** The look's own accent, the playing cover's (once, where that is the look's own), or one of six for everything. */
@Composable
private fun ColorSource(look: Look, prefs: LookPrefs) {
    val wallpaper = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val ownIsCover = look.style != LookStyle.Material || !wallpaper
    val detail = if (look.style == LookStyle.Material && !wallpaper) R.string.color_source_no_wallpaper else R.string.color_source_detail
    Opt(stringResource(R.string.color_source), stringResource(detail)) {}
    if (!ownIsCover) {
        Radio(stringResource(R.string.color_wallpaper), stringResource(R.string.color_wallpaper_detail), look.accent == null, enabled = true) { prefs.setAccent(null) }
    }
    Radio(stringResource(R.string.color_cover), stringResource(R.string.color_cover_detail), look.accent == AccentChoice.Cover || (look.accent == null && ownIsCover), enabled = true) {
        prefs.setAccent(if (ownIsCover) null else AccentChoice.Cover)
    }
    val fixed = (look.accent as? AccentChoice.Fixed)?.rgb
    Radio(stringResource(R.string.color_fixed), stringResource(R.string.color_fixed_detail), fixed != null, enabled = true) {
        if (fixed == null) prefs.setAccent(AccentChoice.Fixed(FixedAccents.first()))
    }
    val ui = LocalUi.current
    Row(
        Modifier.fillMaxWidth().padding(start = 46.dp, end = 12.dp, top = 2.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FixedAccents.forEachIndexed { i, rgb ->
            val on = rgb == fixed
            val label = stringResource(AccentNames[i])
            Box(
                Modifier.weight(1f).height(36.dp).semantics { contentDescription = label }
                    .selectable(on, interactionSource = null, indication = null, role = Role.RadioButton) { prefs.setAccent(AccentChoice.Fixed(rgb)) },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(if (on) 26.dp else 32.dp).background(opaque(rgb), CircleShape))
                if (on) Box(Modifier.size(36.dp).border(2.dp, Ytm.text, CircleShape))
            }
        }
        val customOn = fixed != null && fixed !in FixedAccents
        val customLabel = stringResource(R.string.accent_custom)
        Box(
            Modifier.weight(1f).height(36.dp).semantics { contentDescription = customLabel }
                .selectable(customOn, interactionSource = null, indication = null, role = Role.RadioButton) {
                    ui.openCustomColor(fixed ?: FixedAccents.first()) { rgb -> prefs.setAccent(AccentChoice.Fixed(rgb)) }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (customOn) {
                Box(Modifier.size(26.dp).background(opaque(fixed), CircleShape))
                Box(Modifier.size(36.dp).border(2.dp, Ytm.text, CircleShape))
            } else {
                Box(
                    Modifier.size(32.dp).border(1.5.dp, Ytm.dim, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    val iconColor = Ytm.dim
                    Canvas(Modifier.size(16.dp)) {
                        val s = size.width / 24f
                        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 2.25f * s,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            join = androidx.compose.ui.graphics.StrokeJoin.Round,
                        )
                        val paths = listOf(
                            "m12 9-8.414 8.414A2 2 0 0 0 3 18.828v1.344a2 2 0 0 1-.586 1.414A2 2 0 0 1 3.828 21h1.344a2 2 0 0 0 1.414-.586L15 12",
                            "m18 9 .4.4a1 1 0 1 1-3 3l-3.8-3.8a1 1 0 1 1 3-3l.4.4 3.4-3.4a1 1 0 1 1 3 3z",
                            "m2 22 .414-.414",
                        )
                        val matrix = androidx.compose.ui.graphics.Matrix().apply { scale(s, s) }
                        paths.forEach { d ->
                            val path = androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toPath()
                            path.transform(matrix)
                            drawPath(path, iconColor, style = stroke)
                        }
                    }
                }
            }
        }
    }
}

private val AccentNames = listOf(R.string.accent_red, R.string.accent_orange, R.string.accent_green, R.string.accent_blue, R.string.accent_purple, R.string.accent_pink)

@Composable
internal fun CustomAccentSheetContent(initialRgb: Int, onDismiss: () -> Unit, onApply: (Int) -> Unit) {
    val hsv = remember(initialRgb) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(initialRgb or (0xFF shl 24), it) }
    }
    var hue by remember(initialRgb) { androidx.compose.runtime.mutableFloatStateOf(hsv[0]) }
    var sat by remember(initialRgb) { androidx.compose.runtime.mutableFloatStateOf(hsv[1]) }
    var value by remember(initialRgb) { androidx.compose.runtime.mutableFloatStateOf(hsv[2]) }
    val currentRgb = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)) and 0xFFFFFF
    var hexText by remember(initialRgb) { mutableStateOf("%06X".format(currentRgb)) }
    val hexValid = hexText.length == 6
    fun syncHex() {
        hexText = "%06X".format(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)) and 0xFFFFFF)
    }
    val hueLabel = stringResource(R.string.hue)
    val satBriLabel = "${stringResource(R.string.saturation)} / ${stringResource(R.string.brightness)}"

    Column(
        Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = io.github.grapedjuice.ytmrs.ui.sheetBottom() + 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
            Text(stringResource(R.string.custom_color), color = Ytm.text, style = tight(18.sp, FontWeight.SemiBold))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(40.dp).background(opaque(currentRgb), CircleShape).border(1.dp, Ytm.dim, CircleShape))
                androidx.compose.material3.OutlinedTextField(
                    value = hexText,
                    onValueChange = { raw ->
                        val stripped = raw.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
                        val clean = stripped.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
                        val trimmed = if (clean.length > 6) clean.takeLast(6) else clean
                        hexText = trimmed
                        if (trimmed.length == 6) {
                            val parsed = trimmed.toIntOrNull(16)
                            if (parsed != null) {
                                val arr = FloatArray(3)
                                android.graphics.Color.colorToHSV(parsed or (0xFF shl 24), arr)
                                hue = arr[0]
                                sat = arr[1]
                                value = arr[2]
                            }
                        }
                    },
                    label = { Text(stringResource(R.string.hex_color)) },
                    prefix = { Text("#") },
                    isError = !hexValid,
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            // 2D Saturation / Brightness square
            val hueColor = Color.hsv(hue, 1f, 1f)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .semantics {
                        contentDescription = satBriLabel
                        stateDescription = "${(sat * 100).toInt()}%, ${(value * 100).toInt()}%"
                        setProgress { target ->
                            value = target.coerceIn(0f, 1f)
                            syncHex()
                            true
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { pos ->
                            sat = (pos.x / size.width).coerceIn(0f, 1f)
                            value = (1f - pos.y / size.height).coerceIn(0f, 1f)
                            syncHex()
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { pos ->
                                sat = (pos.x / size.width).coerceIn(0f, 1f)
                                value = (1f - pos.y / size.height).coerceIn(0f, 1f)
                                syncHex()
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                sat = (change.position.x / size.width).coerceIn(0f, 1f)
                                value = (1f - change.position.y / size.height).coerceIn(0f, 1f)
                                syncHex()
                            },
                        )
                    },
            ) {
                Canvas(Modifier.matchParentSize()) {
                    drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.White, hueColor)))
                    drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                    val r = 11.dp.toPx()
                    val cx = (sat * size.width).coerceIn(r, (size.width - r).coerceAtLeast(r))
                    val cy = ((1f - value) * size.height).coerceIn(r, (size.height - r).coerceAtLeast(r))
                    val center = androidx.compose.ui.geometry.Offset(cx, cy)
                    drawCircle(Color.Black.copy(alpha = 0.55f), radius = r, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                    drawCircle(Color.White, radius = 9.5.dp.toPx(), center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    drawCircle(opaque(currentRgb), radius = 7.5.dp.toPx(), center = center)
                }
            }
            // Rainbow Hue bar
            val rainbow = remember {
                listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .semantics {
                        contentDescription = hueLabel
                        stateDescription = "${hue.toInt()}°"
                        setProgress { target ->
                            hue = (target.coerceIn(0f, 1f) * 360f)
                            syncHex()
                            true
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { pos ->
                            hue = (pos.x / size.width * 360f).coerceIn(0f, 360f)
                            syncHex()
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { pos ->
                                hue = (pos.x / size.width * 360f).coerceIn(0f, 360f)
                                syncHex()
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                hue = (change.position.x / size.width * 360f).coerceIn(0f, 360f)
                                syncHex()
                            },
                        )
                    },
            ) {
                Canvas(Modifier.matchParentSize()) {
                    drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(rainbow))
                    val r = 11.dp.toPx()
                    val hx = ((hue / 360f) * size.width).coerceIn(r, (size.width - r).coerceAtLeast(r))
                    val center = androidx.compose.ui.geometry.Offset(hx, size.height / 2f)
                    drawCircle(Color.Black.copy(alpha = 0.55f), radius = r, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                    drawCircle(Color.White, radius = 9.5.dp.toPx(), center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    drawCircle(hueColor, radius = 7.5.dp.toPx(), center = center)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                io.github.grapedjuice.ytmrs.ui.SheetButton(stringResource(R.string.cancel), filled = false, enabled = true, onClick = onDismiss)
                io.github.grapedjuice.ytmrs.ui.SheetButton(stringResource(R.string.done), filled = true, enabled = hexValid) { onApply(currentRgb) }
            }
        }
    }

/** The looks side by side, each as the app would be in it with the song that is playing. */
@Composable
private fun Looks(look: Look, onPick: (LookStyle) -> Unit) {
    val state by LocalUi.current.player.state.collectAsState()
    val cover = rememberCoverColors(state.artworkUri).first
    val art = rememberSmallCover(state.artworkUri)
    Row(Modifier.selectableGroup().padding(horizontal = 10.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (style in LookStyle.entries) LookCard(style, look, cover, art, Modifier.weight(1f)) { onPick(style) }
    }
}

@Composable
private fun LookCard(style: LookStyle, look: Look, cover: CoverColors?, art: ImageBitmap?, modifier: Modifier, onClick: () -> Unit) {
    val on = style == look.style
    val shape = Ytm.corners.panel(16)
    val dark = isSystemInDarkTheme()
    val spec = withWallpaper(remember(style, look, dark) { specOf(look.copy(style = style, accent = null, background = LookBackground.Theme), dark) }, own = true)
    val tokens = remember(cover, spec) { Palette.tokens(cover, spec) }
    Column(
        modifier.clip(shape)
            .selectable(on, role = Role.RadioButton, onClick = onClick).padding(horizontal = 2.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The ring is around the picture alone: a name can take two lines with large text, and then the cards differ in height.
        Box(Modifier.border(2.dp, if (on) Ytm.accent else Color.Transparent, RoundedCornerShape(14.dp)).padding(4.dp)) {
            SmallPhone(tokens, spec, art, Modifier.widthIn(max = 70.dp).fillMaxWidth())
        }
        Spacer(Modifier.height(5.dp))
        Text(
            stringResource(style.title), color = if (on) Ytm.text else Ytm.dim, style = tight(11.5.sp, FontWeight.SemiBold), textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

/**
 * The app drawn small in [t]'s colors and [spec]'s corners: Home with [art] on top, the mini player and the tabs. Material
 * You has its short pill behind the tab, and in Liquid Glass more of the page runs on under bars that let it through.
 */
@Composable
internal fun SmallPhone(t: Tokens, spec: ThemeSpec, art: ImageBitmap?, modifier: Modifier = Modifier) {
    val blur = rememberPageBlur(art, spec)
    Canvas(modifier.aspectRatio(9f / 16f)) {
        val w = size.width
        val h = size.height
        // The design's own size for this picture is 70 wide.
        val k = w / 70f
        val frame = CornerRadius(10f * k)
        fun box(x: Float, y: Float, bw: Float, bh: Float, r: Float, draw: DrawScope.(Rect) -> Unit) {
            val rect = Rect(Offset(x, y), Size(bw, bh))
            clipPath(Path().apply { addRoundRect(RoundRect(rect, CornerRadius(minOf(r, bh / 2f)))) }) { draw(rect) }
        }
        fun fill(x: Float, y: Float, bw: Float, bh: Float, r: Float, color: Color) = box(x, y, bw, bh, r) { drawRect(color, it.topLeft, it.size) }
        fun cover(x: Float, y: Float, bw: Float, bh: Float, r: Float) = box(x, y, bw, bh, r) { to ->
            if (art == null) {
                drawRect(Brush.linearGradient(listOf(t.accent, t.accent.copy(alpha = 0.35f)), start = to.topLeft, end = to.bottomRight), to.topLeft, to.size)
            } else {
                // The middle of the cover, as wide as fits.
                val side = minOf(art.width / to.width, art.height / to.height)
                val sw = (to.width * side).roundToInt().coerceIn(1, art.width)
                val sh = (to.height * side).roundToInt().coerceIn(1, art.height)
                drawImage(
                    art, IntOffset((art.width - sw) / 2, (art.height - sh) / 2), IntSize(sw, sh),
                    IntOffset(to.left.roundToInt(), to.top.roundToInt()), IntSize(to.width.roundToInt().coerceAtLeast(1), to.height.roundToInt().coerceAtLeast(1)),
                )
            }
        }
        val card = maxOf(1.5f, 28f * spec.corners.card / 5f) * k
        val tile = maxOf(1f, 20f * spec.corners.card / 6f) * k
        val bar = maxOf(1.5f, 24f * spec.corners.bar / 5f) * k
        clipPath(Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), frame)) }) {
            drawPageFade(t.bgTop, t.bg, height = 0.46f * h)
            if (blur != null) drawPageStill(blur)
        }
        cover(0.09f * w, 0.1f * h, 0.74f * w, 0.31f * h, card)
        fill(0.87f * w, 0.1f * h, 0.13f * w, 0.31f * h, card, t.placeholder)
        fill(0.64f * w, 0.3f * h, 0.14f * w, 0.14f * w, 0.045f * w, t.accent)
        val gap = 3f * k
        val side = (0.82f * w - 2f * gap) / 3f
        val glass = spec.style == LookStyle.Glass
        val rows = if (glass) 3 else 1
        for (row in 0 until rows) for (i in 0 until 3) {
            // Of different strengths under the glass, or it would not show that it is any.
            val color = if (row == 0) t.placeholder else lerp(t.placeholder, t.accent, 0.3f * ((i + row) % 3))
            fill(0.09f * w + i * (side + gap), 0.46f * h + row * (side + gap), side, side, tile, color)
        }
        fun pane(x: Float, y: Float, bw: Float, bh: Float, r: Float) {
            fill(x, y, bw, bh, r, t.menu.copy(alpha = 0.45f))
            val rim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.6f), Color.White.copy(alpha = 0.12f)), startY = y, endY = y + bh)
            drawRoundRect(rim, Offset(x, y), Size(bw, bh), CornerRadius(minOf(r, bh / 2f)), style = Stroke(0.8f * k))
        }
        val barH = 0.085f * h
        val barY = 0.85f * h - barH
        if (glass) pane(0.06f * w, barY, 0.88f * w, barH, barH) else fill(0.06f * w, barY, 0.88f * w, barH, bar, t.miniBg)
        cover(0.09f * w, barY + 0.2f * barH, 0.6f * barH, 0.6f * barH, bar * 0.6f)
        fill(0.91f * w - 0.5f * barH, barY + 0.25f * barH, 0.5f * barH, 0.5f * barH, 0.16f * barH, t.accent)
        val navH = 0.08f * h
        val navY = 0.965f * h - navH
        val navR = navH * spec.corners.bar
        fun tabs(on: Color, off: Color) {
            for (i in 0 until 3) drawCircle(if (i == 0) on else off, 0.13f * navH, Offset((0.33f + i * 0.17f) * w, navY + navH / 2f))
        }
        when (spec.style) {
            LookStyle.Aeri -> {
                fill(0.2f * w, navY, 0.6f * w, navH, navR, t.navBg)
                fill(0.242f * w, navY + 0.16f * navH, 0.252f * w, 0.68f * navH, navR, t.navSel)
            }
            LookStyle.Material -> {
                fill(0.2f * w, navY, 0.6f * w, navH, navR, t.navBg)
                fill(0.24f * w, navY + 0.2f * navH, 0.18f * w, 0.6f * navH, navR, t.navSel)
                tabs(t.navSelFg, t.navFgDim)
            }
            LookStyle.Glass -> {
                pane(0.2f * w, navY, 0.6f * w, navH, navH)
                fill(0.23f * w, navY + 0.14f * navH, 0.2f * w, 0.72f * navH, navH, t.text.copy(alpha = 0.18f))
                tabs(t.accent, t.text)
            }
        }
        drawRoundRect(Color.Gray.copy(alpha = 0.3f), Offset(0.5f, 0.5f), Size(w - 1f, h - 1f), frame, style = Stroke(1f))
    }
}

/** The cover small, to draw; null while it loads, with none and with covers hidden. */
@Composable
internal fun rememberSmallCover(url: String?): ImageBitmap? {
    val context = LocalContext.current
    val hidden = LocalHideCovers.current
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url, hidden) {
        val request = if (url == null || hidden) null else ImageRequest.Builder(context).data(url).size(200).allowHardware(false).build()
        image = request?.let { SingletonImageLoader.get(context).execute(it) as? SuccessResult }?.image?.toBitmap()?.asImageBitmap()
    }
    return image
}
