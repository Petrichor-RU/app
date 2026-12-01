package nl.petrichor.app.data.wardrobe

/**
 * The built-in seed for the clothing-type tables, inserted on first type-flow collection
 * (idempotent via OnConflictStrategy.IGNORE, so existing installs keep their rows and ids).
 * [supertypes] is the complete fixed set — users cannot add supertypes; only types may be
 * inserted into the database later. Supertype rows carry explicit ids 1..6 so the type rows
 * can reference them up front; the MIGRATION_2_3 inserts the same supertypes in the same
 * order, keeping ids consistent across fresh and migrated installs.
 *
 * Value meanings: [ClothingType.warmth] is the W_T weight of the recommendation engine;
 * [ClothingType.minOfferTempC]/[ClothingType.maxOfferTempC] bound the temperatures at which the
 * type is offered (outer layers only below, summer layers only above); suitableWhenWet keeps
 * jackets recommended in the rain; recommendedCount is the base number of sponsored items to
 * look up per type when the weather suits it.
 */
object BuiltInClothingTypes {
    // Outer layers are only offered below this temperature.
    private const val OUTER_LAYER_MAX_TEMP_C = 19.0

    val supertypes =
        listOf(
            ClothingSupertype(
                id = 1,
                name = "UPPER_BODY",
                coveredZones = setOf(CoverageZone.UPPER)
            ),
            ClothingSupertype(
                id = 2,
                name = "LOWER_BODY",
                coveredZones = setOf(CoverageZone.LOWER)
            ),
            ClothingSupertype(
                id = 3,
                name = "FULL_BODY",
                coveredZones = setOf(CoverageZone.UPPER, CoverageZone.LOWER),
            ),
            ClothingSupertype(
                id = 4,
                name = "FOOTWEAR",
                coveredZones = setOf(CoverageZone.FEET)
            ),
            ClothingSupertype(
                id = 5,
                name = "HEADWEAR",
                coveredZones = setOf(CoverageZone.HEAD)
            ),
            ClothingSupertype(
                id = 6,
                name = "ACCESSORIES",
                coveredZones = emptySet()
            ),
        )

    private val supertypeIdByName = supertypes.associate { it.name to it.id }

    private fun supertypeId(name: String): Long = supertypeIdByName.getValue(name)

    val types =
        listOf(
            ClothingType(
                name = "T-Shirts",
                supertypeId = supertypeId("UPPER_BODY"),
                warmth = 0.30,
                minOfferTempC = 18.0,
                recommendedCount = 2,
            ),
            ClothingType(
                name = "Hoodies",
                supertypeId = supertypeId("UPPER_BODY"),
                warmth = 0.85,
                maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
                recommendedCount = 2,
            ),
            ClothingType(
                name = "Sweaters",
                supertypeId = supertypeId("UPPER_BODY"),
                warmth = 0.75,
                maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
                recommendedCount = 2,
            ),
            ClothingType(
                name = "Shirts",
                supertypeId = supertypeId("UPPER_BODY"),
                warmth = 0.40,
                recommendedCount = 2
            ),
            ClothingType(
                name = "Jackets",
                supertypeId = supertypeId("UPPER_BODY"),
                warmth = 1.00,
                maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
                suitableWhenWet = true,
                recommendedCount = 2,
            ),
            ClothingType(
                name = "Jeans",
                supertypeId = supertypeId("LOWER_BODY"),
                warmth = 0.60,
                recommendedCount = 2
            ),
            ClothingType(
                name = "Pants",
                supertypeId = supertypeId("LOWER_BODY"),
                warmth = 0.55,
                recommendedCount = 2
            ),
            ClothingType(
                name = "Shorts",
                supertypeId = supertypeId("LOWER_BODY"),
                warmth = 0.50,
                minOfferTempC = 24.0,
                recommendedCount = 2,
            ),
            ClothingType(
                name = "Dresses",
                supertypeId = supertypeId("FULL_BODY"),
                warmth = 0.90,
                recommendedCount = 0
            ),
            ClothingType(
                name = "Sneakers",
                supertypeId = supertypeId("FOOTWEAR"),
                warmth = 0.30
            ),
            ClothingType(
                name = "Caps",
                supertypeId = supertypeId("HEADWEAR"),
                warmth = 0.30
            ),
            ClothingType(
                name = "Ties",
                supertypeId = supertypeId("ACCESSORIES"),
                warmth = 0.0
            ),
        )
}
