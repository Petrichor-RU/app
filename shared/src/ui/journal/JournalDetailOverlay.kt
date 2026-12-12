package nl.petrichor.app.ui.journal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces

@Composable
internal fun JournalDetailOverlay(
    entryWithPieces: OutfitEntryWithPieces,
    detailTransition: MutableTransitionState<Boolean>,
    actions: OutfitDetailActions,
) {
    AnimatedVisibility(
        visibleState = detailTransition,
        modifier = Modifier.fillMaxSize().zIndex(1f),
        enter = slideInVertically(initialOffsetY = { fullHeight -> fullHeight }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { fullHeight -> fullHeight }) + fadeOut(),
    ) {
        OutfitDetailSheet(
            entryWithPieces = entryWithPieces,
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
            actions = actions,
        )
    }
}
