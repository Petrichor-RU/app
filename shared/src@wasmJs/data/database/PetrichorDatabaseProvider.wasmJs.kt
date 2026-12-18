package nl.petrichor.app.data.database

import androidx.room3.Room
import androidx.sqlite.driver.web.WebWorkerSQLiteDriver
import org.w3c.dom.Worker

actual object PetrichorDatabaseProvider {
    private val dbInstance: PetrichorDatabase by lazy {
        Room
            .databaseBuilder<PetrichorDatabase>(
                name = PetrichorDatabase.DATABASE_NAME,
            ).setDriver(WebWorkerSQLiteDriver(sqliteWorker()))
            // Data preservation is on: no destructive fallback, schema changes need
            // explicit migrations via addMigrations.
            .addPetrichorMigrations()
            .build()
    }

    actual fun getDatabase(): PetrichorDatabase = dbInstance
}

@OptIn(ExperimentalWasmJsInterop::class)
private fun sqliteWorker(): Worker =
    js(
        """new Worker(
            new URL("@androidx/sqlite-web-worker/worker.js", import.meta.url),
            { type: "module" }
        )""",
    )
