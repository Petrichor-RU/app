package nl.petrichor.app.ui.icons

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/**
 * A radio-button glyph: a filled check circle while [selected] is true, or an empty
 * circle otherwise. Like every [MaterialSymbol], call inside the app-wide
 * MaterialSymbolsRenderingScope.
 */
@Composable
fun RadioIcon(
    selected: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    MaterialSymbol(
        iconName = if (selected) MaterialSymbols.CHECK_CIRCLE else MaterialSymbols.RADIO_BUTTON_UNCHECKED,
        contentDescription = contentDescription,
        modifier = modifier.size(size),
    )
}
