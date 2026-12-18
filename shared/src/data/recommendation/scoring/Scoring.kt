package nl.petrichor.app.data.recommendation.scoring

import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.recommendation.candidates.GarmentEligibility
import nl.petrichor.app.data.recommendation.candidates.UpperRole
import nl.petrichor.app.data.recommendation.model.ComfortModel
import nl.petrichor.app.data.recommendation.model.FittedComfortModel
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.CoverageZone
import kotlin.math.abs
import kotlin.math.exp

/**
 * Region-independent candidate scorer:
 * - Upper and lower regions are scored independently and capped at `0.0` (`0.0` = ideal,
 *   mismatch `< 0.0`) so neither region can generate a surplus to hide bad warmth in the other.
 * - Full-body garments are evaluated on both their upper half and lower half separately.
 * - Footwear, headwear, and accessories are selected on their own weather and habit rules and
 *   never add to or compensate for torso warmth.
 * - [ComfortModel] provides personalised warmth targets via [WarmthTargets.idealWarmth]
 *   ("I run cold/warm"), per-piece calibrated warmth via [FittedComfortModel.effectiveWarmth],
 *   and a small, capped within-region [FittedComfortModel.pieceAffinity] tie-breaker.
 * - Selfie-only logged candidates compete on the same 1–5 scale via past survey score minus
 *   [temperaturePenalty]; missing-weather runs rank logged outfits ahead of non-logged entries.
 */
internal object Scoring {
    private const val DEFAULT_SELFIE_HISTORY_SCORE = 3.0

    private const val MAX_OUTFIT_SCORE = 5.0
    private const val REGION_PENALTY_SCALE = 2.0
    private const val WORST_REGION_WEIGHT = 0.25
    private const val THERMAL_COMFORT_SIGMA = 0.35
    private const val STRUCTURAL_VIOLATION_PENALTY = -0.50
    private const val RAIN_NO_OUTER_PENALTY = -0.25
    private const val COOL_RAIN_EXPOSED_LOWER_PENALTY = -0.15
    private const val BOUND_PENALTY_PER_DEGREE = 0.05
    private const val AFFINITY_WEIGHT = 0.12
    private const val MAX_AFFINITY_BONUS = 0.12

    fun evaluateCandidate(
        context: RecommendationScoringContext,
        candidate: OutfitCandidate,
    ): EvaluatedCandidate {
        val tempC = context.input.tempC
        return when {
            tempC == null -> {
                EvaluatedCandidate(
                    candidate = candidate,
                    score = fallbackRank(candidate),
                    thermalComfort = null,
                )
            }

            candidate.pieces.isNotEmpty() -> {
                val [upperScore, lowerScore] = scoreBodyRegions(candidate.pieces, context, tempC)
                val bodyPenalty = upperScore + lowerScore + WORST_REGION_WEIGHT * minOf(upperScore, lowerScore)
                val affinity = cappedAffinity(candidate.pieces, context.model)
                val worstRegion = minOf(upperScore, lowerScore)
                val thermalComfort = exp(-(worstRegion * worstRegion) / (2.0 * THERMAL_COMFORT_SIGMA * THERMAL_COMFORT_SIGMA))
                EvaluatedCandidate(
                    candidate = candidate,
                    score = MAX_OUTFIT_SCORE + REGION_PENALTY_SCALE * bodyPenalty + affinity,
                    thermalComfort = thermalComfort,
                )
            }

            candidate.loggedEntry != null -> {
                EvaluatedCandidate(
                    candidate = candidate,
                    score = selfieHistoryScore(candidate) - temperaturePenalty(candidate, tempC),
                    thermalComfort = null,
                )
            }

            else -> {
                EvaluatedCandidate(
                    candidate = candidate,
                    score = 0.0,
                    thermalComfort = null,
                )
            }
        }
    }

    fun scoreCandidate(
        context: RecommendationScoringContext,
        candidate: OutfitCandidate,
    ): Double = evaluateCandidate(context, candidate).score

    /** Scores the upper and lower regions of [pieces] independently, each capped at `0.0`. */
    fun scoreBodyRegions(
        pieces: List<ClothingPiece>,
        context: RecommendationScoringContext,
        tempC: Double,
    ): Pair<Double, Double> {
        val byZone = GarmentEligibility.groupByZone(pieces, context.typeById)
        val upperPieces = byZone[CoverageZone.UPPER].orEmpty()
        val lowerPieces = byZone[CoverageZone.LOWER].orEmpty()
        val fullBodyPieces = byZone[CoverageZone.FULL_BODY].orEmpty()
        val isRainy = context.input.isRainy
        return if (fullBodyPieces.isNotEmpty()) {
            val upper =
                scoreUpper(
                    upperPieces = upperPieces,
                    allWarmthPieces = fullBodyPieces + upperPieces,
                    hasFullBodyBase = true,
                    context = context,
                    tempC = tempC,
                )
            val lower = scoreLower(fullBodyPieces, context, tempC, isRainy)
            upper to lower
        } else {
            val upper =
                scoreUpper(
                    upperPieces = upperPieces,
                    allWarmthPieces = upperPieces,
                    hasFullBodyBase = false,
                    context = context,
                    tempC = tempC,
                )
            val lower = scoreLower(lowerPieces, context, tempC, isRainy)
            upper to lower
        }
    }

    /** Upper-body region score in `(-∞, 0.0]` judged strictly on upper warmth, layering, rain protection, and bounds. */
    fun scoreUpper(
        upperPieces: List<ClothingPiece>,
        allWarmthPieces: List<ClothingPiece>,
        hasFullBodyBase: Boolean,
        context: RecommendationScoringContext,
        tempC: Double,
    ): Double {
        val typeById = context.typeById
        val isRainy = context.input.isRainy
        val upperWarmth = WarmthEncoding.zoneWarmth(allWarmthPieces, typeById, CoverageZone.UPPER, context.model)
        val warmthPenalty = -abs(upperWarmth - context.targets.upper)

        val roles = upperPieces.map { GarmentEligibility.upperRole(it, typeById) }
        val hasBaseOrClosedMid = hasFullBodyBase || UpperRole.BASE in roles || UpperRole.CLOSED_MID in roles
        val hasOpenMidOrOuter = UpperRole.OPEN_MID in roles || UpperRole.OUTER in roles
        val structuralPenalty = if (hasOpenMidOrOuter && !hasBaseOrClosedMid) STRUCTURAL_VIOLATION_PENALTY else 0.0

        val hasWetOuter =
            upperPieces.any { piece ->
                GarmentEligibility.upperRole(piece, typeById) == UpperRole.OUTER &&
                    GarmentEligibility.typeOf(piece, typeById)?.suitableWhenWet == true
            }
        val rainPenalty =
            if (isRainy && tempC < GarmentEligibility.RAINY_OUTER_MAX_TEMP_C && !hasWetOuter) {
                RAIN_NO_OUTER_PENALTY
            } else {
                0.0
            }

        val layered = hasFullBodyBase || upperPieces.size > 1
        val violationSum =
            upperPieces.sumOf { piece ->
                val type = GarmentEligibility.typeOf(piece, typeById)
                if (type == null) {
                    0.0
                } else {
                    val role = GarmentEligibility.upperRole(piece, typeById)
                    GarmentEligibility.tempBoundViolationC(
                        type = type,
                        tempC = tempC,
                        isRainy = isRainy,
                        ignoreMin = role == UpperRole.BASE && layered,
                        role = role,
                    )
                }
            }
        return warmthPenalty + structuralPenalty + rainPenalty - BOUND_PENALTY_PER_DEGREE * violationSum
    }

    /** Lower-body region score in `(-∞, 0.0]` judged strictly on lower warmth, cool-rain exposure, and bounds. */
    fun scoreLower(
        lowerPieces: List<ClothingPiece>,
        context: RecommendationScoringContext,
        tempC: Double,
        isRainy: Boolean = context.input.isRainy,
    ): Double {
        val typeById = context.typeById
        val lowerWarmth = WarmthEncoding.zoneWarmth(lowerPieces, typeById, CoverageZone.LOWER, context.model)
        val warmthPenalty = -abs(lowerWarmth - context.targets.lower)
        val exposedInCoolRain =
            isRainy &&
                tempC < GarmentEligibility.RAINY_OUTER_MAX_TEMP_C &&
                lowerPieces.any { GarmentEligibility.typeOf(it, typeById)?.minOfferTempC != null }
        val rainPenalty = if (exposedInCoolRain) COOL_RAIN_EXPOSED_LOWER_PENALTY else 0.0
        val violationSum =
            lowerPieces.sumOf { piece ->
                GarmentEligibility
                    .typeOf(piece, typeById)
                    ?.let { GarmentEligibility.tempBoundViolationC(it, tempC, isRainy) }
                    ?: 0.0
            }
        return warmthPenalty + rainPenalty - BOUND_PENALTY_PER_DEGREE * violationSum
    }

    /** Gentle, strictly capped personal preference tie-breaker across [pieces]. */
    fun cappedAffinity(
        pieces: List<ClothingPiece>,
        model: FittedComfortModel,
    ): Double =
        if (pieces.isEmpty()) {
            0.0
        } else {
            (AFFINITY_WEIGHT * pieces.sumOf(model::pieceAffinity) / pieces.size).coerceIn(-MAX_AFFINITY_BONUS, MAX_AFFINITY_BONUS)
        }

    /** Missing-weather fallback ranking: logged outfits rank above non-logged entries. */
    private fun fallbackRank(candidate: OutfitCandidate): Double = if (candidate.loggedEntry != null) 2.0 else 0.0

    private fun selfieHistoryScore(candidate: OutfitCandidate): Double =
        candidate.loggedEntry
            ?.entry
            ?.surveyFeelingScore
            ?.toDouble()
            ?.coerceIn(ComfortModel.RATING_MIN, ComfortModel.RATING_MAX)
            ?: DEFAULT_SELFIE_HISTORY_SCORE
}
