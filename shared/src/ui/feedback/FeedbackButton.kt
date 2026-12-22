package nl.petrichor.app.ui.feedback

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/** Labelled button that opens the [FeedbackDialog]. It owns whether the dialog is showing. */
@Composable
fun FeedbackButton(modifier: Modifier = Modifier) {
    var dialogOpen by rememberSaveable { mutableStateOf(false) }

    FilledTonalButton(onClick = { dialogOpen = true }, modifier = modifier) {
        MaterialSymbol(iconName = MaterialSymbols.FEEDBACK, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("Send feedback")
    }

    if (dialogOpen) {
        FeedbackDialog(onDismiss = { dialogOpen = false })
    }
}
