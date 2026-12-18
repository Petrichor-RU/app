package nl.petrichor.app.data.localshop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.petrichor.app.data.location.LocationRepository
import nl.petrichor.app.data.location.locationRepository
import nl.petrichor.app.data.weather.Coordinates

/**
 * Business boundary around [LocalShopLocator], mirroring
 * [nl.petrichor.app.data.wardrobe.WardrobeRepository]'s rule of dispatching fetches off the UI
 * thread. [currentShop] resolves the coordinates to match against the bundled geofences through
 * the central [LocationRepository] ([LocationRepository.currentCoordinatesOrSelected]):
 * the device fix (cached there for fifteen minutes, waiting for the location permission when
 * needed), falling back to the selected location's coordinates when no fix exists (desktop, no
 * permission, failed gather). Null coordinates → no banner.
 *
 * Results are cached per coordinates, so repeat calls with the same coordinates are pure.
 * Concurrent calls are serialised through a mutex, so the in-memory cache is race-free even
 * though [ioDispatcher] is multi-threaded.
 */
class LocalShopRepository(
    private val resolveCoordinates: suspend () -> Coordinates? = { locationRepository.currentCoordinatesWithFallback() },
    private val shopFor: suspend (Coordinates) -> LocalShop? = LocalShopLocator::shopFor,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val mutex = Mutex()
    private val shopsByCoordinates = mutableMapOf<Coordinates, LocalShop?>()

    /**
     * The local shop whose geofence contains the resolved coordinates, or null when no location is
     * available or no geofence contains it (no banner then shows). Safe to call from a
     * `LaunchedEffect`.
     */
    suspend fun currentShop(): LocalShop? =
        withContext(ioDispatcher) {
            mutex.withLock {
                val coordinates =
                    runCatching { resolveCoordinates() }
                        .onFailure {
                            if (it is CancellationException) currentCoroutineContext().ensureActive()
                        }.getOrNull()
                        ?: return@withLock null
                shopsByCoordinates[coordinates]
                    ?: shopFor(coordinates).also { shopsByCoordinates[coordinates] = it }
            }
        }
}
