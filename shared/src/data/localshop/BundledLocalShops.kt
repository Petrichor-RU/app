package nl.petrichor.app.data.localshop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nl.petrichor.app.resources.Res

/** Resource path of the bundled local-shops GeoJSON inside `composeResources`. */
internal const val LOCAL_SHOPS_RESOURCE_PATH = "files/local_shops.geojson"

/**
 * Loader for the bundled GeoJSON [FeatureCollection](https://datatracker.ietf.org/doc/html/rfc7946)
 * that defines the local shops whose geofence polygons bind a shop banner to the user's location.
 * Each feature must be a Polygon (MultiPolygon is also understood by [LocalShopLocator]) whose
 * `properties` carry the shop's display data and store `point` (see [LocalShopProperties]).
 *
 * The shops are authored by us and shipped with the app as a resource file
 * (`composeResources/files/local_shops.geojson`) — no storage, no network, and users cannot add,
 * edit or remove shops. To add a shop, add a feature to that file and a matching image key in
 * `LocalShopImages`.
 *
 * Coordinates are GeoJSON [longitude, latitude] pairs in WGS84, the same order as
 * [nl.petrichor.app.data.weather.Coordinates] but reversed within each pair.
 */
object BundledLocalShops {
    private val mutex = Mutex()
    private var cachedGeoJson: String? = null

    /**
     * The bundled local-shops GeoJSON text, or null when the resource cannot be read (for example
     * in Android local unit tests, where app assets are unavailable — no shop banner then shows).
     * Reads the resource once and caches the success: the content is immutable app data, so every
     * [LocalShopLocator] lookup reuses this single read.
     */
    suspend fun geoJsonOrNull(): String? =
        cachedGeoJson ?: mutex.withLock {
            cachedGeoJson ?: readOrNull()?.also { cachedGeoJson = it }
        }

    private suspend fun readOrNull(): String? =
        try {
            Res.readBytes(LOCAL_SHOPS_RESOURCE_PATH).decodeToString()
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
}
