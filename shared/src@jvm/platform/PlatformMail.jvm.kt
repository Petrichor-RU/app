package nl.petrichor.app.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.IOException
import java.net.URI

actual object PlatformMail {
    actual suspend fun compose(mailtoUri: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val supported = Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MAIL)
                if (supported) Desktop.getDesktop().mail(URI(mailtoUri))
                supported
            } catch (_: IOException) {
                // The default mail client is missing or failed to launch.
                false
            }
        }
}
