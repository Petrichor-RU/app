package nl.petrichor.app.data.location

import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.weather.Coordinates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CurrentPlaceTest {
    private val device = Coordinates(51.9244, 4.4777)

    @Test
    fun `the device location is named and given a country by reverse geocoding`() =
        runTest {
            val place =
                currentPlace(
                    deviceCoordinates = { device },
                    reverseGeocode = { LocationResult("Rotterdam", coordinates = it, countryCode = "NL") },
                )

            assertEquals("Rotterdam", place.name)
            assertEquals(device, place.coordinates)
            assertEquals("NL", place.countryCode)
        }

    @Test
    fun `a failed reverse geocode keeps the device coordinates under the fallback name`() =
        runTest {
            val place =
                currentPlace(
                    deviceCoordinates = { device },
                    reverseGeocode = { error("Offline") },
                )

            assertEquals(CURRENT_LOCATION_FALLBACK_NAME, place.name)
            assertEquals(device, place.coordinates)
            assertNull(place.countryCode, "an unnamed device fix must not be assumed to be in the fallback country")
        }

    @Test
    fun `without a device fix the fallback coordinates are reverse geocoded`() =
        runTest {
            var geocoded: Coordinates? = null
            val place =
                currentPlace(
                    deviceCoordinates = { null },
                    reverseGeocode = {
                        geocoded = it
                        null
                    },
                )

            assertEquals(place.coordinates, geocoded)
            assertEquals("NL", place.countryCode, "the fallback coordinates are known to be in the Netherlands")
        }
}
