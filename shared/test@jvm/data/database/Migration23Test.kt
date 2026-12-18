package nl.petrichor.app.data.database

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.wardrobe.CoverageZone
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Runs MIGRATION_2_3 through Room on a real version-2 database file (built by hand with the
 * bundled SQLite driver, since the v2 entities no longer exist in code): Room must run the
 * migration, accept the resulting schema and keep row ids, so `clothing.typeId` stays valid.
 * Lives in test@jvm because it needs a real Room driver; the common wardrobe tests use fakes.
 */
class Migration23Test {
    @Test
    fun `migration 2 to 3 runs through Room keeps row ids and fills the type data columns`() =
        runTest {
            val tempDir = Files.createTempDirectory("petrichor-migration-2-3").toFile()
            val file = File(tempDir, "petrichor-v2.db")
            try {
                seedVersion2Database(file)

                // Open through Room at v6 with the migration chain: runs the migrations and
                // validates the final schema.
                val db =
                    Room
                        .databaseBuilder<PetrichorDatabase>(name = file.absolutePath)
                        .setDriver(BundledSQLiteDriver())
                        .addPetrichorMigrations()
                        .build()
                try {
                    val types = db.clothingDao().getTypesWithSupertypes().first()
                    assertEquals(12, types.size)
                    val jackets = types.single { it.name == "Jackets" }
                    assertEquals(5L, jackets.id) // ids preserved
                    assertEquals(1.0, jackets.warmth)
                    assertEquals(19.0, jackets.maxOfferTempC)
                    assertTrue(jackets.suitableWhenWet)
                    assertEquals(2, jackets.recommendedCount)
                    assertEquals("UPPER_BODY", jackets.supertype.name)
                    assertEquals(setOf(CoverageZone.UPPER), jackets.supertype.coveredZones)
                    val shorts = types.single { it.name == "Shorts" }
                    assertEquals(24.0, shorts.minOfferTempC)
                    val ties = types.single { it.name == "Ties" }
                    assertEquals("ACCESSORIES", ties.supertype.name)
                    assertTrue(ties.supertype.coveredZones.isEmpty())
                    // The mapped values mirror the seed rows, including Dresses' zero recommended count.
                    assertEquals(0, types.single { it.name == "Dresses" }.recommendedCount)
                    // MIGRATION_3_4 then backfilled the search term from the name (lowercased, trailing
                    // "s" dropped, dashes to spaces), preserving the pre-v4 search behaviour.
                    assertEquals("t shirt", types.single { it.name == "T-Shirts" }.searchTerm)
                    assertEquals("jacket", jackets.searchTerm)
                    assertEquals("tie", types.single { it.name == "Ties" }.searchTerm)
                    // The clothing row survived with its typeId intact.
                    val pieces = db.clothingDao().getAll().first()
                    assertEquals(1, pieces.size)
                    assertEquals(5L, pieces.single().typeId)
                } finally {
                    db.close()
                }
            } finally {
                tempDir.deleteRecursively()
            }
        }

    private fun seedVersion2Database(dbFile: File) {
        // Build a v2 database by hand (schema as the v2 entities produced it).
        BundledSQLiteDriver().open(dbFile.absolutePath).use { raw ->
            for (statement in v2Schema) raw.execSQL(statement)
            raw.execSQL(
                """
                INSERT INTO `clothing_types` (`name`, `supertype`) VALUES
                    ('T-Shirts','UPPER_BODY'),('Hoodies','UPPER_BODY'),('Sweaters','UPPER_BODY'),
                    ('Shirts','UPPER_BODY'),('Jackets','UPPER_BODY'),('Jeans','LOWER_BODY'),
                    ('Pants','LOWER_BODY'),('Shorts','LOWER_BODY'),('Dresses','FULL_BODY'),
                    ('Sneakers','FOOTWEAR'),('Caps','HEADWEAR'),('Ties','ACCESSORIES')
                """.trimIndent(),
            )
            raw.execSQL(
                """
                INSERT INTO `clothing`
                    (`name`,`typeId`,`material`,`notes`,`imagePath`,`thumbnailPath`,`createdAt`,`archived`,`laundryUntilEpochMs`)
                VALUES ('jacket', 5, 'WOOL', NULL, '/a', '/b', 1, 0, 0)
                """.trimIndent(),
            )
            raw.execSQL("PRAGMA user_version = 2")
        }
    }

    private val v2Schema =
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
            CREATE TABLE `clothing_types` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `supertype` TEXT NOT NULL
            )
            """.trimIndent(),
            "CREATE UNIQUE INDEX `index_clothing_types_supertype_name` ON `clothing_types` (`supertype`, `name`)",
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
            "INSERT INTO room_master_table (id,identity_hash) VALUES(42, 'v2hash')",
        )
}
