package nl.petrichor.app.ui.recommendation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.recommendation.RecommendationInput
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.ForecastDay
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.data.weather.WeatherSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals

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
                    clothingTypes = flowOf(emptyList()),
                    entries = flowOf(emptyList()),
                    surveyedCount = flowOf(0),
                    modelState = flowOf(null),
                    laundryVersion = flowOf(0),
                    today = todayFlow,
                    markPieceLaundry = { _, _ -> },
                ),
            computeDispatcher = dispatcher,
            recommend = { input ->
                inputs += input
                emptyList()
            },
        ).also { it.setWeather(weather) }

    @Test
    fun `opens on today with today's weather`() =
        runTest {
            val state = controller(UnconfinedTestDispatcher(testScheduler)).state.first()

            assertEquals(today, state.selectedDate)
            assertEquals(today, inputs.last().date)
            assertEquals(5.0, inputs.last().tempC)
        }

    @Test
    fun `selecting another day ranks outfits for that day's weather`() =
        runTest {
            val controller = controller(UnconfinedTestDispatcher(testScheduler))

            controller.selectDate(tomorrow, today)
            val state = controller.state.first()

            assertEquals(tomorrow, state.selectedDate)
            assertEquals(tomorrow, inputs.last().date)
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
            assertEquals(tomorrow, inputs.last().today)
        }

    @Test
    fun `a day without forecast has no temperature for the engine`() =
        runTest {
            val controller = controller(UnconfinedTestDispatcher(testScheduler))

            controller.selectDate(LocalDate(2026, 12, 20), today)
            controller.state.first()

            assertEquals(null, inputs.last().tempC)
        }
}
