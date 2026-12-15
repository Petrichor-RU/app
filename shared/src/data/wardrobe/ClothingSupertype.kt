package nl.petrichor.app.data.wardrobe

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * Room row of the `clothing_supertypes` table: the grouping of clothing types (upper body,
 * footwear, ...). [coveredZones] are the zones it contributes warmth to (a FULL_BODY piece
 * covers UPPER and LOWER as one unit), stored as a comma-separated list of zone names through
 * the converters in PetrichorConverters. [groupZone] is the display group a piece of this
 * supertype belongs to, derived from [coveredZones] — not a column, so the two can never drift.
 *
 * Supertypes are a fixed built-in set of six, not user-creatable: they are seeded once with
 * explicit ids 1..6 — by MIGRATION_2_3 on upgraded installs and by
 * [BuiltInClothingTypes.supertypes] on fresh ones — and only clothing *types* may be inserted
 * later. The `ON DELETE RESTRICT` foreign key on `clothing_types.supertype_id` keeps the rows
 * in use undeletable.
 */
@Entity(
    tableName = "clothing_supertypes",
    indices = [Index(value = ["name"], unique = true)],
)
data class ClothingSupertype(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "covered_zones") val coveredZones: Set<CoverageZone>,
) {
    /** Display group of this supertype: the covered zone itself, FULL_BODY for both body zones, ACCESSORIES for none. */
    val groupZone: CoverageZone
        get() =
            when {
                coveredZones.isEmpty() -> CoverageZone.ACCESSORIES
                coveredZones == setOf(CoverageZone.UPPER, CoverageZone.LOWER) -> CoverageZone.FULL_BODY
                else -> coveredZones.single()
            }
}
