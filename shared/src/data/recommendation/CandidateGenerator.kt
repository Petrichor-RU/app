package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.recommendation.WarmthEncoding.warmth
import nl.petrichor.app.data.recommendation.WarmthEncoding.zoneWarmth
import nl.petrichor.app.data.recommendation.WarmthEncoding.zonesFor
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingSupertype
import nl.petrichor.app.data.wardrobe.ClothingType
import kotlin.math.abs

private data class UpperSelection(
    val bases: List<ClothingPiece>,
    val mids: List<ClothingPiece>,
    val outers: List<ClothingPiece>,
    val offerMidOrOuter: Boolean,
    val offerHeavyStack: Boolean,
    val requireHeavyStack: Boolean,
)

/**
 * Candidate construction: logged outfits (with score-driven same-zone laundry replacements)
 * plus constructed per-zone combinations with 3-role upper layering (`base + mid + outer`) and
 * role-by-role default wardrobe backfill when the clean pool lacks required roles.
 * Split outfits and full-body outfits remain mutually exclusive; logged and constructed candidates
 * keep separate budgets before ranking.
 */
internal object CandidateGenerator {
    private const val LAUNDRY_REPLACEMENT_TOP_K = 5
    private const val TOP_K_UPPER_BASE = 2
    private const val TOP_K_UPPER_MID = 2
    private const val TOP_K_UPPER_OUTER = 2
    private const val TOP_K_LOWER = 3
    private const val TOP_K_FULL_BODY = 2
    private const val TOP_K_HEAD = 2
    private const val TOP_K_FEET = 1
    private const val TOP_K_ACCESSORIES = 1
    private const val BASE_WITH_OUTER_SHARE = 0.45
    private const val MID_LAYER_SHARE = 0.45
    private const val COLD_HEAVY_STACK_MAX_TEMP_C = 5.0

    // Per-zone share of the ideal total warmth, used to pick top-K options per zone.
    private val ZONE_SHARE =
        mapOf(
            CoverageZone.HEAD to 0.08,
            CoverageZone.UPPER to 0.45,
            CoverageZone.LOWER to 0.35,
            CoverageZone.FULL_BODY to 1.0,
            CoverageZone.FEET to 0.07,
            CoverageZone.ACCESSORIES to 0.0,
        )

    private data class LayerOptions(
        val upper: UpperSelection,
        val lowers: List<ClothingPiece>,
        val fullBodies: List<ClothingPiece>,
        val heads: List<ClothingPiece>,
        val feet: List<ClothingPiece>,
        val accessories: List<ClothingPiece>,
    )

    fun generate(context: RecommendationScoringContext): List<OutfitCandidate> {
        val source = RecommendationSource.valueOf(context.mode.name)
        val logged = loggedCandidates(context, source)
        val constructed =
            if (context.mode == RecommendationMode.FALLBACK) {
                fallbackConstructed(context.input, context.pool, context.typeById, source)
            } else {
                // Far outside the surveyed temperature range, constructed candidates carry the
                // textual band suggestion so the page leads with text (e.g. "T-shirt or shirt").
                val withBandText =
                    context.mode == RecommendationMode.HEURISTIC && isOutsideSurveyedRange(context.input)
                constructedCandidates(context, source).map { candidate ->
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
        source: RecommendationSource,
    ): List<OutfitCandidate> {
        val tempC = context.input.tempC ?: return emptyList()
        val ideal = Scoring.idealWarmth(context)
        val augmentedPool =
            DefaultWardrobeCatalogue.augmentConstructedPool(
                realPool = context.pool,
                typeById = context.typeById,
                tempC = tempC,
                isRainy = context.input.isRainy,
                idealWarmth = ideal,
            )
        val options = buildLayerOptions(augmentedPool, context.typeById, tempC, context.input.isRainy, ideal)
        return combinationsOf(options)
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
        val upper = selectUpperLayers(byZone[CoverageZone.UPPER].orEmpty(), typeById, tempC, isRainy, ideal)

        val lowerPool = selectLowerPool(byZone[CoverageZone.LOWER].orEmpty(), typeById, tempC)

        return LayerOptions(
            upper = upper,
            lowers =
                rankByTarget(
                    lowerPool,
                    typeById,
                    ideal * ZONE_SHARE.getValue(CoverageZone.LOWER),
                    TOP_K_LOWER,
                ),
            fullBodies =
                rankByTarget(
                    byZone[CoverageZone.FULL_BODY].orEmpty(),
                    typeById,
                    ideal * ZONE_SHARE.getValue(CoverageZone.FULL_BODY),
                    TOP_K_FULL_BODY,
                ),
            heads =
                rankByTarget(
                    byZone[CoverageZone.HEAD].orEmpty(),
                    typeById,
                    ideal * ZONE_SHARE.getValue(CoverageZone.HEAD),
                    TOP_K_HEAD,
                ),
            feet =
                rankByTarget(
                    byZone[CoverageZone.FEET].orEmpty(),
                    typeById,
                    ideal * ZONE_SHARE.getValue(CoverageZone.FEET),
                    TOP_K_FEET,
                ),
            accessories = rankByTarget(byZone[CoverageZone.ACCESSORIES].orEmpty(), typeById, 0.0, TOP_K_ACCESSORIES),
        )
    }

    private fun selectUpperLayers(
        upperPool: List<ClothingPiece>,
        typeById: Map<Long, ClothingType>,
        tempC: Double,
        isRainy: Boolean,
        ideal: Double,
    ): UpperSelection {
        val outerPool = upperPool.filter { typeById[it.typeId]?.name in DefaultWardrobeCatalogue.OUTER_TYPE_NAMES }
        val midPool = upperPool.filter { typeById[it.typeId]?.name in DefaultWardrobeCatalogue.MID_TYPE_NAMES }
        val basePool =
            upperPool.filter { piece ->
                val name = typeById[piece.typeId]?.name
                name !in DefaultWardrobeCatalogue.OUTER_TYPE_NAMES && name !in DefaultWardrobeCatalogue.MID_TYPE_NAMES
            }

        val offerMidOrOuter = DefaultWardrobeCatalogue.needsMidOrOuterLayer(tempC, isRainy, ideal)
        val offerHeavyStack = DefaultWardrobeCatalogue.needsHeavyUpperStack(tempC, ideal)
        val requireHeavyStack = tempC < COLD_HEAVY_STACK_MAX_TEMP_C && ideal > DefaultWardrobeCatalogue.HEAVY_STACK_MIN_IDEAL_WARMTH
        val upperTarget = ideal * ZONE_SHARE.getValue(CoverageZone.UPPER)
        val hasWarmLayer = midPool.isNotEmpty() || outerPool.isNotEmpty()
        val baseTarget = if (offerMidOrOuter && hasWarmLayer) upperTarget * BASE_WITH_OUTER_SHARE else upperTarget
        val selectedBases = rankByTarget(basePool, typeById, baseTarget, TOP_K_UPPER_BASE)
        val remainingTarget = if (selectedBases.isNotEmpty()) upperTarget * (1.0 - BASE_WITH_OUTER_SHARE) else upperTarget
        val includeMid = offerMidOrOuter || basePool.isEmpty()
        val includeOuter = offerMidOrOuter || (basePool.isEmpty() && midPool.isEmpty())
        val selectedMids =
            if (includeMid) {
                rankByTarget(midPool, typeById, remainingTarget * MID_LAYER_SHARE, TOP_K_UPPER_MID)
            } else {
                emptyList()
            }
        val selectedOuters =
            if (includeOuter) {
                rankByTarget(outerPool, typeById, remainingTarget, TOP_K_UPPER_OUTER)
            } else {
                emptyList()
            }
        return UpperSelection(
            bases = selectedBases,
            mids = selectedMids,
            outers = selectedOuters,
            offerMidOrOuter = offerMidOrOuter,
            offerHeavyStack = offerHeavyStack,
            requireHeavyStack = requireHeavyStack,
        )
    }

    private fun combinationsOf(options: LayerOptions): List<List<ClothingPiece>> {
        val upperStacks = upperStacksFor(options.upper)
        val splitBody =
            if (options.lowers.isEmpty()) {
                emptyList()
            } else {
                upperStacks.flatMap { upper -> options.lowers.map { lower -> upper + lower } }
            }
        val fullBody =
            if (options.upper.requireHeavyStack && splitBody.isNotEmpty()) {
                emptyList()
            } else {
                options.fullBodies.map { listOf(it) } +
                    if (options.upper.offerMidOrOuter) {
                        val fullMid = options.fullBodies.flatMap { full -> options.upper.mids.map { mid -> listOf(full, mid) } }
                        val fullOuter = options.fullBodies.flatMap { full -> options.upper.outers.map { outer -> listOf(full, outer) } }
                        fullMid + fullOuter
                    } else {
                        emptyList()
                    }
            }
        val bodyOptions = splitBody + fullBody
        if (bodyOptions.isEmpty()) return emptyList()

        val headOptions = listOf(emptyList<ClothingPiece>()) + options.heads.map { listOf(it) }
        val feetOptions =
            if (options.feet.isNotEmpty()) {
                options.feet.map { listOf(it) }
            } else {
                listOf(emptyList())
            }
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
}

private val SHORTS_TYPE_NAMES = setOf("Shorts")

private fun selectLowerPool(
    lowerPool: List<ClothingPiece>,
    typeById: Map<Long, ClothingType>,
    tempC: Double,
): List<ClothingPiece> =
    if (tempC < DefaultWardrobeCatalogue.MID_OR_OUTER_MAX_TEMP_C) {
        lowerPool.filter { typeById[it.typeId]?.name !in SHORTS_TYPE_NAMES }.ifEmpty { lowerPool }
    } else {
        lowerPool
    }

private fun upperStacksFor(upper: UpperSelection): List<List<ClothingPiece>> =
    if (upper.bases.isNotEmpty()) {
        val baseOnly = upper.bases.map { listOf(it) }
        val twoLayer =
            if (upper.offerMidOrOuter) {
                val baseMid = upper.bases.flatMap { base -> upper.mids.map { mid -> listOf(base, mid) } }
                val baseOuter = upper.bases.flatMap { base -> upper.outers.map { outer -> listOf(base, outer) } }
                baseMid + baseOuter
            } else {
                emptyList()
            }
        val threeLayer =
            if (upper.offerHeavyStack) {
                upper.bases.flatMap { base ->
                    upper.mids.flatMap { mid ->
                        upper.outers.map { outer -> listOf(base, mid, outer) }
                    }
                }
            } else {
                emptyList()
            }
        if (upper.requireHeavyStack && threeLayer.isNotEmpty()) {
            threeLayer
        } else {
            baseOnly + twoLayer + threeLayer
        }
    } else if (upper.mids.isNotEmpty()) {
        val midOnly = upper.mids.map { listOf(it) }
        val midOuter =
            if (upper.offerMidOrOuter) {
                upper.mids.flatMap { mid -> upper.outers.map { outer -> listOf(mid, outer) } }
            } else {
                emptyList()
            }
        midOnly + midOuter
    } else {
        upper.outers.map { listOf(it) }
    }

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
