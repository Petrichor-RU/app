package nl.petrichor.app.platform

import java.awt.Desktop
import java.net.URI

actual object PlatformBrowser {
    actual fun open(url: String) {
        try {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(URI(url))
            }
        } catch (_: Exception) {
            // No system browser available; the link stays in the detail screen.
        }
    }
}
