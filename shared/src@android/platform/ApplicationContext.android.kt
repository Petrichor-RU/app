package nl.petrichor.app.platform

import android.annotation.SuppressLint
import android.content.Context

/**
 * Returns the current application context without holding one in a field: the process
 * application is resolved on demand (same technique the bundled image picker uses),
 * so there is no stored context that could go stale and no init call to forget.
 */
@SuppressLint("PrivateApi")
internal fun applicationContext(): Context =
    try {
        Class
            .forName("android.app.ActivityThread")
            .getMethod("currentApplication")
            .invoke(null) as Context
    } catch (_: ReflectiveOperationException) {
        try {
            Class
                .forName("android.app.AppGlobals")
                .getMethod("getInitialApplication")
                .invoke(null) as Context
        } catch (second: ReflectiveOperationException) {
            throw IllegalStateException("Cannot obtain the application context.", second)
        }
    } catch (_: SecurityException) {
        throw IllegalStateException("Cannot obtain the application context.")
    }
