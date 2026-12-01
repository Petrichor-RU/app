package nl.petrichor.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Left and right margin shared by every tab, so content does not jump sideways between tabs. */
internal val ScreenHorizontalMargin = 16.dp

/** Widest a list of rows (such as the journal) grows on wide windows. */
internal val ListMaxWidth = 720.dp

/** Widest the wardrobe grid grows on wide windows. */
internal val GridMaxWidth = 1040.dp

/**
 * Takes the full width up to [maxWidth] and centres itself in any extra space, so screens stay
 * readable and aligned on tablets and desktop windows while phones keep the full width.
 */
internal fun Modifier.centredWithMaxWidth(maxWidth: Dp): Modifier =
    fillMaxWidth()
        .wrapContentWidth(Alignment.CenterHorizontally)
        .widthIn(max = maxWidth)
        .fillMaxWidth()
