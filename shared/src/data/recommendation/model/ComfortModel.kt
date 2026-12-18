package nl.petrichor.app.data.recommendation.model

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.scoring.entryTemperature
import nl.petrichor.app.data.recommendation.scoring.hasKnownPieces
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.isDefaultPiece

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

    /**
     * Learned thermal residual (`typeThermalWeight + materialThermalWeight + pieceThermalWeight`)
     * for [piece] in thermal-sensation units (`-1..+1`). Returns `0.0` for virtual default pieces
     * and pieces with no active type, material, or piece slots.
     */
    fun pieceThermalResidual(piece: ClothingPiece): Double {
        if (piece.isDefaultPiece) return 0.0
        var residual = 0.0
        featureIndex.typeSlotById[piece.typeId]?.let { residual += thermalWeights[it] }
        if (piece.material != Material.UNKNOWN) {
            featureIndex.materialSlotByMaterial[piece.material]?.let { residual += thermalWeights[it] }
        }
        featureIndex.pieceSlotById[piece.id]?.let { residual += thermalWeights[it] }
        return residual
    }

    /**
     * Regression-calibrated effective warmth for [piece].
     *
     * Returns `0.0` for non-thermal items (`type == null || type.warmth <= 0.0`) and equals the
     * static [WarmthEncoding.warmth] prior whenever [pieceThermalResidual] is `0.0` (including at
     * zero observations or for virtual default pieces). Otherwise translates the learned thermal
     * residual into warmth units via the model's zone warmth sensitivity and clamps the result
     * within `[0.35 * type.warmth, 1.85 * type.warmth]` (floored at `0.05`, without pulling light
     * fabrics like linen upward on a negative residual).
     */
    fun effectiveWarmth(
        piece: ClothingPiece,
        type: ClothingTypeWithSupertype?,
    ): Double =
        if (type == null || type.warmth <= 0.0) {
            0.0
        } else {
            val base = WarmthEncoding.warmth(piece, type)
            val residual = pieceThermalResidual(piece)
            if (residual == 0.0) {
                base
            } else {
                val slope = warmthSlopeFor(type.supertype.groupZone)
                val floorBound = maxOf(MIN_EFFECTIVE_WARMTH, MIN_WARMTH_SCALE * type.warmth)
                val minWarmth = minOf(base, floorBound)
                val maxWarmth = maxOf(base, MAX_WARMTH_SCALE * type.warmth)
                (base + residual / slope).coerceIn(minWarmth, maxWarmth)
            }
        }

    private fun warmthSlopeFor(zone: CoverageZone): Double {
        val rawSlope =
            when (zone) {
                CoverageZone.LOWER -> thermalWeights[FeatureExtractor.LOWER_WARMTH_INDEX] / scaler.warmthLowerStd
                else -> thermalWeights[FeatureExtractor.UPPER_WARMTH_INDEX] / scaler.warmthUpperStd
            }
        return if (rawSlope.isFinite()) maxOf(MIN_WARMTH_SLOPE, rawSlope) else MIN_WARMTH_SLOPE
    }

    companion object {
        const val MIN_WARMTH_SLOPE = 0.50
        const val MIN_WARMTH_SCALE = 0.35
        const val MAX_WARMTH_SCALE = 1.85
        const val MIN_EFFECTIVE_WARMTH = 0.05

        /** Constructs a [FittedComfortModel] directly from a [ComfortPrior] with zero personal observations. */
        fun fromPrior(prior: ComfortPrior = PopulationPrior.prior): FittedComfortModel =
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
 * `w = w_prior + delta_w`. Production scoring reads the model's core thermal weights (for
 * personalised warmth targets), per-piece effective warmth via [FittedComfortModel.effectiveWarmth],
 * and per-piece rating affinity via [FittedComfortModel.pieceAffinity].
 */
internal object ComfortModel {
    const val RATING_MIN = 1.0
    const val RATING_MAX = 5.0

    const val LAMBDA_INTERCEPT = 1.0
    const val LAMBDA_LINEAR = 6.0
    const val LAMBDA_INTERACTION = 10.0
    const val LAMBDA_CONTENT = 6.0
    const val LAMBDA_GARMENT = 8.0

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
        typeById: Map<Long, ClothingTypeWithSupertype>,
        prior: ComfortPrior = PopulationPrior.prior,
    ): FittedComfortModel {
        val usable = entries.filter(::isUsableTrainingEntry)
        if (usable.isEmpty()) return FittedComfortModel.fromPrior(prior)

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
            val realPieces = item.pieces.filterNot { it.isDefaultPiece }
            val tempC = requireNotNull(entryTemperature(entry))
            val feelingScore = requireNotNull(entry.surveyFeelingScore)
            val raw = FeatureExtractor.extractRaw(tempC, entry.isRainy, realPieces, typeById)
            featureRows.add(FeatureExtractor.buildFeatures(raw, prior.scaler, realPieces, featureIndex))
            ratingTargets[index] = feelingScore.toDouble()
            if (entry.surveyWarmthVerdict != null) {
                thermalIndices.add(index)
            }
        }

        val ratingPrior = prior.ratingWeights.copyOf(featureIndex.dimension)
        val thermalPrior = prior.thermalWeights.copyOf(featureIndex.dimension)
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

    internal fun regularisationVector(featureIndex: ActiveFeatureIndex): DoubleArray =
        DoubleArray(featureIndex.dimension) { index ->
            when {
                index == 0 -> LAMBDA_INTERCEPT
                index <= FeatureExtractor.LINEAR_FEATURE_END_INDEX -> LAMBDA_LINEAR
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

private fun verdictToTarget(verdict: WarmthVerdict): Double =
    when (verdict) {
        WarmthVerdict.TOO_COLD -> -1.0
        WarmthVerdict.PERFECT -> 0.0
        WarmthVerdict.TOO_WARM -> 1.0
    }
