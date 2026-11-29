package nl.petrichor.app.ui.icons

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/**
 * The laundry menu icon: a washing machine for "mark in laundry", or the dry-cleaning
 * glyph (shirt on a hanger) while [isInLaundry] is true, for "take out of laundry".
 * Like every [MaterialSymbol], call inside the app-wide MaterialSymbolsRenderingScope.
 */
@Composable
fun LaundryIcon(
    isInLaundry: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    MaterialSymbol(
        iconName =
            if (isInLaundry) MaterialSymbols.DRY_CLEANING else MaterialSymbols.LOCAL_LAUNDRY_SERVICE,
        contentDescription = contentDescription,
        modifier = modifier.size(size),
    )
}
