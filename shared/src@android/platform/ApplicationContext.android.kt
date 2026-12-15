package nl.petrichor.app.platform

import android.annotation.SuppressLint
import android.content.Context

/**
 * Resolves the application context on demand (same technique as MediaStorage) so platform objects
 * such as [PlatformBrowser] and [PlatformMail] hold no context in a field that could go stale.
 */
@SuppressLint("PrivateApi")
@Suppress("TooGenericExceptionCaught") // reflection failures all mean "try the next lookup"
internal fun applicationContext(): Context =
    try {
        Class
            .forName("android.app.ActivityThread")
            .getMethod("currentApplication")
            .invoke(null) as Context
    } catch (_: Exception) {
        Class
            .forName("android.app.AppGlobals")
            .getMethod("getInitialApplication")
            .invoke(null) as Context
    }
