package nl.petrichor.app.ui.journal

import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.EntryWeatherSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OutfitEntryBuilderTest {
    private val monday = LocalDate(2026, 11, 30)
    private val tuesday = LocalDate(2026, 12, 1)

    private fun snapshot(temperatureC: Double?) =
        EntryWeatherSnapshot(
            temperatureC = temperatureC,
            feelsLikeC = temperatureC,
            minTempC = temperatureC,
            maxTempC = temperatureC,
            weatherDescription = null,
            weatherIcon = null,
            isRainy = false,
        )

    private val savedMonday =
        buildOutfitEntry(existing = null, date = monday, photoPath = null, notes = null, weatherSnapshot = snapshot(8.0))

    @Test
    fun `a new entry takes the current snapshot`() {
        assertEquals(8.0, savedMonday.temperatureC)
    }

    @Test
    fun `editing on the same day keeps the weather the outfit was worn in`() {
        // Editing on Tuesday: the snapshot for Monday is empty, as it is for any past day.
        val edited = buildOutfitEntry(savedMonday, monday, photoPath = null, notes = "Too warm", weatherSnapshot = snapshot(null))

        assertEquals(8.0, edited.temperatureC)
        assertEquals("Too warm", edited.notes)
    }

    @Test
    fun `moving an entry to another day takes that day's snapshot`() {
        assertEquals(12.0, buildOutfitEntry(savedMonday, tuesday, null, null, snapshot(12.0)).temperatureC)
        assertNull(buildOutfitEntry(savedMonday, tuesday, null, null, snapshot(null)).temperatureC)
    }

    @Test
    fun `editing an entry saved without weather fills it in when available`() {
        val savedOffline = buildOutfitEntry(null, tuesday, null, null, snapshot(null))

        assertEquals(10.0, buildOutfitEntry(savedOffline, tuesday, null, null, snapshot(10.0)).temperatureC)
    }
}
