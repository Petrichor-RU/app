package nl.petrichor.app.data.database

import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection

/**
 * Version 2 → 3: clothing types become database-first; supertypes become a fixed seeded set.
 *
 * A new `clothing_supertypes` table holds the six built-in supertype rows (covered zones stored
 * as text through the converters; the display group zone is derived in code, not stored),
 * seeded here with explicit ids 1..6 — supertypes are not user-creatable, so this seed is the
 * whole table. `clothing_types` is rebuilt with a
 * `supertype_id` foreign key replacing the old `supertype` text column, plus the per-type data
 * columns: warmth, the offer-temperature bounds, wet suitability and the recommended count.
 * Row ids are kept, so the `clothing.typeId` foreign key stays valid. The built-in types get
 * their values mapped by name (the only rows that can exist at version 2 apart from custom
 * ones); any other row gets neutral defaults. Built-in types added to the seed later cannot be
 * present in a version-2 database — the repository seed inserts them on first type-flow
 * collection after the migration, so migrated and fresh installs end up with the same rows.
 */
val MIGRATION_2_3 =
    object : Migration(2, 3) {
        override suspend fun migrate(connection: SQLiteConnection) {
            // Defer FK enforcement to the commit, so the rebuild below cannot trip on the
            // clothing.typeId references while clothing_types is dropped and recreated.
            connection.execSql("PRAGMA defer_foreign_keys = ON")
            connection.execSql(CREATE_SUPERTYPES)
            connection.execSql(INDEX_SUPERTYPES_NAME)
            // Same rows and order as BuiltInClothingTypes.supertypes, so supertype ids match
            // the seed on fresh installs.
            connection.execSql(SEED_SUPERTYPES)
            connection.execSql(CREATE_TYPES_NEW)
            connection.execSql(INDEX_TYPES_SUPERTYPE_NAME)
            // The CASE maps the twelve version-2 built-ins by name, with the same values the
            // seed carries for those rows in BuiltInClothingTypes.types; CASE without ELSE
            // yields NULL for the unbounded offer limits, and unknown (custom) rows fall back
            // to neutral defaults.
            connection.execSql(COPY_TYPES_WITH_VALUES)
            connection.execSql("DROP TABLE `clothing_types`")
            connection.execSql("ALTER TABLE `clothing_types_new` RENAME TO `clothing_types`")
        }

        private val CREATE_SUPERTYPES =
            """
            CREATE TABLE IF NOT EXISTS `clothing_supertypes` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `covered_zones` TEXT NOT NULL
            )
            """.trimIndent()

        private val INDEX_SUPERTYPES_NAME =
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_clothing_supertypes_name` ON `clothing_supertypes` (`name`)"

        private val SEED_SUPERTYPES =
            """
            INSERT INTO `clothing_supertypes` (`id`, `name`, `covered_zones`) VALUES
                (1, 'UPPER_BODY', 'UPPER'),
                (2, 'LOWER_BODY', 'LOWER'),
                (3, 'FULL_BODY', 'UPPER,LOWER'),
                (4, 'FOOTWEAR', 'FEET'),
                (5, 'HEADWEAR', 'HEAD'),
                (6, 'ACCESSORIES', '')
            """.trimIndent()

        private val CREATE_TYPES_NEW =
            """
            CREATE TABLE IF NOT EXISTS `clothing_types_new` (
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
            """.trimIndent()

        private val INDEX_TYPES_SUPERTYPE_NAME =
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_clothing_types_supertype_id_name` ON `clothing_types_new` (`supertype_id`, `name`)"

        private val COPY_TYPES_WITH_VALUES =
            """
            INSERT INTO `clothing_types_new`
                (`id`, `name`, `supertype_id`, `warmth`, `min_offer_temp_c`, `max_offer_temp_c`, `suitable_when_wet`, `recommended_count`)
            SELECT `t`.`id`, `t`.`name`, `s`.`id`,
                CASE `t`.`name`
                    WHEN 'T-Shirts' THEN 0.30 WHEN 'Hoodies' THEN 0.85 WHEN 'Sweaters' THEN 0.75
                    WHEN 'Shirts' THEN 0.40 WHEN 'Jackets' THEN 1.00 WHEN 'Jeans' THEN 0.60
                    WHEN 'Pants' THEN 0.55 WHEN 'Shorts' THEN 0.20 WHEN 'Dresses' THEN 0.90
                    WHEN 'Sneakers' THEN 0.30 WHEN 'Caps' THEN 0.30 WHEN 'Ties' THEN 0.0
                    ELSE 0.5
                END,
                CASE `t`.`name` WHEN 'T-Shirts' THEN 18.0 WHEN 'Shorts' THEN 24.0 END,
                CASE `t`.`name` WHEN 'Hoodies' THEN 19.0 WHEN 'Sweaters' THEN 19.0 WHEN 'Jackets' THEN 19.0 END,
                CASE `t`.`name` WHEN 'Jackets' THEN 1 ELSE 0 END,
                CASE `t`.`name` WHEN 'Sneakers' THEN 1 WHEN 'Caps' THEN 1 WHEN 'Ties' THEN 1
                    WHEN 'Dresses' THEN 0 ELSE 2 END
            FROM `clothing_types` `t`
            JOIN `clothing_supertypes` `s` ON `s`.`name` = `t`.`supertype`
            """.trimIndent()
    }

/**
 * Version 3 → 4: clothing types carry their own store search term.
 *
 * Adds the `search_term` column to `clothing_types` — the term affiliate adapters search the
 * store for, no longer derived from the display name in code — and backfills existing rows with
 * the same name-derived term the app computed before (lowercased, one trailing "s" dropped,
 * dashes turned into spaces), so migrated installs keep the exact searches they performed at
 * version 3. Rows seeded later by BuiltInClothingTypes carry their explicit seed terms.
 */
val MIGRATION_3_4 =
    object : Migration(3, 4) {
        override suspend fun migrate(connection: SQLiteConnection) {
            connection.execSql(ADD_SEARCH_TERM)
            connection.execSql(BACKFILL_SEARCH_TERMS)
        }

        private val ADD_SEARCH_TERM =
            "ALTER TABLE `clothing_types` ADD COLUMN `search_term` TEXT NOT NULL DEFAULT ''"

        // The pre-version-4 in-code transformation of the name. SQLite's LIKE is ASCII
        // case-insensitive, so `LIKE '%s'` matches what lowercase-then-removeSuffix("s") strips.
        private val BACKFILL_SEARCH_TERMS =
            """
            UPDATE `clothing_types`
            SET `search_term` =
                lower(replace(CASE WHEN `name` LIKE '%s' THEN substr(`name`, 1, length(`name`) - 1) ELSE `name` END, '-', ' '))
            """.trimIndent()
    }

/** Version 4 → 5 removes the unused model and aligns the built-in shorts warmth with the fresh catalogue. */
val MIGRATION_4_5 =
    object : Migration(4, 5) {
        override suspend fun migrate(connection: SQLiteConnection) {
            connection.execSql("DROP TABLE IF EXISTS model_state")
            connection.execSql(
                """
                UPDATE clothing_types SET warmth = 0.20
                WHERE name = 'Shorts' AND warmth = 0.50
                    AND supertype_id = (SELECT id FROM clothing_supertypes WHERE name = 'LOWER_BODY')
                """.trimIndent(),
            )
        }
    }

/** Version 5 → 6 adds the optional per-piece warmth_level (1..5) column to clothing. */
val MIGRATION_5_6 =
    object : Migration(5, 6) {
        override suspend fun migrate(connection: SQLiteConnection) {
            connection.execSql("ALTER TABLE `clothing` ADD COLUMN `warmth_level` INTEGER")
        }
    }

/** Full ordered migration chain registered on every platform database builder and full-chain test. */
val PETRICHOR_MIGRATIONS: Array<Migration> =
    arrayOf(
        MIGRATION_2_3,
        MIGRATION_3_4,
        MIGRATION_4_5,
        MIGRATION_5_6,
    )

/** Registers [PETRICHOR_MIGRATIONS] on a Room database builder. */
@Suppress("SpreadOperator") // one-time database builder setup
fun <T : RoomDatabase> RoomDatabase.Builder<T>.addPetrichorMigrations(): RoomDatabase.Builder<T> = addMigrations(*PETRICHOR_MIGRATIONS)
