package nl.petrichor.app.data.database

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import java.io.File

/**
 * JVM implementation of PetrichorDatabaseProvider
 * Following Room KMP guide: https://developer.android.com/kotlin/multiplatform/room
 */
actual object PetrichorDatabaseProvider {
    private val dbInstance: PetrichorDatabase by lazy {
        val dbDirectory =
            File(System.getProperty("user.home"), ".petrichor")
                .apply { check(mkdirs() || isDirectory) { "Could not create petrichor database directory." } }
        val dbFile = File(dbDirectory, PetrichorDatabase.DATABASE_NAME)
        Room
            .databaseBuilder<PetrichorDatabase>(
                name = dbFile.absolutePath,
            ).setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            // Data preservation is on: no destructive fallback, schema changes need
            // explicit migrations via addMigrations.
            .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            .build()
    }

    actual fun getDatabase(): PetrichorDatabase = dbInstance
}
