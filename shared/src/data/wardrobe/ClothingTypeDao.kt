package nl.petrichor.app.data.wardrobe

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for the database-first clothing-type tables. Kept separate from
 * [ClothingDao] (per-aggregate DAOs, composed by inheritance) so each interface stays small.
 */
@Dao
interface ClothingTypeDao {
    @Transaction // keep each type row and its joined supertype row consistent
    @Query("SELECT * FROM clothing_types ORDER BY supertype_id, name")
    fun getTypesWithSupertypes(): Flow<List<ClothingTypeWithSupertype>>

    // Seed-only: supertypes are the fixed built-in set (see ClothingSupertype), never user-added.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSupertypes(supertypes: List<ClothingSupertype>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTypes(types: List<ClothingType>)
}
