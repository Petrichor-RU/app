package nl.petrichor.app.ui

import nl.petrichor.app.data.weather.WeatherLoadException

/**
 * The message shown when [action] fails, e.g. "Couldn't log outfit. Please try again." Raw
 * exception text (class names, SQL or HTTP details) is never shown; only failures that already
 * carry a message written for people — a [WeatherLoadException] — add their own reason.
 *
 * @param action what the user tried, as a verb phrase completing "Couldn't …", e.g. "log outfit".
 */
internal fun failureMessage(
    action: String,
    error: Throwable?,
): String = "Couldn't $action. ${reasonFor(error)}"

private fun reasonFor(error: Throwable?): String =
    when (error) {
        is WeatherLoadException -> error.failure.userMessage
        else -> "Please try again."
    }
