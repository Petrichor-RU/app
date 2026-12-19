package nl.petrichor.app.platform

actual fun currentDeviceInfo(): DeviceInfo =
    DeviceInfo(
        platform = "Desktop",
        system = "${System.getProperty("os.name")} ${System.getProperty("os.version")}",
    )
