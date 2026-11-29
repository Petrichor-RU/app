package nl.petrichor.app.ui.icons

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/**
 * The trailing action on a location search result: a plus to save [locationName], or a
 * primary-tinted check while [isSaved] is true, where pressing it removes the location
 * from the saved ones. Like every [MaterialSymbol], call inside the app-wide
 * MaterialSymbolsRenderingScope.
 */
@Composable
fun SaveLocationIcon(
    isSaved: Boolean,
    locationName: String,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    MaterialSymbol(
        iconName = if (isSaved) MaterialSymbols.CHECK else MaterialSymbols.ADD,
        contentDescription = if (isSaved) "Remove $locationName from saved" else "Save $locationName",
        tint = MaterialTheme.colorScheme.primary,
        modifier = modifier.size(size),
    )
}
