package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.typeKey

/**
 * Role-coverage policy for augmenting constructed outfit candidates with virtual default garments
 * from [DefaultGarmentTemplates] whenever the user's clean wardrobe lacks pieces for required
 * body, thermal, cold-headwear, or thermal-accessory roles.
 */
internal object DefaultWardrobeCatalogue {
    /**
     * Builds a type lookup map containing all persisted [typeById] entries plus negative fallback
     * entries for any default built-in types not yet present in [typeById].
     */
    fun effectiveTypeMap(typeById: Map<Long, ClothingTypeWithSupertype>): Map<Long, ClothingTypeWithSupertype> {
        val specs = DefaultGarmentTemplates.specs
        val existingKeys = typeById.values.mapTo(HashSet()) { it.typeKey }
        return buildMap(typeById.size + specs.size) {
            putAll(typeById)
            for (spec in specs) {
                if (spec.typeKey !in existingKeys) {
                    val fallback = DefaultGarmentTemplates.fallbackTypeById.getValue(spec.fallbackTypeId)
                    put(fallback.id, fallback)
                }
            }
        }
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
        val fallbackType = DefaultGarmentTemplates.fallbackTypeById.getValue(spec.fallbackTypeId)
        val capOk = spec.builtInType != BuiltInClothingTypes.CAPS || tempC >= BuiltInClothingTypes.COLD_LAYER_MAX_TEMP_C
        val role =
            when (spec.role) {
                DefaultGarmentRole.UPPER_BASE -> UpperRole.BASE
                DefaultGarmentRole.UPPER_OUTER -> UpperRole.OUTER
                else -> null
            }
        return capOk &&
            GarmentEligibility.isWithinTempBounds(
                type = fallbackType,
                tempC = tempC,
                isRainy = isRainy,
                ignoreMin = spec.role == DefaultGarmentRole.UPPER_BASE,
                role = role,
            )
    }

    private fun measureCoverage(
        realPool: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): WardrobeRoleCoverage {
        val typedPieces = realPool.mapNotNull { piece -> GarmentEligibility.typeOf(piece, typeById)?.let { piece to it } }
        val zones = typedPieces.map { [_, type] -> type.supertype.groupZone }.toSet()
        val upperRoles =
            typedPieces
                .filter { [_, type] -> type.supertype.groupZone == CoverageZone.UPPER }
                .map { [piece, _] -> GarmentEligibility.upperRole(piece, typeById) }
                .toSet()
        return WardrobeRoleCoverage(
            hasRealFullBody = CoverageZone.FULL_BODY in zones,
            hasRealUpperBase = UpperRole.BASE in upperRoles,
            hasRealUpperMid = UpperRole.CLOSED_MID in upperRoles || UpperRole.OPEN_MID in upperRoles,
            hasRealUpperOuter = UpperRole.OUTER in upperRoles,
            hasRealLower = CoverageZone.LOWER in zones,
            hasRealColdHeadwear =
                typedPieces.any { [_, type] ->
                    type.supertype.groupZone == CoverageZone.HEAD && GarmentEligibility.isColdHeadwear(type)
                },
            realAccessoryTypeKeys =
                typedPieces
                    .filter { [_, type] -> type.supertype.groupZone == CoverageZone.ACCESSORIES }
                    .mapTo(HashSet()) { [_, type] -> type.typeKey },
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
        if (GarmentEligibility.needsMidOrOuterLayer(tempC, isRainy, idealWarmth) &&
            !coverage.hasRealUpperMid &&
            !coverage.hasRealUpperOuter
        ) {
            roles.add(DefaultGarmentRole.UPPER_MID)
            roles.add(DefaultGarmentRole.UPPER_OUTER)
        }
        if (isRainy && tempC < GarmentEligibility.RAINY_OUTER_MAX_TEMP_C && !coverage.hasRealUpperOuter) {
            roles.add(DefaultGarmentRole.UPPER_OUTER)
        }
        if (GarmentEligibility.needsHeavyUpperStack(tempC, idealWarmth)) {
            if (!coverage.hasRealUpperOuter) roles.add(DefaultGarmentRole.UPPER_OUTER)
            if (!coverage.hasRealUpperMid) roles.add(DefaultGarmentRole.UPPER_MID)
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
