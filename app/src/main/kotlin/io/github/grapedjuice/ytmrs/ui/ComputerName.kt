package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R

/** What the link keeps as the name of a computer that gave none. */
private const val UNNAMED = "Computer"

/** A paired computer's name as it is shown: one that gave none is kept as [UNNAMED], and said in the listener's language. */
internal fun Context.computerName(saved: String): String =
    if (saved == UNNAMED) getString(R.string.link_unnamed) else saved

@Composable
internal fun computerName(saved: String): String =
    if (saved == UNNAMED) stringResource(R.string.link_unnamed) else saved
