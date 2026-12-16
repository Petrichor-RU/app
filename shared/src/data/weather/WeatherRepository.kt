package nl.petrichor.app.data.weather

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import nl.petrichor.app.AppConfig
import nl.petrichor.app.suspendRunCatching

/** Why a weather load failed; [userMessage] is shown as-is in the UI. */
enum class WeatherFailure(
    val userMessage: String,
) {
    MISSING_API_KEY("Add your OpenWeather API key to AppConfig.OPENWEATHER_API_KEY (see README)."),
    INVALID_API_KEY("OpenWeather rejected the API key. Check AppConfig.OPENWEATHER_API_KEY."),
    RATE_LIMITED("Too many weather requests right now. Try again in a minute."),
    SERVICE_ERROR("The weather service is having problems. Try again later."),
    NETWORK("Can't reach the weather service. Check your internet connection."),
    UNEXPECTED_RESPONSE("The weather service sent an unexpected answer. Try again later."),
}

/** Failure of [WeatherRepository.load]; its message is the [failure]'s user-facing text. */
class WeatherLoadException(
    val failure: WeatherFailure,
    cause: Throwable? = null,
) : Exception(failure.userMessage, cause)

private val weatherJson = Json { ignoreUnknownKeys = true }

class WeatherRepository(
    private val client: HttpClient = weatherHttpClient(),
    private val apiKey: String = AppConfig.OPENWEATHER_API_KEY,
) {
    /**
     * Loads the current weather and 5-day / 3-hour forecast for [place] into one
     * [WeatherSnapshot] (see [buildWeatherSnapshot] for how the forecast is grouped into local
     * days). Failures are a [WeatherLoadException] naming the [WeatherFailure]. Cancellation is
     * rethrown so switching locations cancels the in-flight request instead of swallowing it.
     */
    suspend fun load(place: Place): Result<WeatherSnapshot> =
        suspendRunCatching(
            block = {
                if (apiKey.isBlank()) throw WeatherLoadException(WeatherFailure.MISSING_API_KEY)
                val query = "lat=${place.coordinates.latitude}&lon=${place.coordinates.longitude}&units=metric&appid=$apiKey"
                val current = client.getOpenWeather("${AppConfig.OPENWEATHER_API_BASE}/data/2.5/weather?$query")
                val forecast = client.getOpenWeather("${AppConfig.OPENWEATHER_API_BASE}/data/2.5/forecast?$query")
                Result.success(
                    buildWeatherSnapshot(
                        place = place,
                        current = decode<CurrentWeatherDto>(current),
                        forecast = decode<ForecastDto>(forecast),
                    ),
                )
            },
            onFailure = { Result.failure(it) },
        )
}

/**
 * GETs an OpenWeather [url] and returns its body. Every transport or HTTP failure becomes a
 * [WeatherLoadException] naming the [WeatherFailure], so the weather and place-search screens
 * report the same readable reasons. Shared by [WeatherRepository] and LocationSearchRepository.
 */
internal suspend fun HttpClient.getOpenWeather(
    url: String,
    block: HttpRequestBuilder.() -> Unit = {},
): String {
    val response = getOrNetworkFailure(url, block)
    failureFor(response)?.let { throw WeatherLoadException(it) }
    return response.bodyAsText()
}

/** The raw GET; a transport failure becomes NETWORK, cancellation passes through. */
private suspend fun HttpClient.getOrNetworkFailure(
    url: String,
    block: HttpRequestBuilder.() -> Unit,
): HttpResponse =
    suspendRunCatching(
        block = { get(url, block) },
        // Every engine reports offline differently; all of them mean NETWORK.
        onFailure = { throw WeatherLoadException(WeatherFailure.NETWORK, it) },
    )

/** Runs [parse] on an OpenWeather reply; a malformed or incomplete body is UNEXPECTED_RESPONSE. */
internal inline fun <T> parseOpenWeather(parse: () -> T): T =
    try {
        parse()
    } catch (exception: IllegalArgumentException) {
        // SerializationException is a subclass
        throw WeatherLoadException(WeatherFailure.UNEXPECTED_RESPONSE, exception)
    }

/** Maps a non-success HTTP status to its [WeatherFailure]; null for a successful response. */
internal fun failureFor(response: HttpResponse): WeatherFailure? =
    when {
        response.status.isSuccess() -> null
        response.status == HttpStatusCode.Unauthorized -> WeatherFailure.INVALID_API_KEY
        response.status == HttpStatusCode.TooManyRequests -> WeatherFailure.RATE_LIMITED
        else -> WeatherFailure.SERVICE_ERROR
    }

/** Decodes an OpenWeather payload; a malformed or incomplete body is UNEXPECTED_RESPONSE. */
private inline fun <reified T> decode(body: String): T = parseOpenWeather { weatherJson.decodeFromString<T>(body) }
