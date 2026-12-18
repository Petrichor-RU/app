package nl.petrichor.app.data.localshop

import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.weather.Coordinates
import org.maplibre.spatialk.geojson.PolygonGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for the bundled shop content, reading the real `composeResources/files/local_shops.geojson`
 * resource. They live in `test@jvm` because compose resources cannot be read in Android local unit
 * tests (no app assets there) — on that target [LocalShopLocator] degrades to no shop banner.
 */
class BundledLocalShopsTest {
    @Test
    fun `the bundled Nijmegen geofence contains the store point and excludes Amsterdam`() =
        runTest {
            val shop = LocalShopLocator.shopFor(Coordinates(51.846329, 5.868306))

            assertEquals("het_duurzame_warenhuis", shop?.id)
            assertNull(LocalShopLocator.shopFor(Coordinates(52.3676, 4.9041)))
        }

    @Test
    fun `the bundled geofence also contains Oosterhout just north of Nijmegen`() =
        runTest {
            // Oosterhout (Overbetuwe): 51.8833 N, 5.8333 E.
            assertEquals("het_duurzame_warenhuis", LocalShopLocator.shopFor(Coordinates(51.8833, 5.8333))?.id)
        }

    @Test
    fun `the bundled Eindhoven geofence contains the Vielgut store point and excludes Tilburg`() =
        runTest {
            val shop = LocalShopLocator.shopFor(Coordinates(51.439441, 5.476008))

            assertEquals("vielgut", shop?.id)
            // Tilburg: 51.5656 N, 5.0915 E.
            assertNull(LocalShopLocator.shopFor(Coordinates(51.5656, 5.0915)))
        }

    @Test
    fun `the bundled Eindhoven geofence covers Eindhoven from Meerhoven to Woensel and Tongelre`() =
        runTest {
            // Meerhoven (north-west): 51.4523 N, 5.3930 E; Woensel (east): 51.4567 N, 5.4846 E; Tongelre (south-east): 51.4437 N, 5.4876 E.
            assertEquals("vielgut", LocalShopLocator.shopFor(Coordinates(51.4523, 5.3930))?.id)
            assertEquals("vielgut", LocalShopLocator.shopFor(Coordinates(51.4567, 5.4846))?.id)
            assertEquals("vielgut", LocalShopLocator.shopFor(Coordinates(51.4437, 5.4876))?.id)
        }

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
