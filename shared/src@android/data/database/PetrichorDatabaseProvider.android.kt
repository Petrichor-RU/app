package nl.petrichor.app.data.database

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers

/**
 * Android implementation of PetrichorDatabaseProvider
 * Following Room KMP guide: https://developer.android.com/kotlin/multiplatform/room
 */
actual object PetrichorDatabaseProvider {
    private var dbInstance: PetrichorDatabase? = null

    // This will be set by the Android app during initialization
    fun init(context: Context) {
        if (dbInstance == null) {
            dbInstance =
                Room
                    .databaseBuilder<PetrichorDatabase>(
                        context = context.applicationContext,
                        name = PetrichorDatabase.DATABASE_NAME,
                    ).setDriver(BundledSQLiteDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    // Data preservation is on: no destructive fallback, schema changes need
                    // explicit migrations via addMigrations.
                    .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build()
        }
    }

    actual fun getDatabase(): PetrichorDatabase =
        dbInstance
            ?: error("PetrichorDatabase not initialized. Call PetrichorDatabaseProvider.init(context) first.")
}
