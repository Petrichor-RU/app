package nl.petrichor.app.data.affiliate

import nl.petrichor.app.data.wardrobe.TestClothingTypes
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.ForecastDay
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.data.weather.WeatherSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShoppingContextTest {
    private fun snapshot(
        temperature: Int,
        conditionId: Int = 800,
        icon: String = "01d",
        description: String = "Clear sky",
        forecast: List<ForecastDay> = emptyList(),
    ) = WeatherSnapshot(
        place = Place("Test", Coordinates(0.0, 0.0)),
        temperature = temperature,
        feelsLike = temperature,
        description = description,
        icon = icon,
        conditionId = conditionId,
        humidity = 50,
        windSpeed = 10,
        forecast = forecast,
    )

    private fun day(
        min: Int,
        max: Int = min + 5,
        conditionId: Int = 800,
        icon: String = "01d",
    ) = ForecastDay(label = "2026-11-24", min = min, max = max, icon = icon, conditionId = conditionId)

    @Test
    fun `null weather degrades to the neutral default mild and not rainy`() {
        val context = deriveShoppingContext(null, TestClothingTypes.types)
        assertEquals(TemperatureBand.MILD, context.temperatureBand)
        assertFalse(context.rainExpected)
        assertNull(context.temperatureC)
    }

    @Test
    fun `rain on any forecast day sets rainExpected`() {
        val context =
            deriveShoppingContext(
                snapshot(temperature = 25, forecast = listOf(day(20, conditionId = 500, icon = "10d"), day(22))),
                TestClothingTypes.types,
            )
        assertTrue(context.rainExpected)
    }

    @Test
    fun `rain today by description sets rainExpected`() {
        val context =
            deriveShoppingContext(
                snapshot(temperature = 18, description = "Light rain", icon = "01d", conditionId = 800),
                TestClothingTypes.types,
            )
        assertTrue(context.rainExpected)
    }

    @Test
    fun `coldest forecast minimum wins over the current temperature band`() {
        // Warm now (WARM), but a cold snap three days out (min 2°C → COLD) must win.
        val context =
            deriveShoppingContext(
                snapshot(temperature = 26, forecast = listOf(day(20), day(15), day(2), day(18))),
                TestClothingTypes.types,
            )
        assertEquals(TemperatureBand.COLD, context.temperatureBand)
        // The effective temperature for the offer bounds is the coldest of the two.
        assertEquals(2, context.temperatureC)
    }

    @Test
    fun `isolated warm day in winter does not surface warm band`() {
        val context =
            deriveShoppingContext(
                snapshot(temperature = 3, forecast = listOf(day(1), day(24), day(2))),
                TestClothingTypes.types,
            )
        assertEquals(TemperatureBand.COLD, context.temperatureBand)
    }

    @Test
    fun `band thresholds are warm at 22 mild at 15 cool at 8 cold below`() {
        assertEquals(TemperatureBand.WARM, TemperatureBand.fromCelsius(22))
        assertEquals(TemperatureBand.WARM, TemperatureBand.fromCelsius(30))
        assertEquals(TemperatureBand.MILD, TemperatureBand.fromCelsius(15))
        assertEquals(TemperatureBand.MILD, TemperatureBand.fromCelsius(21))
        assertEquals(TemperatureBand.COOL, TemperatureBand.fromCelsius(8))
        assertEquals(TemperatureBand.COOL, TemperatureBand.fromCelsius(14))
        assertEquals(TemperatureBand.COLD, TemperatureBand.fromCelsius(7))
        assertEquals(TemperatureBand.COLD, TemperatureBand.fromCelsius(-5))
    }

    @Test
    fun `type amounts follow the weather and the type rows' offer bounds and wet flag`() {
        // Warm and dry (25C): tees (min 18C) and shorts (min 24C) are in, jackets (max 14C) are out.
        val warm =
            ShoppingContext(
                rainExpected = false,
                temperatureBand = TemperatureBand.WARM,
                temperatureC = 25,
                types = TestClothingTypes.types,
            )
        val warmAmounts = warm.typeAmounts().toMap()
        assertEquals(2, warmAmounts[TestClothingTypes.type("T-Shirts")])
        assertEquals(2, warmAmounts[TestClothingTypes.type("Shorts")])
        assertNull(warmAmounts[TestClothingTypes.type("Jackets")])

        // Cold and dry (2C): outer layers are in, tees and shorts are out.
        val cold =
            ShoppingContext(rainExpected = false, temperatureBand = TemperatureBand.COLD, temperatureC = 2, types = TestClothingTypes.types)
        val coldAmounts = cold.typeAmounts().toMap()
        assertEquals(2, coldAmounts[TestClothingTypes.type("Jackets")])
        assertEquals(2, coldAmounts[TestClothingTypes.type("Hoodies")])
        assertNull(coldAmounts[TestClothingTypes.type("T-Shirts")])
        assertNull(coldAmounts[TestClothingTypes.type("Shorts")])

        // Wet: only wet-suitable types are recommended — rain gear even in warm weather.
        val wetWarm =
            ShoppingContext(rainExpected = true, temperatureBand = TemperatureBand.WARM, temperatureC = 25, types = TestClothingTypes.types)
        val wetSuitable = TestClothingTypes.types.filter { it.suitableWhenWet }
        assertTrue(wetSuitable.size > 1) // jackets, coats, rain boots, umbrellas
        assertEquals(wetSuitable.map { it to it.recommendedCount }, wetWarm.typeAmounts())

        // No temperature known: the bounds do not apply, every type gets its base count.
        val unknown =
            ShoppingContext(
                rainExpected = false,
                temperatureBand = TemperatureBand.MILD,
                temperatureC = null,
                types = TestClothingTypes.types,
            )
        assertEquals(TestClothingTypes.types.associateWith { it.recommendedCount }, unknown.typeAmounts().toMap())
    }
}
