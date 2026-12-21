package nl.petrichor.app.data.feedback

import nl.petrichor.app.AppConfig
import nl.petrichor.app.platform.DeviceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FeedbackMailTest {
    private val device = DeviceInfo(platform = "Android", system = "Android 15 (API 35)")

    @Test
    fun `the link goes to the feedback inbox with only a subject and a body`() {
        val uri = FeedbackMail.mailtoUri(FeedbackCategory.BUG, "It crashed", device)

        assertTrue(uri.startsWith("mailto:${AppConfig.FEEDBACK_ADDRESS}?"))
        assertEquals(setOf("subject", "body"), queryParameters(uri).keys)
    }

    @Test
    fun `subject and body survive the link unchanged after decoding`() {
        val message = "Rain & wind?\nThe jacket = too warm, 100% sure. Café ☔"

        val parameters = queryParameters(FeedbackMail.mailtoUri(FeedbackCategory.IDEA, message, device))

        assertEquals(FeedbackMail.subject(FeedbackCategory.IDEA), parameters.getValue("subject"))
        assertEquals(
            FeedbackMail.body(message, device).replace("\n", "\r\n"),
            parameters.getValue("body"),
        )
    }

    @Test
    fun `characters that would break the link are escaped`() {
        val encoded = FeedbackMail.encode("a b&c=d?e#f%g+h\ni")

        assertFalse(encoded.any { it in " &=?#+\n\r" })
        assertTrue(encoded.contains("%0D%0A"), "line breaks must be sent as CRLF")
    }

    @Test
    fun `each category gets its own subject`() {
        val subjects = FeedbackCategory.entries.map { FeedbackMail.subject(it) }

        assertEquals(subjects.size, subjects.toSet().size)
    }

    @Test
    fun `the body carries the message and where it was sent from`() {
        val body = FeedbackMail.body("  The suggestions ignore rain  \n", device)

        assertTrue(body.startsWith("The suggestions ignore rain\n"), "surrounding whitespace is trimmed")
        assertTrue(body.contains(device.platform))
        assertTrue(body.contains(device.system))
    }

    /** Splits a mailto: query into percent-decoded parameters, as a mail app would. */
    private fun queryParameters(uri: String): Map<String, String> =
        uri.substringAfter('?').split('&').associate { pair ->
            val (key, value) = pair.split('=', limit = 2)
            key to percentDecode(value)
        }

    private fun percentDecode(text: String): String {
        val bytes = mutableListOf<Byte>()
        var i = 0
        while (i < text.length) {
            if (text[i] == '%') {
                bytes += text.substring(i + 1, i + 3).toInt(16).toByte()
                i += 3
            } else {
                bytes += text[i].code.toByte()
                i++
            }
        }
        return bytes.toByteArray().decodeToString()
    }
}
