package nl.petrichor.app.data.guide

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nl.petrichor.app.resources.Res

/** Resource path of the bundled guide-areas GeoJSON inside `composeResources`. */
internal const val GUIDE_AREAS_RESOURCE_PATH = "files/guide_areas.geojson"

/**
 * Loader for the bundled GeoJSON [FeatureCollection](https://datatracker.ietf.org/doc/html/rfc7946)
 * that defines the areas within which a hand-written location guide applies. Each feature must be
 * a Polygon or MultiPolygon geometry whose `properties.id` keys into [BundledLocationGuides].
 *
 * The areas are authored by us and shipped with the app as a resource file
 * (`composeResources/files/guide_areas.geojson`) — no storage, and users cannot add, edit or
 * remove them. To add a guide area, add a feature to that file and a matching entry in
 * [BundledLocationGuides]. A consistency test in `shared/test/data/guide` fails the build when a
 * feature id has no guide content.
 *
 * The Netherlands geometry (feature id "netherlands", covering the European Netherlands, the
 * Wadden Islands and the Caribbean Netherlands) was extracted from the datahub.io
 * "geo-countries" dataset (Natural Earth 10m Admin-0 countries, public domain under PDDL 1.0):
 * https://r2.datahub.io/clvyjaryy0000la0cxieg4o8o/main/raw/data/countries.geojson
 *
 * Coordinates are GeoJSON [longitude, latitude] pairs in WGS84, the same order as
 * [nl.petrichor.app.data.weather.Coordinates] but reversed within each pair.
 */
object BundledGuideAreas {
    private val mutex = Mutex()
    private var cachedGeoJson: String? = null

    /**
     * The bundled guide-areas GeoJSON text, or null when the resource cannot be read (for example
     * in Android local unit tests, where app assets are unavailable — the guide then simply stays
     * fully automatic). Reads the resource once and caches the success: the content is immutable
     * app data, so every [GuideAreaLocator] lookup reuses this single read.
     */
    suspend fun geoJsonOrNull(): String? =
        cachedGeoJson ?: mutex.withLock {
            cachedGeoJson ?: readOrNull()?.also { cachedGeoJson = it }
        }

    @Suppress("TooGenericExceptionCaught") // an unreadable bundled resource just means no hand-written guide
    private suspend fun readOrNull(): String? =
        try {
            Res.readBytes(GUIDE_AREAS_RESOURCE_PATH).decodeToString()
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
}
