package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.WarmthLevel

/** Fixed display order and labels for outfit groups. */
val groupDisplayOrder: List<CoverageZone> =
    listOf(
        CoverageZone.HEAD,
        CoverageZone.UPPER,
        CoverageZone.LOWER,
        CoverageZone.FULL_BODY,
        CoverageZone.FEET,
        CoverageZone.ACCESSORIES,
    )

fun groupLabel(zone: CoverageZone): String =
    when (zone) {
        CoverageZone.HEAD -> "Headwear"
        CoverageZone.UPPER -> "Upper body"
        CoverageZone.LOWER -> "Lower body"
        CoverageZone.FULL_BODY -> "Full body"
        CoverageZone.FEET -> "Footwear"
        CoverageZone.ACCESSORIES -> "Accessories"
    }

internal enum class UpperRole {
    BASE,
    MID,
    OUTER,
}

private val MID_TYPE_NAMES = setOf("Sweaters", "Hoodies", "Vests", "Blazers")
private val OUTER_TYPE_NAMES = setOf("Jackets", "Coats")
private const val OUTER_WARMTH_THRESHOLD = 0.95
private const val MID_WARMTH_THRESHOLD = 0.60

internal fun upperRole(
    piece: ClothingPiece,
    typeById: Map<Long, ClothingTypeWithSupertype>,
): UpperRole {
    val type = typeById[piece.typeId] ?: DefaultWardrobeCatalogue.fallbackTypeById[piece.typeId] ?: return UpperRole.BASE
    val effectiveWarmth = maxOf(WarmthEncoding.typeWarmth(type), WarmthEncoding.warmth(piece, type))
    return when {
        type.name in OUTER_TYPE_NAMES || type.suitableWhenWet -> UpperRole.OUTER
        type.name in MID_TYPE_NAMES -> UpperRole.MID
        effectiveWarmth >= OUTER_WARMTH_THRESHOLD -> UpperRole.OUTER
        effectiveWarmth >= MID_WARMTH_THRESHOLD -> UpperRole.MID
        else -> UpperRole.BASE
    }
}

/**
 * Warmth encoding for pieces and coverage zones.
 *
 * Material warmth weights (`W_M`) are tunable constants kept here, while per-type warmth weights
 * (`W_T`) live on database `ClothingType` rows (seeded by `BuiltInClothingTypes`). When a piece
 * carries an explicit [ClothingPiece.warmthLevel] (`1..5`), a zone-calibrated lookup curve
 * modulated by a gentle material nudge replaces `W_M * W_T` so thin and insulated variants of
 * the same type + material separate cleanly.
 */
object WarmthEncoding {
    private const val NEUTRAL_MATERIAL_WARMTH = 0.50
    private const val MATERIAL_NUDGE_STRENGTH = 0.16

    // Zone-calibrated 1..5 base curves matching the numeric scale of unrated W_M * W_T values.
    private val upperAndFullBodyCurve = doubleArrayOf(0.15, 0.35, 0.55, 0.80, 1.05)
    private val lowerBodyCurve = doubleArrayOf(0.10, 0.23, 0.36, 0.52, 0.65)
    private val headAndFeetCurve = doubleArrayOf(0.15, 0.32, 0.50, 0.70, 0.90)
    private val accessoryCurve = doubleArrayOf(0.05, 0.12, 0.20, 0.28, 0.35)

    // Material warmth W_M.
    val materialWarmth: Map<Material, Double> =
        mapOf(
            Material.WOOL to 1.00,
            Material.LEATHER to 0.80,
            Material.COTTON to 0.60,
            Material.POLYESTER to 0.50,
            Material.MIX to 0.50,
            Material.UNKNOWN to 0.50,
            Material.SILK to 0.40,
            Material.LINEN to 0.20,
        )

    fun typeWarmth(type: ClothingTypeWithSupertype?): Double = type?.warmth ?: 0.0

    /**
     * Per-piece thermal warmth. Non-thermal types (`type.warmth <= 0.0`) always return `0.0`.
     * Pieces without an explicit [ClothingPiece.warmthLevel] fall back to `W_M(material) * W_T(type)`;
     * rated pieces (`1..5`) use a zone-calibrated curve with a ±8% material nudge.
     */
    fun warmth(
        piece: ClothingPiece,
        type: ClothingTypeWithSupertype?,
    ): Double =
        if (type == null || type.warmth <= 0.0) {
            0.0
        } else {
            val matWarmth = materialWarmth[piece.material] ?: NEUTRAL_MATERIAL_WARMTH
            val rawLevel = piece.warmthLevel
            if (rawLevel == null) {
                matWarmth * type.warmth
            } else {
                val levelIndex = rawLevel.coerceIn(WarmthLevel.MIN, WarmthLevel.MAX) - WarmthLevel.MIN
                val curve =
                    when (type.supertype.groupZone) {
                        CoverageZone.UPPER, CoverageZone.FULL_BODY -> upperAndFullBodyCurve
                        CoverageZone.LOWER -> lowerBodyCurve
                        CoverageZone.HEAD, CoverageZone.FEET -> headAndFeetCurve
                        CoverageZone.ACCESSORIES -> accessoryCurve
                    }
                val materialNudge = 1.0 + MATERIAL_NUDGE_STRENGTH * (matWarmth - NEUTRAL_MATERIAL_WARMTH)
                curve[levelIndex] * materialNudge
            }
        }

    /**
     * Sum of warmth over the pieces covering [zone]. Multi-zone pieces (e.g. `FULL_BODY` dresses
     * covering `UPPER` and `LOWER`) split their warmth equally across their covered zones so total
     * warmth is never double-counted.
     */
    fun zoneWarmth(
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        zone: CoverageZone,
    ): Double =
        pieces.sumOf { piece ->
            val type = typeById[piece.typeId]
            val coveredZones = type?.supertype?.coveredZones
            if (type != null && coveredZones != null && zone in coveredZones) {
                warmth(piece, type) / coveredZones.size
            } else {
                0.0
            }
        }

    /** Sum of warmth over thermal accessories (`ACCESSORIES` pieces with positive type warmth, e.g. scarves and gloves). */
    fun accessoryWarmth(
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): Double =
        pieces.sumOf { piece ->
            val type = typeById[piece.typeId]
            if (type != null && type.supertype.groupZone == CoverageZone.ACCESSORIES && typeWarmth(type) > 0.0) {
                warmth(piece, type)
            } else {
                0.0
            }
        }

    /** Number of pieces covering [zone] (captures stacks like two t-shirts and a sweater). */
    fun layerCount(
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        zone: CoverageZone,
    ): Int =
        pieces.count { piece ->
            val type = typeById[piece.typeId]
            type != null && zone in type.supertype.coveredZones
        }
}
