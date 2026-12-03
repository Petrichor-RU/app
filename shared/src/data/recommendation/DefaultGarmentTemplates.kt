package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material

/** True for in-memory virtual default garments (`id < 0L`) that are never persisted in Room. */
val ClothingPiece.isDefaultPiece: Boolean
    get() = id < 0L

/** Static templates and fallback types for the 8 bundled sample garments. */
internal object DefaultGarmentTemplates {
    const val IMAGE_PATH_PREFIX = "default:"

    val specs: List<DefaultPieceSpec> =
        listOf(
            DefaultPieceSpec(
                id = -1L,
                name = "T-Shirt",
                imageKey = "${IMAGE_PATH_PREFIX}t_shirt",
                fallbackTypeId = -101L,
                typeName = "T-Shirts",
                groupZone = CoverageZone.UPPER,
                role = DefaultGarmentRole.UPPER_BASE,
                material = Material.COTTON,
            ),
            DefaultPieceSpec(
                id = -2L,
                name = "Shirt",
                imageKey = "${IMAGE_PATH_PREFIX}shirt",
                fallbackTypeId = -102L,
                typeName = "Shirts",
                groupZone = CoverageZone.UPPER,
                role = DefaultGarmentRole.UPPER_BASE,
                material = Material.COTTON,
            ),
            DefaultPieceSpec(
                id = -3L,
                name = "Sweater",
                imageKey = "${IMAGE_PATH_PREFIX}sweater",
                fallbackTypeId = -103L,
                typeName = "Sweaters",
                groupZone = CoverageZone.UPPER,
                role = DefaultGarmentRole.UPPER_MID,
                material = Material.WOOL,
            ),
            DefaultPieceSpec(
                id = -4L,
                name = "Hoodie",
                imageKey = "${IMAGE_PATH_PREFIX}hoodie",
                fallbackTypeId = -104L,
                typeName = "Hoodies",
                groupZone = CoverageZone.UPPER,
                role = DefaultGarmentRole.UPPER_MID,
                material = Material.COTTON,
            ),
            DefaultPieceSpec(
                id = -5L,
                name = "Jacket",
                imageKey = "${IMAGE_PATH_PREFIX}jacket",
                fallbackTypeId = -105L,
                typeName = "Jackets",
                groupZone = CoverageZone.UPPER,
                role = DefaultGarmentRole.UPPER_OUTER,
                material = Material.WOOL,
            ),
            DefaultPieceSpec(
                id = -6L,
                name = "Jeans",
                imageKey = "${IMAGE_PATH_PREFIX}jeans",
                fallbackTypeId = -106L,
                typeName = "Jeans",
                groupZone = CoverageZone.LOWER,
                role = DefaultGarmentRole.LOWER,
                material = Material.COTTON,
            ),
            DefaultPieceSpec(
                id = -7L,
                name = "Shorts",
                imageKey = "${IMAGE_PATH_PREFIX}shorts",
                fallbackTypeId = -107L,
                typeName = "Shorts",
                groupZone = CoverageZone.LOWER,
                role = DefaultGarmentRole.LOWER,
                material = Material.COTTON,
            ),
            DefaultPieceSpec(
                id = -8L,
                name = "Cap",
                imageKey = "${IMAGE_PATH_PREFIX}cap",
                fallbackTypeId = -108L,
                typeName = "Caps",
                groupZone = CoverageZone.HEAD,
                role = DefaultGarmentRole.HEAD,
                material = Material.COTTON,
            ),
        )

    private val builtInSupertypeById = BuiltInClothingTypes.supertypes.associateBy { it.id }

    /** Stable negative fallback [ClothingTypeWithSupertype] entries used when Room has not seeded built-ins yet. */
    val fallbackTypeById: Map<Long, ClothingTypeWithSupertype> =
        specs.associate { spec ->
            val builtIn = BuiltInClothingTypes.types.single { it.name == spec.typeName }
            val supertype = builtInSupertypeById.getValue(builtIn.supertypeId)
            spec.fallbackTypeId to
                ClothingTypeWithSupertype(
                    id = spec.fallbackTypeId,
                    name = builtIn.name,
                    searchTerm = builtIn.searchTerm,
                    supertypeId = builtIn.supertypeId,
                    warmth = builtIn.warmth,
                    minOfferTempC = builtIn.minOfferTempC,
                    maxOfferTempC = builtIn.maxOfferTempC,
                    suitableWhenWet = builtIn.suitableWhenWet,
                    recommendedCount = builtIn.recommendedCount,
                    supertype = supertype,
                )
        }

    fun instantiate(
        spec: DefaultPieceSpec,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): ClothingPiece {
        val resolvedTypeId =
            typeById.values
                .firstOrNull { it.name == spec.typeName && it.supertype.groupZone == spec.groupZone }
                ?.id
                ?: spec.fallbackTypeId
        return ClothingPiece(
            id = spec.id,
            name = spec.name,
            typeId = resolvedTypeId,
            material = spec.material,
            notes = null,
            imagePath = spec.imageKey,
            thumbnailPath = spec.imageKey,
        )
    }
}

internal enum class DefaultGarmentRole {
    UPPER_BASE,
    UPPER_MID,
    UPPER_OUTER,
    LOWER,
    HEAD,
}

internal data class DefaultPieceSpec(
    val id: Long,
    val name: String,
    val imageKey: String,
    val fallbackTypeId: Long,
    val typeName: String,
    val groupZone: CoverageZone,
    val role: DefaultGarmentRole,
    val material: Material,
)
