package nl.petrichor.app.data.outfit

import androidx.room3.Dao
import androidx.room3.Delete
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/**
 * Data Access Object for outfit journal entries. The entry/piece link operations live in the
 * per-aggregate [OutfitEntryPieceDao], composed in by inheritance.
 */
@Dao
interface OutfitDao : OutfitEntryPieceDao {
    @Transaction
    @Query("SELECT * FROM outfit_entries ORDER BY wornOnDate DESC, createdAtEpochMs DESC")
    fun getAll(): Flow<List<OutfitEntryWithPieces>>

    @Transaction
    @Query("SELECT * FROM outfit_entries WHERE wornOnDate = :date ORDER BY createdAtEpochMs DESC")
    fun getForDate(date: LocalDate): Flow<List<OutfitEntryWithPieces>>

    @Transaction
    @Query(
        "SELECT * FROM outfit_entries WHERE wornOnDate = :date AND surveyFeelingScore IS NULL " +
            "ORDER BY createdAtEpochMs DESC",
    )
    suspend fun getUnsurveyedForDate(date: LocalDate): List<OutfitEntryWithPieces>

    @Transaction
    @Query("SELECT * FROM outfit_entries WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): OutfitEntryWithPieces?

    /** Entries of [date] saved without any weather (logged offline or before the weather loaded). */
    @Query(
        "SELECT * FROM outfit_entries WHERE wornOnDate = :date " +
            "AND temperatureC IS NULL AND feelsLikeC IS NULL AND minTempC IS NULL AND maxTempC IS NULL",
    )
    suspend fun getWithoutWeatherForDate(date: LocalDate): List<OutfitEntry>

    @Insert
    suspend fun insertEntry(entry: OutfitEntry): Long

    @Transaction
    suspend fun insertEntryWithPieces(
        entry: OutfitEntry,
        pieces: List<OutfitEntryPiece>,
    ): Long {
        val entryId = insertEntry(entry)
        insertEntryPieces(pieces.map { it.copy(entryId = entryId) })
        return entryId
    }

    @Update
    suspend fun updateEntry(entry: OutfitEntry)

    @Delete
    suspend fun deleteEntry(entry: OutfitEntry)

    @Query(
        "UPDATE outfit_entries SET surveyFeelingScore = :score, surveyWarmthVerdict = :verdict, " +
            "surveyedAtEpochMs = :surveyedAtEpochMs WHERE id = :entryId",
    )
    suspend fun setSurvey(
        entryId: Long,
        score: Int,
        verdict: WarmthVerdict,
        surveyedAtEpochMs: Long,
    )

    @Query("UPDATE outfit_entries SET laundryUntilEpochMs = :untilEpochMs WHERE id = :id")
    suspend fun setLaundryUntil(
        id: Long,
        untilEpochMs: Long,
    )
}
