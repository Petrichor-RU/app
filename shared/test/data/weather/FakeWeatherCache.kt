package nl.petrichor.app.data.weather

/** In-memory [WeatherCache] so tests never touch the platform DataStore. */
class FakeWeatherCache(
    var stored: CachedWeather? = null,
) : WeatherCache {
    val writes = mutableListOf<CachedWeather>()

    override suspend fun read(): CachedWeather? = stored

    override suspend fun write(cached: CachedWeather) {
        writes += cached
        stored = cached
    }
}
