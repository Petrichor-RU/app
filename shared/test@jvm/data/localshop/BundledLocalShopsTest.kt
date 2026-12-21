package nl.petrichor.app.data.localshop

import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.weather.Coordinates
import org.maplibre.spatialk.geojson.PolygonGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Tests for the bundled shop content, reading the real `composeResources/files/local_shops.geojson`
 * resource. They live in `test@jvm` because compose resources cannot be read in Android local unit
 * tests (no app assets there) — on that target [LocalShopLocator] degrades to no shop banner.
 */
class BundledLocalShopsTest {
    @Test
    fun `the bundled local shops resource parses as polygon features whose point lies inside the geofence`() =
        runTest {
            val shops = LocalShopLocator.bundledShops()

            assertTrue(shops.isNotEmpty(), "The bundled local shops must define at least one shop.")
            assertEquals(shops.map { it.properties.id }.toSet().size, shops.size, "Shop ids must be unique.")
            shops.forEach { feature ->
                val shop = feature.properties.toLocalShop()
                assertNotNull(shop, "Shop '${feature.properties.id}' must have a [longitude, latitude] point.")
                assertTrue(
                    feature.geometry is PolygonGeometry,
                    "Shop '${feature.properties.id}' must be a Polygon or MultiPolygon geofence.",
                )
                val contained = LocalShopLocator.shopFor(Coordinates(shop.latitude, shop.longitude), listOf(feature))
                assertEquals(shop.id, contained?.id, "Shop '${shop.id}' point must lie inside its own geofence.")
            }
        }
}
