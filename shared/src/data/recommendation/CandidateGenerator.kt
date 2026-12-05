package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.recommendation.WarmthEncoding.warmth
import nl.petrichor.app.data.recommendation.WarmthEncoding.zoneWarmth
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import kotlin.math.abs

private const val AFFINITY_TIE_SCALE = 0.08
private const val RAIN_OUTER_TIE_BONUS = 0.05

/**
 * Candidate construction: logged outfits (with score-driven same-zone laundry replacements)
 * plus warmth-matched, preference-aware per-zone combinations with 3-role upper layering
 * (`BASE`, `MID`, `OUTER`), wet-weather footwear gating, and cold-weather accessory bundles.
 * Split outfits and full-body outfits remain mutually exclusive; logged and constructed
 * candidates keep separate budgets before ranking.
 */
internal object CandidateGenerator {
    private const val LAYERED_MAX_TEMP_C = 14.0
    private const val RAIN_LAYERED_MAX_TEMP_C = 22.0
    private const val LAYERED_MIN_IDEAL_WARMTH = 1.10
    private const val THREE_LAYER_MAX_TEMP_C = 8.0
    private const val THREE_LAYER_MIN_IDEAL_WARMTH = 1.55

    private const val LAUNDRY_REPLACEMENT_TOP_K = 5
    private const val TOP_K_UPPER_BASE = 2
    private const val TOP_K_UPPER_MID = 2
    private const val TOP_K_UPPER_OUTER = 2
    private const val TOP_K_LOWER = 3
    private const val TOP_K_FULL_BODY = 2
    private const val TOP_K_HEAD = 2
    private const val TOP_K_FEET = 1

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
        augmentPool: (
            List<ClothingPiece>,
            Map<Long, ClothingTypeWithSupertype>,
        ) -> Pair<List<ClothingPiece>, Map<Long, ClothingTypeWithSupertype>> =
            { pool, types -> pool to types },
    ): List<OutfitCandidate> {
        val logged = loggedCandidates(context)
        val (constructedPool, constructedTypes) = augmentPool(context.pool, context.typeById)
        val constructed = buildConstructedCandidates(context, constructedPool, constructedTypes)
        return logged + constructed
    }

    private fun buildConstructedCandidates(
        context: RecommendationScoringContext,
        pool: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): List<OutfitCandidate> {
        val tempC = context.input.tempC
        val isRainy = context.input.isRainy
        return if (tempC == null || pool.isEmpty()) {
            listOf(suggestionCandidate(tempC, isRainy, emptyList()))
        } else {
            val options = buildLayerOptions(context, pool, typeById, tempC)
            val complete = combinationsOf(options, typeById, context.idealWarmth, context.model)
            if (complete.isNotEmpty()) {
                complete
                    .take(RecommendationEngine.MAX_CONSTRUCTED_CANDIDATES)
                    .map { pieces ->
                        OutfitCandidate(loggedEntry = null, pieces = pieces, selfiePath = null, generalSuggestion = null)
                    }
            } else {
                val partial = bestPartialPieces(options, typeById, context.idealWarmth, context.model)
                listOf(suggestionCandidate(tempC, isRainy, partial))
            }
        }
    }

    private fun loggedCandidates(context: RecommendationScoringContext): List<OutfitCandidate> =
        context.input.entries
            .sortedWith(
                compareByDescending<OutfitEntryWithPieces> { it.entry.wornOnDate }
                    .thenByDescending { it.entry.createdAtEpochMs },
            ).asSequence()
            .mapNotNull { entryWithPieces -> loggedCandidateFor(context, entryWithPieces) }
            .take(RecommendationEngine.MAX_LOGGED_CANDIDATES)
            .toList()

    private fun loggedCandidateFor(
        context: RecommendationScoringContext,
        entryWithPieces: OutfitEntryWithPieces,
    ): OutfitCandidate? {
        val entry = entryWithPieces.entry
        return when {
            entry.laundryUntilEpochMs > context.input.nowEpochMs -> {
                null
            }

            entryWithPieces.pieces.isEmpty() -> {
                OutfitCandidate(entryWithPieces, emptyList(), entry.photoPath, null)
            }

            else -> {
                resolveLoggedPieces(context, entryWithPieces)
                    ?.let { OutfitCandidate(entryWithPieces, it, entry.photoPath, null) }
            }
        }
    }

    /**
     * Resolves a logged entry's pieces against the clean pool; returns null when the outfit
     * cannot be worn (an archived piece or an essential zone in laundry with no clean replacement).
     * All clean pieces from the original outfit are reserved before dirty pieces evaluate the
     * top-K clean same-zone replacements using the active scorer.
     */
    private fun resolveLoggedPieces(
        context: RecommendationScoringContext,
        entryWithPieces: OutfitEntryWithPieces,
    ): List<ClothingPiece>? {
        val originalPieces = entryWithPieces.pieces
        if (originalPieces.any { it.archived }) return null

        val (dirtyPieces, cleanPieces) = originalPieces.partition { it.laundryUntilEpochMs > context.input.nowEpochMs }
        val resolved = cleanPieces.distinctBy { it.id }.toMutableList()
        var skip = false

        for (piece in dirtyPieces) {
            val replacement = bestScoredReplacement(piece, resolved, context, entryWithPieces)
            when {
                replacement == null && isEssentialZone(piece, context.typeById) -> skip = true
                replacement != null -> resolved += replacement
            }
            if (skip) break
        }
        return if (skip) null else resolved
    }

    private fun bestScoredReplacement(
        piece: ClothingPiece,
        alreadyResolved: List<ClothingPiece>,
        context: RecommendationScoringContext,
        entryWithPieces: OutfitEntryWithPieces,
    ): ClothingPiece? {
        val zones =
            context.typeById[piece.typeId]
                ?.supertype
                ?.coveredZones
                .orEmpty()
        val originalWarmth = warmth(piece, context.typeById[piece.typeId])
        val usedIds = alreadyResolved.mapTo(mutableSetOf()) { it.id }
        val topK =
            if (zones.isEmpty()) {
                emptyList()
            } else {
                context.pool
                    .filter { candidate ->
                        candidate.id !in usedIds &&
                            context.typeById[candidate.typeId]
                                ?.supertype
                                ?.coveredZones
                                .orEmpty() == zones
                    }.sortedBy { candidate ->
                        abs(warmth(candidate, context.typeById[candidate.typeId]) - originalWarmth) -
                            AFFINITY_TIE_SCALE * context.model.pieceAffinity(candidate)
                    }.take(LAUNDRY_REPLACEMENT_TOP_K)
            }
        return topK.maxByOrNull { replacement ->
            val trialPieces = alreadyResolved + replacement
            val trialCandidate = OutfitCandidate(entryWithPieces, trialPieces, entryWithPieces.entry.photoPath, null)
            Scoring.scoreCandidate(context, trialCandidate)
        }
    }

    private fun buildLayerOptions(
        context: RecommendationScoringContext,
        pool: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        tempC: Double,
    ): LayerOptions {
        val isRainy = context.input.isRainy
        val ideal = context.idealWarmth
        val model = context.model
        val byZone = pool.groupBy { typeById[it.typeId]?.supertype?.groupZone ?: CoverageZone.ACCESSORIES }
        val upperPool = byZone[CoverageZone.UPPER].orEmpty()
        val offerLayered =
            tempC < LAYERED_MAX_TEMP_C ||
                (isRainy && tempC < RAIN_LAYERED_MAX_TEMP_C) ||
                ideal > LAYERED_MIN_IDEAL_WARMTH
        val offerThreeLayer = tempC < THREE_LAYER_MAX_TEMP_C || ideal > THREE_LAYER_MIN_IDEAL_WARMTH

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
        val selectedBases = rankByTarget(basesPool, typeById, baseTarget, TOP_K_UPPER_BASE, model)
        val selectedMids =
            if (offerLayered || basesPool.isEmpty()) {
                rankByTarget(midsPool, typeById, upperTarget * MID_LAYERED_SHARE, TOP_K_UPPER_MID, model)
            } else {
                emptyList()
            }
        val selectedOuters =
            if (offerLayered || (basesPool.isEmpty() && midsPool.isEmpty())) {
                rankByTarget(outersPool, typeById, upperTarget * OUTER_LAYERED_SHARE, TOP_K_UPPER_OUTER, model, preferWetSuitable = isRainy)
            } else {
                emptyList()
            }
        val feetTarget = ideal * ZONE_SHARE.getValue(CoverageZone.FEET)
        val feet = ZoneOptionRules.selectFootwear(byZone[CoverageZone.FEET].orEmpty(), typeById, feetTarget, isRainy, TOP_K_FEET, model)
        val accessories =
            ZoneOptionRules.buildAccessoryBundles(byZone[CoverageZone.ACCESSORIES].orEmpty(), typeById, tempC, isRainy, ideal, model)

        return LayerOptions(
            upperBases = selectedBases,
            upperMids = selectedMids,
            upperOuters = selectedOuters,
            lowers = rankZone(byZone, CoverageZone.LOWER, typeById, ideal, TOP_K_LOWER, model),
            fullBodies = rankZone(byZone, CoverageZone.FULL_BODY, typeById, ideal, TOP_K_FULL_BODY, model),
            heads = rankZone(byZone, CoverageZone.HEAD, typeById, ideal, TOP_K_HEAD, model),
            feet = feet,
            accessoryBundles = accessories,
            offerLayered = offerLayered,
            offerThreeLayer = offerThreeLayer,
        )
    }

    private fun combinationsOf(
        options: LayerOptions,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        ideal: Double,
        model: FittedComfortModel,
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
            options.fullBodies.map { listOf(it) } +
                if (options.offerLayered) {
                    options.fullBodies.flatMap { full -> extraLayers.map { layer -> listOf(full, layer) } }
                } else {
                    emptyList()
                }
        val bodyOptions =
            (splitBody + fullBody).sortedBy { body ->
                abs(outfitWarmth(body, typeById) - ideal) - AFFINITY_TIE_SCALE * body.sumOf(model::pieceAffinity)
            }
        if (bodyOptions.isEmpty()) return emptyList()

        val headOptions = listOf(emptyList<ClothingPiece>()) + options.heads.map { listOf(it) }
        val feetOptions = listOf(emptyList<ClothingPiece>()) + options.feet.map { listOf(it) }
        val accessoryOptions = listOf(emptyList<ClothingPiece>()) + options.accessoryBundles
        return bodyOptions.flatMap { body ->
            headOptions.flatMap { head ->
                feetOptions.flatMap { feet ->
                    accessoryOptions.map { acc -> head + body + feet + acc }
                }
            }
        }
    }

    /** Picks the best available partial pieces when no complete core outfit can be constructed. */
    private fun bestPartialPieces(
        options: LayerOptions,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        ideal: Double,
        model: FittedComfortModel,
    ): List<ClothingPiece> {
        val upperTarget = ideal * ZONE_SHARE.getValue(CoverageZone.UPPER)
        val bestUpper =
            buildUpperLayerStacks(options)
                .minByOrNull { stack ->
                    abs(zoneWarmth(stack, typeById, CoverageZone.UPPER) - upperTarget) -
                        AFFINITY_TIE_SCALE * stack.sumOf(model::pieceAffinity)
                }.orEmpty()
        return listOfNotNull(options.heads.firstOrNull()) +
            bestUpper +
            listOfNotNull(
                options.lowers.firstOrNull(),
                options.feet.firstOrNull(),
            ) +
            options.accessoryBundles.firstOrNull().orEmpty()
    }

    @Suppress("LongParameterList") // internal helper matching rankByTarget arguments
    private fun rankZone(
        byZone: Map<CoverageZone, List<ClothingPiece>>,
        zone: CoverageZone,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        ideal: Double,
        limit: Int,
        model: FittedComfortModel,
    ): List<ClothingPiece> =
        rankByTarget(
            pieces = byZone[zone].orEmpty(),
            typeById = typeById,
            target = ideal * ZONE_SHARE.getValue(zone),
            limit = limit,
            model = model,
        )
}

private fun suggestionCandidate(
    tempC: Double?,
    isRainy: Boolean,
    pieces: List<ClothingPiece>,
): OutfitCandidate =
    OutfitCandidate(
        loggedEntry = null,
        pieces = pieces,
        selfiePath = null,
        generalSuggestion = RecommendationEngine.bandSuggestion(tempC, isRainy),
    )

private fun rankByTarget(
    pieces: List<ClothingPiece>,
    typeById: Map<Long, ClothingTypeWithSupertype>,
    target: Double,
    limit: Int,
    model: FittedComfortModel,
    preferWetSuitable: Boolean = false,
): List<ClothingPiece> =
    pieces
        .sortedBy { piece ->
            val type = typeById[piece.typeId]
            val wetBonus = if (preferWetSuitable && ZoneOptionRules.isWetSuitableType(type)) RAIN_OUTER_TIE_BONUS else 0.0
            abs(warmth(piece, type) - target) - AFFINITY_TIE_SCALE * model.pieceAffinity(piece) - wetBonus
        }.take(limit)

/**
 * Weather-aware footwear gating and accessory bundling rules.
 */
private object ZoneOptionRules {
    private const val MAX_ACCESSORIES_PER_OUTFIT = 2
    private const val MIN_THERMAL_ACCESSORY_TARGET = 0.25
    private const val THERMAL_ACCESSORY_IDEAL_SHARE = 0.20

    fun isWetSuitableType(type: ClothingTypeWithSupertype?): Boolean = type?.suitableWhenWet == true

    @Suppress("LongParameterList") // internal footwear selector mirroring rankByTarget arguments
    fun selectFootwear(
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        target: Double,
        isRainy: Boolean,
        limit: Int,
        model: FittedComfortModel,
    ): List<ClothingPiece> {
        val (wetOnly, standard) = pieces.partition { isWetSuitableType(typeById[it.typeId]) }
        return if (!isRainy) {
            rankByTarget(standard, typeById, target, limit, model)
        } else {
            val selectedWet = rankByTarget(wetOnly, typeById, target, limit, model)
            val selectedStandard = rankByTarget(standard, typeById, target, limit, model)
            selectedWet + selectedStandard
        }
    }

    @Suppress("LongParameterList") // internal accessory selector mirroring buildLayerOptions inputs
    fun buildAccessoryBundles(
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        tempC: Double,
        isRainy: Boolean,
        ideal: Double,
        model: FittedComfortModel,
    ): List<List<ClothingPiece>> {
        val thermalTarget = maxOf(MIN_THERMAL_ACCESSORY_TARGET, ideal * THERMAL_ACCESSORY_IDEAL_SHARE)
        val topThermal =
            pieces
                .filter { piece ->
                    val type = typeById[piece.typeId]
                    type != null && WarmthEncoding.typeWarmth(type) > 0.0 && (type.maxOfferTempC == null || tempC < type.maxOfferTempC)
                }.groupBy { it.typeId }
                .values
                .map { sameTypePieces ->
                    sameTypePieces.minBy { piece ->
                        abs(warmth(piece, typeById[piece.typeId]) - thermalTarget) -
                            AFFINITY_TIE_SCALE * model.pieceAffinity(piece)
                    }
                }.sortedBy { piece ->
                    abs(warmth(piece, typeById[piece.typeId]) - thermalTarget) -
                        AFFINITY_TIE_SCALE * model.pieceAffinity(piece)
                }.take(MAX_ACCESSORIES_PER_OUTFIT)

        val topNonThermal =
            pieces
                .filter { piece ->
                    val type = typeById[piece.typeId]
                    type != null &&
                        WarmthEncoding.typeWarmth(type) == 0.0 &&
                        isNonThermalEligible(type, tempC, isRainy)
                }.maxByOrNull { model.pieceAffinity(it) }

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

    private fun isNonThermalEligible(
        type: ClothingTypeWithSupertype,
        tempC: Double,
        isRainy: Boolean,
    ): Boolean {
        val minTemp = type.minOfferTempC ?: return true
        return !isRainy && tempC >= minTemp
    }
}

private data class LayerOptions(
    val upperBases: List<ClothingPiece>,
    val upperMids: List<ClothingPiece>,
    val upperOuters: List<ClothingPiece>,
    val lowers: List<ClothingPiece>,
    val fullBodies: List<ClothingPiece>,
    val heads: List<ClothingPiece>,
    val feet: List<ClothingPiece>,
    val accessoryBundles: List<List<ClothingPiece>>,
    val offerLayered: Boolean,
    val offerThreeLayer: Boolean,
)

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
    return singleLayers + twoLayers + threeLayers
}

private fun pairStacks(
    first: List<ClothingPiece>,
    second: List<ClothingPiece>,
): List<List<ClothingPiece>> = first.flatMap { a -> second.map { b -> listOf(a, b) } }

private fun isEssentialZone(
    piece: ClothingPiece,
    typeById: Map<Long, ClothingTypeWithSupertype>,
): Boolean {
    val zones = typeById[piece.typeId]?.supertype?.coveredZones.orEmpty()
    return CoverageZone.UPPER in zones || CoverageZone.LOWER in zones
}

/** Total warmth of a piece set (upper + lower zones), used for candidate sorting. */
internal fun outfitWarmth(
    pieces: List<ClothingPiece>,
    typeById: Map<Long, ClothingTypeWithSupertype>,
): Double = zoneWarmth(pieces, typeById, CoverageZone.UPPER) + zoneWarmth(pieces, typeById, CoverageZone.LOWER)
