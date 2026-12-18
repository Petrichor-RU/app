package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import nl.petrichor.app.data.wardrobe.ClothingPiece

private const val TOP_K_FOOTWEAR = 2
private const val COLD_FOOTWEAR_MAX_TEMP_C = 10.0
private const val WARM_FOOTWEAR_THRESHOLD = 0.50

/** Selects footwear options for [tempC] based on wet suitability, warmth tier, and affinity. */
internal fun selectFootwear(
    feetPool: List<ClothingPiece>,
    context: RecommendationScoringContext,
    tempC: Double,
): List<List<ClothingPiece>> {
    val isRainy = context.input.isRainy
    val [wetOnly, standard] = feetPool.partition { GarmentEligibility.typeOf(it, context.typeById)?.suitableWhenWet == true }
    val eligibleStandard =
        standard.filter { piece ->
            GarmentEligibility
                .typeOf(piece, context.typeById)
                ?.let { GarmentEligibility.isWithinTempBounds(it, tempC, isRainy) } == true
        }
    val pool = if (isRainy && wetOnly.isNotEmpty()) wetOnly else eligibleStandard
    if (pool.isEmpty()) return listOf(emptyList())

    val preferWarmer = tempC < COLD_FOOTWEAR_MAX_TEMP_C
    val [warmTier, lightTier] =
        pool.partition { WarmthEncoding.typeWarmth(GarmentEligibility.typeOf(it, context.typeById)) >= WARM_FOOTWEAR_THRESHOLD }
    val preferred = if (preferWarmer) warmTier.ifEmpty { lightTier } else lightTier.ifEmpty { warmTier }
    return preferred
        .sortedBy { piece ->
            val pieceWarmth = context.model.effectiveWarmth(piece, GarmentEligibility.typeOf(piece, context.typeById))
            val warmthRank = if (preferWarmer) -pieceWarmth else pieceWarmth
            warmthRank - GarmentEligibility.AFFINITY_TIE_SCALE * context.model.pieceAffinity(piece)
        }.take(TOP_K_FOOTWEAR)
        .map(::listOf)
}
