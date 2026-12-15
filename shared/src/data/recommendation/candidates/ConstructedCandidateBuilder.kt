package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.recommendation.RecommendationEngine
import nl.petrichor.app.data.recommendation.RecommendationScoringContext
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import nl.petrichor.app.data.recommendation.scoring.Scoring
import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone

/**
 * Builds constructed outfit candidates by selecting each region independently:
 * - Upper stacks and lowers are chosen and ranked strictly on their own region scores.
 * - Full-body stacks are scored on both their upper and lower halves separately.
 * - Footwear, headwear, and accessories follow their own weather and habit rules and never
 *   compensate for upper/lower warmth.
 */
internal object ConstructedCandidateBuilder {
    private const val TOP_K_BASE = 2
    private const val TOP_K_MID = 2
    private const val TOP_K_OUTER = 2
    private const val TOP_K_LOWER = 3
    private const val TOP_K_FULL_BODY = 2
    private const val TOP_K_OPTIONAL = 2
    private const val MAX_ACCESSORIES = 2
    private const val COLD_FOOTWEAR_MAX_TEMP_C = 10.0
    private const val WARM_FOOTWEAR_THRESHOLD = 0.50
    private const val COLD_EXTREMITY_MARGIN_C = 2.0
    private const val DEFAULT_THERMAL_CUTOFF_C = 15.0
    private const val BASE_LAYERED_SHARE = 0.35
    private const val MID_LAYERED_SHARE = 0.45
    private const val OUTER_LAYERED_SHARE = 0.55

    fun build(
        context: RecommendationScoringContext,
        pool: List<ClothingPiece>,
    ): List<OutfitCandidate> {
        val tempC = context.input.tempC
        if (tempC == null || pool.isEmpty()) return emptyList()

        val byZone = GarmentEligibility.groupByZone(pool, context.typeById)
        val upper = selectUpper(byZone[CoverageZone.UPPER].orEmpty(), context, tempC)
        val lowers = selectLowers(byZone[CoverageZone.LOWER].orEmpty(), context, tempC)
        val fullBodies = selectFullBody(byZone[CoverageZone.FULL_BODY].orEmpty(), upper, context, tempC)

        val splitBodies =
            if (lowers.isEmpty()) {
                emptyList()
            } else {
                upper.stacks.flatMap { upperStack -> lowers.map { lower -> upperStack + lower } }
            }
        val bodyOptions =
            (splitBodies + fullBodies).sortedByDescending { pieces ->
                val (u, l) = Scoring.scoreBodyRegions(pieces, context, tempC)
                u + l + Scoring.cappedAffinity(pieces, context.model)
            }
        return if (bodyOptions.isEmpty()) {
            emptyList()
        } else {
            val headOptions = selectHeadwear(byZone[CoverageZone.HEAD].orEmpty(), context, tempC)
            val feetOptions = selectFootwear(byZone[CoverageZone.FEET].orEmpty(), context, tempC)
            val accessoryBundle = selectAccessories(byZone[CoverageZone.ACCESSORIES].orEmpty(), context, tempC)

            combineOptions(bodyOptions, headOptions, feetOptions, accessoryBundle)
                .take(RecommendationEngine.MAX_CONSTRUCTED_CANDIDATES)
                .map { pieces -> OutfitCandidate(loggedEntry = null, pieces = pieces, selfiePath = null) }
                .toList()
        }
    }

    private fun selectUpper(
        upperPool: List<ClothingPiece>,
        context: RecommendationScoringContext,
        tempC: Double,
    ): UpperSelection {
        val grouped = upperPool.groupBy { GarmentEligibility.upperRole(it, context.typeById) }
        val basesPool = grouped[UpperRole.BASE].orEmpty()
        val midsPool = grouped[UpperRole.CLOSED_MID].orEmpty() + grouped[UpperRole.OPEN_MID].orEmpty()
        val outersPool = grouped[UpperRole.OUTER].orEmpty()

        val isRainy = context.input.isRainy
        val upperTarget = context.targets.upper
        val offerLayered = GarmentEligibility.needsMidOrOuterLayer(tempC, isRainy, context.idealWarmth)
        val offerThreeLayer = GarmentEligibility.needsHeavyUpperStack(tempC, context.idealWarmth)

        fun filterLayers(
            pool: List<ClothingPiece>,
            allowFallback: Boolean,
        ): List<ClothingPiece> {
            if (!offerLayered && !allowFallback) return emptyList()
            val inBounds =
                pool.filter { piece ->
                    val type = GarmentEligibility.typeOf(piece, context.typeById)
                    type != null &&
                        GarmentEligibility.isWithinTempBounds(
                            type = type,
                            tempC = tempC,
                            isRainy = isRainy,
                            role = GarmentEligibility.upperRole(piece, context.typeById),
                        )
                }
            return if (inBounds.isEmpty() && allowFallback) pool else inBounds
        }

        val eligibleBases =
            basesPool
                .filter { piece ->
                    GarmentEligibility
                        .typeOf(piece, context.typeById)
                        ?.let { GarmentEligibility.isWithinTempBounds(it, tempC, isRainy, ignoreMin = true, role = UpperRole.BASE) } == true
                }.ifEmpty { basesPool }
        val eligibleMids = filterLayers(midsPool, basesPool.isEmpty())
        val rawOuters = filterLayers(outersPool, basesPool.isEmpty() && midsPool.isEmpty())
        val eligibleOuters =
            if (isRainy && tempC < GarmentEligibility.RAINY_OUTER_MAX_TEMP_C) {
                rawOuters
                    .filter { GarmentEligibility.typeOf(it, context.typeById)?.suitableWhenWet == true }
                    .ifEmpty { rawOuters }
            } else {
                rawOuters
            }

        val baseTarget =
            if (offerLayered && (eligibleMids.isNotEmpty() || eligibleOuters.isNotEmpty())) {
                upperTarget * BASE_LAYERED_SHARE
            } else {
                upperTarget
            }
        val selectedBases = rankByTarget(eligibleBases, context, baseTarget, TOP_K_BASE)
        val selectedMids = rankByTarget(eligibleMids, context, upperTarget * MID_LAYERED_SHARE, TOP_K_MID)
        val selectedOuters = rankByTarget(eligibleOuters, context, upperTarget * OUTER_LAYERED_SHARE, TOP_K_OUTER)

        val stacks =
            buildUpperStacks(selectedBases, selectedMids, selectedOuters, context, tempC)
                .sortedByDescending { stack ->
                    Scoring.scoreUpper(stack, stack, hasFullBodyBase = false, context = context, tempC = tempC) +
                        Scoring.cappedAffinity(stack, context.model)
                }
        return UpperSelection(stacks, selectedMids, selectedOuters, offerLayered, offerThreeLayer)
    }

    private fun buildUpperStacks(
        selectedBases: List<ClothingPiece>,
        selectedMids: List<ClothingPiece>,
        selectedOuters: List<ClothingPiece>,
        context: RecommendationScoringContext,
        tempC: Double,
    ): List<List<ClothingPiece>> {
        val offerLayered = GarmentEligibility.needsMidOrOuterLayer(tempC, context.input.isRainy, context.idealWarmth)
        val offerThreeLayer = GarmentEligibility.needsHeavyUpperStack(tempC, context.idealWarmth)
        val (openMids, closedMids) = selectedMids.partition { GarmentEligibility.upperRole(it, context.typeById) == UpperRole.OPEN_MID }
        val singleLayers =
            selectedBases.map(::listOf) +
                (if (offerLayered || selectedBases.isEmpty()) closedMids.map(::listOf) else emptyList()) +
                (if (selectedBases.isEmpty() && closedMids.isEmpty()) openMids.map(::listOf) else emptyList()) +
                (if (selectedBases.isEmpty() && closedMids.isEmpty() && openMids.isEmpty()) selectedOuters.map(::listOf) else emptyList())
        val twoLayers =
            if (offerLayered) {
                selectedBases.flatMap { a -> (closedMids + openMids + selectedOuters).map { b -> listOf(a, b) } } +
                    closedMids.flatMap { a -> selectedOuters.map { b -> listOf(a, b) } }
            } else {
                emptyList()
            }
        val threeLayers =
            if (offerThreeLayer) {
                selectedBases.flatMap { base ->
                    selectedMids.flatMap { mid -> selectedOuters.map { outer -> listOf(base, mid, outer) } }
                }
            } else {
                emptyList()
            }
        return singleLayers + twoLayers + threeLayers
    }

    private fun selectLowers(
        lowerPool: List<ClothingPiece>,
        context: RecommendationScoringContext,
        tempC: Double,
    ): List<ClothingPiece> {
        if (lowerPool.isEmpty()) return emptyList()
        val isRainy = context.input.isRainy
        val lowerTarget = context.targets.lower
        val inBounds =
            lowerPool.filter { piece ->
                GarmentEligibility
                    .typeOf(piece, context.typeById)
                    ?.let { GarmentEligibility.isWithinTempBounds(it, tempC, isRainy) } == true
            }
        val eligible =
            if (inBounds.isNotEmpty()) {
                rankByTarget(inBounds, context, lowerTarget, TOP_K_LOWER)
            } else {
                lowerPool
                    .sortedWith(
                        compareBy<ClothingPiece> { piece ->
                            GarmentEligibility
                                .typeOf(piece, context.typeById)
                                ?.let { GarmentEligibility.tempBoundViolationC(it, tempC, isRainy) }
                                ?: 0.0
                        }.thenBy { piece ->
                            GarmentEligibility.targetRankKey(piece, context.typeById, context.model, lowerTarget)
                        },
                    ).take(TOP_K_LOWER)
            }
        return eligible.sortedByDescending { piece ->
            Scoring.scoreLower(listOf(piece), context, tempC, isRainy) + Scoring.cappedAffinity(listOf(piece), context.model)
        }
    }

    private fun selectFullBody(
        fullBodyPool: List<ClothingPiece>,
        upper: UpperSelection,
        context: RecommendationScoringContext,
        tempC: Double,
    ): List<List<ClothingPiece>> {
        if (fullBodyPool.isEmpty()) return emptyList()
        val inBounds =
            fullBodyPool.filter { piece ->
                GarmentEligibility
                    .typeOf(piece, context.typeById)
                    ?.let { GarmentEligibility.isWithinTempBounds(it, tempC, context.input.isRainy) } == true
            }
        val selected = rankByTarget(inBounds.ifEmpty { fullBodyPool }, context, context.idealWarmth, TOP_K_FULL_BODY)
        val extraLayers = upper.selectedMids + upper.selectedOuters
        return selected.flatMap { fullBody ->
            val standalone = listOf(listOf(fullBody))
            val twoLayer = if (upper.offerLayered) extraLayers.map { listOf(fullBody, it) } else emptyList()
            val threeLayer =
                if (upper.offerThreeLayer) {
                    upper.selectedMids.flatMap { mid -> upper.selectedOuters.map { outer -> listOf(fullBody, mid, outer) } }
                } else {
                    emptyList()
                }
            standalone + twoLayer + threeLayer
        }
    }

    private fun selectFootwear(
        feetPool: List<ClothingPiece>,
        context: RecommendationScoringContext,
        tempC: Double,
    ): List<List<ClothingPiece>> {
        val isRainy = context.input.isRainy
        val (wetOnly, standard) = feetPool.partition { GarmentEligibility.typeOf(it, context.typeById)?.suitableWhenWet == true }
        val eligibleStandard =
            standard.filter { piece ->
                GarmentEligibility
                    .typeOf(piece, context.typeById)
                    ?.let { GarmentEligibility.isWithinTempBounds(it, tempC, isRainy) } == true
            }
        val pool = if (isRainy && wetOnly.isNotEmpty()) wetOnly else eligibleStandard
        if (pool.isEmpty()) return listOf(emptyList())

        val preferWarmer = tempC < COLD_FOOTWEAR_MAX_TEMP_C
        val (warmTier, lightTier) =
            pool.partition { WarmthEncoding.typeWarmth(GarmentEligibility.typeOf(it, context.typeById)) >= WARM_FOOTWEAR_THRESHOLD }
        val preferred = if (preferWarmer) warmTier.ifEmpty { lightTier } else lightTier.ifEmpty { warmTier }
        return preferred
            .sortedBy { piece ->
                val pieceWarmth = context.model.effectiveWarmth(piece, GarmentEligibility.typeOf(piece, context.typeById))
                val warmthRank = if (preferWarmer) -pieceWarmth else pieceWarmth
                warmthRank - GarmentEligibility.AFFINITY_TIE_SCALE * context.model.pieceAffinity(piece)
            }.take(TOP_K_OPTIONAL)
            .map(::listOf)
    }

    private fun selectHeadwear(
        headPool: List<ClothingPiece>,
        context: RecommendationScoringContext,
        tempC: Double,
    ): List<List<ClothingPiece>> {
        val typed =
            headPool.mapNotNull { piece ->
                GarmentEligibility
                    .typeOf(piece, context.typeById)
                    ?.takeIf { GarmentEligibility.isWithinTempBounds(it, tempC, context.input.isRainy) }
                    ?.let { piece to it }
            }
        val coldHead =
            typed
                .filter { (_, type) ->
                    GarmentEligibility.isColdHeadwear(type) &&
                        tempC < (type.maxOfferTempC ?: BuiltInClothingTypes.COLD_LAYER_MAX_TEMP_C) - COLD_EXTREMITY_MARGIN_C
                }.sortedByDescending { (piece, _) -> context.model.pieceAffinity(piece) }
                .take(TOP_K_OPTIONAL)
                .map { (piece, _) -> listOf(piece) }
        if (coldHead.isNotEmpty()) return coldHead

        val habitHead =
            typed
                .filter { (piece, type) -> !GarmentEligibility.isColdHeadwear(type) && context.habits.isUnlocked(piece, tempC) }
                .maxByOrNull { (piece, _) -> context.model.pieceAffinity(piece) }
                ?.first
        return if (habitHead != null) listOf(listOf(habitHead)) else listOf(emptyList())
    }

    private fun selectAccessories(
        accessoryPool: List<ClothingPiece>,
        context: RecommendationScoringContext,
        tempC: Double,
    ): List<ClothingPiece> {
        val isRainy = context.input.isRainy
        val typed =
            accessoryPool.mapNotNull { piece ->
                GarmentEligibility
                    .typeOf(piece, context.typeById)
                    ?.takeIf { GarmentEligibility.isWithinTempBounds(it, tempC, isRainy) }
                    ?.let { piece to it }
            }
        val coldThermal =
            typed
                .filter { (_, type) ->
                    type.warmth > 0.0 && tempC < (type.maxOfferTempC ?: DEFAULT_THERMAL_CUTOFF_C) - COLD_EXTREMITY_MARGIN_C
                }.groupBy { (piece, _) -> piece.typeId }
                .values
                .map { sameType -> sameType.maxBy { (piece, _) -> context.model.pieceAffinity(piece) } }
                .sortedWith(
                    compareBy<Pair<ClothingPiece, ClothingTypeWithSupertype>> { (_, type) ->
                        type.maxOfferTempC ?: DEFAULT_THERMAL_CUTOFF_C
                    }.thenByDescending { (piece, _) -> context.model.pieceAffinity(piece) },
                ).map { (piece, _) -> piece }
        val nonThermal = typed.filter { (_, type) -> type.warmth == 0.0 }
        val warmDry =
            nonThermal
                .filter { (_, type) -> !isRainy && type.minOfferTempC != null }
                .maxByOrNull { (piece, _) -> context.model.pieceAffinity(piece) }
                ?.first
        val habit =
            nonThermal
                .filter { (piece, type) -> type.minOfferTempC == null && context.habits.isUnlocked(piece, tempC) }
                .maxByOrNull { (piece, _) -> context.model.pieceAffinity(piece) }
                ?.first
        return (coldThermal + listOfNotNull(warmDry, habit)).distinctBy { it.id }.take(MAX_ACCESSORIES)
    }

    private fun rankByTarget(
        pieces: List<ClothingPiece>,
        context: RecommendationScoringContext,
        targetWarmth: Double,
        limit: Int,
    ): List<ClothingPiece> =
        pieces
            .sortedBy { GarmentEligibility.targetRankKey(it, context.typeById, context.model, targetWarmth) }
            .take(limit)

    private fun combineOptions(
        bodyOptions: List<List<ClothingPiece>>,
        headOptions: List<List<ClothingPiece>>,
        feetOptions: List<List<ClothingPiece>>,
        accessoryBundle: List<ClothingPiece>,
    ): Sequence<List<ClothingPiece>> =
        sequence {
            val bestHead = headOptions.first()
            val bestFeet = feetOptions.first()
            for (body in bodyOptions) {
                yield(bestHead + body + bestFeet + accessoryBundle)
            }
            for (body in bodyOptions) {
                for (hIdx in headOptions.indices) {
                    val head = headOptions[hIdx]
                    for (fIdx in feetOptions.indices) {
                        if (hIdx == 0 && fIdx == 0) continue
                        yield(head + body + feetOptions[fIdx] + accessoryBundle)
                    }
                }
            }
        }
}

private data class UpperSelection(
    val stacks: List<List<ClothingPiece>>,
    val selectedMids: List<ClothingPiece>,
    val selectedOuters: List<ClothingPiece>,
    val offerLayered: Boolean,
    val offerThreeLayer: Boolean,
)
