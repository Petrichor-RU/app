package nl.petrichor.app.data.recommendation

import kotlin.math.sqrt

/**
 * Pure-Kotlin primitive linear algebra helpers for on-the-fly ridge regression.
 * Runs identically across all KMP targets (`jvm`, `android`, `ios`, `wasmJs`) with zero external
 * math dependencies.
 */
internal object LinearAlgebra {
    const val DEFAULT_JITTER = 1e-8

    /** Inner product of two equal-length vectors. */
    fun dot(
        lhs: DoubleArray,
        rhs: DoubleArray,
    ): Double {
        require(lhs.size == rhs.size) { "Vector length mismatch: ${lhs.size} vs ${rhs.size}." }
        var sum = 0.0
        for (i in lhs.indices) {
            sum += lhs[i] * rhs[i]
        }
        return sum
    }

    /**
     * Solves `A x = b` for a symmetric positive-definite `dimension x dimension` [matrix] stored
     * in flat row-major order via Cholesky factorisation (`L L^T = A`) and forward/backward
     * substitution.
     *
     * Retries once with tiny diagonal [jitter] if direct factorisation fails due to numerical
     * ill-conditioning; returns `null` if the system remains non-positive-definite or contains
     * non-finite values.
     */
    fun solvePositiveDefinite(
        matrix: DoubleArray,
        rhs: DoubleArray,
        dimension: Int,
        jitter: Double = DEFAULT_JITTER,
    ): DoubleArray? {
        require(dimension >= 0) { "Dimension must be non-negative: $dimension." }
        require(matrix.size == dimension * dimension) {
            "Matrix buffer size ${matrix.size} does not match ${dimension}x$dimension."
        }
        require(rhs.size == dimension) { "RHS vector length ${rhs.size} does not match $dimension." }
        if (dimension == 0) return DoubleArray(0)
        return choleskySolve(matrix, rhs, dimension, diagonalJitter = 0.0)
            ?: jitter.takeIf { it > 0.0 }?.let { choleskySolve(matrix, rhs, dimension, diagonalJitter = it) }
    }

    private fun choleskySolve(
        matrix: DoubleArray,
        rhs: DoubleArray,
        dimension: Int,
        diagonalJitter: Double,
    ): DoubleArray? =
        choleskyFactor(matrix, dimension, diagonalJitter)
            ?.let { lower ->
                forwardSubstitute(lower, rhs, dimension)
                    ?.let { intermediate -> backwardSubstitute(lower, intermediate, dimension) }
            }

    private fun choleskyFactor(
        matrix: DoubleArray,
        dimension: Int,
        diagonalJitter: Double,
    ): DoubleArray? {
        val lower = DoubleArray(dimension * dimension)
        for (row in 0 until dimension) {
            if (!fillCholeskyRow(matrix, lower, dimension, row, diagonalJitter)) return null
        }
        return lower
    }

    private fun fillCholeskyRow(
        matrix: DoubleArray,
        lower: DoubleArray,
        dimension: Int,
        row: Int,
        diagonalJitter: Double,
    ): Boolean {
        val rowOffset = row * dimension
        for (col in 0..row) {
            val sum = choleskyEntrySum(matrix, lower, dimension, row, col, diagonalJitter)
            val entry =
                if (row == col) {
                    if (sum > 0.0 && sum.isFinite()) sqrt(sum) else Double.NaN
                } else {
                    sum / lower[col * dimension + col]
                }
            if (!entry.isFinite()) return false
            lower[rowOffset + col] = entry
        }
        return true
    }

    @Suppress("LongParameterList") // flat primitive buffer indices avoid object allocations inside the O(d^3) loop
    private fun choleskyEntrySum(
        matrix: DoubleArray,
        lower: DoubleArray,
        dimension: Int,
        row: Int,
        col: Int,
        diagonalJitter: Double,
    ): Double {
        val rowOffset = row * dimension
        val colOffset = col * dimension
        var sum = matrix[rowOffset + col]
        if (row == col) sum += diagonalJitter
        for (k in 0 until col) {
            sum -= lower[rowOffset + k] * lower[colOffset + k]
        }
        return sum
    }

    private fun forwardSubstitute(
        lower: DoubleArray,
        rhs: DoubleArray,
        dimension: Int,
    ): DoubleArray? {
        val y = DoubleArray(dimension)
        for (i in 0 until dimension) {
            var sum = rhs[i]
            val rowI = i * dimension
            for (k in 0 until i) {
                sum -= lower[rowI + k] * y[k]
            }
            val value = sum / lower[rowI + i]
            if (!value.isFinite()) return null
            y[i] = value
        }
        return y
    }

    private fun backwardSubstitute(
        lower: DoubleArray,
        y: DoubleArray,
        dimension: Int,
    ): DoubleArray? {
        val x = DoubleArray(dimension)
        for (i in (dimension - 1) downTo 0) {
            var sum = y[i]
            for (k in (i + 1) until dimension) {
                sum -= lower[k * dimension + i] * x[k]
            }
            val value = sum / lower[i * dimension + i]
            if (!value.isFinite()) return null
            x[i] = value
        }
        return x
    }
}
