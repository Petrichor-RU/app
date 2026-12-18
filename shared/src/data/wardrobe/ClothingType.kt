package nl.petrichor.app.data.wardrobe

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.Relation

/**
 * Room row of the `clothing_types` table — the single app-wide clothing type. The table, its
 * columns and the id-based foreign key from `clothing.typeId` are kept; [name] is what the UI
 * shows, so a name is effectively persisted API — renaming a row orphans stored references. All
 * per-type data lives on the row itself, so adding a clothing type is a database insert (see
 * BuiltInClothingTypes for the built-in seed) and the Room flows make it directly available
 * across the app:
 *
 * - [supertypeId] links to the fixed built-in [ClothingSupertype] row carrying the coverage
 *   zones (supertypes are seeded, never added at runtime).
 * - [searchTerm] is the term affiliate adapters search the store for (the display [name] is not
 *   used for searching anymore).
 * - [warmth] is the type's W_T warmth weight used by the recommendation engine.
 * - [maxOfferTempC] / [minOfferTempC] bound the temperatures at which recommendations offer the
 *   type (outer layers only below, summer layers only above); null means unbounded.
 * - [suitableWhenWet] keeps the type recommended when it is wet (jackets, coats, and rain boots).
 * - [recommendedCount] is the base number of sponsored items to look up for the type when the
 *   weather suits it; ShoppingContext turns it into the actual per-weather amount.
 */
@Entity(
    tableName = "clothing_types",
    foreignKeys = [
        ForeignKey(
            entity = ClothingSupertype::class,
            parentColumns = ["id"],
            childColumns = ["supertype_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index(value = ["supertype_id", "name"], unique = true)],
)
data class ClothingType(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "search_term") val searchTerm: String,
    @ColumnInfo(name = "supertype_id") val supertypeId: Long,
    val warmth: Double,
    @ColumnInfo(name = "min_offer_temp_c") val minOfferTempC: Double? = null,
    @ColumnInfo(name = "max_offer_temp_c") val maxOfferTempC: Double? = null,
    @ColumnInfo(name = "suitable_when_wet") val suitableWhenWet: Boolean = false,
    @ColumnInfo(name = "recommended_count") val recommendedCount: Int = 1,
) {
    /** Pairs this type entity with its [supertype] row (requires matching [supertypeId]). */
    fun withSupertype(
        supertype: ClothingSupertype,
        id: Long = this.id,
    ): ClothingTypeWithSupertype {
        require(supertype.id == supertypeId) {
            "Supertype id ${supertype.id} does not match clothing type '$name' supertypeId=$supertypeId"
        }
        return ClothingTypeWithSupertype(
            id = id,
            name = name,
            searchTerm = searchTerm,
            supertypeId = supertypeId,
            warmth = warmth,
            minOfferTempC = minOfferTempC,
            maxOfferTempC = maxOfferTempC,
            suitableWhenWet = suitableWhenWet,
            recommendedCount = recommendedCount,
            supertype = supertype,
        )
    }
}

/** Database unique key `(supertypeId, name)` identifying a clothing type independent of row id. */
internal val ClothingType.typeKey: Pair<Long, String>
    get() = supertypeId to name

/** Database unique key `(supertypeId, name)` identifying a joined clothing type independent of row id. */
internal val ClothingTypeWithSupertype.typeKey: Pair<Long, String>
    get() = supertypeId to name

/**
 * A `clothing_types` row read together with its [ClothingSupertype] row.
 */
data class ClothingTypeWithSupertype(
    @ColumnInfo(name = "id") val id: Long,
    val name: String,
    @ColumnInfo(name = "search_term") val searchTerm: String,
    @ColumnInfo(name = "supertype_id") val supertypeId: Long,
    val warmth: Double,
    @ColumnInfo(name = "min_offer_temp_c") val minOfferTempC: Double? = null,
    @ColumnInfo(name = "max_offer_temp_c") val maxOfferTempC: Double? = null,
    @ColumnInfo(name = "suitable_when_wet") val suitableWhenWet: Boolean = false,
    @ColumnInfo(name = "recommended_count") val recommendedCount: Int = 1,
    @Relation(
        parentColumns = ["supertype_id"],
        entityColumns = ["id"],
    )
    val supertype: ClothingSupertype,
) {
    /** This row as the [ClothingType] entity. */
    fun toEntity(): ClothingType =
        ClothingType(
            id = id,
            name = name,
            searchTerm = searchTerm,
            supertypeId = supertypeId,
            warmth = warmth,
            minOfferTempC = minOfferTempC,
            maxOfferTempC = maxOfferTempC,
            suitableWhenWet = suitableWhenWet,
            recommendedCount = recommendedCount,
        )
}
