package nl.petrichor.app.data.weather

import kotlinx.datetime.FixedOffsetTimeZone
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Instant

/** Number of local days shown as the forecast. */
internal const val FORECAST_DAYS = 5

/** Local hours (inclusive) that count as "daytime" when choosing a day's icon. */
private val DAYTIME_HOURS = 6..21
private const val MIDDAY_HOUR = 12

/**
 * Builds the app's [WeatherSnapshot] from the two OpenWeather payloads.
 *
 * The forecast's 3-hourly slots are converted to the location's local time (the forecast's
 * `city.timezone` offset; UTC when absent) and grouped by local date, so each [ForecastDay]
 * covers one real calendar day with min/max taken over all of that day's slots. Today's entry
 * only covers the slots still ahead. Temperatures are rounded, not truncated.
 */
internal fun buildWeatherSnapshot(
    place: Place,
    current: CurrentWeatherDto,
    forecast: ForecastDto,
): WeatherSnapshot {
    val condition =
        current.weather.firstOrNull()
            ?: throw WeatherLoadException(WeatherFailure.UNEXPECTED_RESPONSE)
    val offsetSeconds = forecast.city.timezone
    val zone = offsetSeconds?.let { FixedOffsetTimeZone(UtcOffset(seconds = it.toInt())) } ?: TimeZone.UTC
    val hourly = forecast.list.sortedBy { it.dt }.mapNotNull { it.toHourlySlot(zone) }
    return WeatherSnapshot(
        place = place,
        temperature = current.main.temp.roundToInt(),
        feelsLike = current.main.feelsLike.roundToInt(),
        description = condition.description.replaceFirstChar { it.uppercase() },
        icon = condition.icon,
        conditionId = condition.id,
        humidity = current.main.humidity,
        windSpeedMs = current.wind.speed,
        forecast = dailyForecast(hourly),
        utcOffsetSeconds = offsetSeconds ?: 0,
        utcOffsetKnown = offsetSeconds != null,
        hourly = hourly,
    )
}

/** Converts one forecast slot; null when it carries no condition entry. */
private fun ForecastSlotDto.toHourlySlot(zone: TimeZone): HourlySlot? {
    val condition = weather.firstOrNull() ?: return null
    return HourlySlot(
        epochSeconds = dt,
        localDateTime = Instant.fromEpochSeconds(dt).toLocalDateTime(zone),
        temperatureC = main.temp,
        feelsLikeC = main.feelsLike,
        precipitationChance = pop,
        precipitationMm = (rain?.threeHours ?: 0.0) + (snow?.threeHours ?: 0.0),
        windSpeedMs = wind.speed,
        conditionId = condition.id,
        icon = condition.icon,
    )
}

/** Groups time-ordered [hourly] slots into the first [FORECAST_DAYS] local days. */
internal fun dailyForecast(hourly: List<HourlySlot>): List<ForecastDay> =
    hourly
        .groupBy { it.localDateTime.date }
        .entries
        .take(FORECAST_DAYS)
        .map { (date, slots) ->
            val representative = representativeSlot(slots)
            ForecastDay(
                label = date.toString(),
                min = slots.minOf { it.temperatureC }.roundToInt(),
                max = slots.maxOf { it.temperatureC }.roundToInt(),
                icon = representative.icon,
                conditionId = representative.conditionId,
            )
        }

/**
 * The slot whose condition stands for the whole day: the most likely rainy daytime slot when
 * rain is forecast during the day (so a dry noon cannot hide an afternoon downpour), otherwise
 * the slot closest to midday.
 */
private fun representativeSlot(slots: List<HourlySlot>): HourlySlot {
    val rainyDaytime =
        slots.filter { slot ->
            slot.localDateTime.hour in DAYTIME_HOURS &&
                WeatherConditions.from(slot.conditionId, slot.icon)?.isRainy == true
        }
    return rainyDaytime.maxByOrNull { it.precipitationChance }
        ?: slots.minBy { abs(it.localDateTime.hour - MIDDAY_HOUR) }
}
