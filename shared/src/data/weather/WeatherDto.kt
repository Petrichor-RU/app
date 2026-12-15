package nl.petrichor.app.data.weather

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Typed shapes of the two OpenWeather payloads WeatherRepository reads
 * (https://openweathermap.org/current and https://openweathermap.org/forecast5), metric units.
 * Only the fields the app uses are declared; unknown keys are ignored by the parser.
 */

/** One `weather[]` entry: condition code, description and icon code. */
@Serializable
internal data class ConditionDto(
    val id: Int,
    val description: String = "",
    val icon: String = "",
)

@Serializable
internal data class MainDto(
    val temp: Double,
    @SerialName("feels_like") val feelsLike: Double,
    val humidity: Int = 0,
)

@Serializable
internal data class WindDto(
    val speed: Double = 0.0,
)

/** `/data/2.5/weather` response. */
@Serializable
internal data class CurrentWeatherDto(
    val weather: List<ConditionDto>,
    val main: MainDto,
    val wind: WindDto = WindDto(),
)

/** Precipitation volume over the slot's 3 hours, in mm (`rain` / `snow` objects). */
@Serializable
internal data class PrecipitationDto(
    @SerialName("3h") val threeHours: Double = 0.0,
)

/** One `list[]` entry of `/data/2.5/forecast`: a 3-hour slot starting at [dt] (UTC epoch seconds). */
@Serializable
internal data class ForecastSlotDto(
    val dt: Long,
    val main: MainDto,
    val weather: List<ConditionDto>,
    val wind: WindDto = WindDto(),
    val pop: Double = 0.0,
    val rain: PrecipitationDto? = null,
    val snow: PrecipitationDto? = null,
)

/** `city` of the forecast response; [timezone] is the location's UTC offset in seconds. */
@Serializable
internal data class CityDto(
    val timezone: Long? = null,
)

/** `/data/2.5/forecast` response. */
@Serializable
internal data class ForecastDto(
    val list: List<ForecastSlotDto>,
    val city: CityDto = CityDto(),
)
