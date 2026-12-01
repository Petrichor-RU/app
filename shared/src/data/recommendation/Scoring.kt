package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingType
import kotlin.math.abs
import kotlin.math.min

/**
 * Single source of truth for candidate scoring:
 * - MODEL (and trained HEURISTIC) scores garment candidates via [ComfortModel.predict]'s
 *   `combinedScore`, without subtracting [temperaturePenalty] (avoiding double-penalisation).
 * - Untrained HEURISTIC compares actual vs learned ideal warmth and applies [temperaturePenalty].
 * - FALLBACK ranks logged outfits above the single constructed suggestion.
 * - Selfie-only candidates (empty piece list) compete using their own past survey feeling score
 *   minus [temperaturePenalty] rather than garment warmth.
 */
internal object Scoring {
    private const val RAINY_BONUS = 0.20
    private const val DEFAULT_IDEAL_WARMTH = 1.05
    private const val DEFAULT_SELFIE_HISTORY_SCORE = 3.0
    private const val IDEAL_SCAN_POINTS = 25
    private const val UPPER_WARMTH_SCAN_SHARE = 2.0 / 3.0

    fun evaluateCandidate(
        context: RecommendationScoringContext,
        candidate: OutfitCandidate,
    ): EvaluatedCandidate {
        val input = context.input
        val model = context.decodedModel
        val tempC = input.tempC
        val isSelfieOnly = candidate.pieces.isEmpty() && candidate.loggedEntry != null
        val useTrainedModel = model != null && tempC != null && !isSelfieOnly && context.mode != RecommendationMode.FALLBACK

        return if (useTrainedModel) {
            val comfort = ComfortModel.predict(model, tempC, input.isRainy, candidate.pieces, context.typeById)
            EvaluatedCandidate(
                candidate = candidate,
                score = comfort.combinedScore,
                comfort = comfort,
            )
        } else {
            val penalty = temperaturePenalty(candidate, tempC)
            val rawScore =
                when {
                    context.mode == RecommendationMode.FALLBACK -> fallbackRank(candidate)
                    isSelfieOnly -> selfieHistoryScore(candidate)
                    else -> heuristicScore(candidate, context.idealWarmth, context.typeById)
                }
            EvaluatedCandidate(
                candidate = candidate,
                score = rawScore - penalty,
                comfort = null,
            )
        }
    }

    fun scoreCandidate(
        context: RecommendationScoringContext,
        candidate: OutfitCandidate,
    ): Double = evaluateCandidate(context, candidate).score

    /** HEURISTIC: 5 minus the warmth distance to the ideal, capped at a 4-point penalty. */
    fun heuristicScore(
        candidate: OutfitCandidate,
        idealWarmth: Double,
        typeById: Map<Long, ClothingType>,
    ): Double {
        val actual = outfitWarmth(candidate.pieces, typeById)
        return 5.0 - min(4.0, abs(actual - idealWarmth))
    }

    /** FALLBACK: logged outfits rank above the constructed one; both keep a stable order. */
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
            ?.coerceIn(1.0, 5.0)
            ?: DEFAULT_SELFIE_HISTORY_SCORE

    /**
     * Computes ideal total warmth (upper + lower) once per recommendation run:
     * - When a [DecodedModel] and forecast temperature exist, scans [IDEAL_SCAN_POINTS] warmth
     *   points across `[0.20, 2.60]` to find where `thermalSensation` crosses `0.0`.
     * - Otherwise falls back to verdict interpolation (or [DefaultComfortPrior.idealWarmth] when
     *   outside the surveyed temperature range or when no verdicts exist).
     */
    fun idealWarmth(
        input: RecommendationInput,
        typeById: Map<Long, ClothingType>,
        decodedModel: DecodedModel? = null,
    ): Double {
        val tempC = input.tempC
        return when {
            tempC == null -> {
                DEFAULT_IDEAL_WARMTH
            }

            decodedModel != null -> {
                modelIdealWarmth(decodedModel, tempC, input.isRainy)
            }

            else -> {
                val training = trainingPoints(input, typeById)
                if (training.isEmpty() || isOutsideSurveyedRange(input)) {
                    DefaultComfortPrior.idealWarmth(tempC, input.isRainy)
                } else {
                    val base = idealFromVerdicts(training, tempC)
                    (base + if (input.isRainy) RAINY_BONUS else 0.0)
                        .coerceIn(DefaultComfortPrior.MIN_IDEAL_WARMTH, DefaultComfortPrior.MAX_IDEAL_WARMTH)
                }
            }
        }
    }

    private fun modelIdealWarmth(
        model: DecodedModel,
        tempC: Double,
        isRainy: Boolean,
    ): Double {
        val minW = DefaultComfortPrior.MIN_IDEAL_WARMTH
        val maxW = DefaultComfortPrior.MAX_IDEAL_WARMTH
        val step = (maxW - minW) / (IDEAL_SCAN_POINTS - 1)
        val featuresBuffer = DoubleArray(model.dimension)

        var bestWarmth = minW
        var bestAbsSensation = Double.POSITIVE_INFINITY
        var prevWarmth = minW
        var prevSensation = Double.NaN
        var zeroCrossing: Double? = null

        for (i in 0 until IDEAL_SCAN_POINTS) {
            val w = minW + i * step
            val upper = w * UPPER_WARMTH_SCAN_SHARE
            val raw =
                RawOutfitSignals(
                    tempC = tempC,
                    isRainy = isRainy,
                    warmthUpper = upper,
                    warmthLower = w - upper,
                    warmthHeadAndFeet = model.scaler.warmthHeadAndFeetMean,
                    layerCountUpper = model.scaler.layerCountUpperMean,
                )
            FeatureExtractor.buildCoreFeatures(raw, model.scaler).copyInto(featuresBuffer)
            val sensation = ComfortModel.thermalSensation(model, featuresBuffer)
            if (abs(sensation) < bestAbsSensation) {
                bestAbsSensation = abs(sensation)
                bestWarmth = w
            }
            if (zeroCrossing == null && i > 0 && crossesZero(prevSensation, sensation)) {
                val denom = sensation - prevSensation
                zeroCrossing =
                    if (denom != 0.0) {
                        prevWarmth + (-prevSensation / denom) * (w - prevWarmth)
                    } else {
                        w
                    }
            }
            prevWarmth = w
            prevSensation = sensation
        }
        return (zeroCrossing ?: bestWarmth).coerceIn(minW, maxW)
    }

    private fun idealFromVerdicts(
        training: List<Triple<Double, Double, WarmthVerdict>>,
        tempC: Double,
    ): Double {
        val perfect = training.filter { it.third == WarmthVerdict.PERFECT }.sortedBy { it.first }
        return when {
            perfect.size >= 2 -> interpolate(perfect.map { it.first to it.second }, tempC)
            perfect.size == 1 -> perfect.first().second
            else -> coldWarmMidpoint(training, tempC)
        }
    }

    /** Midpoint between the nearest TOO_COLD and TOO_WARM entries at this temperature. */
    private fun coldWarmMidpoint(
        training: List<Triple<Double, Double, WarmthVerdict>>,
        tempC: Double,
    ): Double {
        val cold = training.filter { it.third == WarmthVerdict.TOO_COLD }.minByOrNull { abs(it.first - tempC) }
        val warm = training.filter { it.third == WarmthVerdict.TOO_WARM }.minByOrNull { abs(it.first - tempC) }
        return when {
            cold != null && warm != null -> (cold.second + warm.second) / 2
            cold != null -> cold.second
            warm != null -> warm.second
            else -> DefaultComfortPrior.idealWarmth(tempC)
        }
    }

    /** Piecewise-linear interpolation over sorted (temperature, warmth) points, clamped at the ends. */
    private fun interpolate(
        points: List<Pair<Double, Double>>,
        tempC: Double,
    ): Double {
        val sorted = points.sortedBy { it.first }
        if (sorted.isEmpty()) return DefaultComfortPrior.idealWarmth(tempC)
        val lower = sorted.lastOrNull { it.first <= tempC } ?: sorted.first()
        val upper = sorted.firstOrNull { it.first >= tempC } ?: sorted.last()
        return if (upper.first == lower.first) {
            upper.second
        } else {
            val t = (tempC - lower.first) / (upper.first - lower.first)
            lower.second + t * (upper.second - lower.second)
        }
    }
}

private fun crossesZero(
    previous: Double,
    current: Double,
): Boolean = (previous <= 0.0 && current >= 0.0) || (previous >= 0.0 && current <= 0.0)
