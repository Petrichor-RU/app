package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype

private const val MAX_ACCESSORIES = 2
private const val COLD_ACCESSORY_MARGIN_C = 2.0
private const val DEFAULT_THERMAL_CUTOFF_C = 15.0

/** Selects thermal, warm-dry, and habit-unlocked accessories for [tempC]. */
internal fun selectAccessories(
    accessoryPool: List<ClothingPiece>,
    context: RecommendationScoringContext,
    tempC: Double,
): List<ClothingPiece> {
    val isRainy = context.input.isRainy
    val typed =
        accessoryPool.mapNotNull { piece ->
            GarmentEligibility
                .typeOf(piece, context.typeById)
                ?.takeIf { GarmentEligibility.isWithinTempBounds(it, tempC, isRainy) }
                ?.let { piece to it }
        }
    val coldThermal =
        typed
            .filter { [_, type] ->
                type.warmth > 0.0 && tempC < (type.maxOfferTempC ?: DEFAULT_THERMAL_CUTOFF_C) - COLD_ACCESSORY_MARGIN_C
            }.groupBy { [piece, _] -> piece.typeId }
            .values
            .map { sameType -> sameType.maxBy { [piece, _] -> context.model.pieceAffinity(piece) } }
            .sortedWith(
                compareBy<Pair<ClothingPiece, ClothingTypeWithSupertype>> { [_, type] ->
                    type.maxOfferTempC ?: DEFAULT_THERMAL_CUTOFF_C
                }.thenByDescending { [piece, _] -> context.model.pieceAffinity(piece) },
            ).map { [piece, _] -> piece }
    val nonThermal = typed.filter { [_, type] -> type.warmth == 0.0 }
    val warmDry =
        nonThermal
            .filter { [_, type] -> !isRainy && type.minOfferTempC != null }
            .maxByOrNull { [piece, _] -> context.model.pieceAffinity(piece) }
            ?.first
    val habit =
        nonThermal
            .filter { [piece, type] -> type.minOfferTempC == null && context.habits.isUnlocked(piece, tempC) }
            .maxByOrNull { [piece, _] -> context.model.pieceAffinity(piece) }
            ?.first
    return (coldThermal + listOfNotNull(warmDry, habit)).distinctBy { it.id }.take(MAX_ACCESSORIES)
}
