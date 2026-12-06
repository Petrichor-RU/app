package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone

/**
 * Role-coverage policy for augmenting constructed outfit candidates with virtual default garments
 * from [DefaultGarmentTemplates] whenever the user's clean wardrobe lacks pieces for required
 * body or thermal roles.
 */
internal object DefaultWardrobeCatalogue {
    internal const val MID_OR_OUTER_MAX_TEMP_C = 18.0
    internal const val SHORTS_MIN_DRY_TEMP_C = 18.0
    internal const val RAINY_OUTER_MAX_TEMP_C = 22.0
    internal const val MID_OR_OUTER_MIN_IDEAL_WARMTH = 1.10
    internal const val HEAVY_STACK_MAX_TEMP_C = 8.0
    internal const val HEAVY_STACK_MIN_IDEAL_WARMTH = 1.55
    internal const val HEAVY_OUTER_MAX_DRY_TEMP_C = 12.0
    internal const val HEAVY_OUTER_MAX_RAINY_TEMP_C = 14.0
    private const val HEAVY_OUTER_MIN_WARMTH_LEVEL = 5

    /** Stable negative fallback [ClothingTypeWithSupertype] entries used when Room has not seeded built-ins yet. */
    val fallbackTypeById: Map<Long, ClothingTypeWithSupertype>
        get() = DefaultGarmentTemplates.fallbackTypeById

    /**
     * Builds a type lookup map containing all persisted [typeById] entries plus negative fallback
     * entries for any default built-in types not yet present in [typeById].
     */
    fun effectiveTypeMap(typeById: Map<Long, ClothingTypeWithSupertype>): Map<Long, ClothingTypeWithSupertype> {
        val specs = DefaultGarmentTemplates.specs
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
            DefaultGarmentTemplates.specs
                .filter { isWeatherEligibleSample(it, tempC, isRainy) }
                .map { spec -> DefaultGarmentTemplates.instantiate(spec, typeById) }
        } else {
            val coverage = measureCoverage(realPool, typeById)
            val neededRoles = resolveNeededRoles(coverage, tempC, isRainy, idealWarmth)
            if (neededRoles.isEmpty()) {
                realPool
            } else {
                realPool +
                    DefaultGarmentTemplates.specs
                        .filter { it.role in neededRoles && isWeatherEligibleSample(it, tempC, isRainy) }
                        .map { spec -> DefaultGarmentTemplates.instantiate(spec, typeById) }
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
        isRainy: Boolean,
    ): Boolean =
        when {
            spec.typeName == "Shorts" -> {
                tempC >= SHORTS_MIN_DRY_TEMP_C && (!isRainy || tempC >= RAINY_OUTER_MAX_TEMP_C)
            }

            spec.role == DefaultGarmentRole.UPPER_OUTER && spec.warmthLevel >= HEAVY_OUTER_MIN_WARMTH_LEVEL -> {
                tempC < HEAVY_OUTER_MAX_DRY_TEMP_C || (isRainy && tempC < HEAVY_OUTER_MAX_RAINY_TEMP_C)
            }

            else -> {
                true
            }
        }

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
        if (isRainy && tempC < RAINY_OUTER_MAX_TEMP_C && !coverage.hasRealUpperOuter) {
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
}

private data class WardrobeRoleCoverage(
    val hasRealFullBody: Boolean,
    val hasRealUpperBase: Boolean,
    val hasRealUpperMid: Boolean,
    val hasRealUpperOuter: Boolean,
    val hasRealLower: Boolean,
)
