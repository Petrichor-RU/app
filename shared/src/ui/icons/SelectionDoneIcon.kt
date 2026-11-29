package nl.petrichor.app.ui.icons

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/**
 * The piece picker's confirm button: a check while [hasSelection] is true, or a close
 * cross when nothing is selected yet. Like every [MaterialSymbol], call inside the
 * app-wide MaterialSymbolsRenderingScope.
 */
@Composable
fun SelectionDoneIcon(
    hasSelection: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    MaterialSymbol(
        iconName = if (hasSelection) MaterialSymbols.CHECK else MaterialSymbols.CLOSE,
        contentDescription = "Done",
        modifier = modifier.size(size),
    )
}
