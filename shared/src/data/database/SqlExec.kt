package nl.petrichor.app.data.database

import androidx.sqlite.SQLiteConnection

/**
 * Executes a single SQL statement that returns no values.
 *
 * androidx.sqlite declares its `execSQL` extension per platform — non-suspend in the non-web
 * source set, suspend in the web source set — so it is not visible from common code. This
 * expect/actual re-exposes the platform extension under one name for common callers such as
 * [MIGRATION_2_3].
 */
internal expect suspend fun SQLiteConnection.execSql(sql: String)
