package nl.petrichor.app.data.guide

import nl.petrichor.app.data.weather.Coordinates
import org.maplibre.spatialk.geojson.PolygonGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GuideAreaLocatorTest {
    private fun guide(areaId: String) =
        HandWrittenGuide(
            areaId = areaId,
            areaName = "Area $areaId",
            general = GuideSection(),
            winter = GuideSection(),
            spring = GuideSection(),
            summer = GuideSection(),
            autumn = GuideSection(),
        )

    private fun guides(vararg ids: String) = ids.associateWith { guide(it) }

    private fun feature(
        id: String,
        geometry: String,
    ) = """{ "type": "Feature", "properties": { "id": "$id" }, "geometry": $geometry }"""

    private fun collection(vararg features: String) = """{ "type": "FeatureCollection", "features": [${features.joinToString(",")}] }"""

    private fun square(
        west: Double,
        south: Double,
        east: Double,
        north: Double,
    ) = """{ "type": "Polygon", "coordinates": [[[$west,$south],[$east,$south],[$east,$north],[$west,$north],[$west,$south]]] }"""

    @Test
    fun `a coordinate inside an area returns that area's guide`() {
        val geoJson = collection(feature("central", square(0.0, 0.0, 10.0, 10.0)))

        val result = GuideAreaLocator.guideFor(Coordinates(5.0, 5.0), geoJson, guides("central"))

        assertEquals("central", result?.areaId)
    }

    @Test
    fun `a coordinate outside every area returns null`() {
        val geoJson = collection(feature("central", square(0.0, 0.0, 10.0, 10.0)))

        assertNull(GuideAreaLocator.guideFor(Coordinates(50.0, 50.0), geoJson, guides("central")))
    }

    @Test
    fun `multi-polygon areas contain points in any of their polygons`() {
        val multiPolygon =
            """{ "type": "MultiPolygon", "coordinates": [
                [[[0,0],[2,0],[2,2],[0,2],[0,0]]],
                [[[10,10],[12,10],[12,12],[10,12],[10,10]]]
            ] }"""
        val geoJson = collection(feature("archipelago", multiPolygon))
        val guides = guides("archipelago")

        assertEquals("archipelago", GuideAreaLocator.guideFor(Coordinates(11.0, 11.0), geoJson, guides)?.areaId)
        assertNull(GuideAreaLocator.guideFor(Coordinates(5.0, 5.0), geoJson, guides))
    }

    @Test
    fun `a point inside a hole is outside the area`() {
        val withHole =
            """{ "type": "Polygon", "coordinates": [
                [[0,0],[10,0],[10,10],[0,10],[0,0]],
                [[4,4],[6,4],[6,6],[4,6],[4,4]]
            ] }"""
        val geoJson = collection(feature("ring", withHole))
        val guides = guides("ring")

        assertEquals("ring", GuideAreaLocator.guideFor(Coordinates(1.0, 1.0), geoJson, guides)?.areaId)
        assertNull(GuideAreaLocator.guideFor(Coordinates(5.0, 5.0), geoJson, guides))
    }

    @Test
    fun `when areas overlap the smallest bounding box wins`() {
        val geoJson =
            collection(
                feature("big", square(0.0, 0.0, 10.0, 10.0)),
                feature("small", square(4.0, 4.0, 6.0, 6.0)),
            )
        val guides = guides("big", "small")

        // Inside both: the smaller area is more specific.
        assertEquals("small", GuideAreaLocator.guideFor(Coordinates(5.0, 5.0), geoJson, guides)?.areaId)
        // Inside only the big one.
        assertEquals("big", GuideAreaLocator.guideFor(Coordinates(1.0, 1.0), geoJson, guides)?.areaId)
    }

    @Test
    fun `equal bounding boxes tie-break to the first feature in the file`() {
        val geoJson =
            collection(
                feature("first", square(0.0, 0.0, 10.0, 10.0)),
                feature("second", square(0.0, 0.0, 10.0, 10.0)),
            )

        assertEquals("first", GuideAreaLocator.guideFor(Coordinates(5.0, 5.0), geoJson, guides("first", "second"))?.areaId)
    }

    @Test
    fun `an area whose id has no guide content is ignored`() {
        val geoJson =
            collection(
                feature("missing", square(0.0, 0.0, 4.0, 4.0)),
                feature("known", square(0.0, 0.0, 10.0, 10.0)),
            )

        // The unmatched id's area is the smallest and contains the point, but has no content.
        assertEquals("known", GuideAreaLocator.guideFor(Coordinates(2.0, 2.0), geoJson, guides("known"))?.areaId)
    }

    @Test
    fun `bundled netherlands area contains Amsterdam and excludes Berlin`() {
        assertEquals("netherlands", GuideAreaLocator.guideFor(Coordinates(52.3676, 4.9041))?.areaId)
        assertNull(GuideAreaLocator.guideFor(Coordinates(52.52, 13.405)))
    }

    @Test
    fun `bundled guide areas parse as polygon features and every id resolves to bundled content`() {
        val areas = GuideAreaLocator.parseAreas(BUNDLED_GUIDE_AREAS_GEOJSON)

        assertTrue(areas.isNotEmpty(), "The bundled guide areas must define at least one area.")
        areas.forEach { area ->
            assertTrue(area.geometry is PolygonGeometry, "Guide area '${area.properties.id}' must be a Polygon or MultiPolygon.")
            assertNotNull(
                BundledLocationGuides.guides[area.properties.id],
                "No bundled guide content for area id '${area.properties.id}'.",
            )
        }
    }

    @Test
    fun `every bundled guide is bound to a geographical area`() {
        val areaIds = GuideAreaLocator.parseAreas(BUNDLED_GUIDE_AREAS_GEOJSON).map { it.properties.id }.toSet()

        assertTrue(BundledLocationGuides.guides.isNotEmpty(), "There must be at least one bundled guide.")
        BundledLocationGuides.guides.forEach { (id, guide) ->
            assertTrue(id in areaIds, "Bundled guide '$id' has no GeoJSON area in BUNDLED_GUIDE_AREAS_GEOJSON.")
            assertEquals(id, guide.areaId, "Bundled guide's areaId must match its map key.")
        }
    }
}
