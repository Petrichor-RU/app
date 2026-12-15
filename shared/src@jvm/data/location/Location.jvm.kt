package nl.petrichor.app.data.location

import nl.petrichor.app.data.weather.Coordinates

actual suspend fun currentCoordinates(): Coordinates? = null

actual fun hasLocationPermission(): Boolean = true
