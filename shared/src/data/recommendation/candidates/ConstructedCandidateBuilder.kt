package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.recommendation.RecommendationEngine
import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.recommendation.scoring.Scoring
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.CoverageZone

/**
 * Builds constructed outfit candidates by selecting each region independently:
 * - Upper stacks and lowers are chosen and ranked strictly on their own region scores.
 * - Full-body stacks are scored on both their upper and lower halves separately.
 * - Footwear, headwear, and accessories follow their own weather and habit rules and never
 *   compensate for upper/lower warmth.
 */
internal object ConstructedCandidateBuilder {
    fun build(
        context: RecommendationScoringContext,
        pool: List<ClothingPiece>,
    ): List<OutfitCandidate> {
        val tempC = context.input.tempC
        if (tempC == null || pool.isEmpty()) return emptyList()

        val byZone = GarmentEligibility.groupByZone(pool, context.typeById)
        val upper = selectUpper(byZone[CoverageZone.UPPER].orEmpty(), context, tempC)
        val lowers = selectLowers(byZone[CoverageZone.LOWER].orEmpty(), context, tempC)
        val fullBodies = selectFullBody(byZone[CoverageZone.FULL_BODY].orEmpty(), upper, context, tempC)

        val splitBodies =
            if (lowers.isEmpty()) {
                emptyList()
            } else {
                upper.stacks.flatMap { upperStack -> lowers.map { lower -> upperStack + lower } }
            }
        val bodyOptions =
            (splitBodies + fullBodies).sortedByDescending { pieces ->
                val [u, l] = Scoring.scoreBodyRegions(pieces, context, tempC)
                u + l + Scoring.cappedAffinity(pieces, context.model)
            }
        return if (bodyOptions.isEmpty()) {
            emptyList()
        } else {
            val headOptions = selectHeadwear(byZone[CoverageZone.HEAD].orEmpty(), context, tempC)
            val feetOptions = selectFootwear(byZone[CoverageZone.FEET].orEmpty(), context, tempC)
            val accessoryBundle = selectAccessories(byZone[CoverageZone.ACCESSORIES].orEmpty(), context, tempC)

            combineOptions(bodyOptions, headOptions, feetOptions, accessoryBundle)
                .take(RecommendationEngine.MAX_CONSTRUCTED_CANDIDATES)
                .map { pieces -> OutfitCandidate(loggedEntry = null, pieces = pieces, selfiePath = null) }
                .toList()
        }
    }

    private fun combineOptions(
        bodyOptions: List<List<ClothingPiece>>,
        headOptions: List<List<ClothingPiece>>,
        feetOptions: List<List<ClothingPiece>>,
        accessoryBundle: List<ClothingPiece>,
    ): Sequence<List<ClothingPiece>> =
        sequence {
            val bestHead = headOptions.first()
            val bestFeet = feetOptions.first()
            for (body in bodyOptions) {
                yield(bestHead + body + bestFeet + accessoryBundle)
            }
            for (body in bodyOptions) {
                for (hIdx in headOptions.indices) {
                    val head = headOptions[hIdx]
                    for (fIdx in feetOptions.indices) {
                        if (hIdx == 0 && fIdx == 0) continue
                        yield(head + body + feetOptions[fIdx] + accessoryBundle)
                    }
                }
            }
        }
}

/** Shared target-proximity ranking helper used by body-region selectors. */
internal fun rankByTarget(
    pieces: List<ClothingPiece>,
    context: RecommendationScoringContext,
    targetWarmth: Double,
    limit: Int,
): List<ClothingPiece> =
    pieces
        .sortedBy { GarmentEligibility.targetRankKey(it, context.typeById, context.model, targetWarmth) }
        .take(limit)

/** Output of [selectUpper]: ranked upper stacks plus mid/outer layers reused by [selectFullBody]. */
internal data class UpperSelection(
    val stacks: List<List<ClothingPiece>>,
    val selectedMids: List<ClothingPiece>,
    val selectedOuters: List<ClothingPiece>,
    val offerLayered: Boolean,
    val offerThreeLayer: Boolean,
)
