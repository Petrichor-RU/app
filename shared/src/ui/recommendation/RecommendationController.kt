package nl.petrichor.app.ui.recommendation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.todayIn
import nl.petrichor.app.data.outfit.ModelState
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.OutfitLogRepository
import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.recommendation.RecommendationEngine
import nl.petrichor.app.data.recommendation.RecommendationInput
import nl.petrichor.app.data.recommendation.WEARING_HOURS
import nl.petrichor.app.data.recommendation.dayWeatherFor
import nl.petrichor.app.data.recommendation.tempC
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeCatalog
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.WardrobeRepository
import nl.petrichor.app.data.weather.WeatherSnapshot
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** How often the controller re-reads today's date, so the screen moves on after midnight. */
private val TODAY_REFRESH_INTERVAL = 1.minutes

/** How long the ranking keeps running after the Suggestions tab is left, so a quick return is instant. */
private val STATE_KEEP_ALIVE = 5.seconds

/**
 * Everything the Suggestions tab reads, bundled so tests can pass fakes. [today] should emit
 * the current date on collection and again whenever it changes.
 */
internal data class RecommendationSources(
    val allClothing: Flow<List<ClothingPiece>>,
    val typeCatalog: Flow<ClothingTypeCatalog>,
    val entries: Flow<List<OutfitEntryWithPieces>>,
    val surveyedCount: Flow<Int>,
    val modelState: Flow<ModelState?>,
    val laundryVersion: Flow<Int>,
    val today: Flow<LocalDate>,
    val markPieceLaundry: suspend (pieceId: Long, days: Int) -> Unit,
) {
    companion object {
        /** Production sources: the repositories plus a minute-by-minute local date. */
        fun fromRepositories(): RecommendationSources {
            val wardrobe = WardrobeRepository()
            val outfits = OutfitLogRepository()
            return RecommendationSources(
                allClothing = wardrobe.getAllClothing(),
                typeCatalog = wardrobe.getClothingTypeCatalog(),
                entries = outfits.entries,
                surveyedCount = outfits.surveyedCount,
                modelState = outfits.modelState,
                laundryVersion = combine(outfits.laundryVersion, wardrobe.laundryVersion) { outfit, piece -> outfit + piece },
                today = localDateTicker(),
                markPieceLaundry = wardrobe::markLaundry,
            )
        }

        /** Emits the local date on collection (so also on returning to the app) and on each change. */
        private fun localDateTicker(): Flow<LocalDate> =
            flow {
                while (true) {
                    emit(Clock.System.todayIn(TimeZone.currentSystemDefault()))
                    delay(TODAY_REFRESH_INTERVAL)
                }
            }.distinctUntilChanged()
    }
}

/** Wardrobe and journal data the engine needs, combined once per change. */
private class EngineData(
    val pieces: List<ClothingPiece>,
    val typeById: Map<Long, ClothingTypeWithSupertype>,
    val entries: List<OutfitEntryWithPieces>,
    val surveyedCount: Int,
    val modelState: ModelState?,
)

/** What the Suggestions tab shows for the selected day. */
internal data class RecommendationState(
    val today: LocalDate,
    val selectedDate: LocalDate,
    val candidates: List<OutfitCandidate>,
    val typeById: Map<Long, ClothingTypeWithSupertype>,
    val laundryVersion: Int,
)

/**
 * View model of the Suggestions tab. Combines the wardrobe, journal, shared weather, today's
 * date and the selected calendar day, and runs the recommendation engine for that day on
 * [computeDispatcher], so ranking never blocks the UI thread.
 *
 * The selection is kept as "an explicit day or null"; null means today, so a screen left open
 * overnight moves on to the new day by itself.
 *
 * @param recommend suspending engine call, defaulting to
 *   [RecommendationEngine.recommendOutfitsSuspending] and injectable for tests.
 * @param timeZone and [clock] decide when laundry counts as finished for a later day.
 */
internal class RecommendationController(
    private val sources: RecommendationSources = RecommendationSources.fromRepositories(),
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val recommend: suspend (RecommendationInput) -> List<OutfitCandidate> = RecommendationEngine::recommendOutfitsSuspending,
    private val timeZone: TimeZone = TimeZone.currentSystemDefault(),
    private val clock: () -> Instant = { Clock.System.now() },
) : ViewModel() {
    private val weather = MutableStateFlow<WeatherSnapshot?>(null)
    private val explicitDate = MutableStateFlow<LocalDate?>(null)

    private val engineData: Flow<EngineData> =
        combine(
            sources.allClothing,
            sources.typeCatalog,
            sources.entries,
            sources.surveyedCount,
            sources.modelState,
        ) { pieces, catalog, entries, surveyed, model -> EngineData(pieces, catalog.byId, entries, surveyed, model) }

    /** The state for the selected day; collect it with the screen's lifecycle. */
    val state: Flow<RecommendationState> =
        combine(engineData, sources.laundryVersion, weather, explicitDate, sources.today) { data, laundry, snapshot, chosen, today ->
            val date = chosen ?: today
            RecommendationState(
                today = today,
                selectedDate = date,
                candidates = recommend(inputFor(data, snapshot, date, today)),
                typeById = data.typeById,
                laundryVersion = laundry,
            )
        }.flowOn(computeDispatcher)

    /**
     * [state] shared for the screen: the last ranking survives a tab switch (no spinner, no
     * re-ranking) and the work stops [STATE_KEEP_ALIVE] after the tab is gone. Null until the
     * first ranking is ready.
     */
    val uiState: StateFlow<RecommendationState?> =
        state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STATE_KEEP_ALIVE.inWholeMilliseconds), null)

    /** Hands the app-shell's shared weather to the controller. */
    fun setWeather(snapshot: WeatherSnapshot?) {
        weather.value = snapshot
    }

    /** Selects a calendar day; selecting [today] goes back to following the current date. */
    fun selectDate(
        date: LocalDate,
        today: LocalDate,
    ) {
        explicitDate.value = date.takeIf { it != today }
    }

    fun markPieceLaundry(
        pieceId: Long,
        days: Int,
    ) {
        viewModelScope.launch { sources.markPieceLaundry(pieceId, days) }
    }

    private fun inputFor(
        data: EngineData,
        snapshot: WeatherSnapshot?,
        date: LocalDate,
        today: LocalDate,
    ): RecommendationInput {
        val dayWeather = snapshot.dayWeatherFor(date, today)
        return RecommendationInput(
            date = date,
            today = today,
            tempC = dayWeather.tempC,
            isRainy = dayWeather.isRainy,
            wardrobePieces = data.pieces,
            typeById = data.typeById,
            entries = data.entries,
            surveyedCount = data.surveyedCount,
            modelState = data.modelState,
            nowEpochMs = laundryCheckTime(date, today),
        )
    }

    /**
     * The moment laundry is checked against: now for today, but for a later day the start of
     * that day's wearing hours, so a piece that will be back from the laundry by then can be
     * suggested for it.
     */
    private fun laundryCheckTime(
        date: LocalDate,
        today: LocalDate,
    ): Long {
        val now = clock().toEpochMilliseconds()
        if (date <= today) return now
        val dressing = LocalDateTime(date, LocalTime(WEARING_HOURS.first, 0)).toInstant(timeZone)
        return maxOf(now, dressing.toEpochMilliseconds())
    }
}
