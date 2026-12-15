package nl.petrichor.app.ui.feedback

import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/** Icon button that opens the [FeedbackDialog]. It owns whether the dialog is showing. */
@Composable
fun FeedbackButton(modifier: Modifier = Modifier) {
    var dialogOpen by rememberSaveable { mutableStateOf(false) }

    FilledTonalIconButton(onClick = { dialogOpen = true }, modifier = modifier) {
        MaterialSymbol(iconName = MaterialSymbols.FEEDBACK, contentDescription = "Send feedback")
    }

    if (dialogOpen) {
        FeedbackDialog(onDismiss = { dialogOpen = false })
    }
}
