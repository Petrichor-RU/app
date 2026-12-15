package nl.petrichor.app.data.recommendation

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.ForecastDay
import nl.petrichor.app.data.weather.HourlySlot
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.data.weather.WeatherSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DayWeatherTest {
    private val today = LocalDate(2026, 12, 1)
    private val tomorrow = LocalDate(2026, 12, 2)

    private fun slot(
        date: LocalDate,
        hour: Int,
        temp: Double,
        feelsLike: Double = temp - 2.0,
        pop: Double = 0.0,
        conditionId: Int = 800,
    ) = HourlySlot(
        epochSeconds = 0,
        localDateTime = LocalDateTime(date, LocalTime(hour, 0)),
        temperatureC = temp,
        feelsLikeC = feelsLike,
        precipitationChance = pop,
        precipitationMm = 0.0,
        windSpeedMs = 3.0,
        conditionId = conditionId,
        icon = "",
    )

    private fun snapshot(
        hourly: List<HourlySlot>,
        current: Int = 5,
        currentFeelsLike: Int = current - 2,
        description: String = "Clear sky",
        icon: String = "01d",
        conditionId: Int = 800,
        forecast: List<ForecastDay> =
            listOf(
                ForecastDay(today.toString(), min = 2, max = 8, icon = "01d", conditionId = 800),
                ForecastDay(tomorrow.toString(), min = 1, max = 11, icon = "01d", conditionId = 800),
            ),
    ) = WeatherSnapshot(
        place = Place("Amsterdam", Coordinates(52.37, 4.89)),
        temperature = current,
        feelsLike = currentFeelsLike,
        description = description,
        icon = icon,
        conditionId = conditionId,
        humidity = 70,
        windSpeedMs = 3.0,
        forecast = forecast,
        hourly = hourly,
    )

    private val coldMorningMildAfternoon =
        listOf(
            slot(tomorrow, 5, 1.0),
            slot(tomorrow, 8, 3.0),
            slot(tomorrow, 11, 9.0),
            slot(tomorrow, 14, 11.0),
            slot(tomorrow, 17, 9.0),
            slot(tomorrow, 20, 6.0),
            slot(tomorrow, 23, 4.0),
        )

    @Test
    fun `a likely snowfall does not count as rain but a likely shower under clouds does`() {
        val snow = listOf(slot(tomorrow, 11, -1.0, pop = 0.9, conditionId = 601))
        val showerUnderClouds = listOf(slot(tomorrow, 11, 8.0, pop = 0.7, conditionId = 804))

        assertFalse(snapshot(snow).dayWeatherFor(tomorrow, today).isRainy)
        assertTrue(snapshot(showerUnderClouds).dayWeatherFor(tomorrow, today).isRainy)
    }

    @Test
    fun `engine temperature prefers wearing-hours feels-like mean over air mean and min-max midpoint`() {
        val day = snapshot(coldMorningMildAfternoon).dayWeatherFor(tomorrow, today)

        // Air mean over 08:00..20:00: (3 + 9 + 11 + 9 + 6) / 5 = 7.6; feels-like is 2C colder: 5.6.
        assertEquals(7.6, assertNotNull(day.wearingHoursTempC), 1e-9)
        assertEquals(5.6, assertNotNull(day.wearingHoursFeelsLikeC), 1e-9)
        assertEquals(5.6, assertNotNull(day.tempC), 1e-9)
        // The displayed range is still the whole day's air min/max.
        assertEquals(1, day.minTemperature)
        assertEquals(11, day.maxTemperature)
    }

    @Test
    fun `tempC fallback chain resolves feels-like then air mean then min-max midpoint then single bound`() {
        assertEquals(
            8.0,
            DayWeather(
                minTemperature = 2,
                maxTemperature = 14,
                wearingHoursTempC = 10.0,
                wearingHoursFeelsLikeC = 8.0,
            ).tempC,
        )
        assertEquals(
            10.0,
            DayWeather(
                minTemperature = 2,
                maxTemperature = 14,
                wearingHoursTempC = 10.0,
                wearingHoursFeelsLikeC = null,
            ).tempC,
        )
        assertEquals(8.0, DayWeather(minTemperature = 2, maxTemperature = 14).tempC)
        assertEquals(2.0, DayWeather(minTemperature = 2).tempC)
        assertEquals(14.0, DayWeather(maxTemperature = 14).tempC)
        assertNull(DayWeather().tempC)
    }

    @Test
    fun `rain only counts when likely during the wearing hours`() {
        val earlyShower = listOf(slot(tomorrow, 5, 4.0, pop = 0.9), slot(tomorrow, 11, 8.0, pop = 0.2))
        val afternoonRain = listOf(slot(tomorrow, 11, 8.0), slot(tomorrow, 14, 8.0, pop = 0.6))
        val slightChance = listOf(slot(tomorrow, 14, 8.0, pop = 0.3))

        assertFalse(snapshot(earlyShower).dayWeatherFor(tomorrow, today).isRainy)
        assertTrue(snapshot(afternoonRain).dayWeatherFor(tomorrow, today).isRainy)
        assertFalse(snapshot(slightChance).dayWeatherFor(tomorrow, today).isRainy)
    }

    @Test
    fun `today blends current feels-like with the remaining wearing-hour slots`() {
        val laterToday = listOf(slot(today, 14, 9.0, feelsLike = 7.0), slot(today, 17, 7.0, feelsLike = 5.0))

        val day = snapshot(laterToday, current = 5, currentFeelsLike = 3).dayWeatherFor(today, today)

        // Air mean: (9 + 7 + 5) / 3 = 7.0; feels-like mean: (7 + 5 + 3) / 3 = 5.0.
        assertEquals(7.0, assertNotNull(day.wearingHoursTempC), 1e-9)
        assertEquals(5.0, assertNotNull(day.wearingHoursFeelsLikeC), 1e-9)
        assertEquals(5.0, assertNotNull(day.tempC), 1e-9)
    }

    @Test
    fun `current rain makes today rainy even when the coming slots are dry`() {
        val day = snapshot(listOf(slot(today, 17, 7.0)), description = "Light rain").dayWeatherFor(today, today)

        assertTrue(day.isRainy)
    }

    @Test
    fun `without wearing-hour slots the min-max midpoint is used`() {
        // Late evening: only a night slot is left for today.
        val day = snapshot(listOf(slot(today, 23, 3.0)), current = 4).dayWeatherFor(today, today)

        assertEquals(5.0, assertNotNull(day.tempC), 1e-9) // (2 + 8) / 2
    }

    @Test
    fun `a snapshot without hourly data keeps the forecast day's values`() {
        val rainyForecast =
            listOf(ForecastDay(tomorrow.toString(), min = 4, max = 10, icon = "10d", conditionId = 500))

        val day = snapshot(emptyList(), forecast = rainyForecast).dayWeatherFor(tomorrow, today)

        assertEquals(7.0, assertNotNull(day.tempC), 1e-9)
        assertTrue(day.isRainy)
    }

    @Test
    fun `current drizzle makes today rainy even without wearing-hour slots or rainy forecast day`() {
        val day =
            snapshot(
                hourly = emptyList(),
                description = "light drizzle",
                icon = "09d",
                conditionId = 300,
                forecast = listOf(ForecastDay(today.toString(), min = 6, max = 12, icon = "01d", conditionId = 800)),
            ).dayWeatherFor(today, today)

        assertTrue(day.isRainy)
    }
}
