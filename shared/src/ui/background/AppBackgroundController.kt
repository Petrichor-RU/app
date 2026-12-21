package nl.petrichor.app.ui.background

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import nl.petrichor.app.data.background.BackgroundCondition
import nl.petrichor.app.data.background.BackgroundConditionResolver
import nl.petrichor.app.data.location.SelectedLocationStore
import nl.petrichor.app.data.location.reverseGeocode
import nl.petrichor.app.data.weather.CachedWeather
import nl.petrichor.app.data.weather.DataStoreWeatherCache
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.data.weather.WeatherCache
import nl.petrichor.app.data.weather.WeatherRepository
import nl.petrichor.app.data.weather.WeatherSnapshot
import nl.petrichor.app.suspendRunCatching
import nl.petrichor.app.ui.failureMessage
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * Shell-owned weather state: the single load for the resolved place, created by
 * [AppBackgroundController] in App.kt and shared by the background scene, the Weather tab and
 * the Suggestions tab so they never issue duplicate requests.
 *
 * @param place the selected place, or the device's current location when nothing is selected.
 * @param weather the snapshot on screen: a fresh load, or the cached one when [stale]; null when
 *   neither exists yet or anymore.
 * @param loading true from a (re)selection until the request settles.
 * @param error failure message of the last request, if any.
 * @param loadedAt when [weather] was loaded; the freshness source for BackgroundConditionResolver
 *   (stale weather keeps the location offset but loses its mood) and the "Updated … ago" line.
 * @param stale true while [weather] comes from the offline cache rather than this session's load.
 * @param isCurrentLocation true when [place] is the device's current location rather than a
 *   picked place, so the UI can say so next to its reverse-geocoded name.
 * @param noLocationAvailable true when "current location" was requested but neither a device fix
 *   nor a selected location exists; the UI shows "No location available" instead of loading.
 */
data class AppWeatherState(
    val place: Place? = null,
    val weather: WeatherSnapshot? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val loadedAt: Instant? = null,
    val stale: Boolean = false,
    val isCurrentLocation: Boolean = false,
    val noLocationAvailable: Boolean = false,
) {
    /** [weather] only when it was loaded this session; for saving outfits, never the cache. */
    val freshWeather: WeatherSnapshot?
        get() = weather.takeUnless { stale }
}

/**
 * Header label for the resolved place: its name, "No location available" when nothing resolved,
 * or the locating placeholder while the device fix is still pending.
 */
val AppWeatherState.locationNameOrStatus: String
    get() = place?.name ?: if (noLocationAvailable) "No location available" else "Finding your location..."

/**
 * App-shell view model bridging the data layer and App.kt: it owns the one weather request per
 * selected place ([selectedPlaces], defaulting to the current location via [resolvePlace]) and
 * derives the background [BackgroundCondition] from the result plus a 60 s ticker.
 *
 * Call [run] inside `repeatOnLifecycle(STARTED)`: location work and the ticker stop while the
 * app is hidden, a completed load is preserved on return, and an interrupted load restarts.
 *
 * Offline: the last good load is kept in [cache]. When it matches the selection and is younger
 * than a day it is shown at once (marked stale) while the fresh request runs, and stays on
 * screen, with the error, when that request fails. [retry] reruns the request.
 *
 * @param selectedPlaces shared selected-place stream (null means "use current location").
 * @param loadWeather the single weather request; invoked once per selection change or retry.
 * @param resolvePlace resolves the device's current location, named by reverse geocoding, when
 *   nothing is selected; null when no coordinates resolve at all.
 * @param now clock, injectable for tests.
 * @param cache the offline copy of the last good load.
 */
class AppBackgroundController(
    private val selectedPlaces: Flow<Place?> = SelectedLocationStore().selectedPlace,
    private val loadWeather: suspend (Place) -> Result<WeatherSnapshot> = WeatherRepository()::load,
    private val resolvePlace: suspend () -> Place? = ::reverseGeocode,
    private val now: () -> Instant = { Clock.System.now() },
    private val cache: WeatherCache = DataStoreWeatherCache(),
) : ViewModel() {
    private val mutableWeather = MutableStateFlow(AppWeatherState())

    /** Shared weather state, handed to the Weather and Suggestions tabs by App.kt. */
    val weather = mutableWeather.asStateFlow()
    private val mutableCondition = MutableStateFlow<BackgroundCondition?>(null)

    /** Current background condition; null only before the first resolve. Recomputed every 60 s and after each load. */
    val condition = mutableCondition.asStateFlow()
    private var selected: Place? = null
    private var hasSelection = false
    private val retries = MutableStateFlow(0)
    private var handledRetries = 0

    /** Reruns the weather request for the current selection (the Weather tab's Retry button). */
    fun retry() {
        retries.update { it + 1 }
    }

    /**
     * Collection loop for the app shell: recomputes [condition] every 60 s (so time-band rollovers
     * crossfade live) and reloads [weather] whenever the selected place changes, [retry] is
     * called or a previous load was interrupted. Runs forever; cancel it via the surrounding
     * lifecycle scope.
     */
    suspend fun run() =
        coroutineScope {
            launch {
                while (true) {
                    resolve()
                    delay(60_000.milliseconds)
                }
            }
            combine(selectedPlaces.distinctUntilChanged(), retries) { selection, attempt -> selection to attempt }
                .collectLatest { [selection, attempt] ->
                    val newSelection = !hasSelection || selected != selection
                    val interruptedOrRetried = mutableWeather.value.loading || attempt != handledRetries
                    if (newSelection || interruptedOrRetried) {
                        selected = selection
                        hasSelection = true
                        handledRetries = attempt
                        load(selection)
                    }
                }
        }

    /** One load for [selection], showing a usable cached copy while it runs and after a failure. */
    private suspend fun load(selection: Place?) {
        val cached = readCache()?.takeIf { it.usableFor(selection, now()) }
        // Known before the device fix arrives, so the UI is labelled as the current location while locating.
        val isCurrentLocation = selection == null
        mutableWeather.value = cached?.toState(loading = true) ?: AppWeatherState(place = selection, isCurrentLocation = isCurrentLocation)
        resolve()
        val place = selection ?: resolvePlace()
        if (place == null) {
            // "Current location" but no device fix and nothing selected: say so instead of
            // spinning forever (there is no hard-coded fallback location anymore).
            mutableWeather.value =
                AppWeatherState(place = null, loading = false, noLocationAvailable = true, isCurrentLocation = isCurrentLocation)
            resolve()
            return
        }
        if (cached == null) mutableWeather.value = AppWeatherState(place = place, isCurrentLocation = isCurrentLocation)
        val result = loadWeather(place)
        mutableWeather.value =
            result.fold(
                onSuccess = { snapshot ->
                    val loadedAt = now()
                    writeCache(CachedWeather(selection, snapshot, loadedAt.toEpochMilliseconds()))
                    AppWeatherState(place, snapshot, loading = false, loadedAt = loadedAt, isCurrentLocation = isCurrentLocation)
                },
                onFailure = { failure ->
                    val message = failureMessage("load the weather", failure)
                    cached?.toState(loading = false, error = message)
                        ?: AppWeatherState(place, loading = false, error = message, isCurrentLocation = isCurrentLocation)
                },
            )
        resolve()
    }

    private fun CachedWeather.toState(
        loading: Boolean,
        error: String? = null,
    ) = AppWeatherState(snapshot.place, snapshot, loading, error, loadedAt, stale = true, isCurrentLocation = selection == null)

    // The cache is a convenience: a storage failure must never block or break the weather load.
    // suspendRunCatching keeps CancellationException propagating, unlike runCatching.
    private suspend fun readCache(): CachedWeather? = suspendRunCatching({ cache.read() }) { null }

    private suspend fun writeCache(cached: CachedWeather) {
        suspendRunCatching({ cache.write(cached) }) { /* best-effort: never fail the load */ }
    }

    private fun resolve() {
        val state = mutableWeather.value
        mutableCondition.value = BackgroundConditionResolver.resolve(state.weather, now(), state.loadedAt)
    }
}
