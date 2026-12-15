package nl.petrichor.app.ui.icons

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/**
 * The placeholder shown where a sponsored product's photo would be — while the remote image
 * is still loading and when it cannot be loaded at all (no network, CORS on WASM, undecodable):
 * a shopping-bag glyph. The glyph is always centred within the space [modifier] gives it —
 * [MaterialSymbol] is a Text, which would otherwise draw the glyph at the top-left corner of
 * its layout box. [size] scales the glyph itself; use [modifier] for layout sizing (for
 * example fillMaxSize). Like every [MaterialSymbol], call inside the app-wide
 * MaterialSymbolsRenderingScope.
 */
@Composable
fun ProductPlaceholderIcon(
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        MaterialSymbol(
            iconName = MaterialSymbols.SHOPPING_BAG,
            contentDescription = contentDescription,
            size = size,
        )
    }
}
