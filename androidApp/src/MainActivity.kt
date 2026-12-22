package nl.petrichor.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import nl.petrichor.app.data.database.PetrichorDatabaseProvider
import nl.petrichor.app.data.location.initLocationDataStore
import nl.petrichor.app.data.location.locationRepository
import nl.petrichor.app.platform.NotificationScheduler
import nl.petrichor.app.platform.journalActionFromIntent
import nl.petrichor.app.ui.journal.JournalActionBus
import nl.petrichor.app.ui.journal.JournalPendingAction

private const val REQUEST_PERMISSIONS = 1001

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        initLocationDataStore(this)

        // Initialize Room database
        PetrichorDatabaseProvider.init(this)

        // Daily journal reminders (08:00 log outfit, 20:00 survey)
        NotificationScheduler.init(this)
        requestPermissionsIfNeeded()
        handleJournalAction(intent)

        setContent {
            App(onDarkThemeChange = { dark ->
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                )
            })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleJournalAction(intent)
    }

    @Deprecated(
        """This method has been deprecated in favor of using the Activity Result API
      which brings increased type safety via an {@link ActivityResultContract} and the prebuilt
      contracts for common intents available in
      {@link androidx.activity.result.contract.ActivityResultContracts}, provides hooks for
      testing, and allow receiving results in separate, testable classes independent from your
      activity. Use
      {@link #registerForActivityResult(ActivityResultContract, ActivityResultCallback)} passing
      in a {@link RequestMultiplePermissions} object for the {@link ActivityResultContract} and
      handling the result in the {@link ActivityResultCallback#onActivityResult(Object) callback}.""",
    )
    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_PERMISSIONS) return
        val locationRequested =
            permissions.withIndex().any { [_, p] ->
                p == Manifest.permission.ACCESS_COARSE_LOCATION || p == Manifest.permission.ACCESS_FINE_LOCATION
            }
        if (!locationRequested) return
        // Wake the repository's waiters (they re-check the live permission state) and, when a
        // location grant arrived, gather the fix right away so all hooked callbacks fire.
        locationRepository.onLocationPermissionResult()
        val locationGranted =
            permissions.withIndex().any { [i, p] ->
                (p == Manifest.permission.ACCESS_COARSE_LOCATION || p == Manifest.permission.ACCESS_FINE_LOCATION) &&
                    grantResults[i] == PackageManager.PERMISSION_GRANTED
            }
        if (locationGranted) {
            lifecycleScope.launch { locationRepository.currentCoordinates() }
        }
    }

    private fun handleJournalAction(intent: Intent?) {
        when (journalActionFromIntent(intent)) {
            JournalPendingAction.ADD_OUTFIT -> JournalActionBus.request(JournalPendingAction.ADD_OUTFIT)
            JournalPendingAction.SURVEY -> JournalActionBus.request(JournalPendingAction.SURVEY)
            null -> Unit
        }
    }

    // The weather tab defaults to the device's current location, so ask up front.
    // ALL missing permissions go into ONE system request: two back-to-back requestPermissions()
    // calls in onCreate make Android drop the second dialog, which on first install skipped the
    // location question and left the current location permanently unavailable. Requesting from
    // the activity (not from the geolocation coroutine) keeps the system dialog from being
    // cancelled by concurrent location requests on some devices (observed on MIUI).
    // currentCoordinates() skips the fix entirely while no location permission is held.
    private fun requestPermissionsIfNeeded() {
        val missing = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            missing += Manifest.permission.POST_NOTIFICATIONS
        }
        missing +=
            listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
                .filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQUEST_PERMISSIONS)
        }
    }
}

@Preview
@Composable
private fun AppAndroidPreview() {
    App()
}
