package nl.petrichor.app.platform

/**
 * Where the app is running, added to feedback mails.
 *
 * @param platform the app target, e.g. "Android" or "Desktop".
 * @param system the operating system and its version; on web the browser's user agent.
 */
data class DeviceInfo(
    val platform: String,
    val system: String,
)

expect fun currentDeviceInfo(): DeviceInfo
