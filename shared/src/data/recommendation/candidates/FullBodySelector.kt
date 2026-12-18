package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.wardrobe.ClothingPiece

private const val TOP_K_FULL_BODY = 2

/** Selects full-body garments and pairs them with optional mid/outer layers from [upper]. */
internal fun selectFullBody(
    fullBodyPool: List<ClothingPiece>,
    upper: UpperSelection,
    context: RecommendationScoringContext,
    tempC: Double,
): List<List<ClothingPiece>> {
    if (fullBodyPool.isEmpty()) return emptyList()
    val inBounds =
        fullBodyPool.filter { piece ->
            GarmentEligibility
                .typeOf(piece, context.typeById)
                ?.let { GarmentEligibility.isWithinTempBounds(it, tempC, context.input.isRainy) } == true
        }
    val selected = rankByTarget(inBounds.ifEmpty { fullBodyPool }, context, context.idealWarmth, TOP_K_FULL_BODY)
    val extraLayers = upper.selectedMids + upper.selectedOuters
    return selected.flatMap { fullBody ->
        val standalone = listOf(listOf(fullBody))
        val twoLayer = if (upper.offerLayered) extraLayers.map { listOf(fullBody, it) } else emptyList()
        val threeLayer =
            if (upper.offerThreeLayer) {
                upper.selectedMids.flatMap { mid -> upper.selectedOuters.map { outer -> listOf(fullBody, mid, outer) } }
            } else {
                emptyList()
            }
        standalone + twoLayer + threeLayer
    }
}
