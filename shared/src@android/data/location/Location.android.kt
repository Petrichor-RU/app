package nl.petrichor.app.data.location

import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import dev.jordond.compass.geolocation.Geolocator
import dev.jordond.compass.geolocation.mobile
import dev.jordond.compass.geolocation.mobile.gms.GmsGeolocator
import dev.jordond.compass.geolocation.mobile.gms.isPlayServicesAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import nl.petrichor.app.data.media.applicationContext
import nl.petrichor.app.data.weather.Coordinates
import kotlin.time.Duration.Companion.seconds

/** How long a single fix may take before giving up (the affiliate feed has its own timeout as backstop). */
private val FIX_TIMEOUT = 15.seconds

/**
 * The device's current coordinates, or null when unavailable. Prefers the Google Play Services
 * fused location provider ([GmsGeolocator]) — the platform `LocationManager` path is unreliable
 * on many devices — and falls back to `Geolocator.mobile()` when Play Services is absent.
 *
 * The location permission is requested by the activity at startup (see MainActivity), not from
 * here: Compass's in-coroutine prompt keeps a single pending callback, so concurrent callers cancel
 * each other's dialog and the fix silently fails on some devices (observed on MIUI). Checking
 * first keeps every call prompt-free and race-free; with no permission granted this returns null
 * (never throws).
 */
actual suspend fun currentCoordinates(): Coordinates? =
    try {
        if (!hasLocationPermission()) {
            null
        } else {
            withTimeout(FIX_TIMEOUT) {
                val geolocator =
                    if (isPlayServicesAvailable()) {
                        GmsGeolocator()
                    } else {
                        Geolocator.mobile()
                    }
                geolocator
                    .current()
                    .getOrNull()
                    ?.coordinates
                    ?.let { Coordinates(it.latitude, it.longitude) }
            }
        }
    } catch (_: TimeoutCancellationException) {
        null
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        null // any geolocation failure (no provider, services off) degrades to null
    }

/** True when the app holds either location permission (the activity prompts for them at startup). */
actual fun hasLocationPermission(): Boolean {
    val context = applicationContext()
    return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
}
