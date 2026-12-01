package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material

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
    val typeWarmth = WarmthEncoding.typeWarmth(type)
    return when {
        type.name in OUTER_TYPE_NAMES || type.suitableWhenWet || typeWarmth >= OUTER_WARMTH_THRESHOLD -> UpperRole.OUTER
        type.name in MID_TYPE_NAMES || typeWarmth >= MID_WARMTH_THRESHOLD -> UpperRole.MID
        else -> UpperRole.BASE
    }
}

/**
 * Warmth encoding for pieces and coverage zones.
 *
 * Material warmth weights (`W_M`) are tunable constants kept here, while per-type warmth weights
 * (`W_T`) live on database `ClothingType` rows (seeded by `BuiltInClothingTypes`).
 */
object WarmthEncoding {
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

    /** Per-piece warmth: W_M(material) * W_T(type). */
    fun warmth(
        piece: ClothingPiece,
        type: ClothingTypeWithSupertype?,
    ): Double = (materialWarmth[piece.material] ?: 0.5) * typeWarmth(type)

    /** Sum of warmth over the pieces covering [zone]. */
    fun zoneWarmth(
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        zone: CoverageZone,
    ): Double =
        pieces.sumOf { piece ->
            val type = typeById[piece.typeId]
            if (type != null && zone in type.supertype.coveredZones) warmth(piece, type) else 0.0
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
