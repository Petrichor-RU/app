package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingType
import kotlin.math.abs
import kotlin.math.min

/**
 * Single source of truth for candidate scoring:
 * - PRIOR, trained HEURISTIC, and MODEL score candidates via [ComfortPrediction.combinedScore]
 *   from the decoded Bayesian comfort posteriors, with a small tie-break penalty per virtual
 *   default piece so real user garments win cleanly.
 * - Untrained HEURISTIC (when no decoded model is present) compares actual vs ideal warmth.
 * - FALLBACK ranks logged outfits above the single constructed suggestion.
 * Selfie-only candidates (empty piece list) compete using their own past survey feeling score
 * plus the temperature-distance penalty rather than garment warmth.
 */
internal object Scoring {
    private const val RAINY_BONUS = 0.3
    private const val DEFAULT_IDEAL_WARMTH = 3.0
    private const val DEFAULT_SELFIE_HISTORY_SCORE = 3.0
    private const val VIRTUAL_PIECE_PENALTY = 0.02

    fun evaluateCandidate(
        context: RecommendationScoringContext,
        candidate: OutfitCandidate,
    ): EvaluatedCandidate {
        val input = context.input
        val model = context.decodedModel
        val tempC = input.tempC
        val isSelfieOnly = candidate.pieces.isEmpty() && candidate.loggedEntry != null
        val penalty = temperaturePenalty(candidate, tempC)
        val virtualPenalty =
            if (context.pool.isEmpty()) {
                0.0
            } else {
                VIRTUAL_PIECE_PENALTY * candidate.pieces.count { it.isDefaultPiece }
            }
        val useTrainedModel = model != null && tempC != null && !isSelfieOnly && context.mode != RecommendationMode.FALLBACK

        return if (useTrainedModel) {
            val extracted =
                FeatureExtractor.extractForModel(
                    model = model,
                    tempC = tempC,
                    isRainy = input.isRainy,
                    pieces = candidate.pieces,
                    typeById = context.typeById,
                )
            val comfort =
                BayesianComfortModel.predict(
                    ratingPosterior = model.ratingPosterior,
                    thermalPosterior = model.thermalPosterior,
                    raw = extracted.raw,
                    features = extracted.features,
                    unseenPieceCount = extracted.unseenPieceIds.size,
                )
            val rawScore = comfort.combinedScore - virtualPenalty
            EvaluatedCandidate(
                candidate = candidate,
                baseScore = rawScore - penalty,
                tempPenalty = penalty,
                raw = extracted.raw,
                features = extracted.features,
                unseenPieceIds = extracted.unseenPieceIds,
                comfort = comfort,
            )
        } else {
            val rawScore =
                when {
                    context.mode == RecommendationMode.FALLBACK -> fallbackRank(candidate)
                    isSelfieOnly -> selfieHistoryScore(candidate)
                    else -> heuristicScore(input, candidate, context.typeById) - virtualPenalty
                }
            EvaluatedCandidate(
                candidate = candidate,
                baseScore = rawScore - penalty,
                tempPenalty = penalty,
                raw = null,
                features = null,
                unseenPieceIds = emptyList(),
                comfort = null,
            )
        }
    }

    fun scoreCandidate(
        context: RecommendationScoringContext,
        candidate: OutfitCandidate,
    ): Double = evaluateCandidate(context, candidate).baseScore

    /** MODEL: predicted combined comfort score using the decoded Bayesian posteriors. */
    fun modelScore(
        input: RecommendationInput,
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingType>,
        decodedModel: DecodedModel?,
    ): Double {
        val tempC = input.tempC
        val model = decodedModel ?: DecodedModel.decode(input.modelState)
        return if (tempC == null || model == null) {
            0.0
        } else {
            BayesianComfortModel
                .predict(
                    model = model,
                    tempC = tempC,
                    isRainy = input.isRainy,
                    pieces = pieces,
                    typeById = typeById,
                ).combinedScore
        }
    }

    /** HEURISTIC: 5 minus the warmth distance to the ideal, capped at a 4-point penalty. */
    fun heuristicScore(
        input: RecommendationInput,
        candidate: OutfitCandidate,
        typeById: Map<Long, ClothingType>,
    ): Double {
        val ideal = idealWarmth(input, typeById)
        val actual = outfitWarmth(candidate.pieces, typeById)
        return 5.0 - min(4.0, abs(actual - ideal))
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
     * Ideal total warmth (upper + lower) at the forecast temperature, delegating to
     * [PopulationPrior.idealWarmth] when no local survey verdicts cover the target temperature,
     * otherwise interpolating PERFECT verdicts or the TOO_COLD/TOO_WARM midpoint (+0.3 when rainy).
     */
    fun idealWarmth(context: RecommendationScoringContext): Double =
        idealWarmth(
            input = context.input,
            typeById = context.typeById,
            model = context.decodedModel ?: PopulationPrior.defaultDecodedModel,
        )

    fun idealWarmth(
        input: RecommendationInput,
        typeById: Map<Long, ClothingType>,
        model: DecodedModel = PopulationPrior.defaultDecodedModel,
    ): Double {
        val tempC = input.tempC ?: return DEFAULT_IDEAL_WARMTH
        val training = trainingPoints(input, typeById)
        return if (training.isEmpty() || isOutsideSurveyedRange(input)) {
            PopulationPrior.idealWarmth(tempC, input.isRainy, model)
        } else {
            idealFromVerdicts(training, tempC) + if (input.isRainy) RAINY_BONUS else 0.0
        }
    }

    private fun idealFromVerdicts(
        training: List<Triple<Double, Double, WarmthVerdict>>,
        tempC: Double,
    ): Double {
        val perfect = training.filter { it.third == WarmthVerdict.PERFECT }.sortedBy { it.first }
        return when {
            perfect.size >= 2 -> interpolateWarmth(perfect.map { it.first to it.second }, tempC, DEFAULT_IDEAL_WARMTH)
            perfect.size == 1 -> perfect.first().second
            else -> coldWarmMidpoint(training, tempC, DEFAULT_IDEAL_WARMTH)
        }
    }
}

/** Midpoint between the nearest TOO_COLD and TOO_WARM entries at this temperature. */
private fun coldWarmMidpoint(
    training: List<Triple<Double, Double, WarmthVerdict>>,
    tempC: Double,
    fallback: Double,
): Double {
    val cold = training.filter { it.third == WarmthVerdict.TOO_COLD }.minByOrNull { abs(it.first - tempC) }
    val warm = training.filter { it.third == WarmthVerdict.TOO_WARM }.minByOrNull { abs(it.first - tempC) }
    return when {
        cold != null && warm != null -> (cold.second + warm.second) / 2
        cold != null -> cold.second
        warm != null -> warm.second
        else -> fallback
    }
}

/** Piecewise-linear interpolation over sorted (temperature, warmth) points, clamped at the ends. */
private fun interpolateWarmth(
    points: List<Pair<Double, Double>>,
    tempC: Double,
    fallback: Double,
): Double {
    val sorted = points.sortedBy { it.first }
    if (sorted.isEmpty()) return fallback
    // Clamp at the ends: tempC can sit inside the overall surveyed range but outside the
    // range of the PERFECT verdicts this interpolation runs over.
    val lower = sorted.lastOrNull { it.first <= tempC } ?: sorted.first()
    val upper = sorted.firstOrNull { it.first >= tempC } ?: sorted.last()
    return if (upper.first == lower.first) {
        upper.second
    } else {
        val t = (tempC - lower.first) / (upper.first - lower.first)
        lower.second + t * (upper.second - lower.second)
    }
}
