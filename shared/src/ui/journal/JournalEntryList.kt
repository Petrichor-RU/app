package nl.petrichor.app.ui.journal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.ImmutableList
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.ui.BoxMessage
import nl.petrichor.app.ui.ScreenHorizontalMargin

@Composable
internal fun JournalEntryList(
    entries: ImmutableList<OutfitEntryWithPieces>,
    onEntryClick: (OutfitEntryWithPieces) -> Unit,
    onSurveyClick: (OutfitEntryWithPieces) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = ScreenHorizontalMargin, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (entries.isEmpty()) {
            item {
                BoxMessage(
                    message = "No outfits logged yet. Tap + to log your first outfit!",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            items(entries, key = { it.entry.id }) { entryWithPieces ->
                JournalEntryRow(
                    entryWithPieces = entryWithPieces,
                    onClick = { onEntryClick(entryWithPieces) },
                    onSurvey = onSurveyClick,
                )
            }
        }
    }
}
