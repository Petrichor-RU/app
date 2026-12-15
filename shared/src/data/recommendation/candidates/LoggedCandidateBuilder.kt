package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.recommendation.RecommendationEngine
import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.recommendation.scoring.Scoring
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone

/**
 * Turns logged journal entries into [OutfitCandidate]s, skipping entries currently in laundry
 * or containing archived pieces, and substituting dirty pieces with the highest-scoring clean
 * same-zone (and role/weather-aware) replacements from the wardrobe pool.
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
                entry.photoPath?.let { OutfitCandidate(entryWithPieces, emptyList(), it) }
            }

            else -> {
                resolvePieces(context, entryWithPieces)
                    ?.takeIf { it.isNotEmpty() || entry.photoPath != null }
                    ?.let { OutfitCandidate(entryWithPieces, it, entry.photoPath) }
            }
        }
    }

    /**
     * Resolves a logged entry's pieces against the clean pool; returns null when the outfit
     * cannot be worn (an archived piece or an essential zone in laundry with no clean replacement).
     * All clean pieces from the original outfit are reserved before dirty pieces evaluate the
     * top-K clean same-zone replacements using [Scoring.scoreCandidate].
     */
    private fun resolvePieces(
        context: RecommendationScoringContext,
        entryWithPieces: OutfitEntryWithPieces,
    ): List<ClothingPiece>? {
        val originalPieces = entryWithPieces.pieces
        if (originalPieces.any { it.archived }) return null

        val [dirtyPieces, cleanPieces] = originalPieces.partition { it.laundryUntilEpochMs > context.input.nowEpochMs }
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
        val pieceType = GarmentEligibility.typeOf(piece, context.typeById)
        val zones = pieceType?.supertype?.coveredZones.orEmpty()
        val usedIds = alreadyResolved.mapTo(mutableSetOf()) { it.id }
        val sameZone =
            if (zones.isEmpty()) {
                emptyList()
            } else {
                context.pool.filter { candidate ->
                    candidate.id !in usedIds &&
                        GarmentEligibility
                            .typeOf(candidate, context.typeById)
                            ?.supertype
                            ?.coveredZones
                            .orEmpty() == zones
                }
            }
        if (sameZone.isEmpty()) return null

        val filteredPool = filterPreferredReplacements(piece, pieceType?.supertype?.groupZone, sameZone, context)
        val originalWarmth = context.model.effectiveWarmth(piece, pieceType)
        val topK =
            filteredPool
                .sortedBy { candidate ->
                    GarmentEligibility.targetRankKey(candidate, context.typeById, context.model, originalWarmth)
                }.take(LAUNDRY_REPLACEMENT_TOP_K)

        return topK.maxByOrNull { replacement ->
            val trialPieces = alreadyResolved + replacement
            val trialCandidate = OutfitCandidate(entryWithPieces, trialPieces, entryWithPieces.entry.photoPath)
            Scoring.scoreCandidate(context, trialCandidate)
        }
    }

    private fun filterPreferredReplacements(
        originalPiece: ClothingPiece,
        groupZone: CoverageZone?,
        sameZone: List<ClothingPiece>,
        context: RecommendationScoringContext,
    ): List<ClothingPiece> {
        val tempC = context.input.tempC ?: return sameZone
        val isRainy = context.input.isRainy
        val preferred =
            if (groupZone == CoverageZone.UPPER) {
                val targetRole = GarmentEligibility.upperRole(originalPiece, context.typeById)
                sameZone.filter { GarmentEligibility.upperRole(it, context.typeById) == targetRole }
            } else {
                sameZone.filter { candidate ->
                    val type = GarmentEligibility.typeOf(candidate, context.typeById)
                    type != null && isReplacementWeatherEligible(type, groupZone, tempC, isRainy)
                }
            }
        return preferred.ifEmpty { sameZone }
    }

    private fun isReplacementWeatherEligible(
        type: ClothingTypeWithSupertype,
        groupZone: CoverageZone?,
        tempC: Double,
        isRainy: Boolean,
    ): Boolean {
        val wetOk = groupZone != CoverageZone.FEET || isRainy || !type.suitableWhenWet
        val boundsOk =
            (groupZone == CoverageZone.FEET && isRainy && type.suitableWhenWet) ||
                GarmentEligibility.isWithinTempBounds(type, tempC, isRainy)
        return wetOk && boundsOk
    }

    private fun isEssentialZone(
        piece: ClothingPiece,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): Boolean {
        val zones =
            GarmentEligibility
                .typeOf(piece, typeById)
                ?.supertype
                ?.coveredZones
                .orEmpty()
        return CoverageZone.UPPER in zones || CoverageZone.LOWER in zones
    }
}
