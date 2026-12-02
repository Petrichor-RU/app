package nl.petrichor.app.data.weather

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class WindSpeedTest {
    @Test
    fun `metres per second convert to rounded kilometres per hour`() {
        assertEquals(36, metresPerSecondToKmh(10.0))
        assertEquals(19, metresPerSecondToKmh(5.4)) // 19.44
        assertEquals(20, metresPerSecondToKmh(5.5)) // 19.8
        assertEquals(0, metresPerSecondToKmh(0.0))
    }

    @Test
    fun `the loaded snapshot keeps the reported wind decimals and shows them in km per hour`() =
        runTest {
            val current =
                """{"weather":[{"id":800,"description":"clear sky","icon":"01d"}],
                   "main":{"temp":12.0,"feels_like":11.0,"humidity":60},"wind":{"speed":5.4}}"""
            val forecast = """{"list":[],"city":{"timezone":0}}"""
            val engine =
                MockEngine { request ->
                    respond(if (request.url.encodedPath.endsWith("/forecast")) forecast else current)
                }

            val snapshot =
                WeatherRepository(HttpClient(engine), "test-key")
                    .load(Place("Amsterdam", Coordinates(52.37, 4.89)))
                    .getOrThrow()

            assertEquals(5.4, snapshot.windSpeedMs)
            assertEquals(19, snapshot.windSpeedKmh)
        }
}
