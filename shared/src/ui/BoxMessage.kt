package nl.petrichor.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * A centred message such as an empty state or an error. It is drawn straight on the park scene,
 * whose scrim is light on some tabs (see AppTab.scrimAlpha), so it uses the full-contrast text
 * colour rather than the muted variant.
 */
@Composable
fun BoxMessage(
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = MaterialTheme.colorScheme.onSurface)
    }
}
