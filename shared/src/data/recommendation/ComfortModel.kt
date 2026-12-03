package nl.petrichor.app.data.recommendation

import kotlinx.serialization.json.Json
import nl.petrichor.app.data.outfit.ModelState
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingType
import org.jetbrains.kotlinx.multik.api.linalg.dot
import org.jetbrains.kotlinx.multik.api.linalg.solve
import org.jetbrains.kotlinx.multik.api.mk
import org.jetbrains.kotlinx.multik.api.ndarray
import org.jetbrains.kotlinx.multik.ndarray.data.D1Array
import org.jetbrains.kotlinx.multik.ndarray.data.D2Array
import org.jetbrains.kotlinx.multik.ndarray.data.get
import org.jetbrains.kotlinx.multik.ndarray.data.set
import kotlin.math.exp
import kotlin.math.pow

/**
 * Combined prediction for one outfit candidate under a [DecodedModel]:
 * - [predictedRating]: predicted 1–5 feeling score.
 * - [thermalSensation]: latent thermal sensation (`0.0` = perfect, `< 0` = too cold, `> 0` = too warm).
 * - [thermalComfort]: smooth comfort peak in `(0, 1]` derived from [thermalSensation].
 * - [combinedScore]: weighted combination of rating and thermal comfort on the 1–5 scale.
 */
internal data class ComfortPrediction(
    val predictedRating: Double,
    val thermalSensation: Double,
    val thermalComfort: Double,
    val combinedScore: Double,
)

/**
 * Scores outfit candidates using the linear rating and thermal weights in a [DecodedModel].
 */
internal object ComfortModel {
    const val ALPHA_THERMAL_WEIGHT = 0.45
    const val THERMAL_SIGMA = 0.75
    const val RATING_MIN = 1.0
    const val RATING_MAX = 5.0
    const val RATING_SPAN = RATING_MAX - RATING_MIN

    fun predict(
        model: DecodedModel,
        features: DoubleArray,
    ): ComfortPrediction {
        val predictedRating = dotProduct(features, model.ratingWeights).coerceIn(RATING_MIN, RATING_MAX)
        val normalisedRating = (predictedRating - RATING_MIN) / RATING_SPAN
        val thermalSensation = dotProduct(features, model.thermalWeights)
        val thermalComfort = thermalComfortFromSensation(thermalSensation)
        val blendedUnit = (1.0 - ALPHA_THERMAL_WEIGHT) * normalisedRating + ALPHA_THERMAL_WEIGHT * thermalComfort
        val combinedScore = (RATING_MIN + RATING_SPAN * blendedUnit).coerceIn(RATING_MIN, RATING_MAX)
        return ComfortPrediction(
            predictedRating = predictedRating,
            thermalSensation = thermalSensation,
            thermalComfort = thermalComfort,
            combinedScore = combinedScore,
        )
    }

    fun predict(
        model: DecodedModel,
        tempC: Double,
        isRainy: Boolean,
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingType>,
    ): ComfortPrediction {
        val extracted = FeatureExtractor.extractForModel(model, tempC, isRainy, pieces, typeById)
        return predict(model, extracted.features)
    }

    fun thermalSensation(
        model: DecodedModel,
        features: DoubleArray,
    ): Double = dotProduct(features, model.thermalWeights)

    fun thermalComfortFromSensation(thermalSensation: Double): Double =
        exp(-(thermalSensation * thermalSensation) / (2.0 * THERMAL_SIGMA * THERMAL_SIGMA))

    internal fun dotProduct(
        lhs: DoubleArray,
        rhs: DoubleArray,
    ): Double = mk.linalg.dot(mk.ndarray(lhs), mk.ndarray(rhs))
}

/**
 * Closed-form prior-centred weighted ridge trainer for [ComfortModel].
 *
 * Fits both rating (`1..5`) and thermal sensation (`-1 / 0 / +1`) targets from scratch on every
 * training pass via `(X^T W X + Lambda) delta_w = X^T W (y - X w_prior)` with `w = w_prior + delta_w`.
 */
internal object ComfortModelTrainer {
    const val LAMBDA_INTERCEPT = 1.0
    const val LAMBDA_LINEAR = 6.0
    const val LAMBDA_INTERACTION = 10.0
    const val LAMBDA_GARMENT = 12.0
    const val RECENCY_DECAY_PER_DAY = 0.997
    const val MAX_RECENCY_AGE_DAYS = 1825L
    private const val LINEAR_FEATURE_END_INDEX = 6
    private const val SOLVE_JITTER = 1e-8

    fun isUsableTrainingEntry(item: OutfitEntryWithPieces): Boolean =
        item.hasKnownPieces &&
            entryTemperature(item.entry) != null &&
            item.entry.surveyFeelingScore != null

    fun train(
        snapshot: TrainingSnapshot,
        prior: ComfortPrior = DefaultComfortPrior.prior,
    ): ModelState? {
        val artifact =
            fit(
                entries = snapshot.entries,
                clothingTypes = snapshot.clothingTypes,
                dataRevision = snapshot.dataRevision,
                prior = prior,
            ) ?: return null
        return ModelState(
            coefficientsJson = Json.encodeToString(artifact),
            trainedAtEpochMs = snapshot.trainedAtEpochMs,
            sampleCount = artifact.observationCount,
        )
    }

    internal fun fit(
        entries: List<OutfitEntryWithPieces>,
        clothingTypes: List<ClothingType>,
        dataRevision: Long = 0L,
        prior: ComfortPrior = DefaultComfortPrior.prior,
    ): RecommendationModelArtifact? {
        val usable = entries.filter(::isUsableTrainingEntry)
        if (usable.isEmpty()) return null

        val typeById = clothingTypes.associateBy { it.id }
        val activePieceIds = FeatureExtractor.selectActivePieceIds(usable)
        val activePieceIndexById = activePieceIds.withIndex().associate { (index, pieceId) -> pieceId to index }
        val dimension = FeatureExtractor.CORE_FEATURE_COUNT + activePieceIds.size
        val lambda = regularisationVector(dimension)
        val latestDay = usable.maxOf { it.entry.wornOnDate.toEpochDays() }

        val featureRows = ArrayList<DoubleArray>(usable.size)
        val ratingTargets = DoubleArray(usable.size)
        val sampleWeights = DoubleArray(usable.size)
        val thermalIndices = ArrayList<Int>(usable.size)

        usable.forEachIndexed { index, item ->
            val entry = item.entry
            val tempC = requireNotNull(entryTemperature(entry))
            val feelingScore = requireNotNull(entry.surveyFeelingScore)
            val raw = FeatureExtractor.extractRaw(tempC, entry.isRainy, item.pieces, typeById)
            featureRows.add(FeatureExtractor.buildFeatures(raw, prior.scaler, item.pieces, activePieceIndexById))
            ratingTargets[index] = feelingScore.toDouble()
            val ageDays = (latestDay - entry.wornOnDate.toEpochDays()).coerceIn(0L, MAX_RECENCY_AGE_DAYS)
            sampleWeights[index] = RECENCY_DECAY_PER_DAY.pow(ageDays.toDouble())
            if (entry.surveyWarmthVerdict != null) {
                thermalIndices.add(index)
            }
        }

        val ratingPrior = padPriorWeights(prior.ratingWeights, dimension)
        val thermalPrior = padPriorWeights(prior.thermalWeights, dimension)
        val ratingWeights = solvePriorCentredRidge(featureRows, ratingTargets, sampleWeights, ratingPrior, lambda)
        val thermalWeights =
            if (thermalIndices.isEmpty()) {
                thermalPrior
            } else {
                val thermalFeatures = thermalIndices.map { featureRows[it] }
                val thermalTargets =
                    DoubleArray(thermalIndices.size) { pos ->
                        verdictToTarget(requireNotNull(usable[thermalIndices[pos]].entry.surveyWarmthVerdict))
                    }
                val thermalSampleWeights = DoubleArray(thermalIndices.size) { pos -> sampleWeights[thermalIndices[pos]] }
                solvePriorCentredRidge(thermalFeatures, thermalTargets, thermalSampleWeights, thermalPrior, lambda)
            }

        return RecommendationModelArtifact(
            featureSchemaVersion = FeatureExtractor.FEATURE_SCHEMA_VERSION,
            dataRevision = dataRevision,
            scaler = prior.scaler,
            ratingWeights = ratingWeights.toList(),
            thermalWeights = thermalWeights.toList(),
            activePieceIds = activePieceIds,
            observationCount = usable.size,
        )
    }

    internal fun regularisationVector(dimension: Int): DoubleArray =
        DoubleArray(dimension) { index ->
            when {
                index == 0 -> LAMBDA_INTERCEPT
                index <= LINEAR_FEATURE_END_INDEX -> LAMBDA_LINEAR
                index < FeatureExtractor.CORE_FEATURE_COUNT -> LAMBDA_INTERACTION
                else -> LAMBDA_GARMENT
            }
        }

    internal fun solvePriorCentredRidge(
        featureRows: List<DoubleArray>,
        targets: DoubleArray,
        sampleWeights: DoubleArray,
        priorWeights: DoubleArray,
        lambda: DoubleArray,
    ): DoubleArray {
        if (featureRows.isEmpty()) return priorWeights.copyOf()
        val dimension = priorWeights.size
        val normalFlat = DoubleArray(dimension * dimension)
        val rhsFlat = DoubleArray(dimension)

        for (i in 0 until dimension) {
            normalFlat[i * dimension + i] = lambda[i]
        }
        for (rowIdx in featureRows.indices) {
            val x = featureRows[rowIdx]
            val weight = sampleWeights[rowIdx]
            var priorPred = 0.0
            for (i in 0 until dimension) priorPred += x[i] * priorWeights[i]
            val residual = targets[rowIdx] - priorPred
            accumulateNormalEquationRow(normalFlat, rhsFlat, x, weight, residual, dimension)
        }

        val normalMatrix = mk.ndarray(normalFlat, dimension, dimension)
        val rhs = mk.ndarray(rhsFlat)
        val delta = solveWithJitterFallback(normalMatrix, rhs, dimension)
        return DoubleArray(dimension) { i ->
            val updated = priorWeights[i] + delta[i]
            if (updated.isFinite()) updated else priorWeights[i]
        }
    }

    @Suppress("LongParameterList") // flat primitive buffers avoid per-element Multik indexing overhead
    private fun accumulateNormalEquationRow(
        normalFlat: DoubleArray,
        rhsFlat: DoubleArray,
        x: DoubleArray,
        weight: Double,
        residual: Double,
        dimension: Int,
    ) {
        val weightedResidual = weight * residual
        for (i in 0 until dimension) {
            val xi = x[i]
            if (xi == 0.0) continue
            val wxi = weight * xi
            rhsFlat[i] += weightedResidual * xi
            val rowOffset = i * dimension
            for (j in i until dimension) {
                val xj = x[j]
                if (xj == 0.0) continue
                val contribution = wxi * xj
                normalFlat[rowOffset + j] += contribution
                if (j != i) {
                    normalFlat[j * dimension + i] += contribution
                }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught") // multik solve may throw on ill-conditioned systems; retry with tiny diagonal jitter
    private fun solveWithJitterFallback(
        matrix: D2Array<Double>,
        rhs: D1Array<Double>,
        dimension: Int,
    ): DoubleArray {
        val direct =
            try {
                val solved = mk.linalg.solve(matrix, rhs)
                DoubleArray(dimension) { solved[it] }.takeIf { values -> values.all { it.isFinite() } }
            } catch (_: Exception) {
                null
            }
        if (direct != null) return direct

        val jittered = matrix.copy()
        for (i in 0 until dimension) {
            jittered[i, i] = jittered[i, i] + SOLVE_JITTER
        }
        return try {
            val solved = mk.linalg.solve(jittered, rhs)
            DoubleArray(dimension) { i -> if (solved[i].isFinite()) solved[i] else 0.0 }
        } catch (_: Exception) {
            DoubleArray(dimension)
        }
    }

    private fun padPriorWeights(
        coreWeights: DoubleArray,
        dimension: Int,
    ): DoubleArray {
        val padded = DoubleArray(dimension)
        coreWeights.copyInto(padded)
        return padded
    }

    private fun verdictToTarget(verdict: WarmthVerdict): Double =
        when (verdict) {
            WarmthVerdict.TOO_COLD -> -1.0
            WarmthVerdict.PERFECT -> 0.0
            WarmthVerdict.TOO_WARM -> 1.0
        }
}
