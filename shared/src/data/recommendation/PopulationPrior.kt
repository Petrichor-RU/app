package nl.petrichor.app.data.recommendation

import org.jetbrains.kotlinx.multik.api.mk
import org.jetbrains.kotlinx.multik.api.ndarray
import org.jetbrains.kotlinx.multik.ndarray.data.get
import kotlin.math.min

/**
 * Offline-fitted Bayesian population prior for Schema v2 core features (`d = 10`).
 *
 * Parameters are fitted on the leak-free training split of the 1,000-walk review dataset via
 * `tools/default-dataset/fit_population_prior.py`, using only Day-0 signals (`tempC`, `isRainy`,
 * and [WarmthEncoding] outputs) with zero synthetic garment IDs. Personal covariances remain wide
 * (`defaultPriorVariances`) so genuine user surveys adapt from the very first rating.
 */
internal object PopulationPrior {
    private const val THERMAL_THRESHOLD_VALUE = 0.75
    private const val MIN_IDEAL_WARMTH = 0.20
    private const val MAX_IDEAL_WARMTH = 2.80
    private const val IDEAL_SCAN_STEPS = 26
    private const val IDEAL_BISECTION_STEPS = 24

    val scaler: FeatureScaler =
        FeatureScaler(
            tempCMean = 19.427143,
            tempCStd = 10.927468,
            warmthUpperMean = 0.655193,
            warmthUpperStd = 0.466501,
            warmthLowerMean = 0.293057,
            warmthLowerStd = 0.154676,
            warmthHeadAndFeetMean = 0.253843,
            warmthHeadAndFeetStd = 0.102614,
            layerCountUpperMean = 1.691429,
            layerCountUpperStd = 0.748244,
            totalWarmthMean = 0.948250,
            totalWarmthStd = 0.544627,
        )

    val ratingMean: DoubleArray =
        doubleArrayOf(
            -1.303016,
            -0.121963,
            -1.359068,
            -0.020457,
            0.013023,
            -0.012561,
            -0.169822,
            0.186033,
            0.074983,
            0.332654,
        )

    val thermalMean: DoubleArray =
        doubleArrayOf(
            0.925069,
            -0.721340,
            -0.291788,
            -0.440784,
            -0.641045,
            0.227586,
            0.117553,
            -0.207501,
            -0.214698,
            -0.088286,
        )

    val thermalThreshold: Double
        get() = THERMAL_THRESHOLD_VALUE

    /**
     * Zero-survey [DecodedModel] combining population prior means with wide personal prior
     * covariances (`observationCount = 0`, `activePieceIds = emptyList()`).
     */
    val defaultDecodedModel: DecodedModel =
        DecodedModel(
            dataRevision = 0L,
            scaler = scaler,
            ratingPosterior =
                RatingPosterior(
                    mean = mk.ndarray(ratingMean.copyOf()),
                    covariance =
                        StatsFacade.diagonalMatrix(
                            BayesianRatingModel.defaultPriorVariances(FeatureExtractor.CORE_FEATURE_COUNT),
                        ),
                ),
            thermalPosterior =
                ThermalPosterior(
                    mean = mk.ndarray(thermalMean.copyOf()),
                    covariance =
                        StatsFacade.diagonalMatrix(
                            BayesianThermalModel.defaultPriorVariances(FeatureExtractor.CORE_FEATURE_COUNT),
                        ),
                    thresholdTau = thermalThreshold,
                ),
            activePieceIds = emptyList(),
            replay =
                ReplayMetadata(
                    observationCount = 0,
                    lastObservationEpochDays = 0L,
                    lastObservationEntryId = 0L,
                    historyFingerprint = 0L,
                ),
        )

    /**
     * Solves for the `totalWarmth` in `[0.20, 2.80]` that centres the prior or personal model's
     * latent thermal sensation at `0.0`, shifting smoothly as `model.thermalPosterior.mean[0]`
     * adapts to user feedback.
     */
    fun idealWarmth(
        tempC: Double,
        isRainy: Boolean,
        model: DecodedModel = defaultDecodedModel,
    ): Double {
        var resolved = MAX_IDEAL_WARMTH
        if (latentSensationAt(MIN_IDEAL_WARMTH, tempC, isRainy, model) >= 0.0) {
            resolved = MIN_IDEAL_WARMTH
        } else {
            val stepSize = (MAX_IDEAL_WARMTH - MIN_IDEAL_WARMTH) / IDEAL_SCAN_STEPS
            var prevW = MIN_IDEAL_WARMTH
            for (step in 1..IDEAL_SCAN_STEPS) {
                val currW = MIN_IDEAL_WARMTH + step * stepSize
                if (latentSensationAt(currW, tempC, isRainy, model) >= 0.0) {
                    resolved = bisectRoot(prevW, currW, tempC, isRainy, model)
                    break
                }
                prevW = currW
            }
        }
        return resolved
    }

    private fun bisectRoot(
        lowStart: Double,
        highStart: Double,
        tempC: Double,
        isRainy: Boolean,
        model: DecodedModel,
    ): Double {
        var lo = lowStart
        var hi = highStart
        repeat(IDEAL_BISECTION_STEPS) {
            val mid = 0.5 * (lo + hi)
            if (latentSensationAt(mid, tempC, isRainy, model) < 0.0) {
                lo = mid
            } else {
                hi = mid
            }
        }
        return 0.5 * (lo + hi)
    }

    private fun latentSensationAt(
        totalWarmth: Double,
        tempC: Double,
        isRainy: Boolean,
        model: DecodedModel,
    ): Double {
        val modelScaler = model.scaler
        val lowerWarmth = min(modelScaler.warmthLowerMean, 0.5 * totalWarmth)
        val upperWarmth = totalWarmth - lowerWarmth
        val raw =
            RawOutfitSignals(
                tempC = tempC,
                isRainy = isRainy,
                warmthUpper = upperWarmth,
                warmthLower = lowerWarmth,
                warmthHeadAndFeet = modelScaler.warmthHeadAndFeetMean,
                layerCountUpper = modelScaler.layerCountUpperMean,
            )
        val core = FeatureExtractor.buildCoreFeatures(raw, modelScaler)
        val mean = model.thermalPosterior.mean
        var dotProduct = 0.0
        for (i in 0 until FeatureExtractor.CORE_FEATURE_COUNT) {
            dotProduct += core[i] * mean[i]
        }
        return BayesianThermalModel.priorSensation(raw) + dotProduct
    }
}
