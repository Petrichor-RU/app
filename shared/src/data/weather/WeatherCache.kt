package nl.petrichor.app.data.weather

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nl.petrichor.app.data.location.locationDataStore
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Cached weather older than this is never shown: a day-old forecast is no longer useful. */
val MAX_CACHED_WEATHER_AGE = 24.hours

/**
 * The last successfully loaded weather, kept so the app has something to show offline.
 *
 * @param selection the selected place it was loaded for; null means "current location", so a
 *   cached current-location forecast still matches although the device fix moves slightly.
 * @param loadedAtEpochMs when the load completed.
 */
@Serializable
data class CachedWeather(
    val selection: Place?,
    val snapshot: WeatherSnapshot,
    val loadedAtEpochMs: Long,
) {
    val loadedAt: Instant
        get() = Instant.fromEpochMilliseconds(loadedAtEpochMs)

    /** True when this entry was loaded for [selection] and is younger than [MAX_CACHED_WEATHER_AGE] at [now]. */
    fun usableFor(
        selection: Place?,
        now: Instant,
    ): Boolean = this.selection == selection && now - loadedAt <= MAX_CACHED_WEATHER_AGE
}

/** Stores the single most recent [CachedWeather]. */
interface WeatherCache {
    suspend fun read(): CachedWeather?

    suspend fun write(cached: CachedWeather)
}

private val cachedWeatherKey = stringPreferencesKey("cached_weather")
private val cacheJson = Json { ignoreUnknownKeys = true }

/**
 * [WeatherCache] in the app's existing preferences DataStore (the saved-locations file), as one
 * JSON value. An unreadable value (for example after a model change) reads as no cache.
 */
class DataStoreWeatherCache(
    private val dataStore: DataStore<Preferences> = locationDataStore,
) : WeatherCache {
    override suspend fun read(): CachedWeather? =
        dataStore.data.first()[cachedWeatherKey]?.let { raw ->
            runCatching { cacheJson.decodeFromString<CachedWeather>(raw) }.getOrNull()
        }

    override suspend fun write(cached: CachedWeather) {
        dataStore.edit { prefs -> prefs[cachedWeatherKey] = cacheJson.encodeToString(cached) }
    }
}
