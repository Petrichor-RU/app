package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingType
import nl.petrichor.app.data.wardrobe.Material
import kotlin.math.exp

/**
 * Combined prediction for one outfit candidate under a [FittedComfortModel]:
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
 * In-memory hierarchical comfort model fitted on the fly (or constructed directly from a
 * [ComfortPrior] at zero usable surveys).
 */
internal class FittedComfortModel(
    val scaler: FeatureScaler,
    val ratingWeights: DoubleArray,
    val thermalWeights: DoubleArray,
    val featureIndex: ActiveFeatureIndex = ActiveFeatureIndex(),
    val observationCount: Int = 0,
) {
    val activeTypeIds: List<Long>
        get() = featureIndex.activeTypeIds

    val activeMaterials: List<Material>
        get() = featureIndex.activeMaterials

    val activePieceIds: List<Long>
        get() = featureIndex.activePieceIds

    val dimension: Int
        get() = ratingWeights.size

    /**
     * Learned rating affinity (`typeRatingWeight + materialRatingWeight + pieceRatingWeight`) for
     * [piece]. Used as a gentle tie-breaker during candidate pruning so favoured garments of equal
     * warmth are not discarded before full scoring.
     */
    fun pieceAffinity(piece: ClothingPiece): Double {
        var affinity = 0.0
        featureIndex.typeSlotById[piece.typeId]?.let { affinity += ratingWeights[it] }
        if (piece.material != Material.UNKNOWN) {
            featureIndex.materialSlotByMaterial[piece.material]?.let { affinity += ratingWeights[it] }
        }
        featureIndex.pieceSlotById[piece.id]?.let { affinity += ratingWeights[it] }
        return affinity
    }

    companion object {
        /** Constructs a [FittedComfortModel] directly from a [ComfortPrior] with zero personal observations. */
        fun fromPrior(prior: ComfortPrior = DefaultComfortPrior.prior): FittedComfortModel =
            FittedComfortModel(
                scaler = prior.scaler,
                ratingWeights = prior.ratingWeights.copyOf(),
                thermalWeights = prior.thermalWeights.copyOf(),
                featureIndex = ActiveFeatureIndex(),
                observationCount = 0,
            )
    }
}

/**
 * Pure-Kotlin on-the-fly hierarchical prior-centred ridge regression model for outfit comfort.
 *
 * Fits both rating (`1..5`) and thermal sensation (`-1 / 0 / +1`) targets from scratch on every
 * run via equal-weighted `(X^T X + Lambda) delta_w = X^T (y - X w_prior)` with
 * `w = w_prior + delta_w`, and scores candidates using [predict].
 */
internal object ComfortModel {
    const val ALPHA_THERMAL_WEIGHT = 0.45
    const val THERMAL_SIGMA = 0.75
    const val RATING_MIN = 1.0
    const val RATING_MAX = 5.0
    const val RATING_SPAN = RATING_MAX - RATING_MIN

    const val LAMBDA_INTERCEPT = 1.0
    const val LAMBDA_LINEAR = 6.0
    const val LAMBDA_INTERACTION = 10.0
    const val LAMBDA_CONTENT = 10.0
    const val LAMBDA_GARMENT = 12.0
    private const val LINEAR_FEATURE_END_INDEX = 6

    fun isUsableTrainingEntry(item: OutfitEntryWithPieces): Boolean =
        item.hasKnownPieces &&
            entryTemperature(item.entry) != null &&
            item.entry.surveyFeelingScore != null

    /**
     * Fits a [FittedComfortModel] on the fly from [entries], anchored to [prior]. Returns
     * [FittedComfortModel.fromPrior] directly when there are zero usable entries.
     */
    fun fit(
        entries: List<OutfitEntryWithPieces>,
        clothingTypes: List<ClothingType>,
        prior: ComfortPrior = DefaultComfortPrior.prior,
    ): FittedComfortModel {
        val usable = entries.filter(::isUsableTrainingEntry)
        if (usable.isEmpty()) return FittedComfortModel.fromPrior(prior)

        val typeById = clothingTypes.associateBy { it.id }
        val featureIndex =
            ActiveFeatureIndex(
                activeTypeIds = FeatureExtractor.selectActiveTypeIds(usable),
                activeMaterials = FeatureExtractor.selectActiveMaterials(usable),
                activePieceIds = FeatureExtractor.selectActivePieceIds(usable),
            )
        val lambda = regularisationVector(featureIndex)

        val featureRows = ArrayList<DoubleArray>(usable.size)
        val ratingTargets = DoubleArray(usable.size)
        val thermalIndices = ArrayList<Int>(usable.size)

        usable.forEachIndexed { index, item ->
            val entry = item.entry
            val realPieces = item.pieces.filter { it.id >= 0L }
            val tempC = requireNotNull(entryTemperature(entry))
            val feelingScore = requireNotNull(entry.surveyFeelingScore)
            val raw = FeatureExtractor.extractRaw(tempC, entry.isRainy, realPieces, typeById)
            featureRows.add(FeatureExtractor.buildFeatures(raw, prior.scaler, realPieces, featureIndex))
            ratingTargets[index] = feelingScore.toDouble()
            if (entry.surveyWarmthVerdict != null) {
                thermalIndices.add(index)
            }
        }

        val ratingPrior = padPriorWeights(prior.ratingWeights, featureIndex.dimension)
        val thermalPrior = padPriorWeights(prior.thermalWeights, featureIndex.dimension)
        val ratingWeights = solvePriorCentredRidge(featureRows, ratingTargets, ratingPrior, lambda)
        val thermalWeights =
            if (thermalIndices.isEmpty()) {
                thermalPrior
            } else {
                val thermalFeatures = thermalIndices.map { featureRows[it] }
                val thermalTargets =
                    DoubleArray(thermalIndices.size) { pos ->
                        verdictToTarget(requireNotNull(usable[thermalIndices[pos]].entry.surveyWarmthVerdict))
                    }
                solvePriorCentredRidge(thermalFeatures, thermalTargets, thermalPrior, lambda)
            }

        return FittedComfortModel(
            scaler = prior.scaler,
            ratingWeights = ratingWeights,
            thermalWeights = thermalWeights,
            featureIndex = featureIndex,
            observationCount = usable.size,
        )
    }

    fun predict(
        model: FittedComfortModel,
        features: DoubleArray,
    ): ComfortPrediction {
        val predictedRating = LinearAlgebra.dot(features, model.ratingWeights).coerceIn(RATING_MIN, RATING_MAX)
        val normalisedRating = (predictedRating - RATING_MIN) / RATING_SPAN
        val thermalSensation = LinearAlgebra.dot(features, model.thermalWeights)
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
        model: FittedComfortModel,
        tempC: Double,
        isRainy: Boolean,
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingType>,
    ): ComfortPrediction {
        val features = FeatureExtractor.extractForModel(model, tempC, isRainy, pieces, typeById)
        return predict(model, features)
    }

    fun thermalComfortFromSensation(thermalSensation: Double): Double =
        exp(-(thermalSensation * thermalSensation) / (2.0 * THERMAL_SIGMA * THERMAL_SIGMA))

    internal fun regularisationVector(featureIndex: ActiveFeatureIndex): DoubleArray =
        DoubleArray(featureIndex.dimension) { index ->
            when {
                index == 0 -> LAMBDA_INTERCEPT
                index <= LINEAR_FEATURE_END_INDEX -> LAMBDA_LINEAR
                index < FeatureExtractor.CORE_FEATURE_COUNT -> LAMBDA_INTERACTION
                index < featureIndex.pieceOffset -> LAMBDA_CONTENT
                else -> LAMBDA_GARMENT
            }
        }

    internal fun solvePriorCentredRidge(
        featureRows: List<DoubleArray>,
        targets: DoubleArray,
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
            val residual = targets[rowIdx] - LinearAlgebra.dot(x, priorWeights)
            accumulateNormalEquationRow(normalFlat, rhsFlat, x, residual, dimension)
        }

        val delta = LinearAlgebra.solvePositiveDefinite(normalFlat, rhsFlat, dimension)
        return if (delta == null) {
            priorWeights.copyOf()
        } else {
            DoubleArray(dimension) { i ->
                val updated = priorWeights[i] + delta[i]
                if (updated.isFinite()) updated else priorWeights[i]
            }
        }
    }
}

private fun accumulateNormalEquationRow(
    normalFlat: DoubleArray,
    rhsFlat: DoubleArray,
    x: DoubleArray,
    residual: Double,
    dimension: Int,
) {
    for (i in 0 until dimension) {
        val xi = x[i]
        if (xi == 0.0) continue
        rhsFlat[i] += residual * xi
        val rowOffset = i * dimension
        for (j in i until dimension) {
            val xj = x[j]
            if (xj == 0.0) continue
            val contribution = xi * xj
            normalFlat[rowOffset + j] += contribution
            if (j != i) {
                normalFlat[j * dimension + i] += contribution
            }
        }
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
