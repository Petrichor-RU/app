package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes
import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes.matchesBuiltIn
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingSupertype
import nl.petrichor.app.data.wardrobe.ClothingType
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material

/** True for in-memory virtual default garments (`id < 0L`) that are never persisted in Room. */
val ClothingPiece.isDefaultPiece: Boolean
    get() = id < 0L

/** Static templates and fallback types for the bundled sample garments. */
internal object DefaultGarmentTemplates {
    val specs: List<DefaultPieceSpec> =
        listOf(
            DefaultPieceSpec(
                id = -1L,
                name = "T-Shirt",
                icon = DefaultClothingIcon.T_SHIRT,
                fallbackTypeId = -101L,
                builtInType = BuiltInClothingTypes.T_SHIRTS,
                role = DefaultGarmentRole.UPPER_BASE,
                material = Material.COTTON,
                warmthLevel = 2,
            ),
            DefaultPieceSpec(
                id = -2L,
                name = "Shirt",
                icon = DefaultClothingIcon.SHIRT,
                fallbackTypeId = -102L,
                builtInType = BuiltInClothingTypes.SHIRTS,
                role = DefaultGarmentRole.UPPER_BASE,
                material = Material.COTTON,
                warmthLevel = 3,
            ),
            DefaultPieceSpec(
                id = -10L,
                name = "Longsleeve",
                icon = DefaultClothingIcon.LONGSLEEVE,
                fallbackTypeId = -110L,
                builtInType = BuiltInClothingTypes.LONGSLEEVES,
                role = DefaultGarmentRole.UPPER_BASE,
                material = Material.COTTON,
                warmthLevel = 3,
            ),
            DefaultPieceSpec(
                id = -3L,
                name = "Sweater",
                icon = DefaultClothingIcon.SWEATER,
                fallbackTypeId = -103L,
                builtInType = BuiltInClothingTypes.SWEATERS,
                role = DefaultGarmentRole.UPPER_MID,
                material = Material.WOOL,
                warmthLevel = 4,
            ),
            DefaultPieceSpec(
                id = -4L,
                name = "Hoodie",
                icon = DefaultClothingIcon.HOODIE,
                fallbackTypeId = -104L,
                builtInType = BuiltInClothingTypes.HOODIES,
                role = DefaultGarmentRole.UPPER_MID,
                material = Material.COTTON,
                warmthLevel = 3,
            ),
            DefaultPieceSpec(
                id = -11L,
                name = "Vest",
                icon = DefaultClothingIcon.VEST,
                fallbackTypeId = -111L,
                builtInType = BuiltInClothingTypes.VESTS,
                role = DefaultGarmentRole.UPPER_MID,
                material = Material.POLYESTER,
                warmthLevel = 3,
            ),
            DefaultPieceSpec(
                id = -5L,
                name = "Light Jacket",
                icon = DefaultClothingIcon.JACKET,
                fallbackTypeId = -105L,
                builtInType = BuiltInClothingTypes.JACKETS,
                role = DefaultGarmentRole.UPPER_OUTER,
                material = Material.POLYESTER,
                warmthLevel = 2,
            ),
            DefaultPieceSpec(
                id = -9L,
                name = "Coat",
                icon = DefaultClothingIcon.COAT,
                fallbackTypeId = -109L,
                builtInType = BuiltInClothingTypes.COATS,
                role = DefaultGarmentRole.UPPER_OUTER,
                material = Material.WOOL,
                warmthLevel = 5,
            ),
            DefaultPieceSpec(
                id = -6L,
                name = "Jeans",
                icon = DefaultClothingIcon.JEANS,
                fallbackTypeId = -106L,
                builtInType = BuiltInClothingTypes.JEANS,
                role = DefaultGarmentRole.LOWER,
                material = Material.COTTON,
                warmthLevel = 3,
            ),
            DefaultPieceSpec(
                id = -12L,
                name = "Trousers",
                icon = DefaultClothingIcon.TROUSERS,
                fallbackTypeId = -112L,
                builtInType = BuiltInClothingTypes.PANTS,
                role = DefaultGarmentRole.LOWER,
                material = Material.COTTON,
                warmthLevel = 2,
            ),
            DefaultPieceSpec(
                id = -7L,
                name = "Shorts",
                icon = DefaultClothingIcon.SHORTS,
                fallbackTypeId = -107L,
                builtInType = BuiltInClothingTypes.SHORTS,
                role = DefaultGarmentRole.LOWER,
                material = Material.COTTON,
                warmthLevel = 2,
            ),
            DefaultPieceSpec(
                id = -8L,
                name = "Cap",
                icon = DefaultClothingIcon.CAP,
                fallbackTypeId = -108L,
                builtInType = BuiltInClothingTypes.CAPS,
                role = DefaultGarmentRole.HEAD,
                material = Material.COTTON,
                warmthLevel = 2,
            ),
            DefaultPieceSpec(
                id = -13L,
                name = "Beanie",
                icon = DefaultClothingIcon.BEANIE,
                fallbackTypeId = -113L,
                builtInType = BuiltInClothingTypes.BEANIES,
                role = DefaultGarmentRole.HEAD,
                material = Material.WOOL,
                warmthLevel = 4,
            ),
            DefaultPieceSpec(
                id = -14L,
                name = "Scarf",
                icon = DefaultClothingIcon.SCARF,
                fallbackTypeId = -114L,
                builtInType = BuiltInClothingTypes.SCARVES,
                role = DefaultGarmentRole.ACCESSORY,
                material = Material.WOOL,
                warmthLevel = 3,
            ),
            DefaultPieceSpec(
                id = -15L,
                name = "Gloves",
                icon = DefaultClothingIcon.GLOVES,
                fallbackTypeId = -115L,
                builtInType = BuiltInClothingTypes.GLOVES,
                role = DefaultGarmentRole.ACCESSORY,
                material = Material.WOOL,
                warmthLevel = 4,
            ),
        )

    /** Stable negative fallback [ClothingTypeWithSupertype] entries used when Room has not seeded built-ins yet. */
    val fallbackTypeById: Map<Long, ClothingTypeWithSupertype> =
        specs.associate { spec ->
            spec.fallbackTypeId to BuiltInClothingTypes.withSupertype(spec.builtInType, id = spec.fallbackTypeId)
        }

    fun instantiate(
        spec: DefaultPieceSpec,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): ClothingPiece {
        val resolvedTypeId =
            typeById.values
                .firstOrNull { it.matchesBuiltIn(spec.builtInType) }
                ?.id
                ?: spec.fallbackTypeId
        return ClothingPiece(
            id = spec.id,
            name = spec.name,
            typeId = resolvedTypeId,
            material = spec.material,
            notes = null,
            imagePath = spec.icon.imagePath,
            thumbnailPath = spec.icon.imagePath,
            warmthLevel = spec.warmthLevel,
        )
    }
}

internal enum class DefaultGarmentRole {
    UPPER_BASE,
    UPPER_MID,
    UPPER_OUTER,
    LOWER,
    HEAD,
    ACCESSORY,
}

internal data class DefaultPieceSpec(
    val id: Long,
    val name: String,
    val icon: DefaultClothingIcon,
    val fallbackTypeId: Long,
    val builtInType: ClothingType,
    val role: DefaultGarmentRole,
    val material: Material,
    val warmthLevel: Int,
) {
    val supertype: ClothingSupertype
        get() = BuiltInClothingTypes.supertypeFor(builtInType)

    val groupZone: CoverageZone
        get() = supertype.groupZone

    val typeKey: Pair<Long, String>
        get() = builtInType.supertypeId to builtInType.name
}
