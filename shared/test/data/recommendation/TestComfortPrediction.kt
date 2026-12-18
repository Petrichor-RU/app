package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.recommendation.model.ComfortModel
import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.model.FittedComfortModel
import nl.petrichor.app.data.recommendation.model.LinearAlgebra
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import kotlin.math.exp

/**
 * Test-only regression prediction helper for evaluating [FittedComfortModel] weights directly in
 * unit tests and [EvaluationHarness] without exposing unused prediction APIs in production code.
 */
internal data class TestComfortPrediction(
    val predictedRating: Double,
    val thermalSensation: Double,
    val thermalComfort: Double,
    val combinedScore: Double,
)

private const val ALPHA_THERMAL_WEIGHT = 0.45
private const val THERMAL_SIGMA = 0.75
private const val RATING_SPAN = ComfortModel.RATING_MAX - ComfortModel.RATING_MIN

internal fun FittedComfortModel.predictForTest(
    tempC: Double,
    isRainy: Boolean,
    pieces: List<ClothingPiece>,
    typeById: Map<Long, ClothingTypeWithSupertype>,
): TestComfortPrediction {
    val raw = FeatureExtractor.extractRaw(tempC, isRainy, pieces, typeById)
    val features = FeatureExtractor.buildFeatures(raw, scaler, pieces, featureIndex)
    val predictedRating = LinearAlgebra.dot(features, ratingWeights).coerceIn(ComfortModel.RATING_MIN, ComfortModel.RATING_MAX)
    val normalisedRating = (predictedRating - ComfortModel.RATING_MIN) / RATING_SPAN
    val thermalSensation = LinearAlgebra.dot(features, thermalWeights)
    val thermalComfort = exp(-(thermalSensation * thermalSensation) / (2.0 * THERMAL_SIGMA * THERMAL_SIGMA))
    val blendedUnit = (1.0 - ALPHA_THERMAL_WEIGHT) * normalisedRating + ALPHA_THERMAL_WEIGHT * thermalComfort
    val combinedScore = (ComfortModel.RATING_MIN + RATING_SPAN * blendedUnit).coerceIn(ComfortModel.RATING_MIN, ComfortModel.RATING_MAX)
    return TestComfortPrediction(
        predictedRating = predictedRating,
        thermalSensation = thermalSensation,
        thermalComfort = thermalComfort,
        combinedScore = combinedScore,
    )
}
