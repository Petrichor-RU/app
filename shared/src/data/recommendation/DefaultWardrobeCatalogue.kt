package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone

/**
 * Role-coverage policy for augmenting constructed outfit candidates with virtual default garments
 * from [DefaultGarmentTemplates] whenever the user's clean wardrobe lacks pieces for required
 * body, thermal, cold-headwear, or thermal-accessory roles.
 */
internal object DefaultWardrobeCatalogue {
    internal const val RAINY_OUTER_MAX_TEMP_C = 22.0
    internal const val MID_OR_OUTER_MIN_IDEAL_WARMTH = 1.10
    internal const val HEAVY_STACK_MAX_TEMP_C = 8.0
    internal const val HEAVY_STACK_MIN_IDEAL_WARMTH = 1.55
    private const val COLD_HEADWEAR_MIN_WARMTH = 0.50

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
        val existingKeys = typeById.values.mapTo(HashSet()) { it.supertypeId to it.name }
        for (spec in specs) {
            if (spec.typeKey !in existingKeys) {
                val fallback = fallbackTypeById.getValue(spec.fallbackTypeId)
                result[fallback.id] = fallback
            }
        }
        return result
    }

    /**
     * Augments [realPool] role-by-role with virtual default garments for constructed outfit
     * candidates whenever the user's clean wardrobe lacks pieces for required body, thermal,
     * cold-headwear, or cold-accessory roles. Real garments always take precedence in every role
     * they cover.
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
            val neededBodyRoles = resolveNeededRoles(coverage, tempC, isRainy, idealWarmth)
            val addedSpecs =
                DefaultGarmentTemplates.specs.filter { spec ->
                    isWeatherEligibleSample(spec, tempC, isRainy) &&
                        shouldBackfillSample(spec, neededBodyRoles, coverage)
                }
            if (addedSpecs.isEmpty()) {
                realPool
            } else {
                realPool + addedSpecs.map { spec -> DefaultGarmentTemplates.instantiate(spec, typeById) }
            }
        }

    internal fun needsMidOrOuterLayer(
        tempC: Double,
        isRainy: Boolean,
        idealWarmth: Double,
    ): Boolean =
        tempC < BuiltInClothingTypes.OUTER_LAYER_MAX_TEMP_C ||
            (isRainy && tempC < RAINY_OUTER_MAX_TEMP_C) ||
            idealWarmth > MID_OR_OUTER_MIN_IDEAL_WARMTH

    internal fun needsHeavyUpperStack(
        tempC: Double,
        idealWarmth: Double,
    ): Boolean = tempC < HEAVY_STACK_MAX_TEMP_C || idealWarmth > HEAVY_STACK_MIN_IDEAL_WARMTH

    private fun shouldBackfillSample(
        spec: DefaultPieceSpec,
        neededBodyRoles: Set<DefaultGarmentRole>,
        coverage: WardrobeRoleCoverage,
    ): Boolean =
        when (spec.role) {
            DefaultGarmentRole.HEAD -> spec.builtInType.maxOfferTempC != null && !coverage.hasRealColdHeadwear
            DefaultGarmentRole.ACCESSORY -> spec.typeKey !in coverage.realAccessoryTypeKeys
            else -> spec.role in neededBodyRoles
        }

    private fun isWeatherEligibleSample(
        spec: DefaultPieceSpec,
        tempC: Double,
        isRainy: Boolean,
    ): Boolean {
        val type = spec.builtInType
        val minTempOk =
            spec.role == DefaultGarmentRole.UPPER_BASE ||
                type.minOfferTempC == null ||
                tempC >= type.minOfferTempC
        val capOk = type != BuiltInClothingTypes.CAPS || tempC >= BuiltInClothingTypes.COLD_LAYER_MAX_TEMP_C
        val effectiveMaxTemp =
            if (type == BuiltInClothingTypes.JACKETS && isRainy) RAINY_OUTER_MAX_TEMP_C else type.maxOfferTempC
        val maxTempOk = effectiveMaxTemp == null || tempC < effectiveMaxTemp
        return minTempOk && capOk && maxTempOk
    }

    private fun isColdHeadwearType(type: ClothingTypeWithSupertype): Boolean =
        type.maxOfferTempC != null || type.warmth >= COLD_HEADWEAR_MIN_WARMTH

    private fun measureCoverage(
        realPool: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): WardrobeRoleCoverage {
        val typedPieces = realPool.mapNotNull { piece -> typeById[piece.typeId]?.let { piece to it } }
        val zones = typedPieces.map { (_, type) -> type.supertype.groupZone }.toSet()
        val upperRoles =
            typedPieces
                .filter { (_, type) -> type.supertype.groupZone == CoverageZone.UPPER }
                .map { (piece, _) -> upperRole(piece, typeById) }
                .toSet()
        return WardrobeRoleCoverage(
            hasRealFullBody = CoverageZone.FULL_BODY in zones,
            hasRealUpperBase = UpperRole.BASE in upperRoles,
            hasRealUpperMid = UpperRole.MID in upperRoles,
            hasRealUpperOuter = UpperRole.OUTER in upperRoles,
            hasRealLower = CoverageZone.LOWER in zones,
            hasRealColdHeadwear =
                typedPieces.any { (_, type) ->
                    type.supertype.groupZone == CoverageZone.HEAD && isColdHeadwearType(type)
                },
            realAccessoryTypeKeys =
                typedPieces
                    .filter { (_, type) -> type.supertype.groupZone == CoverageZone.ACCESSORIES }
                    .mapTo(HashSet()) { (_, type) -> type.supertypeId to type.name },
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
    val hasRealColdHeadwear: Boolean,
    val realAccessoryTypeKeys: Set<Pair<Long, String>>,
)
