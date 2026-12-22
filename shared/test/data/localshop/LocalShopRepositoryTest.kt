package nl.petrichor.app.data.localshop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.weather.Coordinates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocalShopRepositoryTest {
    private val geoJson =
        """{
            "type": "FeatureCollection",
            "features": [
                {
                    "type": "Feature",
                    "properties": {
                        "id": "nijmegen",
                        "name": "Shop Nijmegen",
                        "address": "1 Main Street",
                        "description": "A local shop.",
                        "openingHours": "Mon–Fri 9:00–17:00",
                        "image": "img_nijmegen",
                        "point": [5.5, 51.5]
                    },
                    "geometry": { "type": "Polygon", "coordinates": [[[5,51],[6,51],[6,52],[5,52],[5,51]]] }
                }
            ]
        }"""

    private val inside = Coordinates(latitude = 51.5, longitude = 5.5)
    private val outside = Coordinates(latitude = 50.0, longitude = 4.0)

    private fun repository(
        resolveCoordinates: suspend () -> Coordinates?,
        shopFor: suspend (Coordinates) -> LocalShop? = { coordinates -> LocalShopLocator.shopFor(coordinates, geoJson) },
    ) = LocalShopRepository(
        resolveCoordinates = resolveCoordinates,
        shopFor = shopFor,
        ioDispatcher = Dispatchers.Unconfined,
    )

    @Test
    fun `the resolved coordinates are matched against the geofences and the shop is returned`() =
        runTest {
            val repository = repository(resolveCoordinates = { inside })

            assertEquals("nijmegen", repository.currentShop()?.id)
        }

    @Test
    fun `when no coordinates resolve there is no shop`() =
        runTest {
            val repository = repository(resolveCoordinates = { null })

            assertNull(repository.currentShop())
        }

    @Test
    fun `a failing coordinate resolution yields no shop`() =
        runTest {
            val repository = repository(resolveCoordinates = { error("permission denied") })

            assertNull(repository.currentShop())
        }

    @Test
    fun `a coordinate outside every geofence yields no shop`() =
        runTest {
            val repository = repository(resolveCoordinates = { outside })

            assertNull(repository.currentShop())
        }

    @Test
    fun `the resolved shop is cached per coordinates`() =
        runTest {
            var shopLookups = 0
            val repository =
                repository(
                    resolveCoordinates = { inside },
                    shopFor = { coordinates ->
                        shopLookups++
                        LocalShopLocator.shopFor(coordinates, geoJson)
                    },
                )

            repository.currentShop()
            repository.currentShop()

            assertEquals(1, shopLookups)
        }
}
