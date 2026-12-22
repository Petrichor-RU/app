package nl.petrichor.app.platform

import platform.Foundation.NSURL
import platform.UIKit.UIApplication

actual object PlatformBrowser {
    actual fun open(url: String) {
        // Kotlin/Native imports the ObjC selector openURL:options:completionHandler: as openURL
        // (only the single-argument openURL: is deprecated since iOS 10).
        NSURL(string = url.toAppleMapsUrlIfGeo()).let {
            UIApplication.sharedApplication.openURL(it, options = emptyMap<Any?, Any?>(), completionHandler = null)
        }
    }
}

/**
 * iOS does not support the `geo:` scheme (`UIApplication.openURL` silently fails on it), so a
 * `geo:` URI is rewritten to the equivalent Apple Maps URL before opening:
 * `geo:<lat>,<lon>?q=<name>` → `https://maps.apple.com/?ll=<lat>,<lon>&q=<name>`.
 * Non-`geo:` URLs are returned unchanged.
 */
internal fun String.toAppleMapsUrlIfGeo(): String {
    if (!startsWith("geo:")) return this
    val body = removePrefix("geo:")
    val queryStart = body.indexOf('?')
    val coordinates = if (queryStart >= 0) body.substring(0, queryStart) else body
    val query = if (queryStart >= 0) "&" + body.substring(queryStart + 1) else ""
    return "https://maps.apple.com/?ll=$coordinates$query"
}
