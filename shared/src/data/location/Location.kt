package nl.petrichor.app.data.location

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.Place

expect suspend fun currentCoordinates(): Coordinates?

/** Name shown for the current location when reverse geocoding cannot name it (offline, no API key, open sea). */
internal const val CURRENT_LOCATION_FALLBACK_NAME = "Current location"

/**
 * The user's current location as a [Place], named by reverse geocoding its coordinates so the UI
 * can show where "current location" actually is. JVM has no geolocation, so the fallback
 * coordinates are Amsterdam (NL).
 *
 * @param deviceCoordinates the device's location fix; null when unavailable.
 * @param reverseGeocode names the coordinates; null (or a failure) keeps [CURRENT_LOCATION_FALLBACK_NAME].
 */
suspend fun currentPlace(
    deviceCoordinates: suspend () -> Coordinates? = ::currentCoordinates,
    reverseGeocode: suspend (Coordinates) -> LocationResult? = { sharedLocationSearchRepository.reverseGeocode(it).getOrThrow() },
): Place {
    val device = deviceCoordinates()
    val coordinates = device ?: Coordinates(52.3676, 4.9041)
    val resolved =
        runCatching { reverseGeocode(coordinates) }
            .onFailure { if (it is CancellationException) currentCoroutineContext().ensureActive() }
            .getOrNull()
    // Only the Amsterdam fallback is known to be NL; a real fix without a geocoded country is
    // reverse-geocoded again where needed (see data/affiliate).
    val countryCode = resolved?.countryCode ?: if (device == null) "NL" else null
    return Place(resolved?.name ?: CURRENT_LOCATION_FALLBACK_NAME, coordinates, countryCode)
}
