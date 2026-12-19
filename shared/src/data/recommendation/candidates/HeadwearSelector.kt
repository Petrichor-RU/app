package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes
import nl.petrichor.app.data.wardrobe.ClothingPiece

private const val TOP_K_HEADWEAR = 2
private const val COLD_HEADWEAR_MARGIN_C = 2.0

/** Selects cold-weather or habit-unlocked headwear options for [tempC]. */
internal fun selectHeadwear(
    headPool: List<ClothingPiece>,
    context: RecommendationScoringContext,
    tempC: Double,
): List<List<ClothingPiece>> {
    val typed =
        headPool.mapNotNull { piece ->
            GarmentEligibility
                .typeOf(piece, context.typeById)
                ?.takeIf { GarmentEligibility.isWithinTempBounds(it, tempC, context.input.isRainy) }
                ?.let { piece to it }
        }
    val coldHead =
        typed
            .filter { [_, type] ->
                GarmentEligibility.isColdHeadwear(type) &&
                    tempC < (type.maxOfferTempC ?: BuiltInClothingTypes.COLD_LAYER_MAX_TEMP_C) - COLD_HEADWEAR_MARGIN_C
            }.sortedByDescending { [piece, _] -> context.model.pieceAffinity(piece) }
            .take(TOP_K_HEADWEAR)
            .map { [piece, _] -> listOf(piece) }
    if (coldHead.isNotEmpty()) return coldHead

    val habitHead =
        typed
            .filter { [piece, type] -> !GarmentEligibility.isColdHeadwear(type) && context.habits.isUnlocked(piece, tempC) }
            .maxByOrNull { [piece, _] -> context.model.pieceAffinity(piece) }
            ?.first
    return if (habitHead != null) listOf(listOf(habitHead)) else listOf(emptyList())
}
