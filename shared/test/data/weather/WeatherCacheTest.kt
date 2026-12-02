package nl.petrichor.app.data.weather

import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import nl.petrichor.app.ui.weather.updatedAgoText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class WeatherCacheTest {
    private val place = Place("Amsterdam", Coordinates(52.37, 4.89), countryCode = "NL")
    private val now = Instant.parse("2026-12-01T12:00:00Z")

    private val snapshot =
        WeatherSnapshot(
            place = place,
            temperature = 9,
            feelsLike = 6,
            description = "Light rain",
            icon = "10d",
            conditionId = 500,
            humidity = 81,
            windSpeedMs = 5.4,
            forecast = listOf(ForecastDay("2026-12-01", 5, 11, "10d", 500)),
            utcOffsetSeconds = 3600,
            utcOffsetKnown = true,
            hourly =
                listOf(
                    HourlySlot(
                        epochSeconds = 1_796_119_200,
                        localDateTime = LocalDateTime(2026, 12, 1, 15, 0),
                        temperatureC = 8.4,
                        feelsLikeC = 5.9,
                        precipitationChance = 0.7,
                        precipitationMm = 1.5,
                        windSpeedMs = 6.1,
                        conditionId = 500,
                        icon = "10d",
                    ),
                ),
        )

    @Test
    fun `a cached snapshot survives the stored JSON format unchanged`() {
        val cached = CachedWeather(place, snapshot, now.toEpochMilliseconds())

        val restored = Json.decodeFromString<CachedWeather>(Json.encodeToString(cached))

        assertEquals(cached, restored)
    }

    @Test
    fun `cache is usable only for the same selection and up to a day old`() {
        val cached = CachedWeather(place, snapshot, now.toEpochMilliseconds())

        assertTrue(cached.usableFor(place, now + 23.hours))
        assertFalse(cached.usableFor(place, now + 25.hours))
        assertFalse(cached.usableFor(null, now))
    }

    @Test
    fun `age text uses minutes within the hour and hours after`() {
        assertTrue(updatedAgoText(now, now + 5.minutes).contains("5 min"))
        assertTrue(updatedAgoText(now, now + 2.hours + 10.minutes).contains("2 h"))
        // A clock that moved backwards never yields a negative age.
        assertEquals(updatedAgoText(now, now), updatedAgoText(now, now - 3.minutes))
    }
}
