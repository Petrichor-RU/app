@file:Suppress("MatchingDeclarationName") // platform actual of the common expect object

package nl.petrichor.app.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.net.URI

actual object PlatformMail {
    @Suppress("TooGenericExceptionCaught") // headless desktops or a missing mail client must not crash the app
    actual suspend fun compose(mailtoUri: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val supported = Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MAIL)
                if (supported) Desktop.getDesktop().mail(URI(mailtoUri))
                supported
            } catch (_: Exception) {
                false
            }
        }
}
