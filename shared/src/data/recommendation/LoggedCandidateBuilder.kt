package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.recommendation.WarmthEncoding.warmth
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import kotlin.math.abs

/**
 * Turns logged journal entries into [OutfitCandidate]s, skipping entries currently in laundry
 * or containing archived pieces, and substituting dirty pieces with the highest-scoring clean
 * same-zone replacements from the wardrobe pool.
 */
internal object LoggedCandidateBuilder {
    private const val LAUNDRY_REPLACEMENT_TOP_K = 5

    fun build(context: RecommendationScoringContext): List<OutfitCandidate> =
        context.input.entries
            .sortedWith(
                compareByDescending<OutfitEntryWithPieces> { it.entry.wornOnDate }
                    .thenByDescending { it.entry.createdAtEpochMs },
            ).asSequence()
            .mapNotNull { entryWithPieces -> candidateFor(context, entryWithPieces) }
            .take(RecommendationEngine.MAX_LOGGED_CANDIDATES)
            .toList()

    private fun candidateFor(
        context: RecommendationScoringContext,
        entryWithPieces: OutfitEntryWithPieces,
    ): OutfitCandidate? {
        val entry = entryWithPieces.entry
        return when {
            entry.laundryUntilEpochMs > context.input.nowEpochMs -> {
                null
            }

            entryWithPieces.pieces.isEmpty() -> {
                OutfitCandidate(entryWithPieces, emptyList(), entry.photoPath, null)
            }

            else -> {
                resolvePieces(context, entryWithPieces)
                    ?.let { OutfitCandidate(entryWithPieces, it, entry.photoPath, null) }
            }
        }
    }

    /**
     * Resolves a logged entry's pieces against the clean pool; returns null when the outfit
     * cannot be worn (an archived piece or an essential zone in laundry with no clean replacement).
     * All clean pieces from the original outfit are reserved before dirty pieces evaluate the
     * top-K clean same-zone replacements using the active scorer.
     */
    private fun resolvePieces(
        context: RecommendationScoringContext,
        entryWithPieces: OutfitEntryWithPieces,
    ): List<ClothingPiece>? {
        val originalPieces = entryWithPieces.pieces
        if (originalPieces.any { it.archived }) return null

        val (dirtyPieces, cleanPieces) = originalPieces.partition { it.laundryUntilEpochMs > context.input.nowEpochMs }
        val resolved = cleanPieces.distinctBy { it.id }.toMutableList()
        var skip = false

        for (piece in dirtyPieces) {
            val replacement = bestScoredReplacement(piece, resolved, context, entryWithPieces)
            when {
                replacement == null && isEssentialZone(piece, context.typeById) -> skip = true
                replacement != null -> resolved += replacement
            }
            if (skip) break
        }
        return if (skip) null else resolved
    }

    private fun bestScoredReplacement(
        piece: ClothingPiece,
        alreadyResolved: List<ClothingPiece>,
        context: RecommendationScoringContext,
        entryWithPieces: OutfitEntryWithPieces,
    ): ClothingPiece? {
        val zones =
            context.typeById[piece.typeId]
                ?.supertype
                ?.coveredZones
                .orEmpty()
        val originalWarmth = warmth(piece, context.typeById[piece.typeId])
        val usedIds = alreadyResolved.mapTo(mutableSetOf()) { it.id }
        val topK =
            if (zones.isEmpty()) {
                emptyList()
            } else {
                context.pool
                    .filter { candidate ->
                        candidate.id !in usedIds &&
                            context.typeById[candidate.typeId]
                                ?.supertype
                                ?.coveredZones
                                .orEmpty() == zones
                    }.sortedBy { candidate ->
                        abs(warmth(candidate, context.typeById[candidate.typeId]) - originalWarmth) -
                            AFFINITY_TIE_SCALE * context.model.pieceAffinity(candidate)
                    }.take(LAUNDRY_REPLACEMENT_TOP_K)
            }
        return topK.maxByOrNull { replacement ->
            val trialPieces = alreadyResolved + replacement
            val trialCandidate = OutfitCandidate(entryWithPieces, trialPieces, entryWithPieces.entry.photoPath, null)
            Scoring.scoreCandidate(context, trialCandidate)
        }
    }

    private fun isEssentialZone(
        piece: ClothingPiece,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): Boolean {
        val zones = typeById[piece.typeId]?.supertype?.coveredZones.orEmpty()
        return CoverageZone.UPPER in zones || CoverageZone.LOWER in zones
    }
}
