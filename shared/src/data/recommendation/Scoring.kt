package nl.petrichor.app.data.recommendation

import kotlin.math.abs
import kotlin.math.min

/**
 * Unified candidate scoring:
 * - Whenever forecast temperature exists (`tempC != null`), complete garment candidates
 *   (`candidate.pieces.isNotEmpty() && candidate.generalSuggestion == null`) are scored via
 *   [ComfortModel.predict]'s `combinedScore` using the on-the-fly [FittedComfortModel] (which
 *   falls back cleanly to [ComfortPrior] at zero surveys), without subtracting
 *   [temperaturePenalty] to avoid double-penalisation.
 * - Selfie-only logged candidates (empty piece list) compete using their past survey feeling
 *   score (default `3.0`) minus [temperaturePenalty].
 * - Missing-weather runs (`tempC == null`) and suggestion-bearing fallback candidates (including
 *   partial-wardrobe fallbacks) rank via [fallbackRank] so logged outfits appear above textual
 *   advice.
 */
internal object Scoring {
    private const val DEFAULT_IDEAL_WARMTH = 1.05
    private const val DEFAULT_SELFIE_HISTORY_SCORE = 3.0
    private const val VIRTUAL_PIECE_PENALTY = 0.02
    private const val IDEAL_SCAN_POINTS = 25

    fun evaluateCandidate(
        context: RecommendationScoringContext,
        candidate: OutfitCandidate,
    ): EvaluatedCandidate {
        val input = context.input
        val tempC = input.tempC
        return when {
            tempC == null || candidate.generalSuggestion != null -> {
                EvaluatedCandidate(
                    candidate = candidate,
                    score = fallbackRank(candidate),
                    comfort = null,
                )
            }

            candidate.pieces.isNotEmpty() -> {
                val comfort = ComfortModel.predict(context.model, tempC, input.isRainy, candidate.pieces, context.typeById)
                val virtualPenalty =
                    if (context.pool.isEmpty()) 0.0 else VIRTUAL_PIECE_PENALTY * candidate.pieces.count { it.isDefaultPiece }
                EvaluatedCandidate(
                    candidate = candidate,
                    score = comfort.combinedScore - virtualPenalty,
                    comfort = comfort,
                )
            }

            candidate.loggedEntry != null -> {
                EvaluatedCandidate(
                    candidate = candidate,
                    score = selfieHistoryScore(candidate) - temperaturePenalty(candidate, tempC),
                    comfort = null,
                )
            }

            else -> {
                EvaluatedCandidate(
                    candidate = candidate,
                    score = fallbackRank(candidate),
                    comfort = null,
                )
            }
        }
    }

    fun scoreCandidate(
        context: RecommendationScoringContext,
        candidate: OutfitCandidate,
    ): Double = evaluateCandidate(context, candidate).score

    /** Missing-weather / suggestion-bearing fallback ranking: logged outfits rank above textual advice. */
    fun fallbackRank(candidate: OutfitCandidate): Double =
        when {
            candidate.loggedEntry != null -> 2.0
            candidate.generalSuggestion != null -> 1.0
            else -> 0.0
        }

    private fun selfieHistoryScore(candidate: OutfitCandidate): Double =
        candidate.loggedEntry
            ?.entry
            ?.surveyFeelingScore
            ?.toDouble()
            ?.coerceIn(ComfortModel.RATING_MIN, ComfortModel.RATING_MAX)
            ?: DEFAULT_SELFIE_HISTORY_SCORE

    /**
     * Computes target total warmth (upper + lower) once per recommendation run via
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
     * baseline `thermalSensation` crosses `0.0`, evaluating only the 10 core feature weights.
     */
    fun modelIdealWarmth(
        model: FittedComfortModel,
        tempC: Double,
        isRainy: Boolean,
    ): Double {
        val minW = DefaultComfortPrior.MIN_IDEAL_WARMTH
        val maxW = DefaultComfortPrior.MAX_IDEAL_WARMTH
        val step = (maxW - minW) / (IDEAL_SCAN_POINTS - 1)
        val coreThermalWeights = model.thermalWeights.copyOf(FeatureExtractor.CORE_FEATURE_COUNT)

        var bestWarmth = minW
        var bestAbsSensation = Double.POSITIVE_INFINITY
        var prevWarmth = minW
        var prevSensation = Double.NaN

        for (i in 0 until IDEAL_SCAN_POINTS) {
            val w = minW + i * step
            // Adjust upper layers first while keeping a representative lower garment.
            val lower = min(model.scaler.warmthLowerMean, w / 2.0)
            val raw =
                RawOutfitSignals(
                    tempC = tempC,
                    isRainy = isRainy,
                    warmthUpper = w - lower,
                    warmthLower = lower,
                    warmthHeadAndFeet = model.scaler.warmthHeadAndFeetMean,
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
}
