package nl.petrichor.app.data.recommendation

/**
 * Prior distribution centre for [ComfortModel.fit] and [FittedComfortModel.fromPrior].
 *
 * Bundles the reference [scaler] with the 10-element core weight vectors for both the 1–5
 * feeling rating target and the `-1 / 0 / +1` thermal sensation target so both targets
 * share one consistent coordinate system. Custom priors (e.g. a population prior fitted from
 * an external dataset) can be injected cleanly via this type.
 */
internal data class ComfortPrior(
    val scaler: FeatureScaler,
    val ratingWeights: DoubleArray,
    val thermalWeights: DoubleArray,
) {
    init {
        require(scaler.isValid()) { "ComfortPrior scaler must contain finite means and positive standard deviations." }
        require(ratingWeights.size == FeatureExtractor.CORE_FEATURE_COUNT) {
            "ComfortPrior ratingWeights must have ${FeatureExtractor.CORE_FEATURE_COUNT} core elements."
        }
        require(thermalWeights.size == FeatureExtractor.CORE_FEATURE_COUNT) {
            "ComfortPrior thermalWeights must have ${FeatureExtractor.CORE_FEATURE_COUNT} core elements."
        }
        require(ratingWeights.all { it.isFinite() }) { "ComfortPrior ratingWeights must all be finite." }
        require(thermalWeights.all { it.isFinite() }) { "ComfortPrior thermalWeights must all be finite." }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ComfortPrior) return false
        return scaler == other.scaler &&
            ratingWeights.contentEquals(other.ratingWeights) &&
            thermalWeights.contentEquals(other.thermalWeights)
    }

    override fun hashCode(): Int {
        var result = scaler.hashCode()
        result = 31 * result + ratingWeights.contentHashCode()
        result = 31 * result + thermalWeights.contentHashCode()
        return result
    }
}

/**
 * Analytical, scale-calibrated baseline prior aligned with [WarmthEncoding]'s warmth range
 * (`0.04..2.60`, e.g. a linen T-shirt and linen shorts total `0.10`). Both [ComfortPrior.ratingWeights] and
 * [ComfortPrior.thermalWeights] agree on the same ideal warmth line
 * `W_ideal(T, rain) = 1.95 - 0.06 * T + 0.20 * isRainy`.
 */
internal object DefaultComfortPrior {
    private const val IDEAL_INTERCEPT = 1.95
    private const val IDEAL_TEMP_SLOPE = 0.06
    private const val IDEAL_RAIN_BONUS = 0.20
    const val MIN_IDEAL_WARMTH = 0.20
    const val MAX_IDEAL_WARMTH = 2.60

    val scaler: FeatureScaler =
        FeatureScaler(
            tempCMean = 15.0,
            tempCStd = 10.0,
            warmthUpperMean = 0.70,
            warmthUpperStd = 0.50,
            warmthLowerMean = 0.35,
            warmthLowerStd = 0.20,
            warmthHeadAndFeetMean = 0.15,
            warmthHeadAndFeetStd = 0.15,
            layerCountUpperMean = 1.5,
            layerCountUpperStd = 0.7,
            totalWarmthMean = 1.05,
            totalWarmthStd = 0.55,
        )

    // Quadratic comfort peak matching W_ideal(T, rain) without flat-clipping at 5.0.
    private val defaultRatingWeights: DoubleArray =
        doubleArrayOf(4.20, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -0.92, -0.42, 0.30)

    // Baseline thermal sensation: 1.5 * (totalWarmth - W_ideal(T, rain)) + 0.15 * headFeet_std.
    private val defaultThermalWeights: DoubleArray =
        doubleArrayOf(0.0, 0.90, -0.30, 0.75, 0.30, 0.15, 0.0, 0.0, 0.0, 0.0)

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
            .coerceIn(MIN_IDEAL_WARMTH, MAX_IDEAL_WARMTH)
}
