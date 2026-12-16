package nl.petrichor.app.ui.recommendation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

private val CHEVRON_BADGE_SIZE = 26.dp
private val CHEVRON_ICON_SIZE = 16.dp

/** Direction a deck side card steps when tapped. */
internal enum class StepDirection {
    PREVIOUS,
    NEXT,
}

/**
 * Compact circular chevron badge displayed on the outer edge of a flanking card in a multi-piece
 * clothing zone. Uses `size` on [MaterialSymbol] so the glyph scales cleanly inside the circle.
 */
@Composable
internal fun SideChevronBadge(
    direction: StepDirection,
    modifier: Modifier = Modifier,
) {
    val borderColour = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    Box(
        modifier =
            modifier
                .size(CHEVRON_BADGE_SIZE)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.92f))
                .border(BorderStroke(1.dp, borderColour), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        MaterialSymbol(
            iconName =
                if (direction == StepDirection.PREVIOUS) {
                    MaterialSymbols.CHEVRON_LEFT
                } else {
                    MaterialSymbols.CHEVRON_RIGHT
                },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            size = CHEVRON_ICON_SIZE,
        )
    }
}
