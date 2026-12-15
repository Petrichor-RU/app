package nl.petrichor.app.data.outfit

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query

/**
 * Data Access Object for the outfit-entry/piece link table. Kept separate from [OutfitDao]
 * (per-aggregate DAOs, composed by inheritance) so each interface stays small.
 */
@Dao
interface OutfitEntryPieceDao {
    @Query(
        "SELECT outfit_entries.* FROM outfit_entries " +
            "INNER JOIN outfit_entry_pieces ON outfit_entries.id = outfit_entry_pieces.entryId " +
            "WHERE outfit_entry_pieces.pieceId = :pieceId",
    )
    suspend fun getEntriesForPiece(pieceId: Long): List<OutfitEntry>

    @Insert
    suspend fun insertEntryPieces(links: List<OutfitEntryPiece>)

    @Query("DELETE FROM outfit_entry_pieces WHERE entryId = :entryId")
    suspend fun clearEntryPieces(entryId: Long)
}
