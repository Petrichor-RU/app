package nl.petrichor.app.data.location

/** The browser asks for location permission on demand when geolocating. */
actual fun deviceLocationAvailable(): Boolean = true
