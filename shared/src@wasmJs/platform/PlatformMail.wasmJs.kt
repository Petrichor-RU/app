@file:Suppress("MatchingDeclarationName") // platform actual of the common expect object

package nl.petrichor.app.platform

import kotlinx.browser.window

actual object PlatformMail {
    actual suspend fun compose(mailtoUri: String): Boolean {
        // The browser hands mailto: to its mail handler without leaving the page. It gives no
        // signal when no handler exists, so the dialog always shows the address as a fallback.
        window.location.href = mailtoUri
        return true
    }
}
