package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.recommendation.scoring.Scoring
import nl.petrichor.app.data.wardrobe.ClothingPiece

private const val TOP_K_LOWER = 3

/** Selects and ranks lower-body pieces for [tempC] strictly on lower-region score and affinity. */
internal fun selectLowers(
    lowerPool: List<ClothingPiece>,
    context: RecommendationScoringContext,
    tempC: Double,
): List<ClothingPiece> {
    if (lowerPool.isEmpty()) return emptyList()
    val isRainy = context.input.isRainy
    val lowerTarget = context.targets.lower
    val inBounds =
        lowerPool.filter { piece ->
            GarmentEligibility
                .typeOf(piece, context.typeById)
                ?.let { GarmentEligibility.isWithinTempBounds(it, tempC, isRainy) } == true
        }
    val eligible =
        if (inBounds.isNotEmpty()) {
            rankByTarget(inBounds, context, lowerTarget, TOP_K_LOWER)
        } else {
            lowerPool
                .sortedWith(
                    compareBy<ClothingPiece> { piece ->
                        GarmentEligibility
                            .typeOf(piece, context.typeById)
                            ?.let { GarmentEligibility.tempBoundViolationC(it, tempC, isRainy) }
                            ?: 0.0
                    }.thenBy { piece ->
                        GarmentEligibility.targetRankKey(piece, context.typeById, context.model, lowerTarget)
                    },
                ).take(TOP_K_LOWER)
        }
    return eligible.sortedByDescending { piece ->
        Scoring.scoreLower(listOf(piece), context, tempC, isRainy) + Scoring.cappedAffinity(listOf(piece), context.model)
    }
}
