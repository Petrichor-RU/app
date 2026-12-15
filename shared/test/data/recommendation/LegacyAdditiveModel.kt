package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.recommendation.model.LinearAlgebra
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import nl.petrichor.app.data.recommendation.scoring.entryTemperature
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone

/**
 * Legacy 8-feature additive linear regression retained strictly inside test code to measure
 * ablation gains of the hierarchical prior-centred ridge model, using pure-Kotlin [LinearAlgebra].
 */
internal object LegacyAdditiveModel {
    private const val LAMBDA = 0.5
    private const val JITTER = 1e-8

    fun fit(
        history: List<OutfitEntryWithPieces>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): DoubleArray? {
        val samples =
            history.mapNotNull { item ->
                val temp = entryTemperature(item.entry) ?: return@mapNotNull null
                val score = item.entry.surveyFeelingScore?.toDouble() ?: return@mapNotNull null
                legacyFeatureVector(temp, item.entry.isRainy, item.pieces, typeById) to score
            }
        if (samples.isEmpty()) return null
        val n = samples.size
        val d = samples.first().first.size
        val normal = DoubleArray(d * d)
        val rhs = DoubleArray(d)
        normal[0] = JITTER
        for (i in 1 until d) {
            normal[i * d + i] = LAMBDA * n
        }
        for ((x, target) in samples) {
            for (i in 0 until d) {
                rhs[i] += x[i] * target
                val offset = i * d
                for (j in 0 until d) {
                    normal[offset + j] += x[i] * x[j]
                }
            }
        }
        return LinearAlgebra.solvePositiveDefinite(normal, rhs, d)
    }

    fun predict(
        coefficients: DoubleArray,
        tempC: Double,
        isRainy: Boolean,
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): Double {
        val features = legacyFeatureVector(tempC, isRainy, pieces, typeById)
        return LinearAlgebra.dot(coefficients, features).coerceIn(1.0, 5.0)
    }

    private fun legacyFeatureVector(
        tempC: Double,
        isRainy: Boolean,
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): DoubleArray =
        doubleArrayOf(
            1.0,
            tempC,
            WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.UPPER),
            WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.LOWER),
            WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.HEAD),
            WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.FEET),
            WarmthEncoding.layerCount(pieces, typeById, CoverageZone.UPPER).toDouble(),
            if (isRainy) 1.0 else 0.0,
        )
}
