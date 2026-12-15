package nl.petrichor.app.data.recommendation.scoring

import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.recommendation.candidates.GarmentEligibility
import nl.petrichor.app.data.recommendation.candidates.UpperRole
import nl.petrichor.app.data.recommendation.model.ComfortModel
import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.model.FittedComfortModel
import nl.petrichor.app.data.recommendation.model.LinearAlgebra
import nl.petrichor.app.data.recommendation.model.RawOutfitSignals
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.CoverageZone
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/** Independent per-region warmth targets derived from [Scoring.idealWarmth]. */
internal data class RegionTargets(
    val upper: Double,
    val lower: Double,
) {
    companion object {
        private const val MIN_TARGET = 0.10
        private const val MAX_LOWER_TARGET = 0.55
        private const val LOWER_MEAN_CAP_SCALE = 1.25
        private const val LOWER_IDEAL_SHARE = 0.35

        fun forModel(
            model: FittedComfortModel,
            idealWarmth: Double,
        ): RegionTargets {
            val lower =
                minOf(
                    model.scaler.warmthLowerMean * LOWER_MEAN_CAP_SCALE,
                    idealWarmth * LOWER_IDEAL_SHARE,
                ).coerceIn(MIN_TARGET, MAX_LOWER_TARGET)
            val upper = (idealWarmth - lower).coerceAtLeast(MIN_TARGET)
            return RegionTargets(upper = upper, lower = lower)
        }
    }
}

/**
 * Region-independent candidate scorer:
 * - Upper and lower regions are scored independently and capped at `0.0` (`0.0` = ideal,
 *   mismatch `< 0.0`) so neither region can generate a surplus to hide bad warmth in the other.
 * - Full-body garments are evaluated on both their upper half and lower half separately.
 * - Footwear, headwear, and accessories are selected on their own weather and habit rules and
 *   never add to or compensate for torso warmth.
 * - [ComfortModel] provides personalised warmth targets via [idealWarmth] ("I run cold/warm"),
 *   per-piece calibrated warmth via [FittedComfortModel.effectiveWarmth], and a small, capped
 *   within-region [FittedComfortModel.pieceAffinity] tie-breaker.
 * - Selfie-only logged candidates compete on the same 1–5 scale via past survey score minus
 *   [temperaturePenalty]; missing-weather runs rank logged outfits ahead of non-logged entries.
 */
internal object Scoring {
    const val MIN_IDEAL_WARMTH = 0.20
    const val MAX_IDEAL_WARMTH = 2.60
    private const val DEFAULT_IDEAL_WARMTH = 1.05
    private const val DEFAULT_SELFIE_HISTORY_SCORE = 3.0
    private const val IDEAL_SCAN_POINTS = 25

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
                val (upperScore, lowerScore) = scoreBodyRegions(candidate.pieces, context, tempC)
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

    /**
     * Computes personalised target total warmth (upper + lower) once per recommendation run via
     * [modelIdealWarmth] when [tempC] is known, or [DEFAULT_IDEAL_WARMTH] when forecast
     * temperature is unavailable.
     */
    fun idealWarmth(
        model: FittedComfortModel,
        tempC: Double?,
        isRainy: Boolean,
    ): Double = if (tempC == null) DEFAULT_IDEAL_WARMTH else modelIdealWarmth(model, tempC, isRainy)

    /**
     * Scans [IDEAL_SCAN_POINTS] warmth points across `[0.20, 2.60]` to find where the model's
     * baseline `thermalSensation` crosses `0.0`, evaluating only the core feature weights.
     */
    fun modelIdealWarmth(
        model: FittedComfortModel,
        tempC: Double,
        isRainy: Boolean,
    ): Double {
        val minW = MIN_IDEAL_WARMTH
        val maxW = MAX_IDEAL_WARMTH
        val step = (maxW - minW) / (IDEAL_SCAN_POINTS - 1)
        val coreThermalWeights = model.thermalWeights.copyOf(FeatureExtractor.CORE_FEATURE_COUNT)

        var bestWarmth = minW
        var bestAbsSensation = Double.POSITIVE_INFINITY
        var prevWarmth = minW
        var prevSensation = Double.NaN

        for (i in 0 until IDEAL_SCAN_POINTS) {
            val w = minW + i * step
            val lower = min(model.scaler.warmthLowerMean, w / 2.0)
            val raw =
                RawOutfitSignals(
                    tempC = tempC,
                    isRainy = isRainy,
                    warmthUpper = w - lower,
                    warmthLower = lower,
                    warmthHead = model.scaler.warmthHeadMean,
                    warmthFeet = model.scaler.warmthFeetMean,
                    warmthAccessories = model.scaler.warmthAccessoriesMean,
                    layerCountUpper = model.scaler.layerCountUpperMean,
                )
            val coreFeatures = FeatureExtractor.buildCoreFeatures(raw, model.scaler)
            val sensation = LinearAlgebra.dot(coreFeatures, coreThermalWeights)
            if (i == 0 && sensation >= 0.0) return minW
            if (abs(sensation) < bestAbsSensation) {
                bestAbsSensation = abs(sensation)
                bestWarmth = w
            }
            if (prevSensation <= 0.0 && sensation >= 0.0) {
                val denom = sensation - prevSensation
                bestWarmth =
                    if (denom != 0.0) {
                        prevWarmth + (-prevSensation / denom) * (w - prevWarmth)
                    } else {
                        w
                    }
                break
            }
            prevWarmth = w
            prevSensation = sensation
        }
        return bestWarmth.coerceIn(minW, maxW)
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
