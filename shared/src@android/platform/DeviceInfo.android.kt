package nl.petrichor.app.platform

import android.os.Build

actual fun currentDeviceInfo(): DeviceInfo =
    DeviceInfo(
        platform = "Android",
        system = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}",
    )
