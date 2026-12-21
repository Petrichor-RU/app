package nl.petrichor.app.data.location

/** On Android a fix can only be gathered while a location permission is held. */
actual fun deviceLocationAvailable(): Boolean = hasLocationPermission()
