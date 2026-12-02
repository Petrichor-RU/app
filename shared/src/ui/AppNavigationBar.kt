package nl.petrichor.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import dev.catbit.material_symbols.MaterialSymbol

/** The app's bottom bar: one item per [AppTab], highlighting [selected] and reporting taps. */
@Composable
internal fun AppNavigationBar(
    selected: AppTab,
    onSelect: (AppTab) -> Unit,
) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)) {
        AppTab.entries.forEach { tab ->
            NavigationBarItem(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                icon = { MaterialSymbol(iconName = tab.icon, contentDescription = null) },
                label = { Text(tab.label) },
            )
        }
    }
}
