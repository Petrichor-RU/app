package nl.petrichor.app.ui.recommendation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.OutfitLogRepository
import nl.petrichor.app.data.recommendation.dayWeatherFor
import nl.petrichor.app.data.recommendation.forecastDates
import nl.petrichor.app.data.recommendation.tempC
import nl.petrichor.app.data.wardrobe.WardrobeRepository
import nl.petrichor.app.ui.BoxMessage
import nl.petrichor.app.ui.ScreenHorizontalMargin
import nl.petrichor.app.ui.background.AppWeatherState
import nl.petrichor.app.ui.background.locationNameOrStatus
import nl.petrichor.app.ui.centredWithMaxWidth
import nl.petrichor.app.ui.feedback.FeedbackButton

/** Widest the Suggestions calendar, option selector, and peeking carousel grow on wide windows. */
internal val SUGGESTION_MAX_WIDTH = 560.dp

/**
 * Suggestions tab: the calendar stays on top and the screen opens scrolled
 * below it to the top-3 outfit candidates for the selected day in a horizontal pager. Weather
 * and location name come from the app-shell-shared [AppWeatherState] (loaded once per place in
 * App.kt) rather than a private request, so this tab never issues its own weather load. The
 * ranking itself runs off the UI thread in [RecommendationController].
 */
@Composable
internal fun RecommendationScreen(
    weatherState: AppWeatherState,
    modifier: Modifier = Modifier,
    wardrobeRepository: WardrobeRepository? = null,
    outfitLogRepository: OutfitLogRepository? = null,
    // Injectable for tests/previews; created via the default factory per project convention.
    controller: RecommendationController =
        viewModel {
            RecommendationController(
                sources =
                    RecommendationSources.fromRepositories(
                        wardrobe = wardrobeRepository ?: WardrobeRepository(),
                        outfits = outfitLogRepository ?: OutfitLogRepository(),
                    ),
            )
        },
) {
    if (LocalInspectionMode.current) {
        BoxMessage(message = "Recommendation preview", modifier = modifier.fillMaxSize())
        return
    }

    val weather = weatherState.weather
    LaunchedEffect(controller, weather) { controller.setWeather(weather) }
    val state by controller.uiState.collectAsStateWithLifecycle()

    val current = state
    if (current == null) {
        // First ranking still running in the background: a brief spinner, never a false "no suggestions".
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    RecommendationContent(
        uiState =
            RecommendationUiState(
                locationName = weatherState.locationNameOrStatus,
                isCurrentLocation = weatherState.isCurrentLocation,
                weather = weather,
                today = current.today,
                candidates = current.candidates,
                typeById = current.typeById,
                selectedDate = current.selectedDate,
            ),
        onDateSelect = { date -> controller.selectDate(date, current.today) },
        onMarkPieceLaundry = { pieceId, days -> controller.markPieceLaundry(pieceId, days) },
        modifier = modifier,
    )
}

private const val CALENDAR_PULL_REVEAL_DP = 96f

/**
 * Reveals the calendar top bar when the user pulls down at the very top of the suggestions list;
 * scrolling down hides it again.
 */
internal class CalendarHeaderPullController(
    private val atTop: () -> Boolean,
    density: Density,
) {
    var headerVisible by mutableStateOf(false)
        private set
    private val revealThreshold = with(density) { CALENDAR_PULL_REVEAL_DP.dp.toPx() }
    private var pullAccum = 0f

    val connection =
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (available.y > 0f && atTop()) {
                    pullAccum += available.y
                    if (!headerVisible && pullAccum >= revealThreshold) {
                        headerVisible = true
                        pullAccum = 0f
                    }
                    return available
                }
                if (available.y < 0f) pullAccum = 0f
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (consumed.y != 0f) pullAccum = 0f
                if (consumed.y < 0f) headerVisible = false
                return Offset.Zero
            }
        }
}

@Composable
private fun rememberCalendarHeaderPull(listState: LazyListState): CalendarHeaderPullController {
    val density = LocalDensity.current
    return remember(listState, density) { CalendarHeaderPullController({ !listState.canScrollBackward }, density) }
}

/**
 * Testable content of the suggestions tab: calendar on top (item 0), candidates for
 * [RecommendationUiState.selectedDate] with the feedback button below (item 1); opens scrolled below the calendar.
 * Picking a day reports it through [onDateSelect]; the owner recomputes the candidates.
 */
@Composable
internal fun RecommendationContent(
    uiState: RecommendationUiState,
    onDateSelect: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    // Not a trailing event lambda: the last slot is reserved for content lambdas.
    onMarkPieceLaundry: (pieceId: Long, days: Int) -> Unit = { _, _ -> },
) {
    val selectedDate = uiState.selectedDate
    val dayWeather = uiState.weather.dayWeatherFor(selectedDate, uiState.today)

    // Opens scrolled below the calendar (item 1); the lazy-list state saver keeps the position.
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = 1)
    val headerPull = rememberCalendarHeaderPull(listState)

    LazyColumn(
        modifier =
            modifier
                .fillMaxSize()
                .nestedScroll(headerPull.connection)
                .testTag("recommendation_list"),
        state = listState,
        contentPadding = PaddingValues(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            RecommendationCalendar(
                selectedDate = selectedDate,
                today = uiState.today,
                onDateSelect = onDateSelect,
                modifier =
                    Modifier
                        .centredWithMaxWidth(SUGGESTION_MAX_WIDTH)
                        .padding(horizontal = ScreenHorizontalMargin),
                forecastDates =
                    uiState.weather
                        ?.forecastDates(uiState.today)
                        .orEmpty()
                        .toImmutableSet(),
                headerVisible = headerPull.headerVisible,
            )
        }
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LocationNote(
                    locationName = uiState.locationName,
                    dayWeather = dayWeather,
                    isCurrentLocation = uiState.isCurrentLocation,
                    modifier =
                        Modifier
                            .centredWithMaxWidth(SUGGESTION_MAX_WIDTH)
                            .padding(horizontal = ScreenHorizontalMargin),
                )
                Spacer(Modifier.height(16.dp))
                CandidatePager(
                    candidates = uiState.candidates.toImmutableList(),
                    typeById = uiState.typeById.toImmutableMap(),
                    hasForecast = dayWeather.tempC != null,
                    selectedDate = selectedDate,
                    onMarkPieceLaundry = onMarkPieceLaundry,
                )
                Spacer(Modifier.height(16.dp))
                FeedbackButton()
            }
        }
    }
}
