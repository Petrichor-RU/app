package nl.petrichor.app.data.recommendation.scoring

import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.model.FittedComfortModel
import nl.petrichor.app.data.recommendation.model.LinearAlgebra
import nl.petrichor.app.data.recommendation.model.RawOutfitSignals
import kotlin.math.abs
import kotlin.math.min

/**
 * Derives personalised total and per-region warmth targets from a [FittedComfortModel].
 */
internal object WarmthTargets {
    const val MIN_IDEAL_WARMTH = 0.20
    const val MAX_IDEAL_WARMTH = 2.60
    private const val DEFAULT_IDEAL_WARMTH = 1.05
    private const val IDEAL_SCAN_POINTS = 25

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
}

/** Independent per-region warmth targets derived from [WarmthTargets.idealWarmth]. */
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
