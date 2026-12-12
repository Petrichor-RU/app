package nl.petrichor.app.ui.wardrobe

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import kotlinx.collections.immutable.ImmutableList

/** Labelled dropdown row: label on top, current value with a trailing arrow button and the menu. */
@Composable
internal fun MenuSelector(
    label: String,
    valueText: String,
    expanded: Boolean,
    arrowContentDescription: String,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    items: ImmutableList<Pair<String, () -> Unit>>,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        SelectorRow(
            valueText = valueText,
            expanded = expanded,
            arrowContentDescription = arrowContentDescription,
            onOpen = onOpen,
            onDismiss = onDismiss,
            items = items,
        )
    }
}

@Composable
internal fun SelectorRow(
    valueText: String,
    expanded: Boolean,
    arrowContentDescription: String,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    items: ImmutableList<Pair<String, () -> Unit>>,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Text(
            text = valueText,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onOpen) {
            MaterialSymbol(
                iconName = MaterialSymbols.ARROW_DROP_DOWN,
                contentDescription = arrowContentDescription,
            )
        }
        SelectorMenu(
            expanded = expanded,
            onDismiss = onDismiss,
            items = items,
        )
    }
}

@Composable
internal fun SelectorMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    items: ImmutableList<Pair<String, () -> Unit>>,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        items.forEach { [label, onClick] ->
            DropdownMenuItem(
                text = { Text(label) },
                onClick = onClick,
            )
        }
    }
}
