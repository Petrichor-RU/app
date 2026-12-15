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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import nl.petrichor.app.data.recommendation.OutfitGroup
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.isDefaultPiece
import nl.petrichor.app.ui.wardrobe.ClothingCard

/** Width of the active piece card in a zone row. */
private val GROUP_CARD_WIDTH = 140.dp

private class ZoneSwitcherActions(
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    val onAdvance: () -> Unit,
    val onMarkLaundry: (ClothingPiece) -> Unit,
)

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
    modifier: Modifier = Modifier,
) {
    val pieces = group.pieces
    if (pieces.isEmpty()) return

    var currentIndex by remember(group.zone, pieces) { mutableIntStateOf(0) }
    var lastDirection by remember(group.zone, pieces) { mutableStateOf(StepDirection.NEXT) }

    val actions =
        ZoneSwitcherActions(
            onPrevious = {
                if (currentIndex > 0) {
                    lastDirection = StepDirection.PREVIOUS
                    currentIndex -= 1
                }
            },
            onNext = {
                if (currentIndex < pieces.lastIndex) {
                    lastDirection = StepDirection.NEXT
                    currentIndex += 1
                }
            },
            onAdvance = {
                lastDirection = StepDirection.NEXT
                currentIndex = (currentIndex + 1) % pieces.size
            },
            onMarkLaundry = onMarkLaundry,
        )

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ZoneHeader(label = group.label, activeIndex = currentIndex, count = pieces.size)
        Spacer(Modifier.height(6.dp))
        if (pieces.size == 1) {
            GroupPieceCard(
                piece = pieces[0],
                onMarkLaundry = onMarkLaundry,
            )
        } else {
            MultiPieceSwitcher(
                pieces = pieces.toImmutableList(),
                activeIndex = currentIndex,
                lastDirection = lastDirection,
                groupLabel = group.label,
                actions = actions,
            )
        }
    }
}

@Composable
private fun GroupPieceCard(
    piece: ClothingPiece,
    onMarkLaundry: (ClothingPiece) -> Unit,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    ClothingCard(
        clothing = piece,
        onClick = onClick,
        onClickLabel = onClickLabel,
        onLaundryClick = laundryCallback(piece, onMarkLaundry),
        modifier = Modifier.width(GROUP_CARD_WIDTH),
    )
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
private fun MultiPieceSwitcher(
    pieces: ImmutableList<ClothingPiece>,
    activeIndex: Int,
    lastDirection: StepDirection,
    groupLabel: String,
    actions: ZoneSwitcherActions,
) {
    val directionSign = if (lastDirection == StepDirection.NEXT) 1 else -1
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
                    onClick = actions.onPrevious,
                )
            }
        }
        AnimatedContent(
            targetState = pieces[activeIndex],
            contentKey = { it.id },
            transitionSpec = {
                val enterOffset = { fullWidth: Int -> (fullWidth / 4) * directionSign }
                val exitOffset = { fullWidth: Int -> -(fullWidth / 4) * directionSign }
                (slideInHorizontally(initialOffsetX = enterOffset) + fadeIn()) togetherWith
                    (slideOutHorizontally(targetOffsetX = exitOffset) + fadeOut())
            },
            label = "group_piece_transition",
        ) { piece ->
            GroupPieceCard(
                piece = piece,
                onMarkLaundry = actions.onMarkLaundry,
                onClick = actions.onAdvance,
                onClickLabel = "Next $groupLabel",
            )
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
                    onClick = actions.onNext,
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
