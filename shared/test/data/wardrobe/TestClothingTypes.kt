package nl.petrichor.app.data.wardrobe

/**
 * Seed-based clothing-type fixtures for tests, mirroring what a fresh database holds: row ids
 * 1..n in [BuiltInClothingTypes] order, each type joined with its supertype row. Tests use
 * these instead of enum constants because types are database rows now.
 */
object TestClothingTypes {
    /** All built-in types joined with their supertype, in table (seed) order. */
    val entries: List<ClothingTypeWithSupertype> =
        BuiltInClothingTypes.types.mapIndexed { index, type ->
            ClothingTypeWithSupertype(
                id = index + 1L,
                name = type.name,
                searchTerm = type.searchTerm,
                supertypeId = type.supertypeId,
                warmth = type.warmth,
                minOfferTempC = type.minOfferTempC,
                maxOfferTempC = type.maxOfferTempC,
                suitableWhenWet = type.suitableWhenWet,
                recommendedCount = type.recommendedCount,
                supertype = BuiltInClothingTypes.supertypes.single { it.id == type.supertypeId },
            )
        }

    /** The built-in types as plain entities, in table (seed) order. */
    val types: List<ClothingType> = entries.map { it.toEntity() }

    /** Type row (with supertype) by display name, e.g. `entry("Jackets")`. */
    fun entry(name: String): ClothingTypeWithSupertype = entries.single { it.name == name }

    /** Type entity by display name, e.g. `type("Jackets")`. */
    fun type(name: String): ClothingType = entry(name).toEntity()
}
