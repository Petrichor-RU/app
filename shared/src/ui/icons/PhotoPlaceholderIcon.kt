package nl.petrichor.app.ui.icons

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/**
 * The placeholder shown where a photo would be: an image glyph standing in for a
 * missing clothing photo, outfit selfie, and so on. [size] scales the glyph itself;
 * use [modifier] for layout sizing (for example fillMaxSize). Like every
 * [MaterialSymbol], call inside the app-wide MaterialSymbolsRenderingScope.
 */
@Composable
fun PhotoPlaceholderIcon(
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    MaterialSymbol(
        iconName = MaterialSymbols.IMAGE,
        contentDescription = contentDescription,
        modifier = modifier,
        size = size,
    )
}
