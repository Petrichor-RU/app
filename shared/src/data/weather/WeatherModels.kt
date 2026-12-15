package nl.petrichor.app.data.weather

import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
data class Coordinates(
    val latitude: Double,
    val longitude: Double,
)

@Serializable // serialized into the saved_locations DataStore by SelectedLocationStore
data class Place(
    val name: String,
    val coordinates: Coordinates,
    /**
     * ISO-3166 alpha-2 country code of the place, when known. Comes from the OpenWeather
     * geocoding payload (search results) or the fallback place; legacy saved locations have
     * null and resolve lazily via reverse geocoding (see LocationSearchRepository). Used to
     * gate which affiliate store's sponsored items are shown (see data/affiliate).
     */
    val countryCode: String? = null,
)

@Serializable // cached in DataStore by WeatherCache
data class WeatherSnapshot(
    val place: Place,
    val temperature: Int,
    val feelsLike: Int,
    val description: String,
    val icon: String,
    /** OpenWeatherMap weather condition code (`weather[].id`, first entry is primary); see [WeatherConditions]. */
    val conditionId: Int,
    val humidity: Int,
    /** Mean wind speed in metres per second, as OpenWeather reports it in metric units. */
    val windSpeedMs: Double,
    val forecast: List<ForecastDay>,
    /** UTC offset of the snapshot's location in seconds, from the forecast payload's `city.timezone`. */
    val utcOffsetSeconds: Long = 0,
    /**
     * Whether [utcOffsetSeconds] is known. The default assumes "unknown"; the repository sets it
     * from the payload's presence, so a real UTC+0 location still counts as known. Consumed by
     * BackgroundConditionResolver to compute the location's local time for the background.
     */
    val utcOffsetKnown: Boolean = utcOffsetSeconds != 0L,
    /** The forecast's 3-hourly slots in time order (about five days); empty when unavailable. */
    val hourly: List<HourlySlot> = emptyList(),
)

private const val KMH_PER_METRE_PER_SECOND = 3.6

/** Converts a wind speed in metres per second to whole kilometres per hour. */
fun metresPerSecondToKmh(metresPerSecond: Double): Int = (metresPerSecond * KMH_PER_METRE_PER_SECOND).roundToInt()

/** [WeatherSnapshot.windSpeedMs] in whole kilometres per hour, for display. */
val WeatherSnapshot.windSpeedKmh: Int
    get() = metresPerSecondToKmh(windSpeedMs)

/**
 * One 3-hourly forecast slot.
 *
 * @param epochSeconds start of the slot (UTC epoch seconds, OpenWeather's `dt`).
 * @param localDateTime the slot's start in the location's local time.
 * @param precipitationChance probability of precipitation, 0.0–1.0 (OpenWeather's `pop`).
 * @param precipitationMm rain plus snow expected over the 3 hours, in millimetres.
 * @param windSpeedMs mean wind speed in metres per second.
 */
@Serializable
data class HourlySlot(
    val epochSeconds: Long,
    val localDateTime: LocalDateTime,
    val temperatureC: Double,
    val feelsLikeC: Double,
    val precipitationChance: Double,
    val precipitationMm: Double,
    val windSpeedMs: Double,
    val conditionId: Int,
    val icon: String,
)

/**
 * One forecast day in the location's local calendar.
 *
 * @param label the local date as ISO `yyyy-MM-dd`; also the key other features look days up by.
 * @param min lowest slot temperature of the day, °C.
 * @param max highest slot temperature of the day, °C.
 */
@Serializable
data class ForecastDay(
    val label: String,
    val min: Int,
    val max: Int,
    val icon: String,
    /** OpenWeatherMap weather condition code (`weather[].id`, first entry is primary); see [WeatherConditions]. */
    val conditionId: Int,
)
