package nl.petrichor.app.ui.recommendation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.ui.BoxMessage
import nl.petrichor.app.ui.LaundryDurationDialog
import nl.petrichor.app.ui.ScreenHorizontalMargin
import nl.petrichor.app.ui.centredWithMaxWidth

private val PEEK_CONTENT_PADDING = 24.dp

/**
 * Peeking horizontal carousel over the ranked outfit candidates, paired with a top
 * [OutfitOptionSelector] bar. All candidate cards share a uniform minimum height so
 * swiping between selfie and non-selfie options never jumps vertically.
 */
@Composable
internal fun CandidatePager(
    candidates: ImmutableList<OutfitCandidate>,
    typeById: ImmutableMap<Long, ClothingTypeWithSupertype>,
    hasForecast: Boolean,
    selectedDate: LocalDate,
    onMarkPieceLaundry: (pieceId: Long, days: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (candidates.isEmpty()) {
        EmptyCandidatesMessage(hasForecast = hasForecast, modifier = modifier)
        return
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { candidates.size })
    val coroutineScope = rememberCoroutineScope()
    var laundryTarget by remember { mutableStateOf<ClothingPiece?>(null) }

    LaunchedEffect(selectedDate) {
        laundryTarget = null
        pagerState.scrollToPage(0)
    }
    LaunchedEffect(candidates.size) {
        if (pagerState.currentPage >= candidates.size) {
            pagerState.scrollToPage(0)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutfitOptionSelector(
            candidates = candidates,
            selectedIndex = pagerState.targetPage.coerceIn(0, candidates.lastIndex),
            onSelect = { index -> coroutineScope.launch { pagerState.animateScrollToPage(index) } },
            modifier =
                Modifier
                    .centredWithMaxWidth(SUGGESTION_MAX_WIDTH)
                    .padding(horizontal = ScreenHorizontalMargin),
        )
        CandidateCarousel(
            candidates = candidates,
            pagerState = pagerState,
            typeById = typeById,
            onMarkPieceLaundry = { piece -> laundryTarget = piece },
        )
    }

    laundryTarget?.let { piece ->
        val pieceLabel = piece.name?.takeIf { it.isNotBlank() } ?: "This piece"
        LaundryDurationDialog(
            message = "$pieceLabel will be left out of suggestions. For how long?",
            onDismiss = { laundryTarget = null },
            onChosen = { days ->
                laundryTarget = null
                onMarkPieceLaundry(piece.id, days)
            },
        )
    }
}

@Composable
private fun EmptyCandidatesMessage(
    hasForecast: Boolean,
    modifier: Modifier = Modifier,
) {
    val (emptyMessage, emptyTag) =
        if (!hasForecast) {
            "No forecast available — check the Weather tab" to "empty_candidates_no_forecast"
        } else {
            "No suggestions yet — add pieces in the Wardrobe tab or log an outfit." to "empty_candidates_no_suggestions"
        }
    BoxMessage(
        message = emptyMessage,
        modifier =
            modifier
                .centredWithMaxWidth(SUGGESTION_MAX_WIDTH)
                .padding(horizontal = ScreenHorizontalMargin)
                .testTag(emptyTag),
    )
}

@Composable
private fun CandidateCarousel(
    candidates: ImmutableList<OutfitCandidate>,
    pagerState: PagerState,
    typeById: ImmutableMap<Long, ClothingTypeWithSupertype>,
    onMarkPieceLaundry: (ClothingPiece) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.centredWithMaxWidth(SUGGESTION_MAX_WIDTH)) {
        val density = LocalDensity.current
        val pageHeightsPx =
            remember(candidates, maxWidth, typeById, density.fontScale) { mutableStateMapOf<Int, Int>() }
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

