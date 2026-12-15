package nl.petrichor.app.data.recommendation

/**
 * Prior distribution centre for [ComfortModel.fit] and [FittedComfortModel.fromPrior].
 *
 * Bundles the reference [scaler] with the 12-element core weight vectors for both the 1–5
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

