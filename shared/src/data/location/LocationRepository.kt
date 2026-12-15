package nl.petrichor.app.data.location

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.Place
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The one central place that resolves the app's location. Every component (weather, local
 * shops, affiliate feed) reads coordinates through [currentCoordinates] / [currentCoordinatesOrSelected]
 * instead of calling the platform geolocator itself, so the device fix is requested at most
 * once per [fixFreshness] window: a gathered fix is cached in memory (never persisted across
 * process death) and reused while younger than fifteen minutes.
 *
 * When no location permission is held yet, [currentCoordinates] waits for
 * [onLocationPermissionResult] (reported by the platform entry point, e.g. Android's
 * MainActivity) and then re-checks [hasLocationPermission]: granted → gather and cache the fix,
 * denied → null. Every freshly gathered fix is handed to all callbacks registered with [hook].
 *
 * [currentCoordinatesOrSelected] adds the fallback for when no device fix exists at all
 * (desktop has no geolocation, permission denied, or the gather failed): the currently selected
 * location's coordinates, or null when nothing is selected either. [currentCoordinatesWithFallback]
 * completes the chain with [FALLBACK_COORDINATES], so every fallback coordinate in the app lives
 * here.
 *
 * A null fix is never cached, so the next call retries. Concurrent calls are serialised
 * through a mutex, so the cache and the hook list stay race-free.
 */
class LocationRepository(
    private val fetchFix: suspend () -> Coordinates? = ::currentCoordinates,
    private val selectedPlace: Flow<Place?> = SelectedLocationStore().selectedPlace,
    private val hasPermission: () -> Boolean = ::hasLocationPermission,
    private val nowEpochMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val fixFreshness: Duration = 15.minutes,
    private val permissionWaitTimeout: Duration = 60.seconds,
) {
    private val mutex = Mutex()
    private var cachedFix: Coordinates? = null
    private var cachedFixAtEpochMs = 0L
    private val hooks = mutableListOf<(Coordinates) -> Unit>()
    private val permissionGate = CompletableDeferred<Unit>()

    init {
        if (hasPermission()) permissionGate.complete(Unit)
    }

    /**
     * The device's current coordinates: the cached fix while it is younger than
     * [fixFreshness], otherwise a fresh gather. A fresh gather is cached and fired to all
     * [hook]ed callbacks. Null when no fix is available (no permission, gather failed/timed
     * out); a null result is not cached, so the next call retries.
     */
    suspend fun currentCoordinates(): Coordinates? = freshCachedFix() ?: gatherFix()

    /**
     * The coordinates to use when the device fix is unavailable (no geolocation on desktop, no
     * permission granted, or the gather failed): the device fix when there is one, otherwise
     * the currently selected location's coordinates (null selection means "current location", which
     * is the fix itself), or null when neither exists.
     */
    suspend fun currentCoordinatesOrSelected(): Coordinates? = currentCoordinates() ?: selectedPlace.firstOrNull { it != null }?.coordinates

    /**
     * The full resolution chain: device fix, else the selected location's coordinates, else
     * [FALLBACK_COORDINATES]. Never null, so callers that need a place always have one.
     */
    suspend fun currentCoordinatesWithFallback(): Coordinates = currentCoordinatesOrSelected() ?: FALLBACK_COORDINATES

    companion object {
        /**
         * The fallback coordinates (Amsterdam, NL), used when neither a device fix nor a
         * selected location exists. Only these are known to be in the Netherlands; a real device
         * fix without a geocoded country is reverse-geocoded again where needed (see
         * data/affiliate).
         */
        val FALLBACK_COORDINATES = Coordinates(52.3676, 4.9041)
    }

    private suspend fun gatherFix(): Coordinates? {
        if (!hasPermission()) {
            // Wait outside the mutex so hooks and other callers are not blocked while the
            // system permission prompt is up; afterwards re-check the live permission state.
            withTimeoutOrNull(permissionWaitTimeout) { permissionGate.await() }
            if (!hasPermission()) return null
        }
        var gathered = false
        val fix =
            mutex.withLock {
                freshCachedFixUnlocked()?.let { return@withLock it }
                val fetched = fetchFix() ?: return@withLock null
                cachedFix = fetched
                cachedFixAtEpochMs = nowEpochMs()
                gathered = true
                fetched
            }
        if (gathered) fix?.let { fireHooks(it) }
        return fix
    }

    private suspend fun freshCachedFix(): Coordinates? = mutex.withLock { freshCachedFixUnlocked() }

    private fun freshCachedFixUnlocked(): Coordinates? =
        cachedFix?.takeIf { nowEpochMs() - cachedFixAtEpochMs < fixFreshness.inWholeMilliseconds }

    /**
     * Registers [callback] to be fired with every freshly gathered fix (see [currentCoordinates]).
     * When a fresh fix is already cached, [callback] fires immediately with it.
     */
    suspend fun hook(callback: (Coordinates) -> Unit) {
        val cached =
            mutex.withLock {
                hooks.add(callback)
                freshCachedFixUnlocked()
            }
        cached?.let { callback(it) }
    }

    /** Removes a callback previously registered with [hook]. */
    suspend fun unhook(callback: (Coordinates) -> Unit) {
        mutex.withLock { hooks.remove(callback) }
    }

    /**
     * Called by the platform entry point when the system location permission prompt is answered
     * (granted or denied). Wakes the [currentCoordinates] waiters, which re-check the live permission
     * state and then either gather the fix or return null.
     */
    fun onLocationPermissionResult() {
        permissionGate.complete(Unit)
    }

    private suspend fun fireHooks(fix: Coordinates) {
        val snapshot = mutex.withLock { hooks.toList() }
        snapshot.forEach { it(fix) }
    }
}

/** The app-wide shared instance: one cache and one fix source for every component. */
val locationRepository = LocationRepository()
