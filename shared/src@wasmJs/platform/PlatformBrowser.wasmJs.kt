package nl.petrichor.app.platform

import kotlinx.browser.window

actual object PlatformBrowser {
    actual fun open(url: String) {
        window.open(url, "_blank")
    }
}
