package nl.petrichor.app.data.location

/** Desktop has no geolocation, so no device fix can ever exist there. */
actual fun deviceLocationAvailable(): Boolean = false
