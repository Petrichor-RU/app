package nl.petrichor.app.data.location

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.Place

expect suspend fun currentCoordinates(): Coordinates?

/**
 * True when the app already holds a location permission. Android checks the runtime permission
 * (the activity prompts for it at startup); platforms without a permission gate (JVM, iOS,
 * browser) report true so [LocationRepository] never waits there.
 */
expect fun hasLocationPermission(): Boolean

/** Name shown for the current location when reverse geocoding cannot name it (offline, no API key, open sea). */
internal const val CURRENT_LOCATION_FALLBACK_NAME = "Current location"

/**
 * The user's current location as a [Place], named by reverse geocoding the coordinates resolved
 * by the central [LocationRepository] (device fix, else the selected location, else the
 * repository's [LocationRepository.FALLBACK_COORDINATES]), so the UI can show where "current
 * location" actually is.
 *
 * @param coordinates the coordinates to name; defaults to the repository's full fallback chain.
 * @param lookup names the coordinates; null (or a failure) keeps [CURRENT_LOCATION_FALLBACK_NAME].
 */
suspend fun reverseGeocode(
    coordinates: suspend () -> Coordinates = { locationRepository.currentCoordinatesWithFallback() },
    lookup: suspend (Coordinates) -> LocationResult? = { sharedLocationSearchRepository.reverseGeocode(it).getOrThrow() },
): Place {
    val resolvedCoordinates = coordinates()
    val geocoded =
        runCatching { lookup(resolvedCoordinates) }
            .onFailure { if (it is CancellationException) currentCoroutineContext().ensureActive() }
            .getOrNull()
    // Only the repository's fallback coordinates are known to be NL; a real fix without a
    // geocoded country is reverse-geocoded again where needed (see data/affiliate).
    val countryCode =
        geocoded?.countryCode
            ?: if (resolvedCoordinates == LocationRepository.FALLBACK_COORDINATES) "NL" else null
    return Place(geocoded?.name ?: CURRENT_LOCATION_FALLBACK_NAME, resolvedCoordinates, countryCode)
}
