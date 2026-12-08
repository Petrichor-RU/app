package nl.petrichor.app.data.guide

import kotlinx.serialization.Serializable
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

/** GeoJSON feature properties of a bundled guide area: only the id keying into [BundledLocationGuides]. */
@Serializable
internal data class GuideAreaProperties(
    val id: String,
)

/**
 * Locates the bundled hand-written location guide that applies to a coordinate. Pure and
 * synchronous: the areas come from the small bundled [BUNDLED_GUIDE_AREAS_GEOJSON] string, and
 * containment is turf's point-in-polygon ([PolygonGeometry.contains], boundary counts as inside,
 * holes are honoured). No geocoding is involved — the match is purely geometric on the
 * displayed place's coordinates, so it also works for the device's "Current location".
 */
object GuideAreaLocator {
    /**
     * The bundled guide whose area contains [coordinates], or null when the coordinate lies
     * outside every bundled area (the guide then stays fully automatic). When several areas
     * overlap, the one with the smallest bounding box wins — "most specific"; ties go to the
     * first feature in the file. Features whose id has no entry in [BundledLocationGuides] are
     * ignored (the consistency test catches that as a content error).
     */
    fun guideFor(coordinates: Coordinates): HandWrittenGuide? =
        guideFor(coordinates, BUNDLED_GUIDE_AREAS_GEOJSON, BundledLocationGuides.guides)

    /** Same as [guideFor], with the GeoJSON and content injectable for tests. */
    internal fun guideFor(
        coordinates: Coordinates,
        geoJson: String,
        guides: Map<String, HandWrittenGuide>,
    ): HandWrittenGuide? {
        val position = Position(longitude = coordinates.longitude, latitude = coordinates.latitude)
        return parseAreas(geoJson)
            .asSequence()
            .mapNotNull { area -> guides[area.properties.id]?.let { area to it } }
            .filter { (area, _) -> (area.geometry as? PolygonGeometry)?.contains(position) == true }
            .minByOrNull { (area, _) -> bboxArea(area.bbox ?: area.geometry!!.computeBbox()) }
            ?.second
    }

    /** Parses a guide-areas GeoJSON string; internal for the bundled-content consistency test. */
    internal fun parseAreas(geoJson: String): List<Feature<Geometry?, GuideAreaProperties>> =
        GeoJson.jsonFormat.decodeFromString<FeatureCollection<Geometry?, GuideAreaProperties>>(geoJson).features

    /** Bounding-box "size" used for the most-specific-wins rule: (east−west) × (north−south) in degrees. */
    private fun bboxArea(bbox: BoundingBox): Double = (bbox.east - bbox.west) * (bbox.north - bbox.south)
}
