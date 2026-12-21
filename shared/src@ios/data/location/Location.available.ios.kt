package nl.petrichor.app.data.location

/** iOS asks for location permission on demand when geolocating. */
actual fun deviceLocationAvailable(): Boolean = true
