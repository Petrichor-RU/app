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

/**
 * Warmth encoding for pieces, zones and outfit feature vectors.
 *
 * All warmth weights below are tunable constants; they live in this one file on purpose.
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

    // Type warmth W_T lives on the clothing_types row itself (ClothingType.warmth); coverage
    // zones live on the joined supertype row (ClothingSupertype.coveredZones).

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

    /**
     * Outfit feature vector used for training, prediction and the heuristic:
     * x = [1.0, tempC, warmthUpper, warmthLower, warmthHead, warmthFeet, layerCountUpper, isRainy]
     */
    fun featureVector(
        tempC: Double,
        isRainy: Boolean,
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): DoubleArray =
        doubleArrayOf(
            1.0,
            tempC,
            zoneWarmth(pieces, typeById, CoverageZone.UPPER),
            zoneWarmth(pieces, typeById, CoverageZone.LOWER),
            zoneWarmth(pieces, typeById, CoverageZone.HEAD),
            zoneWarmth(pieces, typeById, CoverageZone.FEET),
            layerCount(pieces, typeById, CoverageZone.UPPER).toDouble(),
            if (isRainy) 1.0 else 0.0,
        )
}
