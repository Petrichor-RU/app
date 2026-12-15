package nl.petrichor.app.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState

/**
 * Shows [message] on [hostState] and then calls [onClear], so a one-shot message (e.g. from a
 * view model) is consumed after being displayed.
 */
@Composable
fun SnackbarEffect(
    hostState: SnackbarHostState,
    message: String?,
    onClear: () -> Unit,
) {
    val currentOnClear by rememberUpdatedState(onClear)
    message?.let {
        LaunchedEffect(it) {
            hostState.showSnackbar(it)
            currentOnClear()
        }
    }
}
