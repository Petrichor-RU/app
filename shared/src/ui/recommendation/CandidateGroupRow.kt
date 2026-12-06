package nl.petrichor.app.ui.recommendation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import nl.petrichor.app.data.recommendation.OutfitGroup
import nl.petrichor.app.data.recommendation.isDefaultPiece
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.ui.wardrobe.ClothingCard

/** Width of the active piece card in a zone row. */
private val GROUP_CARD_WIDTH = 140.dp

/**
 * One labelled clothing zone inside an outfit card.
 * Single-piece zones show a centred [ClothingCard]; multi-piece zones add tappable dimmed
 * side previews and centre-tap cycling with no inner horizontal drag handler so outfit swipes
 * work anywhere across the card.
 */
@Composable
internal fun CandidateGroupRow(
    group: OutfitGroup,
    onMarkLaundry: (ClothingPiece) -> Unit,
) {
    val pieces = group.pieces
    if (pieces.isEmpty()) return

    var currentIndex by remember(group.zone, pieces) { mutableIntStateOf(0) }
    var lastDirection by remember(group.zone, pieces) { mutableIntStateOf(1) }
    val safeIndex = currentIndex.coerceIn(0, pieces.lastIndex)

    fun goPrevious() {
        if (safeIndex > 0) {
            lastDirection = -1
            currentIndex = safeIndex - 1
        }
    }

    fun goNext() {
        if (safeIndex < pieces.lastIndex) {
            lastDirection = 1
            currentIndex = safeIndex + 1
        }
    }

    fun advanceFromCentre() {
        if (pieces.size > 1) {
            lastDirection = 1
            currentIndex = (safeIndex + 1) % pieces.size
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ZoneHeader(label = group.label, activeIndex = safeIndex, count = pieces.size)
        Spacer(Modifier.height(6.dp))
        if (pieces.size == 1) {
            val solePiece = pieces[0]
            ClothingCard(
                clothing = solePiece,
                onClick = {},
                onLaundryClick = laundryCallback(solePiece, onMarkLaundry),
                modifier = Modifier.width(GROUP_CARD_WIDTH),
            )
        } else {
            MultiPieceSwitcher(
                pieces = pieces,
                activeIndex = safeIndex,
                lastDirection = lastDirection,
                groupLabel = group.label,
                onPrevious = ::goPrevious,
                onNext = ::goNext,
                onAdvance = ::advanceFromCentre,
                onMarkLaundry = onMarkLaundry,
            )
        }
    }
}

@Composable
private fun ZoneHeader(
    label: String,
    activeIndex: Int,
    count: Int,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (count > 1) {
            Text(
                text = "· ${activeIndex + 1} / $count",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
@Suppress("LongParameterList") // keeps the 3-slot switcher stateless and easy to read
private fun MultiPieceSwitcher(
    pieces: List<ClothingPiece>,
    activeIndex: Int,
    lastDirection: Int,
    groupLabel: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onAdvance: () -> Unit,
    onMarkLaundry: (ClothingPiece) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            if (activeIndex > 0) {
                SidePiecePreview(
                    piece = pieces[activeIndex - 1],
                    direction = StepDirection.PREVIOUS,
                    groupLabel = groupLabel,
                    onClick = onPrevious,
                )
            }
        }
        AnimatedContent(
            targetState = activeIndex,
            transitionSpec = {
                val enterOffset = { fullWidth: Int -> (fullWidth / 4) * lastDirection }
                val exitOffset = { fullWidth: Int -> -(fullWidth / 4) * lastDirection }
                (slideInHorizontally(initialOffsetX = enterOffset) + fadeIn()) togetherWith
                    (slideOutHorizontally(targetOffsetX = exitOffset) + fadeOut())
            },
            label = "group_piece_transition",
        ) { targetIndex ->
            val piece = pieces.getOrNull(targetIndex)
            if (piece != null) {
                ClothingCard(
                    clothing = piece,
                    onClick = onAdvance,
                    onLaundryClick = laundryCallback(piece, onMarkLaundry),
                    modifier = Modifier.width(GROUP_CARD_WIDTH),
                )
            }
        }
        Box(
            modifier = Modifier.weight(1f).padding(start = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (activeIndex < pieces.lastIndex) {
                SidePiecePreview(
                    piece = pieces[activeIndex + 1],
                    direction = StepDirection.NEXT,
                    groupLabel = groupLabel,
                    onClick = onNext,
                )
            }
        }
    }
}

private fun laundryCallback(
    piece: ClothingPiece,
    onMarkLaundry: (ClothingPiece) -> Unit,
): (() -> Unit)? {
    if (piece.isDefaultPiece) return null
    return { onMarkLaundry(piece) }
}
