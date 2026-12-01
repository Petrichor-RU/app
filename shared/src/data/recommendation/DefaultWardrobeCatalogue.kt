package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material

/** True for in-memory virtual default garments (`id < 0L`) that are never persisted in Room. */
val ClothingPiece.isDefaultPiece: Boolean
    get() = id < 0L

internal enum class DefaultGarmentRole {
    UPPER_BASE,
    UPPER_MID,
    UPPER_OUTER,
    LOWER,
    HEAD,
}

private data class DefaultPieceSpec(
    val id: Long,
    val name: String,
    val imageKey: String,
    val fallbackTypeId: Long,
    val typeName: String,
    val groupZone: CoverageZone,
    val role: DefaultGarmentRole,
    val material: Material,
)

private data class WardrobeRoleCoverage(
    val hasRealFullBody: Boolean,
    val hasRealUpperBase: Boolean,
    val hasRealUpperMid: Boolean,
    val hasRealUpperOuter: Boolean,
    val hasRealLower: Boolean,
)

/**
 * Pure-domain catalogue of the 8 virtual default garments used for zero-wardrobe and
 * partial-wardrobe cold-start suggestions.
 *
 * Virtual pieces carry negative sentinel IDs (`-1L..-8L`) and `"default:<slug>"` image paths.
 * They are never inserted into Room and progressively step aside role-by-role as the user adds
 * their own garments.
 */
internal object DefaultWardrobeCatalogue {
    internal const val IMAGE_PATH_PREFIX = "default:"

    internal const val MID_OR_OUTER_MAX_TEMP_C = 14.0
    internal const val RAINY_OUTER_MAX_TEMP_C = 22.0
    internal const val MID_OR_OUTER_MIN_IDEAL_WARMTH = 1.10
    internal const val HEAVY_STACK_MAX_TEMP_C = 8.0
    internal const val HEAVY_STACK_MIN_IDEAL_WARMTH = 1.55

    private val specs: List<DefaultPieceSpec> =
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

    /**
     * Builds a type lookup map containing all persisted [typeById] entries plus negative fallback
     * entries for any default built-in types not yet present in [typeById].
     */
    fun effectiveTypeMap(typeById: Map<Long, ClothingTypeWithSupertype>): Map<Long, ClothingTypeWithSupertype> {
        val result = LinkedHashMap<Long, ClothingTypeWithSupertype>(typeById.size + specs.size)
        result.putAll(typeById)
        val existingKeys = typeById.values.mapTo(HashSet()) { it.name to it.supertype.groupZone }
        for (spec in specs) {
            if ((spec.typeName to spec.groupZone) !in existingKeys) {
                val fallback = fallbackTypeById.getValue(spec.fallbackTypeId)
                result[fallback.id] = fallback
            }
        }
        return result
    }

    /**
     * Augments [realPool] role-by-role with virtual default garments for constructed outfit
     * candidates whenever the user's clean wardrobe lacks pieces for required body or thermal
     * roles. Real garments always take precedence in every role they cover.
     */
    fun augmentConstructedPool(
        realPool: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        tempC: Double,
        isRainy: Boolean,
        idealWarmth: Double,
    ): List<ClothingPiece> =
        if (realPool.isEmpty()) {
            specs
                .filter { isWeatherEligibleSample(it, tempC) }
                .map { spec -> instantiate(spec, typeById) }
        } else {
            val coverage = measureCoverage(realPool, typeById)
            val neededRoles = resolveNeededRoles(coverage, tempC, isRainy, idealWarmth)
            if (neededRoles.isEmpty()) {
                realPool
            } else {
                realPool +
                    specs
                        .filter { it.role in neededRoles && isWeatherEligibleSample(it, tempC) }
                        .map { spec -> instantiate(spec, typeById) }
            }
        }

    internal fun needsMidOrOuterLayer(
        tempC: Double,
        isRainy: Boolean,
        idealWarmth: Double,
    ): Boolean =
        tempC < MID_OR_OUTER_MAX_TEMP_C ||
            (isRainy && tempC < RAINY_OUTER_MAX_TEMP_C) ||
            idealWarmth > MID_OR_OUTER_MIN_IDEAL_WARMTH

    internal fun needsHeavyUpperStack(
        tempC: Double,
        idealWarmth: Double,
    ): Boolean = tempC < HEAVY_STACK_MAX_TEMP_C || idealWarmth > HEAVY_STACK_MIN_IDEAL_WARMTH

    private fun isWeatherEligibleSample(
        spec: DefaultPieceSpec,
        tempC: Double,
    ): Boolean = spec.typeName != "Shorts" || tempC >= MID_OR_OUTER_MAX_TEMP_C

    private fun measureCoverage(
        realPool: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): WardrobeRoleCoverage {
        var hasFullBody = false
        var hasUpperBase = false
        var hasUpperMid = false
        var hasUpperOuter = false
        var hasLower = false

        for (piece in realPool) {
            val type = typeById[piece.typeId] ?: continue
            when (type.supertype.groupZone) {
                CoverageZone.FULL_BODY -> {
                    hasFullBody = true
                }

                CoverageZone.LOWER -> {
                    hasLower = true
                }

                CoverageZone.UPPER -> {
                    when (upperRole(piece, typeById)) {
                        UpperRole.MID -> hasUpperMid = true
                        UpperRole.OUTER -> hasUpperOuter = true
                        UpperRole.BASE -> hasUpperBase = true
                    }
                }

                else -> {
                    // Other zones do not affect body layering.
                }
            }
        }
        return WardrobeRoleCoverage(
            hasRealFullBody = hasFullBody,
            hasRealUpperBase = hasUpperBase,
            hasRealUpperMid = hasUpperMid,
            hasRealUpperOuter = hasUpperOuter,
            hasRealLower = hasLower,
        )
    }

    private fun resolveNeededRoles(
        coverage: WardrobeRoleCoverage,
        tempC: Double,
        isRainy: Boolean,
        idealWarmth: Double,
    ): Set<DefaultGarmentRole> {
        val roles = HashSet<DefaultGarmentRole>()
        if (!coverage.hasRealUpperBase && !coverage.hasRealFullBody) {
            roles.add(DefaultGarmentRole.UPPER_BASE)
        }
        if (!coverage.hasRealLower && !coverage.hasRealFullBody) {
            roles.add(DefaultGarmentRole.LOWER)
        }
        if (needsMidOrOuterLayer(tempC, isRainy, idealWarmth) && !coverage.hasRealUpperMid && !coverage.hasRealUpperOuter) {
            roles.add(DefaultGarmentRole.UPPER_MID)
            roles.add(DefaultGarmentRole.UPPER_OUTER)
        }
        if (needsHeavyUpperStack(tempC, idealWarmth) && coverage.hasRealUpperMid != coverage.hasRealUpperOuter) {
            val missingRole =
                if (!coverage.hasRealUpperOuter) {
                    DefaultGarmentRole.UPPER_OUTER
                } else {
                    DefaultGarmentRole.UPPER_MID
                }
            roles.add(missingRole)
        }
        return roles
    }

    private fun instantiate(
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
