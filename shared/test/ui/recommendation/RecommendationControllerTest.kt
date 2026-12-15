package nl.petrichor.app.ui.recommendation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.yield
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import nl.petrichor.app.data.outfit.FakeOutfitDao
import nl.petrichor.app.data.outfit.OutfitLogRepository
import nl.petrichor.app.data.recommendation.RecommendationInput
import nl.petrichor.app.data.wardrobe.ClothingTypeCatalog
import nl.petrichor.app.data.wardrobe.FakeClothingDao
import nl.petrichor.app.data.wardrobe.WardrobeRepository
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.ForecastDay
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.data.weather.WeatherSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class) // UnconfinedTestDispatcher
class RecommendationControllerTest {
    private val today = LocalDate(2026, 12, 1)
    private val tomorrow = LocalDate(2026, 12, 2)

    // Today averages (2 + 8) / 2 = 5 °C, tomorrow (14 + 20) / 2 = 17 °C (no hourly data).
    private val weather =
        WeatherSnapshot(
            place = Place("Amsterdam", Coordinates(52.37, 4.89)),
            temperature = 5,
            feelsLike = 3,
            description = "Clear sky",
            icon = "01d",
            conditionId = 800,
            humidity = 70,
            windSpeedMs = 3.0,
            forecast =
                listOf(
                    ForecastDay(today.toString(), min = 2, max = 8, icon = "01d", conditionId = 800),
                    ForecastDay(tomorrow.toString(), min = 14, max = 20, icon = "01d", conditionId = 800),
                ),
        )

    private val todayFlow = MutableStateFlow(today)
    private val inputs = mutableListOf<RecommendationInput>()

    private fun controller(dispatcher: TestDispatcher) =
        RecommendationController(
            sources =
                RecommendationSources(
                    allClothing = flowOf(emptyList()),
                    typeCatalog = flowOf(ClothingTypeCatalog.EMPTY),
                    entries = flowOf(emptyList()),
                    laundryVersion = flowOf(0),
                    today = todayFlow,
                    markPieceLaundry = { _, _ -> },
                ),
            computeDispatcher = dispatcher,
            recommend = { input ->
                inputs += input
                emptyList()
            },
            timeZone = TimeZone.UTC,
            clock = { now },
        ).also { it.setWeather(weather) }

    // Midday today, UTC.
    private val now = Instant.parse("2026-12-01T12:00:00Z")

    @Test
    fun `laundry is checked now for today and at tomorrow's dressing time for tomorrow`() =
        runTest {
            val controller = controller(UnconfinedTestDispatcher(testScheduler))
            controller.state.first()
            assertEquals(now.toEpochMilliseconds(), inputs.last().nowEpochMs)

            controller.selectDate(tomorrow, today)
            controller.state.first()

            // A piece back from the laundry by 08:00 tomorrow can be suggested for tomorrow.
            assertEquals(Instant.parse("2026-12-02T08:00:00Z").toEpochMilliseconds(), inputs.last().nowEpochMs)
        }

    @Test
    fun `the shared state keeps its ranking through a short gap between collectors`() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            try {
                val controller = controller(UnconfinedTestDispatcher(testScheduler))
                val first = backgroundScope.launch { controller.uiState.collect {} }
                runCurrent()
                val ranked = assertNotNull(controller.uiState.value)
                val rankings = inputs.size

                // As when the Suggestions tab is left and opened again within a few seconds.
                first.cancel()
                advanceTimeBy(2.seconds)
                backgroundScope.launch { controller.uiState.collect {} }
                runCurrent()

                assertEquals(ranked, controller.uiState.value)
                assertEquals(rankings, inputs.size)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `opens on today with today's weather`() =
        runTest {
            val state = controller(UnconfinedTestDispatcher(testScheduler)).state.first()

            assertEquals(today, state.selectedDate)
            assertEquals(now.toEpochMilliseconds(), inputs.last().nowEpochMs)
            assertEquals(5.0, inputs.last().tempC)
        }

    @Test
    fun `selecting another day ranks outfits for that day's weather`() =
        runTest {
            val controller = controller(UnconfinedTestDispatcher(testScheduler))

            controller.selectDate(tomorrow, today)
            val state = controller.state.first()

            assertEquals(tomorrow, state.selectedDate)
            assertEquals(Instant.parse("2026-12-02T08:00:00Z").toEpochMilliseconds(), inputs.last().nowEpochMs)
            assertEquals(17.0, inputs.last().tempC)
        }

    @Test
    fun `selecting today again goes back to following the current date`() =
        runTest {
            val controller = controller(UnconfinedTestDispatcher(testScheduler))
            controller.selectDate(tomorrow, today)

            controller.selectDate(today, today)

            assertEquals(today, controller.state.first().selectedDate)
        }

    @Test
    fun `when the date rolls over the screen moves to the new today`() =
        runTest {
            val controller = controller(UnconfinedTestDispatcher(testScheduler))

            todayFlow.value = tomorrow
            val state = controller.state.first()

            assertEquals(tomorrow, state.today)
            assertEquals(tomorrow, state.selectedDate)
            assertEquals(now.toEpochMilliseconds(), inputs.last().nowEpochMs)
        }

    @Test
    fun `a day without forecast has no temperature for the engine`() =
        runTest {
            val controller = controller(UnconfinedTestDispatcher(testScheduler))

            controller.selectDate(LocalDate(2026, 12, 20), today)
            controller.state.first()

            assertEquals(null, inputs.last().tempC)
        }

    @Test
    fun `suspending recommendation callback runs and yields cleanly`() =
        runTest {
            var yielded = false
            val controller =
                RecommendationController(
                    sources =
                        RecommendationSources(
                            allClothing = flowOf(emptyList()),
                            typeCatalog = flowOf(ClothingTypeCatalog.EMPTY),
                            entries = flowOf(emptyList()),
                            laundryVersion = flowOf(0),
                            today = todayFlow,
                            markPieceLaundry = { _, _ -> },
                        ),
                    computeDispatcher = UnconfinedTestDispatcher(testScheduler),
                    recommend = { input ->
                        yield()
                        yielded = true
                        inputs += input
                        emptyList()
                    },
                    timeZone = TimeZone.UTC,
                    clock = { now },
                ).also { it.setWeather(weather) }

            val state = controller.state.first()

            assertEquals(true, yielded)
            assertEquals(today, state.selectedDate)
        }

    @Test
    fun `fromRepositories observes laundry version bumps from shared wardrobe and outfit repositories`() =
        runTest {
            val dispatcher = UnconfinedTestDispatcher(testScheduler)
            val clothingDao = FakeClothingDao()
            val outfitDao = FakeOutfitDao()
            val sharedWardrobe = WardrobeRepository(clothingDao, outfitDao, ioDispatcher = dispatcher)
            val sharedOutfits = OutfitLogRepository(outfitDao, ioDispatcher = dispatcher)

            val sources = RecommendationSources.fromRepositories(wardrobe = sharedWardrobe, outfits = sharedOutfits)
            assertEquals(0, sources.laundryVersion.first())

            sharedWardrobe.markLaundry(pieceId = 1L, days = 2)
            assertEquals(1, sources.laundryVersion.first())

            sharedOutfits.markOutfitLaundry(entryId = 5L, days = 1)
            assertEquals(2, sources.laundryVersion.first())

            sharedWardrobe.clearLaundry(pieceId = 1L)
            assertEquals(3, sources.laundryVersion.first())
        }
}
