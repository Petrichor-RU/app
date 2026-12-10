package nl.petrichor.app.ui.recommendation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.recommendation.RecommendationEngine
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.ui.BoxMessage
import nl.petrichor.app.ui.ImageSize
import nl.petrichor.app.ui.ScreenHorizontalMargin
import nl.petrichor.app.ui.centredWithMaxWidth
import nl.petrichor.app.ui.longLabel
import nl.petrichor.app.ui.rememberStoredImagePainter

private val PEEK_CONTENT_PADDING = 24.dp
private val SELFIE_BANNER_HEIGHT = 190.dp
private val SELFIE_ONLY_MAX_HEIGHT = 360.dp

/**
 * Peeking horizontal carousel over the top-3 outfit candidates, paired with a top
 * [OutfitOptionSelector] bar. All candidate cards share a uniform minimum height so
 * swiping between selfie and non-selfie options never jumps vertically.
 */
@Composable
internal fun CandidatePager(
    candidates: List<OutfitCandidate>,
    typeById: Map<Long, ClothingTypeWithSupertype>,
    hasForecast: Boolean,
    selectedDate: LocalDate,
    onMarkPieceLaundry: (pieceId: Long, days: Int) -> Unit,
) {
    if (candidates.isEmpty()) {
        val emptyMessage =
            if (!hasForecast) {
                "No forecast available — check the Weather tab"
            } else {
                "No suggestions yet — add pieces in the Wardrobe tab or log an outfit."
            }
        BoxMessage(
            message = emptyMessage,
            modifier =
                Modifier
                    .centredWithMaxWidth(SUGGESTION_MAX_WIDTH)
                    .padding(horizontal = ScreenHorizontalMargin),
        )
        return
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { candidates.size })
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(selectedDate) {
        pagerState.scrollToPage(0)
    }
    LaunchedEffect(candidates.size) {
        if (pagerState.currentPage >= candidates.size) {
            pagerState.scrollToPage(0)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (candidates.size > 1) {
            OutfitOptionSelector(
                candidates = candidates,
                selectedIndex = pagerState.currentPage,
                onSelect = { index -> coroutineScope.launch { pagerState.animateScrollToPage(index) } },
            )
            Spacer(Modifier.height(10.dp))
        }
        CandidateCarousel(
            candidates = candidates,
            pagerState = pagerState,
            typeById = typeById,
            onMarkPieceLaundry = onMarkPieceLaundry,
        )
    }
}

@Composable
private fun CandidateCarousel(
    candidates: List<OutfitCandidate>,
    pagerState: PagerState,
    typeById: Map<Long, ClothingTypeWithSupertype>,
    onMarkPieceLaundry: (pieceId: Long, days: Int) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.centredWithMaxWidth(SUGGESTION_MAX_WIDTH)) {
        val pageHeightsPx = remember(candidates, maxWidth) { mutableStateMapOf<Int, Int>() }
        val density = LocalDensity.current
        val uniformMinHeight = with(density) { (pageHeightsPx.values.maxOrNull() ?: 0).toDp() }

        HorizontalPager(
            state = pagerState,
            contentPadding =
                PaddingValues(
                    horizontal = if (candidates.size > 1) PEEK_CONTENT_PADDING else ScreenHorizontalMargin,
                ),
            pageSpacing = 12.dp,
            verticalAlignment = Alignment.Top,
            beyondViewportPageCount = (candidates.size - 1).coerceAtLeast(0),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .nestedScroll(consumeHorizontalScroll)
                    .testTag("candidate_pager"),
        ) { page ->
            CandidateCard(
                candidate = candidates[page],
                typeById = typeById,
                minHeight = uniformMinHeight,
                onContentHeightMeasured = { heightPx ->
                    if (pageHeightsPx[page] != heightPx) {
                        pageHeightsPx[page] = heightPx
                    }
                },
                onMarkPieceLaundry = onMarkPieceLaundry,
                modifier = Modifier.testTag("candidate_card_$page"),
            )
        }
    }
}

@Composable
@Suppress("LongParameterList") // card state and callbacks stay explicit at the pager boundary
private fun CandidateCard(
    candidate: OutfitCandidate,
    typeById: Map<Long, ClothingTypeWithSupertype>,
    minHeight: Dp,
    onContentHeightMeasured: (Int) -> Unit,
    onMarkPieceLaundry: (pieceId: Long, days: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var laundryTarget by remember { mutableStateOf<ClothingPiece?>(null) }
    val groups = remember(candidate.pieces, typeById) { RecommendationEngine.groupsFor(candidate.pieces, typeById) }

    Card(
        modifier = modifier.fillMaxWidth().heightIn(min = minHeight),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { onContentHeightMeasured(it.height) }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            candidate.loggedEntry?.let { logged ->
                JournalCandidateHeader(dateLabel = logged.entry.wornOnDate.longLabel())
            }
            if (candidate.selfiePath != null) {
                SelfieBanner(photoPath = candidate.selfiePath, isSelfieOnly = groups.isEmpty())
            }
            if (groups.isEmpty() && candidate.selfiePath == null) {
                BoxMessage(
                    message = "No matching pieces in your wardrobe yet.",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            groups.forEach { group ->
                CandidateGroupRow(
                    group = group,
                    onMarkLaundry = { piece -> laundryTarget = piece },
                )
            }
        }
    }
    laundryTarget?.let { piece ->
        PieceLaundryDialog(
            piece = piece,
            onDismiss = { laundryTarget = null },
            onChosen = { days ->
                laundryTarget = null
                onMarkPieceLaundry(piece.id, days)
            },
        )
    }
}

@Composable
private fun JournalCandidateHeader(dateLabel: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MaterialSymbol(
            iconName = MaterialSymbols.BOOK,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = "From your journal — $dateLabel",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SelfieBanner(
    photoPath: String,
    isSelfieOnly: Boolean,
) {
    val sizeModifier =
        if (isSelfieOnly) {
            Modifier.fillMaxWidth().aspectRatio(4f / 3f).heightIn(max = SELFIE_ONLY_MAX_HEIGHT)
        } else {
            Modifier.fillMaxWidth().height(SELFIE_BANNER_HEIGHT)
        }
    Box(
        modifier =
            sizeModifier
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        val painter = rememberStoredImagePainter(photoPath, ImageSize.FULL)
        if (painter != null) {
            Image(
                painter = painter,
                contentDescription = "Outfit selfie",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun PieceLaundryDialog(
    piece: ClothingPiece,
    onDismiss: () -> Unit,
    onChosen: (days: Int) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mark in laundry") },
        text = { Text("${piece.name ?: "This piece"} will be left out of suggestions. For how long?") },
        confirmButton = {
            TextButton(onClick = { onChosen(1) }) { Text("For 1 day") }
        },
        dismissButton = {
            TextButton(onClick = { onChosen(2) }) { Text("For 2 days") }
        },
    )
}
