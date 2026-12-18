package nl.petrichor.app.data.database

import androidx.room3.ColumnTypeConverters
import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import nl.petrichor.app.data.outfit.OutfitDao
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryPiece
import nl.petrichor.app.data.wardrobe.ClothingDao
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingSupertype
import nl.petrichor.app.data.wardrobe.ClothingType

/**
 * Room database for the whole app (wardrobe and outfit journal).
 * Uses Room's multiplatform support with SQLite bundled.
 * Version 2 adds the outfit journal entities; version 3 makes clothing types database-first
 * (new clothing_supertypes table, per-type data columns on clothing_types) via MIGRATION_2_3;
 * version 4 adds the per-type store search term (search_term) via MIGRATION_3_4.
 * Version 5 removes the obsolete model_state table and updates Shorts warmth via MIGRATION_4_5.
 * Version 6 adds optional per-piece thermal warmth (warmth_level) to clothing via MIGRATION_5_6.
 * Data preservation is on: the platform builders no longer use
 * fallbackToDestructiveMigration, so every future schema change needs an explicit migration
 * added to the builder's addMigrations call.
 */
@Database(
    entities = [
        ClothingPiece::class,
        ClothingType::class,
        ClothingSupertype::class,
        OutfitEntry::class,
        OutfitEntryPiece::class,
    ],
    version = 6,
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
