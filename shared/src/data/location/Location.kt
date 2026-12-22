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

/**
 * True when a device location fix can be obtained on this platform right now, so "current
 * location" UI can be offered. Android requires the runtime location permission, so this is
 * [hasLocationPermission] there; desktop (JVM) has no geolocation and reports false; iOS and the
 * browser ask the user on demand and report true.
 */
expect fun deviceLocationAvailable(): Boolean

/** Name shown for the current location when reverse geocoding cannot name it (offline, no API key, open sea). */
internal const val CURRENT_LOCATION_FALLBACK_NAME = "Current location"

/**
 * The user's current location as a [Place], named by reverse geocoding the coordinates resolved
 * by the central [LocationRepository] (device fix, else the selected location), so the UI can
 * show where "current location" actually is. Null when no coordinates resolve at all (no device
 * fix and nothing selected) — the caller decides how to present that (e.g. "No location
 * available").
 *
 * @param coordinates the coordinates to name; defaults to [LocationRepository.currentCoordinatesOrSelected].
 * @param lookup names the coordinates; null (or a failure) keeps [CURRENT_LOCATION_FALLBACK_NAME].
 */
suspend fun reverseGeocode(
    coordinates: suspend () -> Coordinates? = { locationRepository.currentCoordinatesOrSelected() },
    lookup: suspend (Coordinates) -> LocationResult? = { sharedLocationSearchRepository.reverseGeocode(it).getOrThrow() },
): Place? {
    val resolvedCoordinates = coordinates() ?: return null
    val geocoded =
        runCatching { lookup(resolvedCoordinates) }
            .onFailure { if (it is CancellationException) currentCoroutineContext().ensureActive() }
            .getOrNull()
    return Place(geocoded?.name ?: CURRENT_LOCATION_FALLBACK_NAME, resolvedCoordinates, geocoded?.countryCode)
}
