package nl.petrichor.app.data.database

import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingSupertype
import nl.petrichor.app.data.wardrobe.Material
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PetrichorDatabaseMigrationTest {
    @Test
    fun `migration from v2 to v3 drops model_state while preserving wardrobe and outfit journal rows`() =
        runTest {
            val tempDir = Files.createTempDirectory("petrichor-migration-test").toFile()
            val dbFile = File(tempDir, "petrichor-v2.db")
            try {
                seedVersion2Database(dbFile)

                val db =
                    Room
                        .databaseBuilder<PetrichorDatabase>(name = dbFile.absolutePath)
                        .setDriver(BundledSQLiteDriver())
                        .addMigrations(MIGRATION_2_3)
                        .build()
                try {
                    val types = db.clothingDao().getTypes().first()
                    val pieces = db.clothingDao().getAll().first()
                    val entries = db.outfitDao().getAll().first()

                    assertEquals(1, types.size)
                    assertEquals("T-Shirts", types.single().name)
                    assertEquals(ClothingSupertype.UPPER_BODY, types.single().supertype)

                    assertEquals(1, pieces.size)
                    assertEquals("Favourite Tee", pieces.single().name)
                    assertEquals(Material.COTTON, pieces.single().material)

                    assertEquals(1, entries.size)
                    val entry = entries.single()
                    assertEquals(LocalDate(2026, 11, 20), entry.entry.wornOnDate)
                    assertEquals(5, entry.entry.surveyFeelingScore)
                    assertEquals(WarmthVerdict.PERFECT, entry.entry.surveyWarmthVerdict)
                    assertEquals(listOf(10L), entry.pieces.map { it.id })
                } finally {
                    db.close()
                }

                verifyVersion3Schema(dbFile)
            } finally {
                tempDir.deleteRecursively()
            }
        }

    private fun seedVersion2Database(dbFile: File) {
        val connection = BundledSQLiteDriver().open(dbFile.absolutePath)
        try {
            connection.execSQL("PRAGMA user_version = 2")
            createVersion2Tables(connection)
            insertVersion2Rows(connection)
        } finally {
            connection.close()
        }
    }

    private fun createVersion2Tables(connection: SQLiteConnection) {
        val statements =
            listOf(
                "CREATE TABLE IF NOT EXISTS `clothing_types` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`name` TEXT NOT NULL, `supertype` TEXT NOT NULL)",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_clothing_types_supertype_name` " +
                    "ON `clothing_types` (`supertype`, `name`)",
                "CREATE TABLE IF NOT EXISTS `clothing` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT, `typeId` INTEGER NOT NULL, " +
                    "`material` TEXT NOT NULL, `notes` TEXT, `imagePath` TEXT NOT NULL, `thumbnailPath` TEXT NOT NULL, " +
                    "`createdAt` INTEGER NOT NULL, `archived` INTEGER NOT NULL, `laundryUntilEpochMs` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`typeId`) REFERENCES `clothing_types`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
                "CREATE INDEX IF NOT EXISTS `index_clothing_typeId` ON `clothing` (`typeId`)",
                "CREATE TABLE IF NOT EXISTS `outfit_entries` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `wornOnDate` TEXT NOT NULL, `photoPath` TEXT, " +
                    "`notes` TEXT, `temperatureC` REAL, `feelsLikeC` REAL, `minTempC` REAL, `maxTempC` REAL, " +
                    "`weatherDescription` TEXT, `weatherIcon` TEXT, `isRainy` INTEGER NOT NULL, " +
                    "`surveyFeelingScore` INTEGER, `surveyWarmthVerdict` TEXT, `surveyedAtEpochMs` INTEGER, " +
                    "`laundryUntilEpochMs` INTEGER NOT NULL, `createdAtEpochMs` INTEGER NOT NULL)",
                "CREATE TABLE IF NOT EXISTS `outfit_entry_pieces` (" +
                    "`entryId` INTEGER NOT NULL, `pieceId` INTEGER NOT NULL, `orderIndex` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`entryId`, `pieceId`), " +
                    "FOREIGN KEY(`entryId`) REFERENCES `outfit_entries`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                    "FOREIGN KEY(`pieceId`) REFERENCES `clothing`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
                "CREATE INDEX IF NOT EXISTS `index_outfit_entry_pieces_entryId` ON `outfit_entry_pieces` (`entryId`)",
                "CREATE INDEX IF NOT EXISTS `index_outfit_entry_pieces_pieceId` ON `outfit_entry_pieces` (`pieceId`)",
                "CREATE TABLE IF NOT EXISTS `model_state` (" +
                    "`id` INTEGER NOT NULL, `coefficientsJson` TEXT NOT NULL, " +
                    "`trainedAtEpochMs` INTEGER NOT NULL, `sampleCount` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            )
        statements.forEach(connection::execSQL)
    }

    private fun insertVersion2Rows(connection: SQLiteConnection) {
        val statements =
            listOf(
                "INSERT INTO `clothing_types` (`id`, `name`, `supertype`) VALUES (1, 'T-Shirts', 'UPPER_BODY')",
                "INSERT INTO `clothing` (`id`, `name`, `typeId`, `material`, `notes`, `imagePath`, " +
                    "`thumbnailPath`, `createdAt`, `archived`, `laundryUntilEpochMs`) " +
                    "VALUES (10, 'Favourite Tee', 1, 'COTTON', NULL, '', '', 1000, 0, 0)",
                "INSERT INTO `outfit_entries` (`id`, `wornOnDate`, `photoPath`, `notes`, `temperatureC`, " +
                    "`feelsLikeC`, `minTempC`, `maxTempC`, `weatherDescription`, `weatherIcon`, `isRainy`, " +
                    "`surveyFeelingScore`, `surveyWarmthVerdict`, `surveyedAtEpochMs`, `laundryUntilEpochMs`, " +
                    "`createdAtEpochMs`) VALUES (20, '2026-11-20', NULL, NULL, 15.0, 14.0, 12.0, 17.0, " +
                    "'Clear', '01d', 0, 5, 'PERFECT', 2000, 0, 2000)",
                "INSERT INTO `outfit_entry_pieces` (`entryId`, `pieceId`, `orderIndex`) VALUES (20, 10, 0)",
                "INSERT INTO `model_state` (`id`, `coefficientsJson`, `trainedAtEpochMs`, `sampleCount`) " +
                    "VALUES (1, '[1.0, 2.0]', 3000, 5)",
            )
        statements.forEach(connection::execSQL)
    }

    private fun verifyVersion3Schema(dbFile: File) {
        val connection = BundledSQLiteDriver().open(dbFile.absolutePath)
        try {
            connection.prepare("PRAGMA user_version").use { stmt ->
                stmt.step()
                assertEquals(3L, stmt.getLong(0))
            }
            connection.prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'model_state'").use { stmt ->
                assertFalse(stmt.step(), "Expected model_state table to be dropped by MIGRATION_2_3")
            }
        } finally {
            connection.close()
        }
    }
}
