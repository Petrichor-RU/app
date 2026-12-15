package nl.petrichor.app.data.location

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.weather.WeatherFailure
import nl.petrichor.app.data.weather.WeatherLoadException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class LocationSearchErrorsTest {
    private suspend fun searchFailure(engine: MockEngine): WeatherFailure {
        val error = LocationSearchRepository(HttpClient(engine), apiKey = "test-key").search("Amsterdam").exceptionOrNull()
        assertIs<WeatherLoadException>(error)
        return error.failure
    }

    @Test
    fun `searching offline reports a network problem`() =
        runTest {
            assertEquals(WeatherFailure.NETWORK, searchFailure(MockEngine { error("no connection") }))
        }

    @Test
    fun `a rejected key and server trouble are told apart`() =
        runTest {
            assertEquals(WeatherFailure.INVALID_API_KEY, searchFailure(MockEngine { respond("{}", HttpStatusCode.Unauthorized) }))
            assertEquals(WeatherFailure.SERVICE_ERROR, searchFailure(MockEngine { respond("{}", HttpStatusCode.BadGateway) }))
        }

    @Test
    fun `an unreadable reply is reported as unexpected`() =
        runTest {
            assertEquals(WeatherFailure.UNEXPECTED_RESPONSE, searchFailure(MockEngine { respond("""{"not":"a list"}""") }))
        }
}
