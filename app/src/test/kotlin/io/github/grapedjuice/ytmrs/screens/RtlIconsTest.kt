package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LyricsIcons
import io.github.grapedjuice.ytmrs.ui.PlaceIcons
import io.github.grapedjuice.ytmrs.ui.home.HeadingArrow
import io.github.grapedjuice.ytmrs.ui.np.CommentIcons
import io.github.grapedjuice.ytmrs.ui.thin
import io.github.grapedjuice.ytmrs.ui.np.SoundIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** Icons that point or read a way are turned around where the language runs from the right; the others are not. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class RtlIconsTest {
    @get:Rule
    val screen = createComposeRule()

    private var icon by mutableStateOf(Icons.Play)
    private var direction by mutableStateOf(LayoutDirection.Ltr)

    private val turned = listOf(
        Icons.ArrowLeft, Icons.ChevronRight, Icons.Fill, Icons.External, Icons.LogIn, Icons.LogOut,
        Icons.ListIcon, Icons.ListPlus, Icons.ListStart, Icons.ListX, Icons.PlaylistAdd,
        LyricsIcons.File, PlaceIcons.Volume, SoundIcons.Quality, HeadingArrow, CommentIcons.Bubble,
        // As an empty page draws one, with thinner lines.
        Icons.ArrowLeft.thin(),
    )

    /** Playing, going through a song, the clock and the ticks read the same from either side, and a note would be backward. */
    private val kept = listOf(
        Icons.Play, Icons.PlaySolid, Icons.Pause, Icons.PauseSolid, Icons.CirclePlay,
        Icons.Shuffle, Icons.ShuffleL, Icons.Repeat, Icons.Refresh, Icons.History,
        Icons.Check, Icons.CircleCheck, Icons.Search, Icons.Library, Icons.Share, Icons.Discord,
        Icons.SkipBack, Icons.SkipForward, Icons.Next, Icons.ListMusic, Icons.Library.thin(),
    )

    private fun show() = screen.setContent {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            Box(Modifier.size(48.dp).background(Color.Black).testTag("icon")) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.fillMaxSize())
            }
        }
    }

    private fun drawn(of: ImageVector, from: LayoutDirection): PixelMap {
        screen.runOnIdle {
            icon = of
            direction = from
        }
        screen.waitForIdle()
        return screen.onNodeWithTag("icon").captureToImage().toPixelMap()
    }

    /** How many pixels of [b] are not those of [a], or of [a] in a mirror. */
    private fun apart(a: PixelMap, b: PixelMap, mirror: Boolean = false): Int {
        var n = 0
        for (y in 0 until a.height) for (x in 0 until a.width) {
            if (abs(a[if (mirror) a.width - 1 - x else x, y].red - b[x, y].red) > 0.25f) n++
        }
        return n
    }

    /** [of] as it was before it could be turned around. */
    private fun plain(of: ImageVector): ImageVector {
        val b = ImageVector.Builder(of.name, of.defaultWidth, of.defaultHeight, of.viewportWidth, of.viewportHeight)
        for (p in of.root) {
            p as VectorPath
            b.addPath(
                p.pathData, p.pathFillType, p.name, p.fill, p.fillAlpha, p.stroke, p.strokeAlpha,
                p.strokeLineWidth, p.strokeLineCap, p.strokeLineJoin,
            )
        }
        return b.build()
    }

    @Test
    fun whatPointsOrReadsAWayIsTurnedAround() {
        show()
        for (of in turned) {
            val left = drawn(of, LayoutDirection.Ltr)
            val right = drawn(of, LayoutDirection.Rtl)
            val rounding = left.width * left.height / 500
            assertTrue("${of.name} is not turned around", apart(left, right) > rounding)
            assertTrue("${of.name} is not its own mirror image", apart(left, right, mirror = true) <= rounding)
        }
    }

    @Test
    fun theRestIsDrawnTheSameFromEitherSide() {
        show()
        for (of in kept) assertEquals(of.name, 0, apart(drawn(of, LayoutDirection.Ltr), drawn(of, LayoutDirection.Rtl)))
    }

    @Test
    fun nothingChangesReadingFromTheLeft() {
        show()
        for (of in turned) assertEquals(of.name, 0, apart(drawn(plain(of), LayoutDirection.Ltr), drawn(of, LayoutDirection.Ltr)))
    }

    /** The widget's buttons point as the player's in the app do. */
    @Test
    fun theWidgetTurnsNoPlaybackButtonAround() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (id in listOf(R.drawable.widget_previous, R.drawable.widget_next, R.drawable.widget_play, R.drawable.widget_pause)) {
            assertTrue(context.resources.getResourceEntryName(id), !context.getDrawable(id)!!.isAutoMirrored)
        }
    }
}
