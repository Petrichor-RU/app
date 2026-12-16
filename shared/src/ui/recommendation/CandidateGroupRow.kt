package nl.petrichor.app.ui.recommendation

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import nl.petrichor.app.data.recommendation.OutfitGroup
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.isDefaultPiece
import nl.petrichor.app.ui.wardrobe.ClothingCard
import kotlin.math.abs
import kotlin.math.roundToInt

/** Width of the active piece card in a zone row. */
private val GROUP_CARD_WIDTH = 140.dp

/** Horizontal distance from centre to each flanking card's centre in the flat layered deck. */
private val DECK_STEP_OFFSET = 82.dp

/** Extra vertical breathing room so the active card's drop shadow is never clipped. */
private val DECK_CONTAINER_HEIGHT = GROUP_CARD_WIDTH + 12.dp
private val ACTIVE_CARD_ELEVATION = 6.dp
private val ACTIVE_CARD_BORDER_WIDTH = 1.5.dp
private val SIDE_CARD_BORDER_WIDTH = 1.dp
private const val SIDE_CARD_SCALE = 0.78f
private const val SIDE_CARD_ALPHA = 0.72f
private const val DECK_VISIBILITY_LIMIT = 1.5f

private class ZoneSwitcherActions(
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    val onAdvance: () -> Unit,
    val onMarkLaundry: (ClothingPiece) -> Unit,
)

/**
 * One labelled clothing zone inside an outfit card.
 * Single-piece zones show a centred [ClothingCard]; multi-piece zones arrange pieces in a flat
 * layered deck with tappable flanking cards and centre-tap cycling, with no inner horizontal drag
 * handler so outfit swipes work anywhere across the card.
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

    val actions =
        ZoneSwitcherActions(
            onPrevious = { if (currentIndex > 0) currentIndex -= 1 },
            onNext = { if (currentIndex < pieces.lastIndex) currentIndex += 1 },
            onAdvance = { currentIndex = (currentIndex + 1) % pieces.size },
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
    modifier: Modifier = Modifier,
) {
    ClothingCard(
        clothing = piece,
        onClick = onClick,
        onClickLabel = onClickLabel,
        onLaundryClick = laundryCallback(piece, onMarkLaundry),
        modifier = modifier.width(GROUP_CARD_WIDTH),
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
    groupLabel: String,
    actions: ZoneSwitcherActions,
) {
    val animatedIndex by animateFloatAsState(
        targetValue = activeIndex.toFloat(),
        animationSpec =
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
        label = "deck_active_index",
    )
    val stepPx = with(LocalDensity.current) { DECK_STEP_OFFSET.toPx() }

    Box(
        modifier = Modifier.fillMaxWidth().height(DECK_CONTAINER_HEIGHT),
        contentAlignment = Alignment.Center,
    ) {
        pieces.forEachIndexed { index, piece ->
            val delta = index - animatedIndex
            val absDelta = abs(delta)
            if (index != activeIndex && absDelta >= DECK_VISIBILITY_LIMIT) return@forEachIndexed

            key(piece.id) {
                DeckPieceSlot(
                    piece = piece,
                    slotOffset = index - activeIndex,
                    delta = delta,
                    stepPx = stepPx,
                    groupLabel = groupLabel,
                    actions = actions,
                )
            }
        }
    }
}

@Composable
private fun DeckPieceSlot(
    piece: ClothingPiece,
    slotOffset: Int,
    delta: Float,
    stepPx: Float,
    groupLabel: String,
    actions: ZoneSwitcherActions,
) {
    val absDelta = abs(delta)
    val activeFraction = (1f - absDelta).coerceIn(0f, 1f)
    val scale = lerp(SIDE_CARD_SCALE, 1f, activeFraction)
    val cardAlpha = deckCardAlpha(absDelta)
    val cardShape = MaterialTheme.shapes.medium
    val borderColour =
        lerp(
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            MaterialTheme.colorScheme.primary,
            activeFraction,
        )
    val borderWidth = lerp(SIDE_CARD_BORDER_WIDTH, ACTIVE_CARD_BORDER_WIDTH, activeFraction)
    val isActive = slotOffset == 0
    val sideDirection = sideDirectionFor(slotOffset)

    Box(
        modifier =
            Modifier
                .zIndex(1f - absDelta)
                .offset { IntOffset((delta * stepPx).roundToInt(), 0) }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    alpha = cardAlpha
                }.shadow(elevation = ACTIVE_CARD_ELEVATION * activeFraction, shape = cardShape)
                .border(BorderStroke(borderWidth, borderColour), cardShape)
                .then(sideClickModifier(sideDirection, groupLabel, actions)),
    ) {
        ClothingCard(
            clothing = piece,
            onClick = if (isActive) actions.onAdvance else null,
            onClickLabel = if (isActive) "Next $groupLabel" else null,
            onLaundryClick = if (isActive) laundryCallback(piece, actions.onMarkLaundry) else null,
            modifier = Modifier.width(GROUP_CARD_WIDTH),
        )
        if (sideDirection != null) {
            DeckChevronOverlay(
                direction = sideDirection,
                absDelta = absDelta,
                modifier =
                    Modifier.align(
                        if (sideDirection == StepDirection.PREVIOUS) Alignment.CenterStart else Alignment.CenterEnd,
                    ),
            )
        }
    }
}

@Composable
private fun DeckChevronOverlay(
    direction: StepDirection,
    absDelta: Float,
    modifier: Modifier = Modifier,
) {
    val chevronAlpha = (1f - abs(absDelta - 1f) * 2f).coerceIn(0f, 1f)
    if (chevronAlpha <= 0f) return
    SideChevronBadge(
        direction = direction,
        modifier = modifier.padding(horizontal = 6.dp).alpha(chevronAlpha),
    )
}

private fun sideDirectionFor(slotOffset: Int): StepDirection? =
    when (slotOffset) {
        -1 -> StepDirection.PREVIOUS
        1 -> StepDirection.NEXT
        else -> null
    }

private fun sideClickModifier(
    direction: StepDirection?,
    groupLabel: String,
    actions: ZoneSwitcherActions,
): Modifier {
    if (direction == null) return Modifier
    val prefix = if (direction == StepDirection.PREVIOUS) "Previous" else "Next"
    val onClick = if (direction == StepDirection.PREVIOUS) actions.onPrevious else actions.onNext
    return Modifier
        .semantics { contentDescription = "$prefix $groupLabel" }
        .clickable(role = Role.Button, onClick = onClick)
}

private fun deckCardAlpha(absDelta: Float): Float =
    if (absDelta <= 1f) {
        lerp(SIDE_CARD_ALPHA, 1f, 1f - absDelta)
    } else {
        val fadeProgress = ((absDelta - 1f) / (DECK_VISIBILITY_LIMIT - 1f)).coerceIn(0f, 1f)
        lerp(SIDE_CARD_ALPHA, 0f, fadeProgress)
    }

private fun laundryCallback(
    piece: ClothingPiece,
    onMarkLaundry: (ClothingPiece) -> Unit,
): (() -> Unit)? {
    if (piece.isDefaultPiece) return null
    return { onMarkLaundry(piece) }
}
