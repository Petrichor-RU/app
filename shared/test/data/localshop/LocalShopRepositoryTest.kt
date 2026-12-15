package nl.petrichor.app.data.localshop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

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
        deviceCoordinates: suspend () -> Coordinates?,
        selectedPlace: Flow<Place?> = flowOf(null),
        nowEpochMs: () -> Long,
        shopFor: suspend (Coordinates) -> LocalShop? = { coordinates -> LocalShopLocator.shopFor(coordinates, geoJson) },
    ) = LocalShopRepository(
        deviceCoordinates = deviceCoordinates,
        selectedPlace = selectedPlace,
        shopFor = shopFor,
        ioDispatcher = Dispatchers.Unconfined,
        nowEpochMs = nowEpochMs,
    )

    @Test
    fun `a device fix is matched against the geofences and the shop is returned`() =
        runTest {
            val repository = repository(deviceCoordinates = { inside }, nowEpochMs = { 0L })

            assertEquals("nijmegen", repository.currentShop()?.id)
        }

    @Test
    fun `a fresh cached fix is reused without calling the device again`() =
        runTest {
            var deviceCalls = 0
            var now = 0L
            val repository =
                repository(
                    deviceCoordinates = {
                        deviceCalls++
                        inside
                    },
                    nowEpochMs = { now },
                )

            assertEquals("nijmegen", repository.currentShop()?.id)
            now = 14.minutes.inWholeMilliseconds
            assertEquals("nijmegen", repository.currentShop()?.id)

            assertEquals(1, deviceCalls)
        }

    @Test
    fun `a fix older than fifteen minutes is refreshed with a new device fix`() =
        runTest {
            var deviceCalls = 0
            var now = 0L
            val repository =
                repository(
                    deviceCoordinates = {
                        deviceCalls++
                        inside
                    },
                    nowEpochMs = { now },
                )

            repository.currentShop()
            now = 16.minutes.inWholeMilliseconds
            repository.currentShop()

            assertEquals(2, deviceCalls)
        }

    @Test
    fun `a fix exactly fifteen minutes old counts as stale`() =
        runTest {
            var deviceCalls = 0
            var now = 0L
            val repository =
                repository(
                    deviceCoordinates = {
                        deviceCalls++
                        inside
                    },
                    nowEpochMs = { now },
                )

            repository.currentShop()
            now = 15.minutes.inWholeMilliseconds
            repository.currentShop()

            assertEquals(2, deviceCalls)
        }

    @Test
    fun `a null device fix falls back to the selected place coordinates`() =
        runTest {
            val place = Place("Nijmegen", inside, "NL")
            val repository =
                repository(
                    deviceCoordinates = { null },
                    selectedPlace = flowOf(place),
                    nowEpochMs = { 0L },
                )

            assertEquals("nijmegen", repository.currentShop()?.id)
        }

    @Test
    fun `a failing device fix falls back to the selected place coordinates`() =
        runTest {
            val place = Place("Nijmegen", inside, "NL")
            val repository =
                repository(
                    deviceCoordinates = { error("permission denied") },
                    selectedPlace = flowOf(place),
                    nowEpochMs = { 0L },
                )

            assertEquals("nijmegen", repository.currentShop()?.id)
        }

    @Test
    fun `when neither device nor selected place is available there is no shop`() =
        runTest {
            val repository =
                repository(
                    deviceCoordinates = { null },
                    selectedPlace = flowOf(null),
                    nowEpochMs = { 0L },
                )

            assertNull(repository.currentShop())
        }

    @Test
    fun `a coordinate outside every geofence yields no shop`() =
        runTest {
            val repository = repository(deviceCoordinates = { outside }, nowEpochMs = { 0L })

            assertNull(repository.currentShop())
        }

    @Test
    fun `the resolved shop is cached per coordinates within the freshness window`() =
        runTest {
            var shopLookups = 0
            var now = 0L
            val repository =
                repository(
                    deviceCoordinates = { inside },
                    nowEpochMs = { now },
                    shopFor = { coordinates ->
                        shopLookups++
                        LocalShopLocator.shopFor(coordinates, geoJson)
                    },
                )

            repository.currentShop()
            now = 10.minutes.inWholeMilliseconds
            repository.currentShop()

            assertEquals(1, shopLookups)
        }
}
