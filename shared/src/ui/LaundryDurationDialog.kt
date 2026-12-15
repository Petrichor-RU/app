package nl.petrichor.app.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

/** Confirmation dialog for marking a garment or outfit in the laundry for 1 or 2 days. */
@Composable
internal fun LaundryDurationDialog(
    onDismiss: () -> Unit,
    onChosen: (days: Int) -> Unit,
    title: String = "Mark in laundry",
    message: String = "For how long?",
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = { onChosen(1) }) { Text("For 1 day") }
        },
        dismissButton = {
            TextButton(onClick = { onChosen(2) }) { Text("For 2 days") }
        },
    )
}
