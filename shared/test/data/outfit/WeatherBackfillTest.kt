package nl.petrichor.app.data.outfit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.FakeClothingDao
import nl.petrichor.app.data.wardrobe.Material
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
        surveyScore: Int? = null,
        pieces: List<ClothingPiece> = emptyList(),
    ) = OutfitEntryWithPieces(
        OutfitEntry(
            id = id,
            wornOnDate = date,
            photoPath = null,
            notes = null,
            temperatureC = temperatureC,
            feelsLikeC = null,
            minTempC = temperatureC,
            maxTempC = temperatureC,
            weatherDescription = null,
            weatherIcon = null,
            isRainy = false,
            surveyFeelingScore = surveyScore,
            surveyWarmthVerdict = surveyScore?.let { WarmthVerdict.PERFECT },
            surveyedAtEpochMs = surveyScore?.let { 1L },
        ),
        pieces,
    )

    private fun piece(id: Long) =
        ClothingPiece(
            id = id,
            name = "Piece $id",
            typeId = 1L,
            material = Material.UNKNOWN,
            notes = null,
            imagePath = "",
            thumbnailPath = "",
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
                )
            val repository = OutfitLogRepository(dao, FakeClothingDao(), Dispatchers.Unconfined, imageDeleter = {}, appScope = this)

            val filled = repository.backfillWeather(today, todaysWeather)

            assertEquals(1, filled)
            assertEquals(9.0, dao.entry(1).temperatureC)
            assertTrue(dao.entry(1).isRainy)
            // Existing weather is never overwritten, and other days are left alone.
            assertEquals(14.0, dao.entry(2).temperatureC)
            assertNull(dao.entry(3).temperatureC)
        }

    @Test
    fun `an empty snapshot changes nothing`() =
        runTest {
            val dao = FakeOutfitDao()
            dao.entries.value = listOf(entry(id = 1, date = today))
            val repository = OutfitLogRepository(dao, FakeClothingDao(), Dispatchers.Unconfined, imageDeleter = {}, appScope = this)

            assertEquals(0, repository.backfillWeather(today, noWeather))
            assertTrue(dao.updatedEntries.isEmpty())
        }

    @Test
    fun `filling in a surveyed entry retrains the model with it`() =
        runTest {
            val dao = FakeOutfitDao()
            dao.entries.value = listOf(entry(id = 1, date = today, surveyScore = 4, pieces = listOf(piece(1L))))
            val repository = OutfitLogRepository(dao, FakeClothingDao(), Dispatchers.Unconfined, imageDeleter = {}, appScope = this)

            repository.backfillWeather(today, todaysWeather)
            // The retrain runs in the test scope; drain it until the model row appears.
            while (dao.modelStates.isEmpty()) {
                yield()
            }

            assertEquals(1, dao.modelStates.last().sampleCount)
        }
}
