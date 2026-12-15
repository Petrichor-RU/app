package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.isDefaultPiece

/**
 * Unscaled raw garment and weather signals for one outfit observation or candidate.
 */
internal data class RawOutfitSignals(
    val tempC: Double,
    val isRainy: Boolean,
    val warmthUpper: Double,
    val warmthLower: Double,
    val warmthHeadAndFeet: Double,
    val layerCountUpper: Double,
) {
    val totalWarmth: Double
        get() = warmthUpper + warmthLower
}

/**
 * Active hierarchical feature layout appended after the 12 core features:
 *  - `typeOffset..materialOffset-1`: CBF clothing type indicators (`MAX_ACTIVE_TYPES = 20`).
 *  - `materialOffset..pieceOffset-1`: CBF concrete material indicators (`MAX_ACTIVE_MATERIALS = 7`).
 *  - `pieceOffset..dimension-1`: per-garment residual indicators (`MAX_ACTIVE_PIECES = 24`).
 */
internal data class ActiveFeatureIndex(
    val activeTypeIds: List<Long> = emptyList(),
    val activeMaterials: List<Material> = emptyList(),
    val activePieceIds: List<Long> = emptyList(),
) {
    val typeOffset: Int = FeatureExtractor.CORE_FEATURE_COUNT
    val materialOffset: Int = typeOffset + activeTypeIds.size
    val pieceOffset: Int = materialOffset + activeMaterials.size
    val dimension: Int = pieceOffset + activePieceIds.size

    val typeSlotById: Map<Long, Int> =
        activeTypeIds.withIndex().associate { [index, typeId] -> typeId to (typeOffset + index) }

    val materialSlotByMaterial: Map<Material, Int> =
        activeMaterials.withIndex().associate { [index, material] -> material to (materialOffset + index) }

    val pieceSlotById: Map<Long, Int> =
        activePieceIds.withIndex().associate { [index, pieceId] -> pieceId to (pieceOffset + index) }
}

/**
 * Fixed means and standard deviations for the 6 continuous core inputs, anchored to a
 * [ComfortPrior] so sparse personal histories never suffer variance collapse.
 */
internal data class FeatureScaler(
    val tempCMean: Double,
    val tempCStd: Double,
    val warmthUpperMean: Double,
    val warmthUpperStd: Double,
    val warmthLowerMean: Double,
    val warmthLowerStd: Double,
    val warmthHeadAndFeetMean: Double,
    val warmthHeadAndFeetStd: Double,
    val layerCountUpperMean: Double,
    val layerCountUpperStd: Double,
    val totalWarmthMean: Double,
    val totalWarmthStd: Double,
) {
    fun isValid(): Boolean =
        listOf(
            tempCMean,
            warmthUpperMean,
            warmthLowerMean,
            warmthHeadAndFeetMean,
            layerCountUpperMean,
            totalWarmthMean,
        ).all { it.isFinite() } &&
            listOf(
                tempCStd,
                warmthUpperStd,
                warmthLowerStd,
                warmthHeadAndFeetStd,
                layerCountUpperStd,
                totalWarmthStd,
            ).all { it.isFinite() && it > 0.0 }
}

/**
 * Hierarchical feature extraction (`CORE_FEATURE_COUNT = 12` core features + up to
 * `MAX_ACTIVE_TYPES = 20` CBF type indicators + up to `MAX_ACTIVE_MATERIALS = 7` CBF concrete
 * material indicators + up to `MAX_ACTIVE_PIECES = 24` per-garment residuals; `d <= 63`):
 *  0. `1.0` (lightly regularised personal intercept)
 *  1. `temp_std`
 *  2. `isRainy` (`1.0` / `0.0`)
 *  3. `upper_std`
 *  4. `lower_std`
 *  5. `headFeet_std` (extremities & warm accessories: `HEAD + 0.20 * FEET + warm ACCESSORIES`,
 *     down-weighting footwear because shoe warmth has a minor effect on overall body comfort)
 *  6. `layers_std`
 *  7. `temp_std * total_std`
 *  8. `total_std^2`
 *  9. `isRainy * upper_std`
 *  10. `temp_std^2`
 *  11. `temp_std * headFeet_std`
 *  12..(12+T-1). Active CBF clothing type indicators (`1.0` if any piece has that type, else `0.0`)
 *  (12+T)..(12+T+M-1). Active CBF concrete material indicators (excluding [Material.UNKNOWN])
 *  (12+T+M)..(12+T+M+P-1). Active per-garment residual indicators (`1.0` if present, else `0.0`)
 */
internal object FeatureExtractor {
    const val CORE_FEATURE_COUNT = 12
    const val LINEAR_FEATURE_END_INDEX = 6
    const val FOOTWEAR_WARMTH_WEIGHT = 0.20
    const val MIN_CONTENT_OBSERVATIONS = 2
    const val MAX_ACTIVE_TYPES = 20
    const val MAX_ACTIVE_MATERIALS = 7
    const val MIN_PIECE_OBSERVATIONS = 2
    const val MAX_ACTIVE_PIECES = 24
    const val MAX_TOTAL_FEATURES = CORE_FEATURE_COUNT + MAX_ACTIVE_TYPES + MAX_ACTIVE_MATERIALS + MAX_ACTIVE_PIECES

    fun extractRaw(
        tempC: Double,
        isRainy: Boolean,
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): RawOutfitSignals =
        RawOutfitSignals(
            tempC = tempC,
            isRainy = isRainy,
            warmthUpper = WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.UPPER),
            warmthLower = WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.LOWER),
            warmthHeadAndFeet =
                WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.HEAD) +
                    FOOTWEAR_WARMTH_WEIGHT * WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.FEET) +
                    WarmthEncoding.accessoryWarmth(pieces, typeById),
            layerCountUpper = WarmthEncoding.layerCount(pieces, typeById, CoverageZone.UPPER).toDouble(),
        )

    fun buildCoreFeatures(
        raw: RawOutfitSignals,
        scaler: FeatureScaler,
    ): DoubleArray {
        val tempStd = (raw.tempC - scaler.tempCMean) / scaler.tempCStd
        val rainFlag = if (raw.isRainy) 1.0 else 0.0
        val upperStd = (raw.warmthUpper - scaler.warmthUpperMean) / scaler.warmthUpperStd
        val lowerStd = (raw.warmthLower - scaler.warmthLowerMean) / scaler.warmthLowerStd
        val headFeetStd = (raw.warmthHeadAndFeet - scaler.warmthHeadAndFeetMean) / scaler.warmthHeadAndFeetStd
        val layersStd = (raw.layerCountUpper - scaler.layerCountUpperMean) / scaler.layerCountUpperStd
        val totalStd = (raw.totalWarmth - scaler.totalWarmthMean) / scaler.totalWarmthStd
        check(tempStd.isFinite()) // retains deterministic failure only on corrupt non-finite temperatures
        return doubleArrayOf(
            1.0,
            tempStd,
            rainFlag,
            upperStd,
            lowerStd,
            headFeetStd,
            layersStd,
            tempStd * totalStd,
            totalStd * totalStd,
            rainFlag * upperStd,
            tempStd * tempStd,
            tempStd * headFeetStd,
        )
    }

    fun buildFeatures(
        raw: RawOutfitSignals,
        scaler: FeatureScaler,
        pieces: List<ClothingPiece> = emptyList(),
        featureIndex: ActiveFeatureIndex = ActiveFeatureIndex(),
    ): DoubleArray {
        val core = buildCoreFeatures(raw, scaler)
        if (featureIndex.dimension == CORE_FEATURE_COUNT) return core
        val full = DoubleArray(featureIndex.dimension)
        core.copyInto(full)
        for (piece in pieces) {
            featureIndex.typeSlotById[piece.typeId]?.let { full[it] = 1.0 }
            if (piece.material != Material.UNKNOWN) {
                featureIndex.materialSlotByMaterial[piece.material]?.let { full[it] = 1.0 }
            }
            featureIndex.pieceSlotById[piece.id]?.let { full[it] = 1.0 }
        }
        return full
    }

    fun extractForModel(
        model: FittedComfortModel,
        tempC: Double,
        isRainy: Boolean,
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): DoubleArray {
        val raw = extractRaw(tempC, isRainy, pieces, typeById)
        return buildFeatures(raw, model.scaler, pieces, model.featureIndex)
    }

    /**
     * Selects up to [MAX_ACTIVE_TYPES] clothing type IDs observed across real pieces (`!isDefaultPiece`)
     * in at least [MIN_CONTENT_OBSERVATIONS] usable surveys.
     */
    fun selectActiveTypeIds(usableEntries: List<OutfitEntryWithPieces>): List<Long> =
        selectTopObserved(usableEntries, MIN_CONTENT_OBSERVATIONS, MAX_ACTIVE_TYPES) { item ->
            item.pieces
                .asSequence()
                .filterNot { it.isDefaultPiece }
                .map { it.typeId }
        }

    /**
     * Selects up to [MAX_ACTIVE_MATERIALS] concrete [Material] values (excluding [Material.UNKNOWN])
     * observed across real pieces (`!isDefaultPiece`) in at least [MIN_CONTENT_OBSERVATIONS] usable surveys.
     */
    fun selectActiveMaterials(usableEntries: List<OutfitEntryWithPieces>): List<Material> =
        selectTopObserved(usableEntries, MIN_CONTENT_OBSERVATIONS, MAX_ACTIVE_MATERIALS) { item ->
            item.pieces
                .asSequence()
                .filter { !it.isDefaultPiece && it.material != Material.UNKNOWN }
                .map { it.material }
        }

    /**
     * Selects up to [MAX_ACTIVE_PIECES] real garment IDs (`!piece.isDefaultPiece`) observed at least
     * [MIN_PIECE_OBSERVATIONS] times across usable training history so dimensionality stays
     * bounded (`d <= 63`), virtual pieces never leak into training, and rarely worn pieces
     * retain a `0.0` personal residual.
     */
    fun selectActivePieceIds(usableEntries: List<OutfitEntryWithPieces>): List<Long> =
        selectTopObserved(usableEntries, MIN_PIECE_OBSERVATIONS, MAX_ACTIVE_PIECES) { item ->
            item.pieces
                .asSequence()
                .filterNot { it.isDefaultPiece }
                .map { it.id }
        }

    private fun <K : Comparable<K>> selectTopObserved(
        usableEntries: List<OutfitEntryWithPieces>,
        minObservations: Int,
        limit: Int,
        keysForEntry: (OutfitEntryWithPieces) -> Sequence<K>,
    ): List<K> {
        val counts = HashMap<K, Int>()
        for (item in usableEntries) {
            for (key in keysForEntry(item).distinct()) {
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        return counts.entries
            .asSequence()
            .filter { it.value >= minObservations }
            .sortedWith(compareByDescending<Map.Entry<K, Int>> { it.value }.thenBy { it.key })
            .take(limit)
            .map { it.key }
            .sorted()
            .toList()
    }
}
