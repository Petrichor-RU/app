@file:Suppress("MatchingDeclarationName") // platform actual of the common expect object

package nl.petrichor.app.platform

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri

actual object PlatformMail {
    actual suspend fun compose(mailtoUri: String): Boolean {
        // ACTION_SENDTO with a mailto: URI only matches mail apps, not browsers or other viewers.
        val intent =
            Intent(Intent.ACTION_SENDTO, mailtoUri.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            applicationContext().startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
