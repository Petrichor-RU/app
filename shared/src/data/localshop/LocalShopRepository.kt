package nl.petrichor.app.data.localshop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.petrichor.app.data.location.SelectedLocationStore
import nl.petrichor.app.data.location.currentCoordinates
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.Place
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * Business boundary around [LocalShopLocator] and the location sources, mirroring
 * [nl.petrichor.app.data.wardrobe.WardrobeRepository]'s rule of dispatching fetches off the UI
 * thread. [currentShop] resolves the coordinates to match against the bundled geofences:
 *
 * 1. If the in-memory cached device fix is younger than 15 minutes, reuse it.
 * 2. Otherwise call [currentCoordinates] (Compass; may trigger the system location permission
 *    prompt — allowed from the wardrobe; denial/failure/timeout returns null and is NOT an
 *    error). A non-null fix is cached with its timestamp. The cache is in-memory only, never
 *    persisted across process death.
 * 3. If no device fix is available, use the selected weather location's coordinates from
 *    [SelectedLocationStore.selectedPlace] (first non-null emission; for "Current location" the
 *    place's own coordinates are the device fix anyway).
 * 4. If neither exists (also always the case on JVM, where `currentCoordinates()` = null), return
 *    null → no banner.
 *
 * Results are cached per coordinates, so repeat calls within the freshness window are pure.
 * Concurrent calls are serialised through a mutex, so the in-memory caches are race-free even
 * though [ioDispatcher] is multi-threaded.
 */
class LocalShopRepository(
    private val deviceCoordinates: suspend () -> Coordinates? = ::currentCoordinates,
    private val selectedPlace: Flow<Place?> = SelectedLocationStore().selectedPlace,
    private val shopFor: suspend (Coordinates) -> LocalShop? = LocalShopLocator::shopFor,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val nowEpochMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val mutex = Mutex()
    private var cachedFix: Coordinates? = null
    private var cachedFixAtEpochMs = 0L
    private val shopsByCoordinates = mutableMapOf<Coordinates, LocalShop?>()

    /**
     * The local shop whose geofence contains the resolved coordinates, or null when no location is
     * available or no geofence contains it (no banner then shows). Safe to call from a
     * `LaunchedEffect`.
     */
    suspend fun currentShop(): LocalShop? =
        withContext(ioDispatcher) {
            mutex.withLock {
                val coordinates = resolveCoordinates() ?: return@withLock null
                shopsByCoordinates[coordinates]
                    ?: shopFor(coordinates).also { shopsByCoordinates[coordinates] = it }
            }
        }

    /** The resolution chain of [currentShop]: fresh cached fix, then device fix, then selected place. */
    private suspend fun resolveCoordinates(): Coordinates? {
        val now = nowEpochMs()
        val cached = cachedFix
        val fix =
            if (cached != null && now - cachedFixAtEpochMs < FIX_FRESHNESS_MS) {
                cached
            } else {
                requestDeviceFix(now)
            }
        return fix ?: selectedPlace.firstOrNull { it != null }?.coordinates
    }

    /** Calls the device for a fresh fix and caches a non-null result with its timestamp. */
    private suspend fun requestDeviceFix(nowEpochMs: Long): Coordinates? {
        val fix =
            runCatching { deviceCoordinates() }
                .onFailure {
                    if (it is CancellationException) currentCoroutineContext().ensureActive()
                }.getOrNull()
        if (fix != null) {
            cachedFix = fix
            cachedFixAtEpochMs = nowEpochMs
        }
        return fix
    }

    companion object {
        /** A cached device fix is reused while younger than this; afterwards a new fix is requested. */
        private val FIX_FRESHNESS_MS = 15.minutes.inWholeMilliseconds
    }
}
