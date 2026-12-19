package nl.petrichor.app.platform

import platform.UIKit.UIDevice

actual fun currentDeviceInfo(): DeviceInfo {
    val device = UIDevice.currentDevice
    return DeviceInfo(
        platform = "iOS",
        system = "${device.systemName} ${device.systemVersion}, ${device.model}",
    )
}
