package nl.petrichor.app.ui.icons

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/**
 * The location header's search button: a magnifier to open the location picker, or a
 * close cross while [isOpen] is true. Like every [MaterialSymbol], call inside the
 * app-wide MaterialSymbolsRenderingScope.
 */
@Composable
fun LocationPickerToggleIcon(
    isOpen: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    MaterialSymbol(
        iconName = if (isOpen) MaterialSymbols.CLOSE else MaterialSymbols.SEARCH,
        contentDescription = if (isOpen) "Close location picker" else "Search locations",
        modifier = modifier.size(size),
    )
}
