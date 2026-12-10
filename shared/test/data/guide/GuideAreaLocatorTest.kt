package nl.petrichor.app.data.guide

import nl.petrichor.app.data.weather.Coordinates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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

    // The tests that read the bundled guide_areas.geojson resource live in
    // shared/test@jvm/data/guide/BundledGuideAreasTest.kt: compose resources cannot be read in
    // Android local unit tests, so they must not run on that target.
}
