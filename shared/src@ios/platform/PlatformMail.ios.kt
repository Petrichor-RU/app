@file:Suppress("MatchingDeclarationName") // platform actual of the common expect object

package nl.petrichor.app.platform

import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

actual object PlatformMail {
    actual suspend fun compose(mailtoUri: String): Boolean {
        val url = NSURL.URLWithString(mailtoUri) ?: return false
        // The completion handler reports false when no app handles mailto: (no mail account set up).
        return suspendCoroutine { continuation ->
            UIApplication.sharedApplication.openURL(
                url,
                options = emptyMap<Any?, Any?>(),
                completionHandler = { success -> continuation.resume(success) },
            )
        }
    }
}
