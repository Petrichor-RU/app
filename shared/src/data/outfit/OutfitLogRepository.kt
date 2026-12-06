package nl.petrichor.app.data.outfit

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import nl.petrichor.app.data.database.defaultOutfitDao
import nl.petrichor.app.data.media.MediaStorage
import nl.petrichor.app.data.wardrobe.ClothingPiece
import kotlin.time.Clock

private const val DAY_MS = 24L * 60 * 60 * 1000

/**
 * Repository for the outfit journal. Business boundary around [OutfitDao]:
 * stamps creation timestamps, computes laundry-until values, and persists entries and piece links
 * in a transaction.
 */
@Suppress("TooManyFunctions") // repository business boundary around the DAO
class OutfitLogRepository(
    private val outfitDao: OutfitDao = defaultOutfitDao(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val imageDeleter: suspend (String) -> Unit = { path -> MediaStorage.deleteImage(path) },
) {
    val entries: Flow<List<OutfitEntryWithPieces>> = outfitDao.getAll()

    private val _laundryVersion = MutableStateFlow(0)

    /** Bumped on every laundry change so recommendation UIs can recompute. */
    val laundryVersion: StateFlow<Int> = _laundryVersion.asStateFlow()

    suspend fun logOutfit(
        entry: OutfitEntry,
        pieces: List<ClothingPiece>,
    ): Long =
        withContext(ioDispatcher) {
            val stamped =
                entry
                    .takeUnless { it.createdAtEpochMs != 0L }
                    ?.copy(createdAtEpochMs = Clock.System.now().toEpochMilliseconds())
                    ?: entry
            outfitDao.insertEntryWithPieces(
                stamped,
                pieces.mapIndexed { index, piece -> OutfitEntryPiece(entryId = 0, pieceId = piece.id, orderIndex = index) },
            )
        }

    suspend fun updateOutfit(
        entry: OutfitEntry,
        pieces: List<ClothingPiece>,
    ) = withContext(ioDispatcher) {
        outfitDao.updateEntry(entry)
        outfitDao.clearEntryPieces(entry.id)
        outfitDao.insertEntryPieces(
            pieces.mapIndexed { index, piece -> OutfitEntryPiece(entryId = entry.id, pieceId = piece.id, orderIndex = index) },
        )
    }

    suspend fun saveSurvey(
        entryId: Long,
        score: Int,
        verdict: WarmthVerdict,
    ) = withContext(ioDispatcher) {
        outfitDao.setSurvey(entryId, score, verdict, Clock.System.now().toEpochMilliseconds())
    }

    suspend fun markOutfitLaundry(
        entryId: Long,
        days: Int,
    ) = withContext(ioDispatcher) {
        outfitDao.setLaundryUntil(entryId, laundryUntilEpochMs(days))
        _laundryVersion.update { it + 1 }
    }

    /** Clears the laundry mark (back to clean) and bumps [laundryVersion]. */
    suspend fun clearOutfitLaundry(entryId: Long) =
        withContext(ioDispatcher) {
            outfitDao.setLaundryUntil(entryId, 0)
            _laundryVersion.update { it + 1 }
        }

    suspend fun deleteEntry(entry: OutfitEntry) =
        withContext(ioDispatcher) {
            outfitDao.deleteEntry(entry)
            entry.photoPath?.let { imageDeleter(it) }
        }

    /**
     * Fills in [snapshot] on [date]'s entries that were saved without weather (logged offline or
     * before the weather had loaded). Entries that already have weather are never touched, and an
     * empty snapshot changes nothing.
     *
     * @return the number of entries filled in.
     */
    suspend fun backfillWeather(
        date: LocalDate,
        snapshot: EntryWeatherSnapshot,
    ): Int =
        withContext(ioDispatcher) {
            if (!snapshot.hasTemperature) return@withContext 0
            val missing = outfitDao.getWithoutWeatherForDate(date)
            missing.forEach { outfitDao.updateEntry(it.withWeather(snapshot)) }
            missing.size
        }

    suspend fun mostRecentUnsurveyedToday(): OutfitEntryWithPieces? =
        mostRecentUnsurveyedForDate(Clock.System.todayIn(TimeZone.currentSystemDefault()))

    /** Most recent un-surveyed entry of [date] (decision 17: with multiple entries on one day, the survey targets the newest). */
    suspend fun mostRecentUnsurveyedForDate(date: LocalDate): OutfitEntryWithPieces? =
        withContext(ioDispatcher) {
            outfitDao.getUnsurveyedForDate(date).firstOrNull()
        }

    suspend fun getEntry(id: Long): OutfitEntryWithPieces? =
        withContext(ioDispatcher) {
            outfitDao.getById(id)
        }

    companion object {
        fun laundryUntilEpochMs(
            days: Int,
            nowEpochMs: Long = Clock.System.now().toEpochMilliseconds(),
        ): Long = nowEpochMs + days * DAY_MS
    }
}
