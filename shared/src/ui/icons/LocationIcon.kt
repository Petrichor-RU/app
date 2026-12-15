package nl.petrichor.app.ui.icons

import dev.catbit.material_symbols.MaterialSymbols

/** Icon name for a shown place: a crosshair for the device's current location, a pin for a picked place. */
internal fun locationIcon(isCurrentLocation: Boolean): String =
    if (isCurrentLocation) MaterialSymbols.MY_LOCATION else MaterialSymbols.LOCATION_ON
