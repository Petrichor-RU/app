package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.recommendation.model.ComfortPrior
import nl.petrichor.app.data.recommendation.model.FeatureScaler
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import nl.petrichor.app.data.recommendation.scoring.WarmthTargets

/**
 * Analytical, scale-calibrated baseline prior retained in test code as a benchmark baseline
 * aligned with [WarmthEncoding]'s warmth range (`0.04..2.60`, e.g. a linen T-shirt and linen
 * shorts total `0.10`). Both [prior]'s rating and thermal weights agree on the same ideal warmth
 * line `W_ideal(T, rain) = 1.95 - 0.06 * T + 0.20 * isRainy`.
 */
internal object DefaultComfortPrior {
    private const val IDEAL_INTERCEPT = 1.95
    private const val IDEAL_TEMP_SLOPE = 0.06
    private const val IDEAL_RAIN_BONUS = 0.20

    val scaler: FeatureScaler =
        FeatureScaler(
            tempCMean = 15.0,
            tempCStd = 10.0,
            warmthUpperMean = 0.70,
            warmthUpperStd = 0.50,
            warmthLowerMean = 0.35,
            warmthLowerStd = 0.20,
            warmthHeadMean = 0.08,
            warmthHeadStd = 0.15,
            warmthFeetMean = 0.30,
            warmthFeetStd = 0.25,
            warmthAccessoriesMean = 0.08,
            warmthAccessoriesStd = 0.15,
            layerCountUpperMean = 1.5,
            layerCountUpperStd = 0.7,
            totalWarmthMean = 1.05,
            totalWarmthStd = 0.55,
        )

    // Quadratic comfort peak matching W_ideal(T, rain) without flat-clipping at 5.0.
    private val defaultRatingWeights: DoubleArray =
        doubleArrayOf(4.20, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -0.92, -0.42, 0.30, 0.0, 0.0, 0.0)

    // Baseline thermal sensation: 1.5 * (totalWarmth - W_ideal(T, rain)) + extremity adjustments.
    private val defaultThermalWeights: DoubleArray =
        doubleArrayOf(0.0, 0.90, -0.30, 0.75, 0.30, 0.12, 0.04, 0.12, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)

    val prior: ComfortPrior
        get() =
            ComfortPrior(
                scaler = scaler,
                ratingWeights = defaultRatingWeights.copyOf(),
                thermalWeights = defaultThermalWeights.copyOf(),
            )

    /** Ideal total warmth (upper + lower) at [tempC] and [isRainy] under the analytical prior. */
    fun idealWarmth(
        tempC: Double,
        isRainy: Boolean = false,
    ): Double =
        (IDEAL_INTERCEPT - IDEAL_TEMP_SLOPE * tempC + if (isRainy) IDEAL_RAIN_BONUS else 0.0)
            .coerceIn(WarmthTargets.MIN_IDEAL_WARMTH, WarmthTargets.MAX_IDEAL_WARMTH)
}
