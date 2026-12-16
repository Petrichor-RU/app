package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.recommendation.WarmthEncoding.zoneWarmth
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import kotlin.math.abs

/**
 * Constructs warmth-matched, preference-aware outfits from the clean wardrobe pool using 3-role
 * upper layering (`BASE`, `MID`, `OUTER`), mutually exclusive split vs full-body combinations,
 * weather-bounded footwear, and accessory bundles. Falls back to a textual [OutfitCandidate]
 * (with best available partial pieces) when forecast temperature is missing, the pool is empty,
 * or no complete core outfit can be formed.
 */
internal object ConstructedCandidateBuilder {
    private const val LAYERED_MAX_TEMP_C = 14.0
    private const val RAIN_LAYERED_MAX_TEMP_C = 22.0
    private const val LAYERED_MIN_IDEAL_WARMTH = 1.10
    private const val THREE_LAYER_MAX_TEMP_C = 8.0
    private const val THREE_LAYER_MIN_IDEAL_WARMTH = 1.55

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

    // Per-zone share of ideal total warmth used to prune warmth-driven zones before combining.
    private val ZONE_SHARE =
        mapOf(
            CoverageZone.HEAD to 0.08,
            CoverageZone.UPPER to 0.55,
            CoverageZone.LOWER to 0.35,
            CoverageZone.FULL_BODY to 1.0,
        )

    fun build(
        context: RecommendationScoringContext,
        pool: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): List<OutfitCandidate> {
        val tempC = context.input.tempC
        val isRainy = context.input.isRainy
        return if (tempC == null || pool.isEmpty()) {
            listOf(suggestionCandidate(tempC, isRainy, emptyList()))
        } else {
            val rankingContext =
                ZoneRankingContext(
                    typeById = typeById,
                    model = context.model,
                    tempC = tempC,
                    isRainy = isRainy,
                    idealWarmth = context.idealWarmth,
                )
            val options = buildLayerOptions(rankingContext, pool)
            val complete = combinationsOf(options, rankingContext)
            if (complete.isNotEmpty()) {
                complete
                    .take(RecommendationEngine.MAX_CONSTRUCTED_CANDIDATES)
                    .map { pieces ->
                        OutfitCandidate(loggedEntry = null, pieces = pieces, selfiePath = null, generalSuggestion = null)
                    }
            } else {
                val partial = bestPartialPieces(options, rankingContext)
                listOf(suggestionCandidate(tempC, isRainy, partial))
            }
        }
    }

    private fun buildLayerOptions(
        context: ZoneRankingContext,
        pool: List<ClothingPiece>,
    ): LayerOptions {
        val byZone = pool.groupBy { context.typeById[it.typeId]?.supertype?.groupZone ?: CoverageZone.ACCESSORIES }
        val upperPool = byZone[CoverageZone.UPPER].orEmpty()
        val offerLayered =
            context.tempC < LAYERED_MAX_TEMP_C ||
                (context.isRainy && context.tempC < RAIN_LAYERED_MAX_TEMP_C) ||
                context.idealWarmth > LAYERED_MIN_IDEAL_WARMTH
        val offerThreeLayer =
            context.tempC < THREE_LAYER_MAX_TEMP_C || context.idealWarmth > THREE_LAYER_MIN_IDEAL_WARMTH

        val upperTarget = context.idealWarmth * ZONE_SHARE.getValue(CoverageZone.UPPER)
        val basesPool = upperPool.filter { upperRole(it, context.typeById) == UpperRole.BASE }
        val midsPool = upperPool.filter { upperRole(it, context.typeById) == UpperRole.MID }
        val outersPool = upperPool.filter { upperRole(it, context.typeById) == UpperRole.OUTER }

        val baseTarget =
            if (offerLayered && (midsPool.isNotEmpty() || outersPool.isNotEmpty())) {
                upperTarget * BASE_LAYERED_SHARE
            } else {
                upperTarget
            }
        val selectedBases = ZoneOptionRules.rankByTarget(basesPool, context, baseTarget, TOP_K_UPPER_BASE)
        val selectedMids =
            if (offerLayered || basesPool.isEmpty()) {
                ZoneOptionRules.rankByTarget(midsPool, context, upperTarget * MID_LAYERED_SHARE, TOP_K_UPPER_MID)
            } else {
                emptyList()
            }
        val selectedOuters =
            if (offerLayered || (basesPool.isEmpty() && midsPool.isEmpty())) {
                ZoneOptionRules.rankByTarget(
                    pieces = outersPool,
                    context = context,
                    target = upperTarget * OUTER_LAYERED_SHARE,
                    limit = TOP_K_UPPER_OUTER,
                    preferWetSuitable = context.isRainy,
                )
            } else {
                emptyList()
            }

        return LayerOptions(
            upperBases = selectedBases,
            upperMids = selectedMids,
            upperOuters = selectedOuters,
            lowers = rankZone(byZone, CoverageZone.LOWER, context, TOP_K_LOWER),
            fullBodies = rankZone(byZone, CoverageZone.FULL_BODY, context, TOP_K_FULL_BODY),
            heads = rankZone(byZone, CoverageZone.HEAD, context, TOP_K_HEAD),
            feet = ZoneOptionRules.selectFootwear(byZone[CoverageZone.FEET].orEmpty(), context, TOP_K_FEET),
            accessoryBundles = ZoneOptionRules.buildAccessoryBundles(byZone[CoverageZone.ACCESSORIES].orEmpty(), context),
            offerLayered = offerLayered,
            offerThreeLayer = offerThreeLayer,
        )
    }

    private fun combinationsOf(
        options: LayerOptions,
        context: ZoneRankingContext,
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
                abs(outfitWarmth(body, context.typeById) - context.idealWarmth) -
                    AFFINITY_TIE_SCALE * body.sumOf(context.model::pieceAffinity)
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
        context: ZoneRankingContext,
    ): List<ClothingPiece> {
        val upperTarget = context.idealWarmth * ZONE_SHARE.getValue(CoverageZone.UPPER)
        val bestUpper =
            buildUpperLayerStacks(options)
                .minByOrNull { stack ->
                    abs(zoneWarmth(stack, context.typeById, CoverageZone.UPPER) - upperTarget) -
                        AFFINITY_TIE_SCALE * stack.sumOf(context.model::pieceAffinity)
                }.orEmpty()
        return listOfNotNull(options.heads.firstOrNull()) +
            bestUpper +
            listOfNotNull(
                options.lowers.firstOrNull(),
                options.feet.firstOrNull(),
            ) +
            options.accessoryBundles.firstOrNull().orEmpty()
    }

    private fun rankZone(
        byZone: Map<CoverageZone, List<ClothingPiece>>,
        zone: CoverageZone,
        context: ZoneRankingContext,
        limit: Int,
    ): List<ClothingPiece> =
        ZoneOptionRules.rankByTarget(
            pieces = byZone[zone].orEmpty(),
            context = context,
            target = context.idealWarmth * ZONE_SHARE.getValue(zone),
            limit = limit,
        )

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
