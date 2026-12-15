package nl.petrichor.app.data.recommendation.scoring

import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.recommendation.RecommendationEngine
import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.recommendation.candidates.GarmentEligibility
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.isDefaultPiece

internal data class EvaluatedCandidate(
    val candidate: OutfitCandidate,
    val score: Double,
    val thermalComfort: Double?,
)

private sealed interface CandidateDedupKey {
    data class PieceSet(
        val sortedPieceIds: List<Long>,
    ) : CandidateDedupKey

    data class SelfieOnly(
        val entryId: Long,
    ) : CandidateDedupKey

    data object Empty : CandidateDedupKey
}

/**
 * Deterministic top-3 slate selector:
 * 1. Sorts descending by score with stable tie-breaking in favour of logged outfits, higher past
 *    survey score, newer wear date, and newer creation timestamp.
 * 2. Deduplicates piece-based candidates by sorted piece IDs and selfie-only entries by entry ID.
 * 3. Enforces core-body diversity (`UPPER`, `LOWER`, `FULL_BODY`) across Slots 1–3 so swapping
 *    only headwear or footwear does not occupy multiple slots.
 * 4. Applies a small deterministic novelty bonus ([SLOT3_NOVELTY_BONUS]) in Slot 3 for thermally
 *    safe outfits containing at least one clean garment not yet logged in the journal.
 */
internal object SlateSelector {
    const val SLOT3_MAX_SCORE_GAP = 0.75
    const val SLOT3_MIN_THERMAL_COMFORT = 0.40
    const val SLOT3_NOVELTY_BONUS = 0.20

    private val evaluatedRankOrder: Comparator<EvaluatedCandidate> =
        compareByDescending<EvaluatedCandidate> { it.score }
            .thenBy { it.candidate.loggedEntry == null }
            .thenByDescending { candidate ->
                val entry = candidate.candidate.loggedEntry?.entry
                entry?.surveyFeelingScore ?: Int.MIN_VALUE
            }.thenByDescending { candidate ->
                val entry = candidate.candidate.loggedEntry?.entry
                entry?.wornOnDate
            }.thenByDescending { candidate ->
                val entry = candidate.candidate.loggedEntry?.entry
                entry?.createdAtEpochMs ?: Long.MIN_VALUE
            }

    fun select(
        context: RecommendationScoringContext,
        evaluated: List<EvaluatedCandidate>,
    ): List<OutfitCandidate> {
        val dedupedSorted =
            evaluated
                .sortedWith(evaluatedRankOrder)
                .distinctBy { dedupKey(it.candidate) }
        if (dedupedSorted.size <= 1) return dedupedSorted.map { it.candidate }

        val typeById = context.typeById
        val slot1 = dedupedSorted.first()
        val selected = mutableListOf(slot1)
        val usedCores = mutableSetOf<List<Long>>()
        coreBodyKey(slot1.candidate, typeById)?.let { usedCores += it }

        val remainingAfterSlot1 = dedupedSorted.drop(1)
        val slot2 =
            remainingAfterSlot1.firstOrNull { isDistinctCore(it, usedCores, typeById) }
                ?: remainingAfterSlot1.first()
        selected += slot2
        coreBodyKey(slot2.candidate, typeById)?.let { usedCores += it }

        val remainingAfterSlot2 = remainingAfterSlot1.filterNot { it === slot2 }
        if (remainingAfterSlot2.isNotEmpty() && selected.size < RecommendationEngine.MAX_CANDIDATES) {
            val slot3 = selectSlot3(context, slot1, remainingAfterSlot2, usedCores)
            selected += slot3
        }
        return selected.map { it.candidate }
    }

    internal fun coreBodyKey(
        candidate: OutfitCandidate,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): List<Long>? {
        val coreIds =
            candidate.pieces
                .asSequence()
                .filter { piece ->
                    val zone = GarmentEligibility.groupZoneOf(piece, typeById)
                    zone == CoverageZone.UPPER || zone == CoverageZone.LOWER || zone == CoverageZone.FULL_BODY
                }.map { it.id }
                .sorted()
                .toList()
        return coreIds.takeIf { it.isNotEmpty() }
    }

    private fun selectSlot3(
        context: RecommendationScoringContext,
        slot1: EvaluatedCandidate,
        remaining: List<EvaluatedCandidate>,
        usedCores: Set<List<Long>>,
    ): EvaluatedCandidate {
        val distinctCorePool = remaining.filter { isDistinctCore(it, usedCores, context.typeById) }
        val safePool =
            if (distinctCorePool.isEmpty() || context.input.tempC == null) {
                emptyList()
            } else {
                distinctCorePool.filter { isThermallySafeForSlot3(it, slot1.score) }
            }
        return when {
            distinctCorePool.isEmpty() -> {
                remaining.first()
            }

            safePool.isEmpty() -> {
                distinctCorePool.first()
            }

            else -> {
                val loggedPieceIds =
                    context.input.entries
                        .asSequence()
                        .flatMap { it.pieces.asSequence() }
                        .map { it.id }
                        .toHashSet()
                safePool.maxBy { eval ->
                    val bonus = if (hasNovelPiece(eval.candidate, loggedPieceIds)) SLOT3_NOVELTY_BONUS else 0.0
                    eval.score + bonus
                }
            }
        }
    }

    private fun isDistinctCore(
        eval: EvaluatedCandidate,
        usedCores: Set<List<Long>>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): Boolean {
        val key = coreBodyKey(eval.candidate, typeById)
        return key == null || key !in usedCores
    }

    private fun isThermallySafeForSlot3(
        eval: EvaluatedCandidate,
        slot1Score: Double,
    ): Boolean {
        val withinScoreGap = eval.score >= slot1Score - SLOT3_MAX_SCORE_GAP
        val thermalSafe = eval.thermalComfort == null || eval.thermalComfort >= SLOT3_MIN_THERMAL_COMFORT
        return withinScoreGap && thermalSafe
    }

    private fun hasNovelPiece(
        candidate: OutfitCandidate,
        loggedPieceIds: Set<Long>,
    ): Boolean = candidate.pieces.any { !it.isDefaultPiece && it.id !in loggedPieceIds }

    private fun dedupKey(candidate: OutfitCandidate): CandidateDedupKey =
        when {
            candidate.pieces.isNotEmpty() -> {
                CandidateDedupKey.PieceSet(candidate.pieces.map { it.id }.sorted())
            }

            candidate.loggedEntry != null -> {
                CandidateDedupKey.SelfieOnly(candidate.loggedEntry.entry.id)
            }

            else -> {
                CandidateDedupKey.Empty
            }
        }
}
