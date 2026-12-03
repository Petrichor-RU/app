package nl.petrichor.app.data.recommendation

import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.weather.HourlySlot
import nl.petrichor.app.data.weather.WeatherCondition
import nl.petrichor.app.data.weather.WeatherConditions
import nl.petrichor.app.data.weather.WeatherSnapshot

/** Local hours (inclusive) when people are typically out in the clothes being suggested. */
internal val WEARING_HOURS = 8..20

/** Chance of precipitation from which a wearing-hours slot makes the day count as rainy. */
internal const val RAIN_CHANCE_THRESHOLD = 0.5

/**
 * Weather of one day as the Suggestions tab and the engine see it.
 *
 * @param isRainy whether rain is expected during [WEARING_HOURS] (or currently raining today).
 * @param minTemperature the day's minimum temperature, shown in the location note.
 * @param maxTemperature the day's maximum temperature, shown in the location note.
 * @param wearingHoursTempC mean air temperature over [WEARING_HOURS], when hourly data covers them.
 * @param wearingHoursFeelsLikeC mean feels-like temperature over [WEARING_HOURS], when hourly data
 *   covers them; preferred over [wearingHoursTempC] and the min/max midpoint by [tempC].
 */
internal data class DayWeather(
    val isRainy: Boolean = false,
    val minTemperature: Int? = null,
    val maxTemperature: Int? = null,
    val wearingHoursTempC: Double? = null,
    val wearingHoursFeelsLikeC: Double? = null,
)

/**
 * The effective temperature fed to the recommendation engine: mean feels-like temperature over
 * [WEARING_HOURS] when hourly data exists (incorporating wind chill and humidity), falling back
 * to mean air temperature over [WEARING_HOURS], then the min/max midpoint, then a single bound,
 * or null without data.
 */
internal val DayWeather.tempC: Double?
    get() =
        when {
            wearingHoursFeelsLikeC != null -> wearingHoursFeelsLikeC
            wearingHoursTempC != null -> wearingHoursTempC
            minTemperature != null && maxTemperature != null -> (minTemperature + maxTemperature) / 2.0
            minTemperature != null -> minTemperature.toDouble()
            maxTemperature != null -> maxTemperature.toDouble()
            else -> null
        }

internal fun WeatherSnapshot.forecastDates(today: LocalDate): Set<LocalDate> =
    forecast.mapNotNull { runCatching { LocalDate.parse(it.label) }.getOrNull() }.toSet() + today

/**
 * The [DayWeather] for [date]. With hourly slots inside the wearing hours, both air and
 * feels-like temperatures are averaged over those slots (today also counts the current reading,
 * since past slots are no longer in the forecast) and the day is rainy when any of them reaches
 * [RAIN_CHANCE_THRESHOLD] (or, today, when it is raining now). Without such slots — late evening
 * today, or a snapshot without hourly data — it falls back to the day's min/max and condition.
 */
@Suppress("ReturnCount") // early returns keep the date branches readable
internal fun WeatherSnapshot?.dayWeatherFor(
    date: LocalDate,
    today: LocalDate,
): DayWeather {
    if (this == null) return DayWeather()
    val forecastDay = forecast.firstOrNull { it.label == date.toString() }
    if (date != today && forecastDay == null) return DayWeather()
    val isToday = date == today
    val wearingSlots = wearingHourSlots(date)
    val rainingNow = isToday && WeatherConditions.isRainy(description, conditionId, icon)
    val isRainy =
        if (wearingSlots.isNotEmpty()) {
            rainingNow || wearingSlots.any { it.isLikelyRain() }
        } else {
            WeatherConditions.isRainy(
                description = description.takeIf { isToday },
                conditionId = forecastDay?.conditionId,
                iconCode = forecastDay?.icon,
            )
        }
    val wearingHoursTempC =
        if (wearingSlots.isNotEmpty()) {
            (wearingSlots.map { it.temperatureC } + listOfNotNull(temperature.toDouble().takeIf { isToday })).average()
        } else {
            null
        }
    val wearingHoursFeelsLikeC =
        if (wearingSlots.isNotEmpty()) {
            (wearingSlots.map { it.feelsLikeC } + listOfNotNull(feelsLike.toDouble().takeIf { isToday })).average()
        } else {
            null
        }
    return DayWeather(
        isRainy = isRainy,
        minTemperature = if (isToday) minOf(forecastDay?.min ?: temperature, temperature) else forecastDay?.min,
        maxTemperature = if (isToday) maxOf(forecastDay?.max ?: temperature, temperature) else forecastDay?.max,
        wearingHoursTempC = wearingHoursTempC,
        wearingHoursFeelsLikeC = wearingHoursFeelsLikeC,
    )
}

/**
 * A slot likely to bring rain: [RAIN_CHANCE_THRESHOLD] or more chance of precipitation, unless
 * that precipitation is snow. OpenWeather's chance covers rain and snow alike, while the app's
 * rainy flag ([nl.petrichor.app.data.weather.WeatherCondition.isRainy]) excludes snow; a cloudy
 * slot with a high chance still counts, since showers often fall under a cloud icon.
 */
private fun HourlySlot.isLikelyRain(): Boolean =
    precipitationChance >= RAIN_CHANCE_THRESHOLD && WeatherConditions.from(conditionId, icon) != WeatherCondition.SNOW

/** Hourly slots on [date] that start within the [WEARING_HOURS]. */
private fun WeatherSnapshot.wearingHourSlots(date: LocalDate): List<HourlySlot> =
    hourly.filter { it.localDateTime.date == date && it.localDateTime.hour in WEARING_HOURS }
