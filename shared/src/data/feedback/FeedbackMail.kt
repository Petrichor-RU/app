package nl.petrichor.app.data.feedback

import nl.petrichor.app.platform.DeviceInfo

/**
 * Inbox that receives feedback mails. It is public in the repository and in the app, so it must be
 * a dedicated team inbox rather than a personal address.
 */
const val FEEDBACK_ADDRESS = "feedback@petrichor.example"

/**
 * Builds the `mailto:` link the feedback dialog hands to the user's mail app. There is no backend:
 * the user's own mail app sends the message, with the platform and system appended so bug reports
 * say where they came from.
 */
internal object FeedbackMail {
    fun subject(category: FeedbackCategory): String = "Petrichor feedback: ${category.label}"

    fun body(
        message: String,
        device: DeviceInfo,
    ): String =
        buildString {
            appendLine(message.trim())
            appendLine()
            appendLine("---")
            appendLine("Platform: ${device.platform}")
            append("System: ${device.system}")
        }

    fun mailtoUri(
        category: FeedbackCategory,
        message: String,
        device: DeviceInfo,
    ): String =
        "mailto:$FEEDBACK_ADDRESS" +
            "?subject=${encode(subject(category))}" +
            "&body=${encode(body(message, device))}"

    /**
     * Percent-encodes [text] as UTF-8 for a `mailto:` header value (RFC 6068): everything except
     * unreserved characters is escaped, and line breaks become CRLF as the RFC requires.
     */
    fun encode(text: String): String {
        val crlf = text.replace("\r\n", "\n").replace("\n", "\r\n")
        return buildString {
            for (byte in crlf.encodeToByteArray()) {
                val char = (byte.toInt() and 0xFF).toChar()
                if (char.isUnreserved()) {
                    append(char)
                } else {
                    append('%')
                    append(HEX_DIGITS[(byte.toInt() shr 4) and 0x0F])
                    append(HEX_DIGITS[byte.toInt() and 0x0F])
                }
            }
        }
    }

    private const val HEX_DIGITS = "0123456789ABCDEF"

    private fun Char.isUnreserved(): Boolean = this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9' || this in "-._~"
}
