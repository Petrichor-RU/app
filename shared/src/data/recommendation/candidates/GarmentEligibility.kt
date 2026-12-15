package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.recommendation.model.ComfortModel
import nl.petrichor.app.data.recommendation.model.FittedComfortModel
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.typeKey
import kotlin.math.abs

/** Structural layering role for an `UPPER` garment. */
internal enum class UpperRole {
    BASE,
    CLOSED_MID,
    OPEN_MID,
    OUTER,
}

private val OPEN_MID_TYPE_KEYS =
    setOf(
        BuiltInClothingTypes.VESTS.typeKey,
        BuiltInClothingTypes.BLAZERS.typeKey,
    )

private val CLOSED_MID_TYPE_KEYS =
    setOf(
        BuiltInClothingTypes.SWEATERS.typeKey,
        BuiltInClothingTypes.HOODIES.typeKey,
    )

private val OUTER_TYPE_KEYS =
    setOf(
        BuiltInClothingTypes.JACKETS.typeKey,
        BuiltInClothingTypes.COATS.typeKey,
    )

/**
 * Single source of truth for garment classification, temperature/rain eligibility, and
 * warmth-target tie-breaking across constructed outfits, default sample backfill, and
 * laundry replacement.
 */
internal object GarmentEligibility {
    const val RAINY_OUTER_MAX_TEMP_C = 22.0
    const val AFFINITY_TIE_SCALE = 0.08
    private const val OUTER_WARMTH_THRESHOLD = 0.95
    private const val MID_WARMTH_THRESHOLD = 0.60
    private const val COLD_HEADWEAR_MIN_WARMTH = 0.50
    private const val MID_OR_OUTER_MIN_IDEAL_WARMTH = 1.10
    private const val HEAVY_STACK_MAX_TEMP_C = 8.0
    private const val HEAVY_STACK_MIN_IDEAL_WARMTH = 1.55
    private const val STRICT_UPPER_BOUND_MIN_VIOLATION_C = 0.5

    fun typeOf(
        piece: ClothingPiece,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): ClothingTypeWithSupertype? = typeById[piece.typeId] ?: DefaultGarmentTemplates.fallbackTypeById[piece.typeId]

    fun groupZoneOf(
        piece: ClothingPiece,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): CoverageZone = typeOf(piece, typeById)?.supertype?.groupZone ?: CoverageZone.ACCESSORIES

    fun groupByZone(
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): Map<CoverageZone, List<ClothingPiece>> = pieces.groupBy { groupZoneOf(it, typeById) }

    fun upperRole(
        piece: ClothingPiece,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): UpperRole {
        val type = typeOf(piece, typeById) ?: return UpperRole.BASE
        val effectiveWarmth = maxOf(WarmthEncoding.typeWarmth(type), WarmthEncoding.warmth(piece, type))
        return when {
            type.typeKey in OUTER_TYPE_KEYS || type.suitableWhenWet -> UpperRole.OUTER
            type.typeKey in OPEN_MID_TYPE_KEYS -> UpperRole.OPEN_MID
            type.typeKey in CLOSED_MID_TYPE_KEYS -> UpperRole.CLOSED_MID
            effectiveWarmth >= OUTER_WARMTH_THRESHOLD -> UpperRole.OUTER
            effectiveWarmth >= MID_WARMTH_THRESHOLD -> UpperRole.CLOSED_MID
            else -> UpperRole.BASE
        }
    }

    fun isColdHeadwear(type: ClothingTypeWithSupertype): Boolean = type.maxOfferTempC != null || type.warmth >= COLD_HEADWEAR_MIN_WARMTH

    fun needsMidOrOuterLayer(
        tempC: Double,
        isRainy: Boolean,
        idealWarmth: Double,
    ): Boolean =
        tempC < BuiltInClothingTypes.OUTER_LAYER_MAX_TEMP_C ||
            (isRainy && tempC < RAINY_OUTER_MAX_TEMP_C) ||
            idealWarmth > MID_OR_OUTER_MIN_IDEAL_WARMTH

    fun needsHeavyUpperStack(
        tempC: Double,
        idealWarmth: Double,
    ): Boolean = tempC < HEAVY_STACK_MAX_TEMP_C || idealWarmth > HEAVY_STACK_MIN_IDEAL_WARMTH

    /**
     * Degrees outside [type]'s temperature bounds (`0.0` when eligible). In rain, rain-appropriate
     * mid/outer layers whose dry limit is at least [BuiltInClothingTypes.OUTER_LAYER_MAX_TEMP_C]
     * extend up to [RAINY_OUTER_MAX_TEMP_C], keeping winter coats capped at their lower limit.
     */
    fun tempBoundViolationC(
        type: ClothingTypeWithSupertype,
        tempC: Double,
        isRainy: Boolean,
        ignoreMin: Boolean = false,
        role: UpperRole? = null,
    ): Double {
        val minTemp = if (ignoreMin) null else type.minOfferTempC
        val dryMax = type.maxOfferTempC
        val stretchesInRain =
            isRainy &&
                when (role) {
                    UpperRole.OUTER -> type.suitableWhenWet && (dryMax == null || dryMax >= BuiltInClothingTypes.OUTER_LAYER_MAX_TEMP_C)
                    UpperRole.CLOSED_MID, UpperRole.OPEN_MID -> dryMax != null && dryMax >= BuiltInClothingTypes.OUTER_LAYER_MAX_TEMP_C
                    else -> false
                }
        val maxTemp = if (stretchesInRain) RAINY_OUTER_MAX_TEMP_C else dryMax
        val belowMin = if (minTemp != null && tempC < minTemp) minTemp - tempC else 0.0
        val aboveMax =
            if (maxTemp != null && tempC >= maxTemp) {
                maxOf(STRICT_UPPER_BOUND_MIN_VIOLATION_C, tempC - maxTemp)
            } else {
                0.0
            }
        return belowMin + aboveMax
    }

    fun isWithinTempBounds(
        type: ClothingTypeWithSupertype,
        tempC: Double,
        isRainy: Boolean,
        ignoreMin: Boolean = false,
        role: UpperRole? = null,
    ): Boolean = tempBoundViolationC(type, tempC, isRainy, ignoreMin, role) == 0.0

    /**
     * Lower-is-better tie-break key for pruning a pool before full [ComfortModel] evaluation:
     * distance of [FittedComfortModel.effectiveWarmth] to [targetWarmth] nudged gently by
     * [FittedComfortModel.pieceAffinity].
     */
    fun targetRankKey(
        piece: ClothingPiece,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        model: FittedComfortModel,
        targetWarmth: Double,
    ): Double =
        abs(model.effectiveWarmth(piece, typeOf(piece, typeById)) - targetWarmth) -
            AFFINITY_TIE_SCALE * model.pieceAffinity(piece)
}
