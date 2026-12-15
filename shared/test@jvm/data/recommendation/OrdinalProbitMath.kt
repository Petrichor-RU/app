package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.model.FeatureScaler
import nl.petrichor.app.data.recommendation.model.LinearAlgebra
import nl.petrichor.app.data.recommendation.model.RawOutfitSignals
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Numerical primitives and MAP solvers for offline ordinal probit thermal fitting and ridge
 * rating fitting used by [PopulationPriorFitter].
 */
@Suppress("TooManyFunctions") // cohesive numerical math & MAP solver primitives
internal object OrdinalProbitMath {
    const val THERMAL_PRIOR_IDEAL_INTERCEPT = 2.4
    const val THERMAL_PRIOR_IDEAL_SLOPE = 0.07
    const val THERMAL_PRIOR_RAINY_IDEAL_BONUS = 0.2
    const val THERMAL_PRIOR_SENSATION_SCALE = 3.0
    const val COMFORT_VERDICT_BOUNDARY = 0.45
    const val COMFORT_THERMAL_SIGMA = 0.75

    private val thermalPriorVariances =
        doubleArrayOf(0.8, 0.15, 0.15, 0.15, 0.15, 0.15, 0.15, 0.15, 0.15, 0.06, 0.06, 0.06, 0.06, 0.06, 0.06)
    private const val RATING_OBSERVATION_VARIANCE = 0.64
    private val ratingPriorVariances =
        doubleArrayOf(2.0, 0.8, 0.8, 0.8, 0.8, 0.8, 0.8, 0.8, 0.8, 0.4, 0.4, 0.4, 0.4, 0.4, 0.4)

    private const val TAIL_GUARD_Z = 6.0
    private const val MAX_DELTA2 = 0.999999
    private const val MAX_NEWTON_ITERS = 40

    private val sqrt2 = sqrt(2.0)
    private val invSqrt2Pi = 1.0 / sqrt(2.0 * PI)

    fun thermalPriorSensation(raw: RawOutfitSignals): Double {
        val ideal =
            THERMAL_PRIOR_IDEAL_INTERCEPT -
                THERMAL_PRIOR_IDEAL_SLOPE * raw.tempC +
                if (raw.isRainy) THERMAL_PRIOR_RAINY_IDEAL_BONUS else 0.0
        return THERMAL_PRIOR_SENSATION_SCALE * (raw.totalWarmth - ideal)
    }

    fun verdictIndex(verdict: String): Int =
        when (verdict) {
            "too_cold" -> 0
            "perfect" -> 1
            "too_warm" -> 2
            else -> error("Unknown thermalSensation verdict '$verdict'")
        }

    fun thermalProbabilities(
        mu: Double,
        tau: Double,
    ): DoubleArray {
        val cdfCold = normCdf(-tau - mu).coerceIn(0.0, 1.0)
        val cdfWarm = normCdf(tau - mu).coerceIn(cdfCold, 1.0)
        return doubleArrayOf(
            cdfCold,
            (cdfWarm - cdfCold).coerceIn(0.0, 1.0),
            (1.0 - cdfWarm).coerceIn(0.0, 1.0),
        )
    }

    fun fitThermalMap(
        featuresList: List<DoubleArray>,
        samples: List<FittedWalkSample>,
        tau: Double,
        regScale: Double,
    ): DoubleArray {
        var weights = DoubleArray(FeatureExtractor.CORE_FEATURE_COUNT)
        var stepCount = 0
        var converged = false
        while (stepCount < MAX_NEWTON_ITERS && !converged) {
            val next = newtonThermalStep(weights, featuresList, samples, tau, regScale)
            if (next == null) {
                converged = true
            } else {
                weights = next
                stepCount++
            }
        }
        return weights
    }

    fun fitRatingMap(
        featuresList: List<DoubleArray>,
        samples: List<FittedWalkSample>,
        regScale: Double,
    ): DoubleArray {
        val d = FeatureExtractor.CORE_FEATURE_COUNT
        val invObs = 1.0 / RATING_OBSERVATION_VARIANCE
        val matrix = DoubleArray(d * d)
        val rhs = DoubleArray(d)
        for (j in 0 until d) {
            matrix[j * d + j] = regScale / ratingPriorVariances[j]
        }
        for (idx in samples.indices) {
            val x = featuresList[idx]
            val target = samples[idx].comfortScore.toDouble()
            for (i in 0 until d) {
                val xi = x[i] * invObs
                rhs[i] += xi * target
                for (j in i until d) {
                    matrix[i * d + j] += xi * x[j]
                }
            }
        }
        mirrorUpperTriangle(matrix, d)
        return requireNotNull(LinearAlgebra.solvePositiveDefinite(matrix, rhs, d))
    }

    fun foldThermalBaseline(
        scaler: FeatureScaler,
        thermalMean: DoubleArray,
        tau: Double,
    ): DoubleArray {
        val scale = THERMAL_PRIOR_SENSATION_SCALE
        val folded = thermalMean.copyOf()
        folded[0] +=
            scale * (
                scaler.warmthUpperMean + scaler.warmthLowerMean -
                    THERMAL_PRIOR_IDEAL_INTERCEPT +
                    THERMAL_PRIOR_IDEAL_SLOPE * scaler.tempCMean
            )
        folded[1] += scale * THERMAL_PRIOR_IDEAL_SLOPE * scaler.tempCStd
        folded[2] -= scale * THERMAL_PRIOR_RAINY_IDEAL_BONUS
        folded[3] += scale * scaler.warmthUpperStd
        folded[4] += scale * scaler.warmthLowerStd
        val factor = COMFORT_VERDICT_BOUNDARY / tau
        for (i in folded.indices) {
            folded[i] *= factor
        }
        return folded
    }

    private fun newtonThermalStep(
        weights: DoubleArray,
        featuresList: List<DoubleArray>,
        samples: List<FittedWalkSample>,
        tau: Double,
        regScale: Double,
    ): DoubleArray? {
        val d = FeatureExtractor.CORE_FEATURE_COUNT
        val grad = DoubleArray(d) { j -> regScale * weights[j] / thermalPriorVariances[j] }
        val hess = DoubleArray(d * d)
        for (j in 0 until d) {
            hess[j * d + j] = regScale / thermalPriorVariances[j]
        }
        accumulateThermalDerivatives(weights, featuresList, samples, tau, grad, hess)
        mirrorUpperTriangle(hess, d)

        val negGrad = DoubleArray(d) { j -> -grad[j] }
        val step = requireNotNull(LinearAlgebra.solvePositiveDefinite(hess, negGrad, d))
        if (step.maxOf { abs(it) } < 1e-9) return null
        return backtrackingLineSearch(weights, step, featuresList, samples, tau, regScale)
    }

    @Suppress("LongParameterList") // primitive accumulators avoid per-iteration allocations
    private fun accumulateThermalDerivatives(
        weights: DoubleArray,
        featuresList: List<DoubleArray>,
        samples: List<FittedWalkSample>,
        tau: Double,
        grad: DoubleArray,
        hess: DoubleArray,
    ) {
        val d = FeatureExtractor.CORE_FEATURE_COUNT
        for (idx in samples.indices) {
            val x = featuresList[idx]
            val sample = samples[idx]
            val mu = thermalPriorSensation(sample.raw) + LinearAlgebra.dot(x, weights)
            val [d1, d2] = truncatedNormalDeltaMoments(sample.thermalSensation, mu, tau)
            for (j in 0 until d) {
                grad[j] -= d1 * x[j]
            }
            if (d2 > 0.0) {
                addOuterProduct(hess, x, d2, d)
            }
        }
    }

    private fun addOuterProduct(
        hess: DoubleArray,
        x: DoubleArray,
        scale: Double,
        d: Int,
    ) {
        for (i in 0 until d) {
            val xiScale = scale * x[i]
            for (j in i until d) {
                hess[i * d + j] += xiScale * x[j]
            }
        }
    }

    private fun mirrorUpperTriangle(
        matrix: DoubleArray,
        d: Int,
    ) {
        for (i in 0 until d) {
            for (j in 0 until i) {
                matrix[i * d + j] = matrix[j * d + i]
            }
        }
    }

    @Suppress("LongParameterList")
    private fun backtrackingLineSearch(
        weights: DoubleArray,
        step: DoubleArray,
        featuresList: List<DoubleArray>,
        samples: List<FittedWalkSample>,
        tau: Double,
        regScale: Double,
    ): DoubleArray? {
        val baseObj = thermalObjective(weights, featuresList, samples, tau, regScale)
        var alpha = 1.0
        var accepted: DoubleArray? = null
        while (alpha >= 1e-4 && accepted == null) {
            val cand = DoubleArray(weights.size) { j -> weights[j] + alpha * step[j] }
            if (thermalObjective(cand, featuresList, samples, tau, regScale) <= baseObj + 1e-12) {
                accepted = cand
            } else {
                alpha *= 0.5
            }
        }
        return accepted
    }

    private fun thermalObjective(
        weights: DoubleArray,
        featuresList: List<DoubleArray>,
        samples: List<FittedWalkSample>,
        tau: Double,
        regScale: Double,
    ): Double {
        var nll = 0.0
        for (idx in samples.indices) {
            val sample = samples[idx]
            val mu = thermalPriorSensation(sample.raw) + LinearAlgebra.dot(featuresList[idx], weights)
            val probs = thermalProbabilities(mu, tau)
            val p = probs[verdictIndex(sample.thermalSensation)]
            nll -= ln(max(p, 1e-15))
        }
        var reg = 0.0
        for (j in weights.indices) {
            reg += (weights[j] * weights[j]) / thermalPriorVariances[j]
        }
        return nll + 0.5 * regScale * reg
    }

    private fun normPdf(z: Double): Double = invSqrt2Pi * exp(-0.5 * z * z)

    /** Abramowitz & Stegun 7.1.26 erfc approximation (max error < 1.5e-7). */
    private fun normCdf(z: Double): Double {
        val x = abs(z) / sqrt2
        val t = 1.0 / (1.0 + 0.3275911 * x)
        val poly =
            t * (
                0.254829592 +
                    t * (
                        -0.284496736 +
                            t * (
                                1.421413741 +
                                    t * (-1.453152027 + t * 1.061405429)
                            )
                    )
            )
        val erfcAbs = poly * exp(-x * x)
        return if (z >= 0.0) 1.0 - 0.5 * erfcAbs else 0.5 * erfcAbs
    }

    private fun upperTailMillsRatio(z: Double): Pair<Double, Double> =
        if (z <= TAIL_GUARD_Z) {
            val tail = normCdf(-z)
            val m = if (tail > 0.0) normPdf(z) / tail else 0.0
            m to (m - z)
        } else {
            var denom = z
            for (k in 10 downTo 2) {
                denom = z + k.toDouble() / denom
            }
            val mMinusZ = 1.0 / denom
            (z + mMinusZ) to mMinusZ
        }

    private fun truncatedNormalDeltaMoments(
        verdict: String,
        mu: Double,
        tau: Double,
    ): Pair<Double, Double> =
        when (verdict) {
            "too_cold" -> {
                val [m, mMinus] = upperTailMillsRatio(-(-tau - mu))
                -m to (m * mMinus).coerceIn(0.0, MAX_DELTA2)
            }

            "too_warm" -> {
                val [m, mMinus] = upperTailMillsRatio(tau - mu)
                m to (m * mMinus).coerceIn(0.0, MAX_DELTA2)
            }

            else -> {
                perfectIntervalMoments(-tau - mu, tau - mu)
            }
        }

    private fun perfectIntervalMoments(
        alpha: Double,
        beta: Double,
    ): Pair<Double, Double> =
        when {
            alpha > TAIL_GUARD_Z -> {
                perfectRightTailMoments(alpha, beta)
            }

            beta < -TAIL_GUARD_Z -> {
                val [posD1, d2] = perfectRightTailMoments(-beta, -alpha)
                -posD1 to d2
            }

            else -> {
                val z = normCdf(beta) - normCdf(alpha)
                if (z <= 1e-12) {
                    val delta = beta - alpha
                    0.5 * (alpha + beta) to (1.0 - delta * delta / 12.0).coerceIn(0.0, MAX_DELTA2)
                } else {
                    val phiA = normPdf(alpha)
                    val phiB = normPdf(beta)
                    val d1 = (phiA - phiB) / z
                    d1 to (d1 * d1 - (alpha * phiA - beta * phiB) / z).coerceIn(0.0, MAX_DELTA2)
                }
            }
        }

    private fun perfectRightTailMoments(
        alpha: Double,
        beta: Double,
    ): Pair<Double, Double> {
        val delta = beta - alpha
        val ratioExp = exp(-0.5 * delta * (alpha + beta))
        val [mAlpha, mAlphaMinus] = upperTailMillsRatio(alpha)
        val [mBeta, _] = upperTailMillsRatio(beta)
        val denom = 1.0 / mAlpha - ratioExp / mBeta
        return when {
            ratioExp < 1e-15 -> {
                mAlpha to (mAlpha * mAlphaMinus).coerceIn(0.0, MAX_DELTA2)
            }

            denom <= 1e-12 -> {
                0.5 * (alpha + beta) to (1.0 - delta * delta / 12.0).coerceIn(0.0, MAX_DELTA2)
            }

            else -> {
                val d1 = (1.0 - ratioExp) / denom
                val bracket = (alpha - beta * ratioExp) / denom
                d1 to (d1 * d1 - bracket).coerceIn(0.0, MAX_DELTA2)
            }
        }
    }
}
