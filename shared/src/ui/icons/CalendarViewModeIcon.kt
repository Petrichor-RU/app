package nl.petrichor.app.ui.icons

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/**
 * The recommendation calendar's view-mode toggle: switches to a week overview while
 * [showFullMonth] is true, or back to the full month otherwise. Like every
 * [MaterialSymbol], call inside the app-wide MaterialSymbolsRenderingScope.
 */
@Composable
fun CalendarViewModeIcon(
    showFullMonth: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    MaterialSymbol(
        iconName = if (showFullMonth) MaterialSymbols.CALENDAR_VIEW_WEEK else MaterialSymbols.CALENDAR_MONTH,
        contentDescription = if (showFullMonth) "Show week" else "Show full month",
        modifier = modifier.size(size),
    )
}
