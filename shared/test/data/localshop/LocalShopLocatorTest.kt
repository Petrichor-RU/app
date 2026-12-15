package nl.petrichor.app.data.localshop

import nl.petrichor.app.data.weather.Coordinates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocalShopLocatorTest {
    private fun feature(
        id: String,
        geometry: String,
        point: String = "[5.0, 5.0]",
    ) = """{
        "type": "Feature",
        "properties": {
            "id": "$id",
            "name": "Shop $id",
            "address": "1 Main Street",
            "description": "A local shop.",
            "openingHours": "Mon–Fri 9:00–17:00",
            "image": "img_$id",
            "point": $point
        },
        "geometry": $geometry
    }"""

    private fun collection(vararg features: String) = """{ "type": "FeatureCollection", "features": [${features.joinToString(",")}] }"""

    private fun square(
        west: Double,
        south: Double,
        east: Double,
        north: Double,
    ) = """{ "type": "Polygon", "coordinates": [[[$west,$south],[$east,$south],[$east,$north],[$west,$north],[$west,$south]]] }"""

    @Test
    fun `a coordinate inside a geofence returns that shop`() {
        val geoJson = collection(feature("nijmegen", square(5.0, 51.0, 6.0, 52.0)))

        val result = LocalShopLocator.shopFor(Coordinates(51.5, 5.5), geoJson)

        assertEquals("nijmegen", result?.id)
    }

    @Test
    fun `a coordinate outside every geofence returns null`() {
        val geoJson = collection(feature("nijmegen", square(5.0, 51.0, 6.0, 52.0)))

        assertNull(LocalShopLocator.shopFor(Coordinates(50.0, 4.0), geoJson))
    }

    @Test
    fun `a coordinate on the geofence boundary counts as inside`() {
        val geoJson = collection(feature("nijmegen", square(5.0, 51.0, 6.0, 52.0)))

        assertEquals("nijmegen", LocalShopLocator.shopFor(Coordinates(51.0, 5.5), geoJson)?.id)
    }

    @Test
    fun `a point inside a hole is outside the geofence`() {
        val withHole =
            """{ "type": "Polygon", "coordinates": [
                [[5,51],[6,51],[6,52],[5,52],[5,51]],
                [[5.4,51.4],[5.6,51.4],[5.6,51.6],[5.4,51.6],[5.4,51.4]]
            ] }"""
        val geoJson = collection(feature("ring", withHole))

        assertEquals("ring", LocalShopLocator.shopFor(Coordinates(51.2, 5.2), geoJson)?.id)
        assertNull(LocalShopLocator.shopFor(Coordinates(51.5, 5.5), geoJson))
    }

    @Test
    fun `when geofences overlap the smallest bounding box wins`() {
        val geoJson =
            collection(
                feature("city", square(0.0, 50.0, 10.0, 60.0)),
                feature("district", square(5.0, 51.0, 6.0, 52.0)),
            )

        // Inside both: the smaller geofence is more specific.
        assertEquals("district", LocalShopLocator.shopFor(Coordinates(51.5, 5.5), geoJson)?.id)
        // Inside only the big one.
        assertEquals("city", LocalShopLocator.shopFor(Coordinates(55.0, 2.0), geoJson)?.id)
    }

    @Test
    fun `equal bounding boxes tie-break to the first feature in the file`() {
        val geoJson =
            collection(
                feature("first", square(5.0, 51.0, 6.0, 52.0)),
                feature("second", square(5.0, 51.0, 6.0, 52.0)),
            )

        assertEquals("first", LocalShopLocator.shopFor(Coordinates(51.5, 5.5), geoJson)?.id)
    }

    @Test
    fun `a multi-polygon geofence contains points in any of its polygons`() {
        val multiPolygon =
            """{ "type": "MultiPolygon", "coordinates": [
                [[[5,51],[5.5,51],[5.5,51.5],[5,51.5],[5,51]]],
                [[[5.6,51.6],[6,51.6],[6,52],[5.6,52],[5.6,51.6]]]
            ] }"""
        val geoJson = collection(feature("archipelago", multiPolygon))

        assertEquals("archipelago", LocalShopLocator.shopFor(Coordinates(51.2, 5.2), geoJson)?.id)
        assertEquals("archipelago", LocalShopLocator.shopFor(Coordinates(51.8, 5.8), geoJson)?.id)
        assertNull(LocalShopLocator.shopFor(Coordinates(51.55, 5.55), geoJson))
    }

    @Test
    fun `a feature whose geometry is not a polygon is ignored`() {
        val point = """{ "type": "Point", "coordinates": [5.5, 51.5] }"""
        val geoJson =
            collection(
                feature("not_a_polygon", point),
                feature("real", square(5.0, 51.0, 6.0, 52.0)),
            )

        assertEquals("real", LocalShopLocator.shopFor(Coordinates(51.5, 5.5), geoJson)?.id)
    }

    @Test
    fun `a feature whose point has no coordinate pair is ignored`() {
        val geoJson = collection(feature("broken", square(5.0, 51.0, 6.0, 52.0), point = "[5.5]"))

        assertNull(LocalShopLocator.shopFor(Coordinates(51.5, 5.5), geoJson))
    }
}
