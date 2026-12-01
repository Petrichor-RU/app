package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.recommendation.WarmthEncoding.warmth
import nl.petrichor.app.data.recommendation.WarmthEncoding.zoneWarmth
import nl.petrichor.app.data.recommendation.WarmthEncoding.zonesFor
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingSupertype
import nl.petrichor.app.data.wardrobe.ClothingType
import kotlin.math.abs

/**
 * Candidate construction: logged outfits (with score-driven same-zone laundry replacements)
 * plus constructed per-zone combinations with base, mid and outer layers.
 * Split outfits and full-body outfits remain mutually exclusive; logged and constructed
 * candidates keep separate budgets before ranking.
 */
internal object CandidateGenerator {
    private const val COLD_HEAVY_STACK_MAX_TEMP_C = 5.0

    private const val LAUNDRY_REPLACEMENT_TOP_K = 5
    private const val TOP_K_UPPER_BASE = 2
    private const val TOP_K_UPPER_MID = 2
    private const val TOP_K_UPPER_OUTER = 2
    private const val TOP_K_LOWER = 3
    private const val TOP_K_FULL_BODY = 2
    private const val TOP_K_HEAD = 2
    private const val TOP_K_FEET = 1
    private const val TOP_K_ACCESSORIES = 1

    private const val BASE_LAYERED_SHARE = 0.35
    private const val MID_LAYERED_SHARE = 0.45
    private const val OUTER_LAYERED_SHARE = 0.55

    // Per-zone share of the ideal total warmth, used to pick top-K options per zone.
    private val ZONE_SHARE =
        mapOf(
            CoverageZone.HEAD to 0.08,
            CoverageZone.UPPER to 0.55,
            CoverageZone.LOWER to 0.35,
            CoverageZone.FULL_BODY to 1.0,
            CoverageZone.FEET to 0.07,
            CoverageZone.ACCESSORIES to 0.0,
        )

    fun generate(
        context: RecommendationScoringContext,
        augmentPool: (List<ClothingPiece>, Map<Long, ClothingType>) -> Pair<List<ClothingPiece>, Map<Long, ClothingType>> =
            { pool, types -> pool to types },
    ): List<OutfitCandidate> {
        val source = RecommendationSource.valueOf(context.mode.name)
        val logged = loggedCandidates(context, source)
        val (constructedPool, constructedTypes) = augmentPool(context.pool, context.typeById)
        val constructed =
            if (context.mode == RecommendationMode.FALLBACK) {
                fallbackConstructed(context.input, constructedPool, constructedTypes, source)
            } else {
                // Far outside the surveyed temperature range, constructed candidates carry the
                // textual band suggestion so the page leads with text (e.g. "T-shirt or shirt").
                val withBandText =
                    context.mode == RecommendationMode.HEURISTIC && isOutsideSurveyedRange(context.input)
                constructedCandidates(context, constructedPool, constructedTypes, source).map { candidate ->
                    if (withBandText && candidate.generalSuggestion == null) {
                        candidate.copy(generalSuggestion = RecommendationEngine.bandSuggestion(context.input.tempC))
                    } else {
                        candidate
                    }
                }
            }
        return logged + constructed
    }

    private fun loggedCandidates(
        context: RecommendationScoringContext,
        source: RecommendationSource,
    ): List<OutfitCandidate> =
        context.input.entries
            .sortedWith(
                compareByDescending<OutfitEntryWithPieces> { it.entry.wornOnDate }
                    .thenByDescending { it.entry.createdAtEpochMs },
            ).asSequence()
            .mapNotNull { entryWithPieces -> loggedCandidateFor(context, entryWithPieces, source) }
            .take(RecommendationEngine.MAX_LOGGED_CANDIDATES)
            .toList()

    private fun loggedCandidateFor(
        context: RecommendationScoringContext,
        entryWithPieces: OutfitEntryWithPieces,
        source: RecommendationSource,
    ): OutfitCandidate? {
        val entry = entryWithPieces.entry
        return when {
            entry.laundryUntilEpochMs > context.input.nowEpochMs -> {
                null
            }

            entryWithPieces.pieces.isEmpty() -> {
                OutfitCandidate(entryWithPieces, emptyList(), entry.photoPath, null, source)
            }

            else -> {
                resolveLoggedPieces(context, entryWithPieces)
                    ?.let { OutfitCandidate(entryWithPieces, it, entry.photoPath, null, source) }
            }
        }
    }

    /**
     * Resolves a logged entry's pieces against the clean pool; returns null when the outfit
     * cannot be worn (an archived piece or an essential zone in laundry with no clean replacement).
     * Dirty pieces evaluate the top-K clean same-zone replacements using the active scorer.
     */
    private fun resolveLoggedPieces(
        context: RecommendationScoringContext,
        entryWithPieces: OutfitEntryWithPieces,
    ): List<ClothingPiece>? {
        val originalPieces = entryWithPieces.pieces
        val cleanUntouched =
            originalPieces.filter { !it.archived && it.laundryUntilEpochMs <= context.input.nowEpochMs }
        val resolved = mutableListOf<ClothingPiece>()
        var skip = false

        for (piece in originalPieces) {
            when {
                piece.archived -> {
                    skip = true
                }

                piece.laundryUntilEpochMs > context.input.nowEpochMs -> {
                    val remainingClean = cleanUntouched.filter { candidate -> resolved.none { it.id == candidate.id } }
                    val replacement =
                        bestScoredReplacement(piece, resolved, remainingClean, context, entryWithPieces)
                    when {
                        replacement == null && isEssentialZone(piece, context.typeById) -> skip = true
                        replacement != null -> resolved += replacement
                    }
                }

                else -> {
                    if (resolved.none { it.id == piece.id }) resolved += piece
                }
            }
            if (skip) break
        }
        return if (skip) null else resolved.distinctBy { it.id }
    }

    private fun bestScoredReplacement(
        piece: ClothingPiece,
        alreadyResolved: List<ClothingPiece>,
        remainingClean: List<ClothingPiece>,
        context: RecommendationScoringContext,
        entryWithPieces: OutfitEntryWithPieces,
    ): ClothingPiece? {
        val zones = zonesFor(context.typeById[piece.typeId]?.supertype ?: ClothingSupertype.ACCESSORIES)
        val originalWarmth = warmth(piece, context.typeById[piece.typeId])
        val usedIds = alreadyResolved.mapTo(mutableSetOf()) { it.id }
        val topK =
            if (zones.isEmpty()) {
                emptyList()
            } else {
                context.pool
                    .filter { candidate ->
                        candidate.id !in usedIds &&
                            zonesFor(context.typeById[candidate.typeId]?.supertype ?: ClothingSupertype.ACCESSORIES) == zones
                    }.sortedBy { candidate -> abs(warmth(candidate, context.typeById[candidate.typeId]) - originalWarmth) }
                    .take(LAUNDRY_REPLACEMENT_TOP_K)
            }
        val source = RecommendationSource.valueOf(context.mode.name)
        return topK.maxByOrNull { replacement ->
            val trialPieces = (alreadyResolved + replacement + remainingClean).distinctBy { it.id }
            val trialCandidate = OutfitCandidate(entryWithPieces, trialPieces, entryWithPieces.entry.photoPath, null, source)
            Scoring.scoreCandidate(context, trialCandidate)
        }
    }

    private fun constructedCandidates(
        context: RecommendationScoringContext,
        pool: List<ClothingPiece>,
        typeById: Map<Long, ClothingType>,
        source: RecommendationSource,
    ): List<OutfitCandidate> {
        val tempC = context.input.tempC ?: return emptyList()
        val ideal = context.idealWarmth
        val options = buildLayerOptions(pool, typeById, tempC, context.input.isRainy, ideal)
        return combinationsOf(options, typeById, ideal)
            .take(RecommendationEngine.MAX_CONSTRUCTED_CANDIDATES)
            .map { pieces ->
                OutfitCandidate(loggedEntry = null, pieces = pieces, selfiePath = null, generalSuggestion = null, source = source)
            }
    }

    private fun buildLayerOptions(
        pool: List<ClothingPiece>,
        typeById: Map<Long, ClothingType>,
        tempC: Double,
        isRainy: Boolean,
        ideal: Double,
    ): LayerOptions {
        val byZone = pool.groupBy { groupZoneFor(typeById[it.typeId]?.supertype ?: ClothingSupertype.ACCESSORIES) }
        val upperPool = byZone[CoverageZone.UPPER].orEmpty()
        val offerLayered =
            DefaultWardrobeCatalogue.needsMidOrOuterLayer(tempC, isRainy, ideal)
        val offerThreeLayer = DefaultWardrobeCatalogue.needsHeavyUpperStack(tempC, ideal)
        val requireThreeLayer =
            tempC < COLD_HEAVY_STACK_MAX_TEMP_C && ideal > DefaultWardrobeCatalogue.HEAVY_STACK_MIN_IDEAL_WARMTH
        val lowerPool = byZone[CoverageZone.LOWER].orEmpty()
        val lowers =
            if (tempC < DefaultWardrobeCatalogue.MID_OR_OUTER_MAX_TEMP_C) {
                lowerPool.filter { typeById[it.typeId]?.name != "Shorts" }.ifEmpty { lowerPool }
            } else {
                lowerPool
            }

        val upperTarget = ideal * ZONE_SHARE.getValue(CoverageZone.UPPER)
        val basesPool = upperPool.filter { upperRole(it, typeById) == UpperRole.BASE }
        val midsPool = upperPool.filter { upperRole(it, typeById) == UpperRole.MID }
        val outersPool = upperPool.filter { upperRole(it, typeById) == UpperRole.OUTER }

        val baseTarget =
            if (offerLayered && (midsPool.isNotEmpty() || outersPool.isNotEmpty())) {
                upperTarget * BASE_LAYERED_SHARE
            } else {
                upperTarget
            }
        val selectedBases = rankByTarget(basesPool, typeById, baseTarget, TOP_K_UPPER_BASE)
        val selectedMids =
            if (offerLayered || basesPool.isEmpty()) {
                rankByTarget(midsPool, typeById, upperTarget * MID_LAYERED_SHARE, TOP_K_UPPER_MID)
            } else {
                emptyList()
            }
        val selectedOuters =
            if (offerLayered || (basesPool.isEmpty() && midsPool.isEmpty())) {
                rankByTarget(outersPool, typeById, upperTarget * OUTER_LAYERED_SHARE, TOP_K_UPPER_OUTER)
            } else {
                emptyList()
            }

        return LayerOptions(
            upperBases = selectedBases,
            upperMids = selectedMids,
            upperOuters = selectedOuters,
            lowers = rankByTarget(lowers, typeById, ideal * ZONE_SHARE.getValue(CoverageZone.LOWER), TOP_K_LOWER),
            fullBodies = rankZone(byZone, CoverageZone.FULL_BODY, typeById, ideal, TOP_K_FULL_BODY),
            heads = rankZone(byZone, CoverageZone.HEAD, typeById, ideal, TOP_K_HEAD),
            feet = rankZone(byZone, CoverageZone.FEET, typeById, ideal, TOP_K_FEET),
            accessories = rankByTarget(byZone[CoverageZone.ACCESSORIES].orEmpty(), typeById, 0.0, TOP_K_ACCESSORIES),
            offerLayered = offerLayered,
            offerThreeLayer = offerThreeLayer,
            requireThreeLayer = requireThreeLayer,
            preferFootwear = pool.any { it.isDefaultPiece },
        )
    }

    private fun combinationsOf(
        options: LayerOptions,
        typeById: Map<Long, ClothingType>,
        ideal: Double,
    ): List<List<ClothingPiece>> {
        val upperStacks = buildUpperLayerStacks(options)
        val splitBody =
            if (options.lowers.isEmpty()) {
                emptyList()
            } else {
                upperStacks.flatMap { upper -> options.lowers.map { lower -> upper + lower } }
            }
        val extraLayers = options.upperMids + options.upperOuters
        val fullBody =
            when {
                options.requireThreeLayer && upperStacks.any { it.size == 3 } && splitBody.isNotEmpty() -> {
                    emptyList()
                }

                options.offerLayered -> {
                    options.fullBodies.map { listOf(it) } +
                        options.fullBodies.flatMap { full -> extraLayers.map { layer -> listOf(full, layer) } }
                }

                else -> {
                    options.fullBodies.map { listOf(it) }
                }
            }
        val bodyOptions = (splitBody + fullBody).sortedBy { body -> abs(outfitWarmth(body, typeById) - ideal) }
        if (bodyOptions.isEmpty()) return emptyList()

        val headOptions = listOf(emptyList<ClothingPiece>()) + options.heads.map { listOf(it) }
        val footwear = options.feet.map { listOf(it) }
        val feetOptions =
            if (options.preferFootwear && footwear.isNotEmpty()) footwear else listOf(emptyList<ClothingPiece>()) + footwear
        val accessoryOptions = listOf(emptyList<ClothingPiece>()) + options.accessories.map { listOf(it) }
        return headOptions.flatMap { head ->
            bodyOptions.flatMap { body ->
                feetOptions.flatMap { feet ->
                    accessoryOptions.map { acc -> head + body + feet + acc }
                }
            }
        }
    }

    private fun fallbackConstructed(
        input: RecommendationInput,
        pool: List<ClothingPiece>,
        typeById: Map<Long, ClothingType>,
        source: RecommendationSource,
    ): List<OutfitCandidate> {
        val pieces =
            if (pool.isEmpty()) {
                emptyList()
            } else {
                val byZone = pool.groupBy { groupZoneFor(typeById[it.typeId]?.supertype ?: ClothingSupertype.ACCESSORIES) }
                val hasFullBody = byZone[CoverageZone.FULL_BODY]?.isNotEmpty() == true
                groupDisplayOrder
                    .filter { zone -> byZone[zone]?.isNotEmpty() == true }
                    .filter { zone -> !(hasFullBody && (zone == CoverageZone.UPPER || zone == CoverageZone.LOWER)) }
                    .mapNotNull { zone -> byZone[zone]?.randomOrNull(input.random) }
            }
        return listOf(
            OutfitCandidate(
                loggedEntry = null,
                pieces = pieces,
                selfiePath = null,
                generalSuggestion = RecommendationEngine.bandSuggestion(input.tempC),
                source = source,
            ),
        )
    }

    private fun rankZone(
        byZone: Map<CoverageZone, List<ClothingPiece>>,
        zone: CoverageZone,
        typeById: Map<Long, ClothingType>,
        ideal: Double,
        limit: Int,
    ): List<ClothingPiece> =
        rankByTarget(
            pieces = byZone[zone].orEmpty(),
            typeById = typeById,
            target = ideal * ZONE_SHARE.getValue(zone),
            limit = limit,
        )
}

private data class LayerOptions(
    val upperBases: List<ClothingPiece>,
    val upperMids: List<ClothingPiece>,
    val upperOuters: List<ClothingPiece>,
    val lowers: List<ClothingPiece>,
    val fullBodies: List<ClothingPiece>,
    val heads: List<ClothingPiece>,
    val feet: List<ClothingPiece>,
    val accessories: List<ClothingPiece>,
    val offerLayered: Boolean,
    val offerThreeLayer: Boolean,
    val requireThreeLayer: Boolean,
    val preferFootwear: Boolean,
)

private enum class UpperRole {
    BASE,
    MID,
    OUTER,
}

private fun upperRole(
    piece: ClothingPiece,
    typeById: Map<Long, ClothingType>,
): UpperRole =
    when (typeById[piece.typeId]?.name) {
        in DefaultWardrobeCatalogue.OUTER_TYPE_NAMES -> UpperRole.OUTER
        in DefaultWardrobeCatalogue.MID_TYPE_NAMES -> UpperRole.MID
        else -> UpperRole.BASE
    }

private fun buildUpperLayerStacks(options: LayerOptions): List<List<ClothingPiece>> {
    val singleLayers =
        options.upperBases.map { listOf(it) } +
            (if (options.offerLayered || options.upperBases.isEmpty()) options.upperMids.map { listOf(it) } else emptyList()) +
            (if (options.upperBases.isEmpty() && options.upperMids.isEmpty()) options.upperOuters.map { listOf(it) } else emptyList())
    val twoLayers =
        if (options.offerLayered) {
            pairStacks(options.upperBases, options.upperMids) +
                pairStacks(options.upperBases, options.upperOuters) +
                pairStacks(options.upperMids, options.upperOuters)
        } else {
            emptyList()
        }
    val threeLayers =
        if (options.offerThreeLayer) {
            pairStacks(options.upperBases, options.upperMids)
                .flatMap { baseMid -> options.upperOuters.map { outer -> baseMid + outer } }
        } else {
            emptyList()
        }
    return if (options.requireThreeLayer && threeLayers.isNotEmpty()) threeLayers else singleLayers + twoLayers + threeLayers
}

private fun pairStacks(
    first: List<ClothingPiece>,
    second: List<ClothingPiece>,
): List<List<ClothingPiece>> = first.flatMap { a -> second.map { b -> listOf(a, b) } }

private fun isEssentialZone(
    piece: ClothingPiece,
    typeById: Map<Long, ClothingType>,
): Boolean {
    val zones = zonesFor(typeById[piece.typeId]?.supertype ?: ClothingSupertype.ACCESSORIES)
    return CoverageZone.UPPER in zones || CoverageZone.LOWER in zones
}

private fun rankByTarget(
    pieces: List<ClothingPiece>,
    typeById: Map<Long, ClothingType>,
    target: Double,
    limit: Int,
): List<ClothingPiece> =
    pieces
        .sortedBy { piece -> abs(warmth(piece, typeById[piece.typeId]) - target) }
        .take(limit)

/** Total warmth of a piece set (upper + lower zones), used by the heuristic. */
internal fun outfitWarmth(
    pieces: List<ClothingPiece>,
    typeById: Map<Long, ClothingType>,
): Double = zoneWarmth(pieces, typeById, CoverageZone.UPPER) + zoneWarmth(pieces, typeById, CoverageZone.LOWER)
