package nl.petrichor.app.data.background

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.weather.CachedWeather
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.FakeWeatherCache
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.data.weather.WeatherSnapshot
import nl.petrichor.app.ui.background.AppBackgroundController
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineWeatherTest {
    private val amsterdam = Place("Amsterdam", Coordinates(52.37, 4.89))
    private val utrecht = Place("Utrecht", Coordinates(52.09, 5.12))
    private val now = Instant.parse("2026-12-01T12:00:00Z")
    private val cachedSnapshot = snapshot().copy(place = amsterdam, temperature = 7)
    private val freshSnapshot = snapshot().copy(place = amsterdam, temperature = 9)

    private fun cachedAt(
        hoursAgo: Int,
        selection: Place? = amsterdam,
    ) = CachedWeather(selection, cachedSnapshot, (now - hoursAgo.hours).toEpochMilliseconds())

    private fun controller(
        cache: FakeWeatherCache,
        selection: Place? = amsterdam,
        load: suspend (Place) -> Result<WeatherSnapshot>,
    ) = AppBackgroundController(
        selectedPlaces = MutableStateFlow(selection),
        loadWeather = load,
        resolvePlace = { amsterdam },
        now = { now },
        cache = cache,
    )

    @Test
    fun `a successful load is cached for next time`() =
        runTest {
            val cache = FakeWeatherCache()
            val controller = controller(cache) { Result.success(freshSnapshot) }

            backgroundScope.launch { controller.run() }
            runCurrent()

            val written = cache.writes.single()
            assertEquals(amsterdam, written.selection)
            assertEquals(9, written.snapshot.temperature)
            assertEquals(now.toEpochMilliseconds(), written.loadedAtEpochMs)
        }

    @Test
    fun `cached weather for the current location stays labelled as the current location when offline`() =
        runTest {
            val cache = FakeWeatherCache(cachedAt(hoursAgo = 1, selection = null))
            val controller = controller(cache, selection = null) { Result.failure(IllegalStateException("Offline")) }

            backgroundScope.launch { controller.run() }
            runCurrent()

            val state = controller.weather.value
            assertTrue(state.stale)
            assertEquals(amsterdam, state.place)
            assertTrue(state.isCurrentLocation)
        }

    @Test
    fun `cached weather shows while the fresh load runs then is replaced`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val controller =
                controller(FakeWeatherCache(cachedAt(hoursAgo = 2))) {
                    gate.await()
                    Result.success(freshSnapshot)
                }

            backgroundScope.launch { controller.run() }
            runCurrent()
            val whileLoading = controller.weather.value
            assertTrue(whileLoading.loading)
            assertTrue(whileLoading.stale)
            assertEquals(7, whileLoading.weather?.temperature)
            assertNull(whileLoading.freshWeather) // never offered for saving outfits

            gate.complete(Unit)
            runCurrent()
            val loaded = controller.weather.value
            assertFalse(loaded.stale)
            assertEquals(9, loaded.freshWeather?.temperature)
        }

    @Test
    fun `a failed load keeps the cached weather on screen with the error`() =
        runTest {
            val controller =
                controller(FakeWeatherCache(cachedAt(hoursAgo = 3))) { Result.failure(IllegalStateException("Offline")) }

            backgroundScope.launch { controller.run() }
            runCurrent()

            val state = controller.weather.value
            assertFalse(state.loading)
            assertTrue(state.stale)
            assertNotNull(state.error)
            assertEquals(7, state.weather?.temperature)
            assertEquals(now - 3.hours, state.loadedAt)
        }

    @Test
    fun `cache for another place or older than a day is not shown`() =
        runTest {
            val failing: suspend (Place) -> Result<WeatherSnapshot> = { Result.failure(IllegalStateException("Offline")) }
            val otherPlace = controller(FakeWeatherCache(cachedAt(hoursAgo = 1, selection = utrecht)), load = failing)
            val dayOld = controller(FakeWeatherCache(cachedAt(hoursAgo = 25)), load = failing)

            backgroundScope.launch { otherPlace.run() }
            backgroundScope.launch { dayOld.run() }
            runCurrent()

            assertNull(otherPlace.weather.value.weather)
            assertNull(dayOld.weather.value.weather)
        }

    @Test
    fun `current location matches its own cache even though the device fix moved`() =
        runTest {
            val controller =
                controller(FakeWeatherCache(cachedAt(hoursAgo = 1, selection = null)), selection = null) {
                    Result.failure(IllegalStateException("Offline"))
                }

            backgroundScope.launch { controller.run() }
            runCurrent()

            assertEquals(
                7,
                controller.weather.value.weather
                    ?.temperature,
            )
        }

    @Test
    fun `retry runs the request again`() =
        runTest {
            var attempts = 0
            val controller =
                controller(FakeWeatherCache()) {
                    attempts++
                    if (attempts == 1) Result.failure(IllegalStateException("Offline")) else Result.success(freshSnapshot)
                }
            backgroundScope.launch { controller.run() }
            runCurrent()
            assertNotNull(controller.weather.value.error)

            controller.retry()
            runCurrent()

            assertEquals(2, attempts)
            assertNull(controller.weather.value.error)
            assertEquals(
                9,
                controller.weather.value.weather
                    ?.temperature,
            )
        }
}
