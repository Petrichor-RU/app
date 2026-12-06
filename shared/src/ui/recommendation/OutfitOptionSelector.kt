package nl.petrichor.app.ui.recommendation

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.ui.ScreenHorizontalMargin
import nl.petrichor.app.ui.centredWithMaxWidth

/**
 * Clickable top selector bar for switching between the ranked outfit candidates.
 * Hidden when fewer than two candidates are available.
 */
@Composable
internal fun OutfitOptionSelector(
    candidates: List<OutfitCandidate>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (candidates.size <= 1) return
    Row(
        modifier =
            modifier
                .centredWithMaxWidth(SUGGESTION_MAX_WIDTH)
                .padding(horizontal = ScreenHorizontalMargin),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        candidates.forEachIndexed { index, candidate ->
            OutfitOptionPill(
                label = "Option ${index + 1}",
                isSelected = index == selectedIndex,
                isLogged = candidate.loggedEntry != null,
                onClick = { onSelect(index) },
                modifier = Modifier.weight(1f).testTag("outfit_option_$index"),
            )
        }
    }
}

@Composable
private fun OutfitOptionPill(
    label: String,
    isSelected: Boolean,
    isLogged: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colours = MaterialTheme.colorScheme
    val containerColour by animateColorAsState(
        targetValue = if (isSelected) colours.primary else colours.surface.copy(alpha = 0.80f),
        label = "option_pill_container",
    )
    val contentColour by animateColorAsState(
        targetValue = if (isSelected) colours.onPrimary else colours.onSurfaceVariant,
        label = "option_pill_content",
    )
    val borderColour by animateColorAsState(
        targetValue = if (isSelected) Color.Transparent else colours.outlineVariant.copy(alpha = 0.5f),
        label = "option_pill_border",
    )

    Row(
        modifier =
            modifier
                .heightIn(min = 36.dp)
                .clip(CircleShape)
                .background(containerColour)
                .border(BorderStroke(1.dp, borderColour), CircleShape)
                .semantics { selected = isSelected }
                .clickable(role = Role.Tab, onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isLogged) {
            MaterialSymbol(
                iconName = MaterialSymbols.BOOK,
                contentDescription = null,
                tint = contentColour,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = contentColour,
            maxLines = 1,
            softWrap = false,
        )
    }
}
