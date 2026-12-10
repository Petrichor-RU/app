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

    // The warmest outer layers (coats, beanies) are only offered below this temperature.
    const val COLD_LAYER_MAX_TEMP_C = 12.0

    val supertypes =
        listOf(
            ClothingSupertype(
                id = 1,
                name = "UPPER_BODY",
                coveredZones = setOf(CoverageZone.UPPER),
            ),
            ClothingSupertype(
                id = 2,
                name = "LOWER_BODY",
                coveredZones = setOf(CoverageZone.LOWER),
            ),
            ClothingSupertype(
                id = 3,
                name = "FULL_BODY",
                coveredZones = setOf(CoverageZone.UPPER, CoverageZone.LOWER),
            ),
            ClothingSupertype(
                id = 4,
                name = "FOOTWEAR",
                coveredZones = setOf(CoverageZone.FEET),
            ),
            ClothingSupertype(
                id = 5,
                name = "HEADWEAR",
                coveredZones = setOf(CoverageZone.HEAD),
            ),
            ClothingSupertype(
                id = 6,
                name = "ACCESSORIES",
                coveredZones = emptySet(),
            ),
        )

    private val supertypeById = supertypes.associateBy { it.id }
    private val supertypeIdByName = supertypes.associate { it.name to it.id }

    private fun supertypeId(name: String): Long = supertypeIdByName.getValue(name)

    val T_SHIRTS =
        ClothingType(
            name = "T-Shirts",
            searchTerm = "t-shirt",
            supertypeId = supertypeId("UPPER_BODY"),
            warmth = 0.30,
            minOfferTempC = 18.0,
            recommendedCount = 2,
        )

    val HOODIES =
        ClothingType(
            name = "Hoodies",
            searchTerm = "hoodie",
            supertypeId = supertypeId("UPPER_BODY"),
            warmth = 0.85,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val SWEATERS =
        ClothingType(
            name = "Sweaters",
            searchTerm = "sweater",
            supertypeId = supertypeId("UPPER_BODY"),
            warmth = 0.75,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val SHIRTS =
        ClothingType(
            name = "Shirts",
            searchTerm = "shirt",
            supertypeId = supertypeId("UPPER_BODY"),
            warmth = 0.40,
            recommendedCount = 2,
        )

    val JACKETS =
        ClothingType(
            name = "Jackets",
            searchTerm = "jacket",
            supertypeId = supertypeId("UPPER_BODY"),
            warmth = 1.00,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            suitableWhenWet = true,
            recommendedCount = 2,
        )

    val JEANS =
        ClothingType(
            name = "Jeans",
            searchTerm = "jeans",
            supertypeId = supertypeId("LOWER_BODY"),
            warmth = 0.60,
            recommendedCount = 2,
        )

    val PANTS =
        ClothingType(
            name = "Pants",
            searchTerm = "trousers",
            supertypeId = supertypeId("LOWER_BODY"),
            warmth = 0.55,
            recommendedCount = 2,
        )

    val SHORTS =
        ClothingType(
            name = "Shorts",
            searchTerm = "shorts",
            supertypeId = supertypeId("LOWER_BODY"),
            warmth = 0.20,
            minOfferTempC = 24.0,
            recommendedCount = 2,
        )

    val DRESSES =
        ClothingType(
            name = "Dresses",
            searchTerm = "dress",
            supertypeId = supertypeId("FULL_BODY"),
            warmth = 0.90,
            recommendedCount = 0,
        )

    val SNEAKERS =
        ClothingType(
            name = "Sneakers",
            searchTerm = "sneakers",
            supertypeId = supertypeId("FOOTWEAR"),
            warmth = 0.30,
        )

    val CAPS =
        ClothingType(
            name = "Caps",
            searchTerm = "cap",
            supertypeId = supertypeId("HEADWEAR"),
            warmth = 0.30,
        )

    val TIES =
        ClothingType(
            name = "Ties",
            searchTerm = "tie",
            supertypeId = supertypeId("ACCESSORIES"),
            warmth = 0.0,
        )

    val LONGSLEEVES =
        ClothingType(
            name = "Longsleeves",
            searchTerm = "longsleeve",
            supertypeId = supertypeId("UPPER_BODY"),
            warmth = 0.55,
            recommendedCount = 2,
        )

    val VESTS =
        ClothingType(
            name = "Vests",
            searchTerm = "vest",
            supertypeId = supertypeId("UPPER_BODY"),
            warmth = 0.60,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val BLAZERS =
        ClothingType(
            name = "Blazers",
            searchTerm = "blazer",
            supertypeId = supertypeId("UPPER_BODY"),
            warmth = 0.65,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val COATS =
        ClothingType(
            name = "Coats",
            searchTerm = "coat",
            supertypeId = supertypeId("UPPER_BODY"),
            warmth = 1.00,
            maxOfferTempC = COLD_LAYER_MAX_TEMP_C,
            suitableWhenWet = true,
            recommendedCount = 2,
        )

    val SKIRTS =
        ClothingType(
            name = "Skirts",
            searchTerm = "skirt",
            supertypeId = supertypeId("LOWER_BODY"),
            warmth = 0.45,
            minOfferTempC = 16.0,
            recommendedCount = 2,
        )

    val LEGGINGS =
        ClothingType(
            name = "Leggings",
            searchTerm = "leggings",
            supertypeId = supertypeId("LOWER_BODY"),
            warmth = 0.55,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val JOGGERS =
        ClothingType(
            name = "Joggers",
            searchTerm = "joggers",
            supertypeId = supertypeId("LOWER_BODY"),
            warmth = 0.70,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val BOOTS =
        ClothingType(
            name = "Boots",
            searchTerm = "boots",
            supertypeId = supertypeId("FOOTWEAR"),
            warmth = 0.80,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val RAIN_BOOTS =
        ClothingType(
            name = "Rain Boots",
            searchTerm = "rain boots",
            supertypeId = supertypeId("FOOTWEAR"),
            warmth = 0.90,
            maxOfferTempC = OUTER_LAYER_MAX_TEMP_C,
            suitableWhenWet = true,
            recommendedCount = 1,
        )

    val BEANIES =
        ClothingType(
            name = "Beanies",
            searchTerm = "beanie",
            supertypeId = supertypeId("HEADWEAR"),
            warmth = 0.70,
            maxOfferTempC = COLD_LAYER_MAX_TEMP_C,
            recommendedCount = 2,
        )

    val HATS =
        ClothingType(
            name = "Hats",
            searchTerm = "hat",
            supertypeId = supertypeId("HEADWEAR"),
            warmth = 0.40,
            recommendedCount = 2,
        )

    val BELTS =
        ClothingType(
            name = "Belts",
            searchTerm = "belt",
            supertypeId = supertypeId("ACCESSORIES"),
            warmth = 0.0,
            recommendedCount = 1,
        )

    val SCARVES =
        ClothingType(
            name = "Scarves",
            searchTerm = "scarf",
            supertypeId = supertypeId("ACCESSORIES"),
            warmth = 0.20,
            maxOfferTempC = 15.0,
            recommendedCount = 2,
        )

    val GLOVES =
        ClothingType(
            name = "Gloves",
            searchTerm = "gloves",
            supertypeId = supertypeId("ACCESSORIES"),
            warmth = 0.30,
            maxOfferTempC = 10.0,
            recommendedCount = 2,
        )

    val SUNGLASSES =
        ClothingType(
            name = "Sunglasses",
            searchTerm = "sunglasses",
            supertypeId = supertypeId("ACCESSORIES"),
            warmth = 0.0,
            minOfferTempC = 18.0,
            recommendedCount = 1,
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

    /** Returns the fixed [ClothingSupertype] matching [type]'s `supertypeId`. */
    fun supertypeFor(type: ClothingType): ClothingSupertype = supertypeById.getValue(type.supertypeId)

    /** Pairs a built-in [type] with its fixed [ClothingSupertype] row. */
    fun withSupertype(
        type: ClothingType,
        id: Long = type.id,
    ): ClothingTypeWithSupertype = type.withSupertype(supertypeFor(type), id)

    /** True when this Room row matches [builtIn] on the database `(supertype_id, name)` key. */
    fun ClothingTypeWithSupertype.matchesBuiltIn(builtIn: ClothingType): Boolean =
        supertypeId == builtIn.supertypeId && name == builtIn.name
}
