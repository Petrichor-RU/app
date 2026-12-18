package nl.petrichor.app.data.database

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.Material
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Runs [MIGRATION_5_6] through Room on a version-5 database file: verifies that existing
 * clothing pieces survive with `warmth_level = NULL` and that new pieces with explicit `1..5`
 * warmth levels can be inserted and read back.
 */
class Migration56Test {
    @Test
    fun `migration 5 to 6 preserves existing pieces with null warmth_level and supports explicit levels`() =
        runTest {
            val tempDir = Files.createTempDirectory("petrichor-migration-5-6").toFile()
            val dbFile = File(tempDir, "petrichor-v5.db")
            try {
                seedVersion5Database(dbFile)
                val db =
                    Room
                        .databaseBuilder<PetrichorDatabase>(name = dbFile.absolutePath)
                        .setDriver(BundledSQLiteDriver())
                        .addMigrations(MIGRATION_5_6)
                        .build()
                try {
                    val migrated =
                        db
                            .clothingDao()
                            .getAll()
                            .first()
                            .single()
                    assertEquals(10L, migrated.id)
                    assertEquals("Legacy Jacket", migrated.name)
                    assertNull(migrated.warmthLevel)

                    val insertedId =
                        db.clothingDao().insert(
                            ClothingPiece(
                                name = "Winter Parka",
                                typeId = 1L,
                                material = Material.POLYESTER,
                                notes = null,
                                imagePath = "/parka",
                                thumbnailPath = "/parka",
                                createdAt = 2000L,
                                warmthLevel = 5,
                            ),
                        )
                    val parka =
                        db
                            .clothingDao()
                            .getAll()
                            .first()
                            .single { it.id == insertedId }
                    assertEquals(5, parka.warmthLevel)
                } finally {
                    db.close()
                }
            } finally {
                tempDir.deleteRecursively()
            }
        }

    private fun seedVersion5Database(dbFile: File) {
        BundledSQLiteDriver().open(dbFile.absolutePath).use { raw ->
            for (statement in v5Schema) raw.execSQL(statement)
            raw.execSQL(
                "INSERT INTO `clothing_supertypes` (`id`, `name`, `covered_zones`) VALUES (1, 'UPPER_BODY', 'UPPER')",
            )
            raw.execSQL(
                """
                INSERT INTO `clothing_types`
                    (`id`, `name`, `search_term`, `supertype_id`, `warmth`, `min_offer_temp_c`, `max_offer_temp_c`, `suitable_when_wet`, `recommended_count`)
                VALUES (1, 'Jackets', 'jacket', 1, 1.0, NULL, 19.0, 1, 2)
                """.trimIndent(),
            )
            raw.execSQL(
                """
                INSERT INTO `clothing`
                    (`id`, `name`, `typeId`, `material`, `notes`, `imagePath`, `thumbnailPath`, `createdAt`, `archived`, `laundryUntilEpochMs`)
                VALUES (10, 'Legacy Jacket', 1, 'POLYESTER', NULL, '/a', '/b', 1000, 0, 0)
                """.trimIndent(),
            )
            raw.execSQL("PRAGMA user_version = 5")
        }
    }

    private val v5Schema =
        listOf(
            """
            CREATE TABLE `clothing_supertypes` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `covered_zones` TEXT NOT NULL
            )
            """.trimIndent(),
            "CREATE UNIQUE INDEX `index_clothing_supertypes_name` ON `clothing_supertypes` (`name`)",
            """
            CREATE TABLE `clothing_types` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `search_term` TEXT NOT NULL,
                `supertype_id` INTEGER NOT NULL,
                `warmth` REAL NOT NULL,
                `min_offer_temp_c` REAL,
                `max_offer_temp_c` REAL,
                `suitable_when_wet` INTEGER NOT NULL,
                `recommended_count` INTEGER NOT NULL,
                FOREIGN KEY(`supertype_id`) REFERENCES `clothing_supertypes`(`id`) ON DELETE RESTRICT
            )
            """.trimIndent(),
            "CREATE UNIQUE INDEX `index_clothing_types_supertype_id_name` ON `clothing_types` (`supertype_id`, `name`)",
            """
            CREATE TABLE `clothing` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT,
                `typeId` INTEGER NOT NULL,
                `material` TEXT NOT NULL,
                `notes` TEXT,
                `imagePath` TEXT NOT NULL,
                `thumbnailPath` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `archived` INTEGER NOT NULL,
                `laundryUntilEpochMs` INTEGER NOT NULL,
                FOREIGN KEY(`typeId`) REFERENCES `clothing_types`(`id`) ON DELETE RESTRICT
            )
            """.trimIndent(),
            "CREATE INDEX `index_clothing_typeId` ON `clothing` (`typeId`)",
            """
            CREATE TABLE `outfit_entries` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `wornOnDate` TEXT NOT NULL,
                `photoPath` TEXT,
                `notes` TEXT,
                `temperatureC` REAL,
                `feelsLikeC` REAL,
                `minTempC` REAL,
                `maxTempC` REAL,
                `weatherDescription` TEXT,
                `weatherIcon` TEXT,
                `isRainy` INTEGER NOT NULL,
                `surveyFeelingScore` INTEGER,
                `surveyWarmthVerdict` TEXT,
                `surveyedAtEpochMs` INTEGER,
                `laundryUntilEpochMs` INTEGER NOT NULL,
                `createdAtEpochMs` INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE `outfit_entry_pieces` (
                `entryId` INTEGER NOT NULL,
                `pieceId` INTEGER NOT NULL,
                `orderIndex` INTEGER NOT NULL,
                PRIMARY KEY(`entryId`, `pieceId`),
                FOREIGN KEY(`entryId`) REFERENCES `outfit_entries`(`id`) ON DELETE CASCADE,
                FOREIGN KEY(`pieceId`) REFERENCES `clothing`(`id`) ON DELETE RESTRICT
            )
            """.trimIndent(),
            "CREATE INDEX `index_outfit_entry_pieces_entryId` ON `outfit_entry_pieces` (`entryId`)",
            "CREATE INDEX `index_outfit_entry_pieces_pieceId` ON `outfit_entry_pieces` (`pieceId`)",
            "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
            "INSERT INTO room_master_table (id,identity_hash) VALUES(42, 'v5hash')",
        )
}
