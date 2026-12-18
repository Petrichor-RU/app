package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.recommendation.model.LinearAlgebra
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinearAlgebraTest {
    @Test
    fun `dot computes exact inner product and rejects mismatched lengths`() {
        assertEquals(32.0, LinearAlgebra.dot(doubleArrayOf(1.0, 2.0, 3.0), doubleArrayOf(4.0, 5.0, 6.0)), 1e-12)
        assertEquals(0.0, LinearAlgebra.dot(DoubleArray(0), DoubleArray(0)), 1e-12)
        assertFailsWith<IllegalArgumentException> {
            LinearAlgebra.dot(doubleArrayOf(1.0, 2.0), doubleArrayOf(1.0))
        }
    }

    @Test
    fun `solvePositiveDefinite solves exact 3x3 symmetric positive-definite system`() {
        // A = [[4, 12, -16], [12, 37, -43], [-16, -43, 98]] (classic SPD Cholesky example), x = [1, -2, 0.5]
        val matrix =
            doubleArrayOf(
                4.0,
                12.0,
                -16.0,
                12.0,
                37.0,
                -43.0,
                -16.0,
                -43.0,
                98.0,
            )
        val expected = doubleArrayOf(1.0, -2.0, 0.5)
        val rhs = multiplyMatrixVector(matrix, expected, 3)

        val solved = assertNotNull(LinearAlgebra.solvePositiveDefinite(matrix, rhs, 3))
        for (i in expected.indices) {
            assertEquals(expected[i], solved[i], 1e-10)
        }
    }

    @Test
    fun `solvePositiveDefinite accurately solves ridge normal equations`() {
        val d = 6
        val rows =
            listOf(
                doubleArrayOf(1.0, -1.2, 0.0, 0.5, -0.3, 1.0),
                doubleArrayOf(1.0, 0.8, 1.0, -0.4, 0.2, 0.0),
                doubleArrayOf(1.0, 0.1, 0.0, 0.9, 0.6, 1.0),
                doubleArrayOf(1.0, -0.5, 1.0, -0.2, -0.8, 0.0),
            )
        val lambda = doubleArrayOf(1.0, 6.0, 6.0, 6.0, 10.0, 12.0)
        val trueDelta = doubleArrayOf(0.35, -0.15, 0.22, 0.41, -0.27, 0.18)

        val normal = DoubleArray(d * d)
        for (i in 0 until d) normal[i * d + i] = lambda[i]
        for (x in rows) {
            for (i in 0 until d) {
                for (j in 0 until d) {
                    normal[i * d + j] += x[i] * x[j]
                }
            }
        }
        val rhs = multiplyMatrixVector(normal, trueDelta, d)

        val solved = assertNotNull(LinearAlgebra.solvePositiveDefinite(normal, rhs, d))
        for (i in 0 until d) {
            assertTrue(abs(solved[i] - trueDelta[i]) < 1e-10, "Mismatch at $i: ${solved[i]} vs ${trueDelta[i]}")
        }
    }

    @Test
    fun `solvePositiveDefinite recovers rank-deficient semidefinite matrix via diagonal jitter`() {
        // Rank-1 singular symmetric matrix [[1, 1], [1, 1]]: fails without jitter, succeeds with jitter.
        val singular =
            doubleArrayOf(
                1.0,
                1.0,
                1.0,
                1.0,
            )
        val rhs = doubleArrayOf(2.0, 2.0)

        assertNull(LinearAlgebra.solvePositiveDefinite(singular, rhs, 2, jitter = 0.0))
        val recovered = assertNotNull(LinearAlgebra.solvePositiveDefinite(singular, rhs, 2, jitter = 1e-6))
        assertTrue(recovered.all { it.isFinite() })
        // Both components equal ~1.0 so A * x ~= [2, 2].
        assertEquals(1.0, recovered[0], 1e-5)
        assertEquals(1.0, recovered[1], 1e-5)
    }

    @Test
    fun `solvePositiveDefinite rejects non-positive-definite and non-finite inputs safely`() {
        val indefinite =
            doubleArrayOf(
                1.0,
                0.0,
                0.0,
                -2.0,
            )
        assertNull(LinearAlgebra.solvePositiveDefinite(indefinite, doubleArrayOf(1.0, 1.0), 2))

        val nanMatrix =
            doubleArrayOf(
                Double.NaN,
                0.0,
                0.0,
                1.0,
            )
        assertNull(LinearAlgebra.solvePositiveDefinite(nanMatrix, doubleArrayOf(1.0, 1.0), 2))

        val validMatrix =
            doubleArrayOf(
                2.0,
                0.0,
                0.0,
                2.0,
            )
        assertNull(LinearAlgebra.solvePositiveDefinite(validMatrix, doubleArrayOf(1.0, Double.POSITIVE_INFINITY), 2))
        assertEquals(0, assertNotNull(LinearAlgebra.solvePositiveDefinite(DoubleArray(0), DoubleArray(0), 0)).size)
    }

    private fun multiplyMatrixVector(
        matrix: DoubleArray,
        vector: DoubleArray,
        dimension: Int,
    ): DoubleArray =
        DoubleArray(dimension) { row ->
            var sum = 0.0
            val offset = row * dimension
            for (col in 0 until dimension) {
                sum += matrix[offset + col] * vector[col]
            }
            sum
        }
}
