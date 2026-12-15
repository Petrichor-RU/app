package nl.petrichor.app.ui.weather

import dev.catbit.material_symbols.MaterialSymbols
import nl.petrichor.app.data.location.CURRENT_LOCATION_FALLBACK_NAME

/** Icon for a shown place: a crosshair for the device's current location, a pin for a picked place. */
internal fun locationIcon(isCurrentLocation: Boolean): String =
    if (isCurrentLocation) MaterialSymbols.MY_LOCATION else MaterialSymbols.LOCATION_ON

/**
 * Whether [locationName] should be labelled as the current location. False for a picked place,
 * and for the current location when reverse geocoding could not name it, because the name then
 * already reads "Current location" and the label would only repeat it.
 */
internal fun labelsCurrentLocation(
    locationName: String,
    isCurrentLocation: Boolean,
): Boolean = isCurrentLocation && locationName != CURRENT_LOCATION_FALLBACK_NAME
