package nl.petrichor.app.data.database

import androidx.room3.ColumnTypeConverters
import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import nl.petrichor.app.data.outfit.OutfitDao
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryPiece
import nl.petrichor.app.data.wardrobe.ClothingDao
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingType

/**
 * Non-destructive Room migration from schema version 2 to 3: drops the removed `model_state`
 * table while keeping all existing wardrobe and outfit journal tables intact.
 */
val MIGRATION_2_3: Migration =
    object : Migration(2, 3) {
        override suspend fun migrate(connection: SQLiteConnection) {
            connection.execSQL("DROP TABLE IF EXISTS model_state")
        }
    }

/**
 * Room database for the whole app (wardrobe and outfit journal).
 * Uses Room's multiplatform support with SQLite bundled.
 * Version 3 drops the unused `model_state` table via [MIGRATION_2_3] so existing wardrobes
 * and outfit journals are preserved across upgrades.
 */
@Database(
    entities = [
        ClothingPiece::class,
        ClothingType::class,
        OutfitEntry::class,
        OutfitEntryPiece::class,
    ],
    version = 3,
    exportSchema = false,
)
@ConstructedBy(PetrichorDatabaseConstructor::class)
@ColumnTypeConverters(PetrichorConverters::class)
abstract class PetrichorDatabase : RoomDatabase() {
    abstract fun clothingDao(): ClothingDao

    abstract fun outfitDao(): OutfitDao

    companion object {
        const val DATABASE_NAME = "petrichor.db"
    }
}

@Suppress("KotlinNoActualForExpect")
expect object PetrichorDatabaseConstructor : RoomDatabaseConstructor<PetrichorDatabase> {
    override fun initialize(): PetrichorDatabase
}

// Database provider for multiplatform access
expect object PetrichorDatabaseProvider {
    fun getDatabase(): PetrichorDatabase
}

expect fun defaultClothingDao(): ClothingDao

expect fun defaultOutfitDao(): OutfitDao
