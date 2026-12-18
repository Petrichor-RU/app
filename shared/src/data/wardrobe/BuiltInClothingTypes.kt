package nl.petrichor.app.data.wardrobe

/**
 * The built-in seed for the clothing-type tables, inserted on first type-flow collection
 * (idempotent via OnConflictStrategy.IGNORE on (supertype_id, name), so existing installs keep
 * their rows and ids, while built-in types added to this list later are inserted on their next
 * launch and become available app-wide). [supertypes] is the complete fixed set — users cannot
 * add supertypes; only types may be inserted into the database later. Supertype rows carry
 * explicit ids 1..6 so the type rows can reference them up front; the MIGRATION_2_3 inserts the
 * same supertypes in the same order, keeping ids consistent across fresh and migrated installs.
 *
 * Value meanings: [ClothingType.searchTerm] is the store search term affiliate adapters query
 * for the type; [ClothingType.warmth] is the W_T weight of the recommendation engine;
 * [ClothingType.minOfferTempC]/[ClothingType.maxOfferTempC] bound the temperatures at which the
 * type is offered (outer layers only below, summer layers only above); suitableWhenWet keeps
 * rain gear recommended in the rain; recommendedCount is the base number of sponsored items to
 * look up per type when the weather suits it.
 */
object BuiltInClothingTypes {
    // Outer layers are only offered below this temperature.
    const val OUTER_LAYER_MAX_TEMP_C = 19.0

    // Cold-weather layers and headwear (coats, beanies) are only offered below this temperature.
    const val COLD_LAYER_MAX_TEMP_C = 12.0

    private val UPPER_BODY =
        ClothingSupertype(
            id = 1,
            name = "UPPER_BODY",
            coveredZones = setOf(CoverageZone.UPPER),
        )
    private val LOWER_BODY =
        ClothingSupertype(
            id = 2,
            name = "LOWER_BODY",
            coveredZones = setOf(CoverageZone.LOWER),
        )
    private val FULL_BODY =
        ClothingSupertype(
            id = 3,
            name = "FULL_BODY",
            coveredZones = setOf(CoverageZone.UPPER, CoverageZone.LOWER),
        )
    private val FOOTWEAR =
        ClothingSupertype(
            id = 4,
            name = "FOOTWEAR",
            coveredZones = setOf(CoverageZone.FEET),
        )
    private val HEADWEAR =
        ClothingSupertype(
            id = 5,
            name = "HEADWEAR",
            coveredZones = setOf(CoverageZone.HEAD),
        )
    private val ACCESSORIES =
        ClothingSupertype(
            id = 6,
            name = "ACCESSORIES",
            coveredZones = emptySet(),
        )

    val supertypes = listOf(UPPER_BODY, LOWER_BODY, FULL_BODY, FOOTWEAR, HEADWEAR, ACCESSORIES)

    private val supertypeById = supertypes.associateBy { it.id }

    val T_SHIRTS =
        ClothingType(
            name = "T-Shirts",
            searchTerm = "t-shirt",
            supertypeId = UPPER_BODY.id,
            warmth = 0.30,
            minOfferTempC = 18.0,
            recommendedCount = 2,
        )

    val HOODIES =
        ClothingType(
            name = "Hoodies",
            searchTerm = "hoodie",
            supertypeId = UPPER_BODY.id,
            warmth = 0.85,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val SWEATERS =
        ClothingType(
            name = "Sweaters",
            searchTerm = "sweater",
            supertypeId = UPPER_BODY.id,
            warmth = 0.75,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val SHIRTS =
        ClothingType(
            name = "Shirts",
            searchTerm = "shirt",
            supertypeId = UPPER_BODY.id,
            warmth = 0.40,
            recommendedCount = 2,
        )

    val JACKETS =
        ClothingType(
            name = "Jackets",
            searchTerm = "jacket",
            supertypeId = UPPER_BODY.id,
            warmth = 1.00,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            suitableWhenWet = true,
            recommendedCount = 2,
        )

    val JEANS =
        ClothingType(
            name = "Jeans",
            searchTerm = "jeans",
            supertypeId = LOWER_BODY.id,
            warmth = 0.60,
            recommendedCount = 2,
        )

    val PANTS =
        ClothingType(
            name = "Pants",
            searchTerm = "trousers",
            supertypeId = LOWER_BODY.id,
            warmth = 0.55,
            recommendedCount = 2,
        )

    val SHORTS =
        ClothingType(
            name = "Shorts",
            searchTerm = "shorts",
            supertypeId = LOWER_BODY.id,
            warmth = 0.20,
            minOfferTempC = 24.0,
            recommendedCount = 2,
        )

    val DRESSES =
        ClothingType(
            name = "Dresses",
            searchTerm = "dress",
            supertypeId = FULL_BODY.id,
            warmth = 0.90,
            recommendedCount = 0,
        )

    val SNEAKERS =
        ClothingType(
            name = "Sneakers",
            searchTerm = "sneakers",
            supertypeId = FOOTWEAR.id,
            warmth = 0.30,
        )

    val CAPS =
        ClothingType(
            name = "Caps",
            searchTerm = "cap",
            supertypeId = HEADWEAR.id,
            warmth = 0.30,
        )

    val TIES =
        ClothingType(
            name = "Ties",
            searchTerm = "tie",
            supertypeId = ACCESSORIES.id,
            warmth = 0.0,
        )

    val LONGSLEEVES =
        ClothingType(
            name = "Longsleeves",
            searchTerm = "longsleeve",
            supertypeId = UPPER_BODY.id,
            warmth = 0.55,
            recommendedCount = 2,
        )

    val VESTS =
        ClothingType(
            name = "Vests",
            searchTerm = "vest",
            supertypeId = UPPER_BODY.id,
            warmth = 0.60,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val BLAZERS =
        ClothingType(
            name = "Blazers",
            searchTerm = "blazer",
            supertypeId = UPPER_BODY.id,
            warmth = 0.65,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val COATS =
        ClothingType(
            name = "Coats",
            searchTerm = "coat",
            supertypeId = UPPER_BODY.id,
            warmth = 1.00,
            maxOfferTempC = COLD_LAYER_MAX_TEMP_C,
            suitableWhenWet = true,
            recommendedCount = 2,
        )

    val SKIRTS =
        ClothingType(
            name = "Skirts",
            searchTerm = "skirt",
            supertypeId = LOWER_BODY.id,
            warmth = 0.45,
            minOfferTempC = 16.0,
            recommendedCount = 2,
        )

    val LEGGINGS =
        ClothingType(
            name = "Leggings",
            searchTerm = "leggings",
            supertypeId = LOWER_BODY.id,
            warmth = 0.55,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val JOGGERS =
        ClothingType(
            name = "Joggers",
            searchTerm = "joggers",
            supertypeId = LOWER_BODY.id,
            warmth = 0.70,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val BOOTS =
        ClothingType(
            name = "Boots",
            searchTerm = "boots",
            supertypeId = FOOTWEAR.id,
            warmth = 0.80,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val RAIN_BOOTS =
        ClothingType(
            name = "Rain Boots",
            searchTerm = "rain boots",
            supertypeId = FOOTWEAR.id,
            warmth = 0.90,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            suitableWhenWet = true,
        )

    val BEANIES =
        ClothingType(
            name = "Beanies",
            searchTerm = "beanie",
            supertypeId = HEADWEAR.id,
            warmth = 0.70,
            maxOfferTempC = COLD_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val HATS =
        ClothingType(
            name = "Hats",
            searchTerm = "hat",
            supertypeId = HEADWEAR.id,
            warmth = 0.40,
            recommendedCount = 2,
        )

    val BELTS =
        ClothingType(
            name = "Belts",
            searchTerm = "belt",
            supertypeId = ACCESSORIES.id,
            warmth = 0.0,
        )

    val SCARVES =
        ClothingType(
            name = "Scarves",
            searchTerm = "scarf",
            supertypeId = ACCESSORIES.id,
            warmth = 0.20,
            maxOfferTempC = 15.0,
            recommendedCount = 2,
        )

    val GLOVES =
        ClothingType(
            name = "Gloves",
            searchTerm = "gloves",
            supertypeId = ACCESSORIES.id,
            warmth = 0.30,
            maxOfferTempC = 10.0,
            recommendedCount = 2,
        )

    val SUNGLASSES =
        ClothingType(
            name = "Sunglasses",
            searchTerm = "sunglasses",
            supertypeId = ACCESSORIES.id,
            warmth = 0.0,
            minOfferTempC = 18.0,
        )

    /** Built-in clothing types in exact seed order (preserving row ids 1..27 on fresh installs). */
    val types: List<ClothingType> =
        listOf(
            T_SHIRTS,
            HOODIES,
            SWEATERS,
            SHIRTS,
            JACKETS,
            JEANS,
            PANTS,
            SHORTS,
            DRESSES,
            SNEAKERS,
            CAPS,
            TIES,
            LONGSLEEVES,
            VESTS,
            BLAZERS,
            COATS,
            SKIRTS,
            LEGGINGS,
            JOGGERS,
            BOOTS,
            RAIN_BOOTS,
            BEANIES,
            HATS,
            BELTS,
            SCARVES,
            GLOVES,
            SUNGLASSES,
        )

    /** Pairs a built-in [type] with its fixed [ClothingSupertype] row. */
    fun withSupertype(
        type: ClothingType,
        id: Long = type.id,
    ): ClothingTypeWithSupertype = type.withSupertype(supertypeById.getValue(type.supertypeId), id)
}
