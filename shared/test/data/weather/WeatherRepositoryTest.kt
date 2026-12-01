package nl.petrichor.app.data.weather

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class WeatherRepositoryTest {
    private val place = Place("Amsterdam", Coordinates(52.37, 4.89))

    /** One forecast slot starting at the UTC instant [utc]. */
    private data class Slot(
        val utc: String,
        val temp: Double,
        val conditionId: Int = 800,
        val icon: String = "01d",
        val pop: Double = 0.0,
        val rainMm: Double? = null,
    )

    private fun currentJson(temp: Double = 9.6) =
        """
        {"weather":[{"id":500,"description":"light rain","icon":"10d"}],
         "main":{"temp":$temp,"feels_like":6.2,"humidity":81},
         "wind":{"speed":5.4},"name":"ignored"}
        """.trimIndent()

    private fun forecastJson(
        slots: List<Slot>,
        timezone: Long? = 3600,
    ): String {
        val list =
            slots.joinToString(",") { slot ->
                val rain = slot.rainMm?.let { ""","rain":{"3h":$it}""" }.orEmpty()
                """{"dt":${Instant.parse(slot.utc).epochSeconds},
                   "main":{"temp":${slot.temp},"feels_like":${slot.temp - 2},"humidity":70},
                   "weather":[{"id":${slot.conditionId},"icon":"${slot.icon}"}],
                   "wind":{"speed":4.0},"pop":${slot.pop}$rain}"""
            }
        val city = timezone?.let { """"city":{"timezone":$it}""" } ?: """"city":{}"""
        return """{"list":[$list],$city}"""
    }

    private fun repository(
        forecast: String,
        current: String = currentJson(),
        status: HttpStatusCode = HttpStatusCode.OK,
        apiKey: String = "test-key",
        onRequest: () -> Unit = {},
    ): WeatherRepository {
        val engine =
            MockEngine { request ->
                onRequest()
                val body = if (request.url.encodedPath.endsWith("/forecast")) forecast else current
                respond(body, status)
            }
        return WeatherRepository(HttpClient(engine), apiKey)
    }

    private suspend fun loadFailure(repository: WeatherRepository): WeatherFailure {
        val error = repository.load(place).exceptionOrNull()
        assertIs<WeatherLoadException>(error)
        return error.failure
    }

    @Test
    fun `slots are grouped by the location's local date, not the UTC date`() =
        runTest {
            // 23:00 UTC is already 00:00 the next day at UTC+1.
            val slots = listOf(Slot("2026-12-01T21:00:00Z", 6.0), Slot("2026-12-01T23:00:00Z", 4.0))

            val snapshot = repository(forecastJson(slots)).load(place).getOrThrow()

            assertEquals(listOf("2026-12-01", "2026-12-02"), snapshot.forecast.map { it.label })
            assertEquals(0, snapshot.hourly[1].localDateTime.hour)
        }

    @Test
    fun `a day's min and max span all of its slots`() =
        runTest {
            val slots =
                listOf(
                    Slot("2026-12-02T05:00:00Z", 2.2),
                    Slot("2026-12-02T11:00:00Z", 8.4),
                    Slot("2026-12-02T17:00:00Z", 5.0),
                )

            val day =
                repository(forecastJson(slots))
                    .load(place)
                    .getOrThrow()
                    .forecast
                    .single()

            assertEquals(2, day.min)
            assertEquals(8, day.max)
        }

    @Test
    fun `temperatures are rounded rather than truncated`() =
        runTest {
            val snapshot =
                repository(forecastJson(listOf(Slot("2026-12-02T11:00:00Z", -0.6))), currentJson(temp = 9.6))
                    .load(place)
                    .getOrThrow()

            assertEquals(10, snapshot.temperature)
            assertEquals(-1, snapshot.forecast.single().max)
        }

    @Test
    fun `daytime rain decides the day's condition even when midday is dry`() =
        runTest {
            val slots =
                listOf(
                    Slot("2026-12-02T11:00:00Z", 8.0, conditionId = 800, icon = "01d"),
                    Slot("2026-12-02T14:00:00Z", 7.0, conditionId = 500, icon = "10d", pop = 0.7),
                    Slot("2026-12-02T17:00:00Z", 6.0, conditionId = 501, icon = "10d", pop = 0.4),
                )

            val day =
                repository(forecastJson(slots))
                    .load(place)
                    .getOrThrow()
                    .forecast
                    .single()

            assertEquals(500, day.conditionId)
        }

    @Test
    fun `a dry day takes the condition of the slot nearest midday`() =
        runTest {
            val slots =
                listOf(
                    Slot("2026-12-02T05:00:00Z", 3.0, conditionId = 701, icon = "50d"),
                    Slot("2026-12-02T11:00:00Z", 8.0, conditionId = 801, icon = "02d"),
                )

            val day =
                repository(forecastJson(slots))
                    .load(place)
                    .getOrThrow()
                    .forecast
                    .single()

            assertEquals(801, day.conditionId)
        }

    @Test
    fun `hourly slots keep rain chance and amount`() =
        runTest {
            val slot = Slot("2026-12-02T14:00:00Z", 7.0, conditionId = 500, icon = "10d", pop = 0.7, rainMm = 1.5)

            val hourly =
                repository(forecastJson(listOf(slot)))
                    .load(place)
                    .getOrThrow()
                    .hourly
                    .single()

            assertEquals(0.7, hourly.precipitationChance)
            assertEquals(1.5, hourly.precipitationMm)
        }

    @Test
    fun `the forecast is capped at five local days`() =
        runTest {
            val slots = (1..7).map { day -> Slot("2026-12-0${day}T11:00:00Z", 5.0) }

            val forecast = repository(forecastJson(slots)).load(place).getOrThrow().forecast

            assertEquals(FORECAST_DAYS, forecast.size)
        }

    @Test
    fun `a missing timezone falls back to UTC and is marked unknown`() =
        runTest {
            val slots = listOf(Slot("2026-12-01T23:00:00Z", 4.0))

            val snapshot = repository(forecastJson(slots, timezone = null)).load(place).getOrThrow()

            assertFalse(snapshot.utcOffsetKnown)
            assertEquals("2026-12-01", snapshot.forecast.single().label)
        }

    @Test
    fun `a rejected key is reported as an invalid key`() =
        runTest {
            assertEquals(WeatherFailure.INVALID_API_KEY, loadFailure(repository("{}", status = HttpStatusCode.Unauthorized)))
        }

    @Test
    fun `rate limiting and server errors are told apart`() =
        runTest {
            assertEquals(WeatherFailure.RATE_LIMITED, loadFailure(repository("{}", status = HttpStatusCode.TooManyRequests)))
            assertEquals(WeatherFailure.SERVICE_ERROR, loadFailure(repository("{}", status = HttpStatusCode.BadGateway)))
        }

    @Test
    fun `a malformed body is an unexpected response instead of a crash`() =
        runTest {
            assertEquals(WeatherFailure.UNEXPECTED_RESPONSE, loadFailure(repository("""{"list":"nope"}""")))
        }

    @Test
    fun `a transport failure is reported as a network problem`() =
        runTest {
            val engine = MockEngine { error("connection refused") }

            assertEquals(WeatherFailure.NETWORK, loadFailure(WeatherRepository(HttpClient(engine), "test-key")))
        }

    @Test
    fun `a blank key fails without making any request`() =
        runTest {
            var requests = 0

            val failure = loadFailure(repository("{}", apiKey = " ", onRequest = { requests++ }))

            assertEquals(WeatherFailure.MISSING_API_KEY, failure)
            assertTrue(requests == 0)
        }
}
