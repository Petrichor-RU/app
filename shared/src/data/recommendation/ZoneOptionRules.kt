package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.recommendation.WarmthEncoding.warmth
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import kotlin.math.abs

internal const val AFFINITY_TIE_SCALE = 0.08
private const val RAIN_OUTER_TIE_BONUS = 0.05

/** Shared inputs needed when ranking and filtering pieces within individual coverage zones. */
internal data class ZoneRankingContext(
    val typeById: Map<Long, ClothingTypeWithSupertype>,
    val model: FittedComfortModel,
    val tempC: Double,
    val isRainy: Boolean,
    val idealWarmth: Double,
)

/**
 * Per-zone piece ranking, weather-bounded footwear selection, and accessory bundling rules.
 */
internal object ZoneOptionRules {
    private const val COLD_FOOTWEAR_MAX_TEMP_C = 10.0
    private const val MAX_ACCESSORIES_PER_OUTFIT = 2
    private const val MIN_THERMAL_ACCESSORY_TARGET = 0.25
    private const val THERMAL_ACCESSORY_IDEAL_SHARE = 0.20

    fun isWetSuitableType(type: ClothingTypeWithSupertype?): Boolean = type?.suitableWhenWet == true

    /**
     * Ranks [pieces] closest to [target] warmth with a gentle [FittedComfortModel.pieceAffinity]
     * tie-break, plus a small wet-suitability tie-break when [preferWetSuitable] is enabled.
     */
    fun rankByTarget(
        pieces: List<ClothingPiece>,
        context: ZoneRankingContext,
        target: Double,
        limit: Int,
        preferWetSuitable: Boolean = false,
    ): List<ClothingPiece> =
        pieces
            .sortedBy { piece ->
                val type = context.typeById[piece.typeId]
                val wetBonus = if (preferWetSuitable && isWetSuitableType(type)) RAIN_OUTER_TIE_BONUS else 0.0
                abs(warmth(piece, type) - target) - AFFINITY_TIE_SCALE * context.model.pieceAffinity(piece) - wetBonus
            }.take(limit)

    /**
     * Selects footwear using clear weather boundaries rather than warmth-share matching:
     * - Wet-only footwear (e.g. `Rain Boots`) is excluded on dry days and prioritised when rainy.
     * - Standard footwear respects each type's temperature bounds (`minOfferTempC` / `maxOfferTempC`),
     *   preferring warmer footwear below [COLD_FOOTWEAR_MAX_TEMP_C] (e.g. `Boots` over `Sneakers`)
     *   and lighter footwear at or above [COLD_FOOTWEAR_MAX_TEMP_C] (e.g. `Sneakers` over `Boots`),
     *   with [FittedComfortModel.pieceAffinity] breaking ties.
     */
    fun selectFootwear(
        pieces: List<ClothingPiece>,
        context: ZoneRankingContext,
        limit: Int,
    ): List<ClothingPiece> {
        val (wetOnly, standard) = pieces.partition { isWetSuitableType(context.typeById[it.typeId]) }
        val eligibleStandard =
            standard.filter { piece ->
                val type = context.typeById[piece.typeId]
                type != null && isWithinTempBounds(type, context.tempC)
            }
        val selectedStandard = rankFootwearByWeather(eligibleStandard, context, limit)
        return if (!context.isRainy) {
            selectedStandard
        } else {
            // Wet-suitable footwear stays eligible in warm rain regardless of dry maxOfferTempC.
            val selectedWet = rankFootwearByWeather(wetOnly, context, limit)
            selectedWet + selectedStandard
        }
    }

    /**
     * Builds compact accessory bundles: in cold weather, up to [MAX_ACCESSORIES_PER_OUTFIT]
     * distinct thermal accessory types (e.g. scarf + gloves) are paired ahead of non-thermal
     * accessories; non-thermal accessories respect `minOfferTempC` (e.g. sunglasses only when warm
     * and dry).
     */
    fun buildAccessoryBundles(
        pieces: List<ClothingPiece>,
        context: ZoneRankingContext,
    ): List<List<ClothingPiece>> {
        val thermalTarget = maxOf(MIN_THERMAL_ACCESSORY_TARGET, context.idealWarmth * THERMAL_ACCESSORY_IDEAL_SHARE)
        val topThermal =
            pieces
                .filter { piece ->
                    val type = context.typeById[piece.typeId]
                    type != null &&
                        WarmthEncoding.typeWarmth(type) > 0.0 &&
                        (type.maxOfferTempC == null || context.tempC < type.maxOfferTempC)
                }.groupBy { it.typeId }
                .values
                .map { sameTypePieces ->
                    sameTypePieces.minBy { piece ->
                        abs(warmth(piece, context.typeById[piece.typeId]) - thermalTarget) -
                            AFFINITY_TIE_SCALE * context.model.pieceAffinity(piece)
                    }
                }.sortedBy { piece ->
                    abs(warmth(piece, context.typeById[piece.typeId]) - thermalTarget) -
                        AFFINITY_TIE_SCALE * context.model.pieceAffinity(piece)
                }.take(MAX_ACCESSORIES_PER_OUTFIT)

        val topNonThermal =
            pieces
                .filter { piece ->
                    val type = context.typeById[piece.typeId]
                    type != null &&
                        WarmthEncoding.typeWarmth(type) == 0.0 &&
                        isNonThermalEligible(type, context.tempC, context.isRainy)
                }.maxByOrNull { context.model.pieceAffinity(it) }

        return when {
            topThermal.size >= 2 -> {
                listOf(
                    listOf(topThermal[0], topThermal[1]),
                    listOf(topThermal[0]),
                    listOf(topThermal[1]),
                )
            }

            topThermal.size == 1 -> {
                listOfNotNull(
                    listOf(topThermal[0]),
                    topNonThermal?.let(::listOf),
                )
            }

            else -> {
                listOfNotNull(topNonThermal?.let(::listOf))
            }
        }
    }

    private fun rankFootwearByWeather(
        pieces: List<ClothingPiece>,
        context: ZoneRankingContext,
        limit: Int,
    ): List<ClothingPiece> {
        val preferWarmer = context.tempC < COLD_FOOTWEAR_MAX_TEMP_C
        return pieces
            .sortedBy { piece ->
                val pieceWarmth = warmth(piece, context.typeById[piece.typeId])
                val warmthRank = if (preferWarmer) -pieceWarmth else pieceWarmth
                warmthRank - AFFINITY_TIE_SCALE * context.model.pieceAffinity(piece)
            }.take(limit)
    }

    private fun isWithinTempBounds(
        type: ClothingTypeWithSupertype,
        tempC: Double,
    ): Boolean =
        (type.minOfferTempC == null || tempC >= type.minOfferTempC) &&
            (type.maxOfferTempC == null || tempC < type.maxOfferTempC)

    private fun isNonThermalEligible(
        type: ClothingTypeWithSupertype,
        tempC: Double,
        isRainy: Boolean,
    ): Boolean {
        val minTemp = type.minOfferTempC ?: return true
        return !isRainy && tempC >= minTemp
    }
}
