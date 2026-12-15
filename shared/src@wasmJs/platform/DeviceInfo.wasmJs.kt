package nl.petrichor.app.platform

import kotlinx.browser.window

actual fun currentDeviceInfo(): DeviceInfo = DeviceInfo(platform = "Web", system = window.navigator.userAgent)
