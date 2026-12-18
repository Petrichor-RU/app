package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.recommendation.scoring.Scoring
import nl.petrichor.app.data.wardrobe.ClothingPiece

private const val TOP_K_BASE = 2
private const val TOP_K_MID = 2
private const val TOP_K_OUTER = 2
private const val BASE_LAYERED_SHARE = 0.35
private const val MID_LAYERED_SHARE = 0.45
private const val OUTER_LAYERED_SHARE = 0.55

/** Selects and ranks upper-body stacks and reusable mid/outer layers for [tempC]. */
internal fun selectUpper(
    upperPool: List<ClothingPiece>,
    context: RecommendationScoringContext,
    tempC: Double,
): UpperSelection {
    val grouped = upperPool.groupBy { GarmentEligibility.upperRole(it, context.typeById) }
    val basesPool = grouped[UpperRole.BASE].orEmpty()
    val midsPool = grouped[UpperRole.CLOSED_MID].orEmpty() + grouped[UpperRole.OPEN_MID].orEmpty()
    val outersPool = grouped[UpperRole.OUTER].orEmpty()

    val isRainy = context.input.isRainy
    val upperTarget = context.targets.upper
    val offerLayered = GarmentEligibility.needsMidOrOuterLayer(tempC, isRainy, context.idealWarmth)
    val offerThreeLayer = GarmentEligibility.needsHeavyUpperStack(tempC, context.idealWarmth)

    fun filterLayers(
        pool: List<ClothingPiece>,
        allowFallback: Boolean,
    ): List<ClothingPiece> {
        if (!offerLayered && !allowFallback) return emptyList()
        val inBounds =
            pool.filter { piece ->
                val type = GarmentEligibility.typeOf(piece, context.typeById)
                type != null &&
                    GarmentEligibility.isWithinTempBounds(
                        type = type,
                        tempC = tempC,
                        isRainy = isRainy,
                        role = GarmentEligibility.upperRole(piece, context.typeById),
                    )
            }
        return if (inBounds.isEmpty() && allowFallback) pool else inBounds
    }

    val eligibleBases =
        basesPool
            .filter { piece ->
                GarmentEligibility
                    .typeOf(piece, context.typeById)
                    ?.let { GarmentEligibility.isWithinTempBounds(it, tempC, isRainy, ignoreMin = true, role = UpperRole.BASE) } == true
            }.ifEmpty { basesPool }
    val eligibleMids = filterLayers(midsPool, basesPool.isEmpty())
    val rawOuters = filterLayers(outersPool, basesPool.isEmpty() && midsPool.isEmpty())
    val eligibleOuters =
        if (isRainy && tempC < GarmentEligibility.RAINY_OUTER_MAX_TEMP_C) {
            rawOuters
                .filter { GarmentEligibility.typeOf(it, context.typeById)?.suitableWhenWet == true }
                .ifEmpty { rawOuters }
        } else {
            rawOuters
        }

    val baseTarget =
        if (offerLayered && (eligibleMids.isNotEmpty() || eligibleOuters.isNotEmpty())) {
            upperTarget * BASE_LAYERED_SHARE
        } else {
            upperTarget
        }
    val selectedBases = rankByTarget(eligibleBases, context, baseTarget, TOP_K_BASE)
    val selectedMids = rankByTarget(eligibleMids, context, upperTarget * MID_LAYERED_SHARE, TOP_K_MID)
    val selectedOuters = rankByTarget(eligibleOuters, context, upperTarget * OUTER_LAYERED_SHARE, TOP_K_OUTER)

    val stacks =
        buildUpperStacks(selectedBases, selectedMids, selectedOuters, context, tempC)
            .sortedByDescending { stack ->
                Scoring.scoreUpper(stack, stack, hasFullBodyBase = false, context = context, tempC = tempC) +
                    Scoring.cappedAffinity(stack, context.model)
            }
    return UpperSelection(stacks, selectedMids, selectedOuters, offerLayered, offerThreeLayer)
}

private fun buildUpperStacks(
    selectedBases: List<ClothingPiece>,
    selectedMids: List<ClothingPiece>,
    selectedOuters: List<ClothingPiece>,
    context: RecommendationScoringContext,
    tempC: Double,
): List<List<ClothingPiece>> {
    val offerLayered = GarmentEligibility.needsMidOrOuterLayer(tempC, context.input.isRainy, context.idealWarmth)
    val offerThreeLayer = GarmentEligibility.needsHeavyUpperStack(tempC, context.idealWarmth)
    val [openMids, closedMids] = selectedMids.partition { GarmentEligibility.upperRole(it, context.typeById) == UpperRole.OPEN_MID }
    val singleLayers =
        selectedBases.map(::listOf) +
            (if (offerLayered || selectedBases.isEmpty()) closedMids.map(::listOf) else emptyList()) +
            (if (selectedBases.isEmpty() && closedMids.isEmpty()) openMids.map(::listOf) else emptyList()) +
            (if (selectedBases.isEmpty() && closedMids.isEmpty() && openMids.isEmpty()) selectedOuters.map(::listOf) else emptyList())
    val twoLayers =
        if (offerLayered) {
            selectedBases.flatMap { a -> (closedMids + openMids + selectedOuters).map { b -> listOf(a, b) } } +
                closedMids.flatMap { a -> selectedOuters.map { b -> listOf(a, b) } }
        } else {
            emptyList()
        }
    val threeLayers =
        if (offerThreeLayer) {
            selectedBases.flatMap { base ->
                selectedMids.flatMap { mid -> selectedOuters.map { outer -> listOf(base, mid, outer) } }
            }
        } else {
            emptyList()
        }
    return singleLayers + twoLayers + threeLayers
}
