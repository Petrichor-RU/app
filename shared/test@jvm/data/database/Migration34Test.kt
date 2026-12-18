package nl.petrichor.app.data.database

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Runs MIGRATION_3_4 through Room on a real version-3 database file (built by hand with the
 * bundled SQLite driver, since the v3 schema is superseded in code): Room must run the
 * migration, accept the resulting schema and backfill `search_term` with the same name-derived
 * term the app computed in code at version 3, so migrated installs keep their search behaviour.
 * Lives in test@jvm because it needs a real Room driver; the common wardrobe tests use fakes.
 */
class Migration34Test {
    @Test
    fun `migration 3 to 4 runs through Room and backfills the search term from the name`() =
        runTest {
            val tempDir = Files.createTempDirectory("petrichor-migration-3-4").toFile()
            val file = File(tempDir, "petrichor-v3.db")
            try {
                seedVersion3Database(file)

                // Open through Room at v6 with the migration: runs the migration and validates the schema.
                val db =
                    Room
                        .databaseBuilder<PetrichorDatabase>(name = file.absolutePath)
                        .setDriver(BundledSQLiteDriver())
                        .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                        .build()
                try {
                    val types = db.clothingDao().getTypesWithSupertypes().first()
                    assertEquals(4, types.size)
                    // Backfilled with the pre-v4 name-derived term: lowercased, one trailing "s"
                    // dropped, dashes turned into spaces — for built-ins and custom rows alike.
                    assertEquals("t shirt", types.single { it.name == "T-Shirts" }.searchTerm)
                    assertEquals("jacket", types.single { it.name == "Jackets" }.searchTerm)
                    assertEquals("jean", types.single { it.name == "Jeans" }.searchTerm)
                    assertEquals("rain jacket", types.single { it.name == "Rain Jackets" }.searchTerm)
                    // The rest of each row is untouched.
                    val jackets = types.single { it.name == "Jackets" }
                    assertEquals(2L, jackets.id) // ids preserved
                    assertEquals(1.0, jackets.warmth)
                    assertEquals(19.0, jackets.maxOfferTempC)
                    assertEquals(2, jackets.recommendedCount)
                    assertEquals("UPPER_BODY", jackets.supertype.name)
                    // The clothing row survived with its typeId intact.
                    val pieces = db.clothingDao().getAll().first()
                    assertEquals(1, pieces.size)
                    assertEquals(2L, pieces.single().typeId)
                } finally {
                    db.close()
                }
            } finally {
                tempDir.deleteRecursively()
            }
        }

    private fun seedVersion3Database(dbFile: File) {
        // Build a v3 database by hand (schema as MIGRATION_2_3 produced it).
        BundledSQLiteDriver().open(dbFile.absolutePath).use { raw ->
            for (statement in v3Schema) raw.execSQL(statement)
            raw.execSQL(
                """
                INSERT INTO `clothing_supertypes` (`id`, `name`, `covered_zones`) VALUES
                    (1, 'UPPER_BODY', 'UPPER'), (2, 'LOWER_BODY', 'LOWER')
                """.trimIndent(),
            )
            raw.execSQL(
                """
                INSERT INTO `clothing_types`
                    (`name`, `supertype_id`, `warmth`, `min_offer_temp_c`, `max_offer_temp_c`, `suitable_when_wet`, `recommended_count`)
                VALUES
                    ('T-Shirts', 1, 0.30, 18.0, NULL, 0, 2),
                    ('Jackets', 1, 1.00, NULL, 19.0, 1, 2),
                    ('Jeans', 2, 0.60, NULL, NULL, 0, 2),
                    ('Rain Jackets', 1, 0.90, NULL, 15.0, 1, 1)
                """.trimIndent(),
            )
            raw.execSQL(
                """
                INSERT INTO `clothing`
                    (`name`,`typeId`,`material`,`notes`,`imagePath`,`thumbnailPath`,`createdAt`,`archived`,`laundryUntilEpochMs`)
                VALUES ('jacket', 2, 'WOOL', NULL, '/a', '/b', 1, 0, 0)
                """.trimIndent(),
            )
            raw.execSQL("PRAGMA user_version = 3")
        }
    }

    private val v3Schema =
        listOf(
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
            """
            CREATE TABLE `model_state` (
                `id` INTEGER NOT NULL,
                `coefficientsJson` TEXT NOT NULL,
                `trainedAtEpochMs` INTEGER NOT NULL,
                `sampleCount` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
            "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
            "INSERT INTO room_master_table (id,identity_hash) VALUES(42, 'v3hash')",
        )
}
