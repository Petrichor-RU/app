package nl.petrichor.app.data.outfit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.wardrobe.ClothingPiece
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeatherBackfillTest {
    private val today = LocalDate(2026, 12, 1)
    private val yesterday = LocalDate(2026, 11, 30)

    private val todaysWeather =
        EntryWeatherSnapshot(
            temperatureC = 9.0,
            feelsLikeC = 6.0,
            minTempC = 5.0,
            maxTempC = 11.0,
            weatherDescription = "Light rain",
            weatherIcon = "10d",
            isRainy = true,
        )

    private val noWeather = EntryWeatherSnapshot(null, null, null, null, null, null, isRainy = false)

    private fun entry(
        id: Long,
        date: LocalDate,
        temperatureC: Double? = null,
        feelsLikeC: Double? = null,
        minTempC: Double? = temperatureC,
        maxTempC: Double? = temperatureC,
        surveyScore: Int? = null,
        pieces: List<ClothingPiece> = emptyList(),
    ) = OutfitEntryWithPieces(
        OutfitEntry(
            id = id,
            wornOnDate = date,
            photoPath = null,
            notes = null,
            temperatureC = temperatureC,
            feelsLikeC = feelsLikeC,
            minTempC = minTempC,
            maxTempC = maxTempC,
            weatherDescription = null,
            weatherIcon = null,
            isRainy = false,
            surveyFeelingScore = surveyScore,
            surveyWarmthVerdict = surveyScore?.let { WarmthVerdict.PERFECT },
            surveyedAtEpochMs = surveyScore?.let { 1L },
        ),
        pieces,
    )

    private fun FakeOutfitDao.entry(id: Long): OutfitEntry = entries.value.single { it.entry.id == id }.entry

    @Test
    fun `only today's entries without weather are filled in`() =
        runTest {
            val dao = FakeOutfitDao()
            dao.entries.value =
                listOf(
                    entry(id = 1, date = today),
                    entry(id = 2, date = today, temperatureC = 14.0),
                    entry(id = 3, date = yesterday),
                    entry(id = 4, date = today, feelsLikeC = 11.0),
                    entry(id = 5, date = today, maxTempC = 16.0),
                )
            val repository = OutfitLogRepository(dao, Dispatchers.Unconfined, imageDeleter = {})

            val filled = repository.backfillWeather(today, todaysWeather)

            assertEquals(1, filled)
            assertEquals(9.0, dao.entry(1).temperatureC)
            assertEquals(6.0, dao.entry(1).feelsLikeC)
            assertTrue(dao.entry(1).isRainy)
            // Existing weather (including feelsLike-only and maxTemp-only) is never overwritten, and other days are left alone.
            assertEquals(14.0, dao.entry(2).temperatureC)
            assertNull(dao.entry(3).temperatureC)
            assertEquals(11.0, dao.entry(4).feelsLikeC)
            assertNull(dao.entry(4).temperatureC)
            assertEquals(16.0, dao.entry(5).maxTempC)
            assertNull(dao.entry(5).temperatureC)
        }

    @Test
    fun `an empty snapshot changes nothing`() =
        runTest {
            val dao = FakeOutfitDao()
            dao.entries.value = listOf(entry(id = 1, date = today))
            val repository = OutfitLogRepository(dao, Dispatchers.Unconfined, imageDeleter = {})

            assertEquals(0, repository.backfillWeather(today, noWeather))
            assertTrue(dao.updatedEntries.isEmpty())
        }
}
