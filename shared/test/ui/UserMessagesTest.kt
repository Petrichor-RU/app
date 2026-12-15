package nl.petrichor.app.ui

import nl.petrichor.app.data.weather.WeatherFailure
import nl.petrichor.app.data.weather.WeatherLoadException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UserMessagesTest {
    @Test
    fun `technical details of an unexpected failure are never shown`() {
        val failure = IllegalStateException("SQLiteException: database is locked (code 5)")

        val message = failureMessage("log the outfit", failure)

        assertTrue(message.contains("log the outfit"))
        assertFalse(message.contains("SQLite"))
        assertFalse(message.contains("IllegalStateException"))
    }

    @Test
    fun `a weather failure keeps its own readable reason`() {
        val failure = WeatherLoadException(WeatherFailure.INVALID_API_KEY)

        val message = failureMessage("load the weather", failure)

        assertTrue(message.contains(WeatherFailure.INVALID_API_KEY.userMessage))
    }

    @Test
    fun `different weather failures produce different messages`() {
        val offline = failureMessage("load the weather", WeatherLoadException(WeatherFailure.NETWORK))
        val rateLimited = failureMessage("load the weather", WeatherLoadException(WeatherFailure.RATE_LIMITED))

        assertFalse(offline == rateLimited)
    }

    @Test
    fun `a missing error still gives a complete message`() {
        assertTrue(failureMessage("save the survey", null).contains("save the survey"))
    }
}
