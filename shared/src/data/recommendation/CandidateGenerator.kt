package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.recommendation.WarmthEncoding.zoneWarmth
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone

/**
 * Coordinates candidate generation from two independent pools before ranking:
 * - [LoggedCandidateBuilder]: previously worn journal outfits (with score-driven same-zone
 *   laundry replacements).
 * - [ConstructedCandidateBuilder]: warmth-matched, preference-aware per-zone combinations with
 *   3-role upper layering (`BASE`, `MID`, `OUTER`), weather-bounded footwear selection, and
 *   cold-weather accessory bundles.
 *
 * Split outfits and full-body outfits remain mutually exclusive, and logged and constructed
 * candidates keep separate budgets (`MAX_LOGGED_CANDIDATES` / `MAX_CONSTRUCTED_CANDIDATES`).
 */
internal object CandidateGenerator {
    fun generate(
        context: RecommendationScoringContext,
        augmentPool: (
            List<ClothingPiece>,
            Map<Long, ClothingTypeWithSupertype>,
        ) -> Pair<List<ClothingPiece>, Map<Long, ClothingTypeWithSupertype>> =
            { pool, types -> pool to types },
    ): List<OutfitCandidate> {
        val logged = LoggedCandidateBuilder.build(context)
        val (constructedPool, constructedTypes) = augmentPool(context.pool, context.typeById)
        val constructed = ConstructedCandidateBuilder.build(context, constructedPool, constructedTypes)
        return logged + constructed
    }
}

/** Total warmth of a piece set (upper + lower zones), used for candidate sorting. */
internal fun outfitWarmth(
    pieces: List<ClothingPiece>,
    typeById: Map<Long, ClothingTypeWithSupertype>,
): Double = zoneWarmth(pieces, typeById, CoverageZone.UPPER) + zoneWarmth(pieces, typeById, CoverageZone.LOWER)
