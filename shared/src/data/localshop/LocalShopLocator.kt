package nl.petrichor.app.data.localshop

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nl.petrichor.app.data.weather.Coordinates
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Feature
import org.maplibre.spatialk.geojson.FeatureCollection
import org.maplibre.spatialk.geojson.GeoJson
import org.maplibre.spatialk.geojson.Geometry
import org.maplibre.spatialk.geojson.PolygonGeometry
import org.maplibre.spatialk.geojson.Position
import org.maplibre.spatialk.turf.booleans.contains
import org.maplibre.spatialk.turf.measurement.computeBbox

/**
 * Locates the bundled local shop whose geofence polygon contains a coordinate. The shops come from
 * the small bundled resource file (see [BundledLocalShops]); they are read and parsed once and then
 * kept in memory, so repeat lookups are pure and synchronous apart from that first load.
 * Containment is turf's point-in-polygon ([PolygonGeometry.contains], boundary counts as inside,
 * holes are honoured; MultiPolygon checks each of its polygons). No geocoding is involved — the
 * match is purely geometric, so it works for the device fix and for the selected place alike.
 */
object LocalShopLocator {
    private val mutex = Mutex()
    private var cachedShops: List<Feature<Geometry?, LocalShopProperties>>? = null

    /**
     * The bundled local shop whose geofence contains [coordinates], or null when the coordinate lies
     * outside every bundled geofence (no banner then shows). When several polygons overlap, the one
     * with the smallest bounding box wins — "most specific"; ties go to the first feature in the
     * file. Features whose geometry is not a polygon are ignored.
     */
    suspend fun shopFor(coordinates: Coordinates): LocalShop? = shopFor(coordinates, bundledShops())

    /**
     * The bundled local-shop features, read from the resource and parsed once; cached for repeat
     * lookups. Empty when the resource cannot be read (e.g. Android local unit tests), in which
     * case [shopFor] finds no shop and no banner shows.
     */
    internal suspend fun bundledShops(): List<Feature<Geometry?, LocalShopProperties>> {
        cachedShops?.let { return it }
        return mutex.withLock {
            cachedShops
                ?: BundledLocalShops.geoJsonOrNull()?.let { parseShops(it) }?.also { cachedShops = it }
                ?: emptyList()
        }
    }

    /** Same as the suspending [shopFor], with the features injectable for tests; pure and synchronous. */
    internal fun shopFor(
        coordinates: Coordinates,
        shops: List<Feature<Geometry?, LocalShopProperties>>,
    ): LocalShop? {
        val position = Position(longitude = coordinates.longitude, latitude = coordinates.latitude)
        return shops
            .asSequence()
            .mapNotNull { feature -> feature.properties.toLocalShop()?.let { feature to it } }
            .filter { [feature, _] -> (feature.geometry as? PolygonGeometry)?.contains(position) == true }
            .minByOrNull { [feature, _] -> bboxArea(feature.bbox ?: feature.geometry!!.computeBbox()) }
            ?.second
    }

    /** Same as the features-based [shopFor], taking the GeoJSON text directly; internal for tests. */
    internal fun shopFor(
        coordinates: Coordinates,
        geoJson: String,
    ): LocalShop? = shopFor(coordinates, parseShops(geoJson))

    /** Parses a local-shops GeoJSON string; internal for the bundled-content tests. */
    internal fun parseShops(geoJson: String): List<Feature<Geometry?, LocalShopProperties>> =
        GeoJson.jsonFormat.decodeFromString<FeatureCollection<Geometry?, LocalShopProperties>>(geoJson).features

    /** Bounding-box "size" used for the most-specific-wins rule: (east−west) × (north−south) in degrees. */
    private fun bboxArea(bbox: BoundingBox): Double = (bbox.east - bbox.west) * (bbox.north - bbox.south)
}
