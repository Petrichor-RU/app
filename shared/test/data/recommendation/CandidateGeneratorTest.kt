package nl.petrichor.app.data.recommendation

import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.candidates.ConstructedCandidateBuilder
import nl.petrichor.app.data.recommendation.model.ComfortPrior
import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.model.FeatureScaler
import nl.petrichor.app.data.recommendation.model.FittedComfortModel
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import nl.petrichor.app.data.recommendation.scoring.SlateSelector
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.Material
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CandidateGeneratorTest {
    private val today = LocalDate(2026, 6, 10)
    private val now = SurveyHistoryFixtures.DEFAULT_NOW_EPOCH_MS

    private val teeType = SurveyHistoryFixtures.teeType
    private val sweaterType = SurveyHistoryFixtures.sweaterType
    private val jacketType = SurveyHistoryFixtures.jacketType
    private val jeansType = SurveyHistoryFixtures.jeansType
    private val shortsType = SurveyHistoryFixtures.shortsType
    private val dressType = SurveyHistoryFixtures.dressType
    private val capType = SurveyHistoryFixtures.capType
    private val beanieType = SurveyHistoryFixtures.beanieType
    private val sneakerType = SurveyHistoryFixtures.sneakerType
    private val scarfType = SurveyHistoryFixtures.scarfType
    private val types =
        listOf(teeType, sweaterType, jacketType, jeansType, shortsType, dressType, capType, beanieType, sneakerType, scarfType)

    private fun entry(
        id: Long,
        tempC: Double,
        score: Int,
        photoPath: String? = null,
    ) = SurveyHistoryFixtures.entry(
        id = id,
        wornOnDate = today,
        tempC = tempC,
        score = score,
        verdict = WarmthVerdict.PERFECT,
        photoPath = photoPath,
        createdAtEpochMs = now,
    )

    private fun input(
        pieces: List<ClothingPiece>,
        tempC: Double?,
        entries: List<OutfitEntryWithPieces> = emptyList(),
        isRainy: Boolean = false,
    ) = SurveyHistoryFixtures.input(
        pieces = pieces,
        tempC = tempC,
        isRainy = isRainy,
        typeById = types.associateBy { it.id },
        entries = entries,
        nowEpochMs = now,
    )

    @Test
    fun `constructs 3-role upper stacks below 8C and omits outer layers at 19C dry`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id, Material.COTTON)
        val sweater = SurveyHistoryFixtures.piece(5, sweaterType.id, Material.WOOL)
        val jacket = SurveyHistoryFixtures.piece(2, jacketType.id, Material.WOOL)
        val jeans = SurveyHistoryFixtures.piece(3, jeansType.id, Material.COTTON)
        val dress = SurveyHistoryFixtures.piece(4, dressType.id, Material.COTTON)
        val wardrobe = listOf(tee, sweater, jacket, jeans, dress)

        val freezingContext = RecommendationEngine.prepareContext(input(pieces = wardrobe, tempC = 5.0))
        val coldCandidates = RecommendationEngine.generateCandidates(freezingContext, augmentWithDefaults = false)
        // Base + mid + outer + lower stack is generated below 8C.
        assertTrue(coldCandidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(1L, 5L, 2L, 3L) })
        // Base + outer + lower and dress + jacket are also generated.
        assertTrue(coldCandidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(1L, 2L, 3L) })
        assertTrue(coldCandidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(4L, 2L) })
        // Full-body never mixes with upper base or lower.
        assertFalse(coldCandidates.any { it.pieces.any { p -> p.id == 4L } && it.pieces.any { p -> p.id == 1L || p.id == 3L } })

        val warmContext = RecommendationEngine.prepareContext(input(pieces = wardrobe, tempC = 19.0, isRainy = false))
        val warmCandidates = RecommendationEngine.generateCandidates(warmContext, augmentWithDefaults = false)
        assertFalse(warmCandidates.any { candidate -> candidate.pieces.any { it.id == 2L || it.id == 5L } })
    }

    @Test
    fun `cold-day multi-layer wardrobe preserves headwear footwear and accessories under 120-candidate cap`() {
        // 2 bases + 2 mids + 2 outers -> 24 upper stacks x 3 lowers = 72 bodyOptions (> 30).
        // With bodyOptions as the outermost loop, headwear/footwear/accessory variants for the best
        // body outfits must survive MAX_CONSTRUCTED_CANDIDATES = 120.
        val wardrobe =
            listOf(
                SurveyHistoryFixtures.piece(1, teeType.id, Material.COTTON),
                SurveyHistoryFixtures.piece(2, teeType.id, Material.WOOL),
                SurveyHistoryFixtures.piece(3, sweaterType.id, Material.COTTON),
                SurveyHistoryFixtures.piece(4, sweaterType.id, Material.WOOL),
                SurveyHistoryFixtures.piece(5, jacketType.id, Material.POLYESTER),
                SurveyHistoryFixtures.piece(6, jacketType.id, Material.WOOL),
                SurveyHistoryFixtures.piece(7, jeansType.id, Material.COTTON),
                SurveyHistoryFixtures.piece(8, jeansType.id, Material.WOOL),
                SurveyHistoryFixtures.piece(9, jeansType.id, Material.POLYESTER),
                SurveyHistoryFixtures.piece(10, beanieType.id, Material.WOOL),
                SurveyHistoryFixtures.piece(11, beanieType.id, Material.COTTON),
                SurveyHistoryFixtures.piece(12, sneakerType.id, Material.LEATHER),
                SurveyHistoryFixtures.piece(13, scarfType.id, Material.WOOL),
            )

        val coldContext = RecommendationEngine.prepareContext(input(pieces = wardrobe, tempC = 3.0))
        val candidates = RecommendationEngine.generateCandidates(coldContext, augmentWithDefaults = false)

        assertEquals(RecommendationEngine.MAX_CONSTRUCTED_CANDIDATES, candidates.size)
        assertTrue(candidates.any { c -> c.pieces.any { it.typeId == beanieType.id } }, "Expected headwear to survive 120-candidate cap")
        assertTrue(candidates.any { c -> c.pieces.any { it.typeId == sneakerType.id } }, "Expected footwear to survive 120-candidate cap")
        assertTrue(candidates.any { c -> c.pieces.any { it.typeId == scarfType.id } }, "Expected accessories to survive 120-candidate cap")
    }

    @Test
    fun `offers mid and outer layers in mild rain below 22C`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id, Material.COTTON)
        val sweater = SurveyHistoryFixtures.piece(2, sweaterType.id, Material.COTTON)
        val jacket = SurveyHistoryFixtures.piece(3, jacketType.id, Material.POLYESTER)
        val jeans = SurveyHistoryFixtures.piece(4, jeansType.id, Material.COTTON)
        val wardrobe = listOf(tee, sweater, jacket, jeans)

        val rainyMildContext = RecommendationEngine.prepareContext(input(pieces = wardrobe, tempC = 19.0, isRainy = true))
        val candidates = RecommendationEngine.generateCandidates(rainyMildContext, augmentWithDefaults = false)
        assertTrue(candidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(1L, 3L, 4L) })
        assertTrue(candidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(1L, 2L, 4L) })
    }

    @Test
    fun `augmentPool hook injects extra candidates when unaugmented wardrobe is empty`() {
        val virtualTee = SurveyHistoryFixtures.piece(-1L, teeType.id, Material.COTTON)
        val virtualShorts = SurveyHistoryFixtures.piece(-2L, shortsType.id, Material.COTTON)
        val emptyContext = RecommendationEngine.prepareContext(input(pieces = emptyList(), tempC = 24.0))

        // Without augmentation, an empty wardrobe produces no candidates.
        val unaugmented = RecommendationEngine.generateCandidates(emptyContext, augmentWithDefaults = false)
        assertTrue(unaugmented.isEmpty())

        // With augmentation supplying a complete outfit, candidates carry the supplied pieces.
        val augmented = ConstructedCandidateBuilder.build(emptyContext, listOf(virtualTee, virtualShorts))
        assertTrue(augmented.any { it.pieces.map { p -> p.id }.toSet() == setOf(-1L, -2L) })
    }

    @Test
    fun `preference-aware tie-breaking retains favourite garment among equal-warmth T-shirts`() {
        // Five identical-warmth cotton T-shirts; TOP_K_UPPER_BASE is 2.
        // Piece 5 sits last in wardrobe order so naive warmth-only pruning would discard it,
        // but repeated 5-star logs give it positive pieceAffinity so it wins tie-breaking.
        val tees = (1L..5L).map { id -> SurveyHistoryFixtures.piece(id, teeType.id, Material.COTTON) }
        val jeans = SurveyHistoryFixtures.piece(10L, jeansType.id, Material.COTTON)
        val favouriteTee = tees.last()
        val dislikedTee1 = tees[0]
        val dislikedTee2 = tees[1]

        val history =
            listOf(
                OutfitEntryWithPieces(entry(1, tempC = 20.0, score = 5), listOf(favouriteTee, jeans)),
                OutfitEntryWithPieces(entry(2, tempC = 20.0, score = 5), listOf(favouriteTee, jeans)),
                OutfitEntryWithPieces(entry(3, tempC = 20.0, score = 5), listOf(favouriteTee, jeans)),
                OutfitEntryWithPieces(entry(4, tempC = 20.0, score = 1), listOf(dislikedTee1, jeans)),
                OutfitEntryWithPieces(entry(5, tempC = 20.0, score = 1), listOf(dislikedTee1, jeans)),
                OutfitEntryWithPieces(entry(6, tempC = 20.0, score = 1), listOf(dislikedTee2, jeans)),
                OutfitEntryWithPieces(entry(7, tempC = 20.0, score = 1), listOf(dislikedTee2, jeans)),
            )

        val context = RecommendationEngine.prepareContext(input(pieces = tees + jeans, entries = history, tempC = 20.0))
        val constructed = RecommendationEngine.generateCandidates(context, augmentWithDefaults = false).filter { it.loggedEntry == null }
        assertTrue(
            constructed.any { candidate -> candidate.pieces.any { it.id == favouriteTee.id } },
            "Expected favourite tee (id=${favouriteTee.id}) to survive TOP_K_UPPER_BASE pruning",
        )
        assertFalse(
            constructed.any { candidate -> candidate.pieces.any { it.id == dislikedTee1.id } },
            "Expected disliked equal-warmth tee (id=${dislikedTee1.id}) to be pruned ahead of favourite",
        )
    }

    @Test
    fun `unaugmented generator returns empty list when the forecast or core garments are missing`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id, Material.COTTON)
        val jeans = SurveyHistoryFixtures.piece(2, jeansType.id, Material.COTTON)

        fun generate(input: RecommendationInput) =
            RecommendationEngine.generateCandidates(RecommendationEngine.prepareContext(input), augmentWithDefaults = false)

        // 1. Complete wardrobe + forecast -> constructed candidates.
        val complete = generate(input(pieces = listOf(tee, jeans), tempC = 20.0, isRainy = false))
        assertTrue(complete.isNotEmpty())

        // 2. Missing forecast -> empty list.
        assertTrue(generate(input(pieces = listOf(tee, jeans), tempC = null)).isEmpty())

        // 3. All pieces in laundry (empty clean pool) -> empty list.
        val allDirty =
            listOf(
                SurveyHistoryFixtures.piece(1, teeType.id, laundryUntil = now + 10_000),
                SurveyHistoryFixtures.piece(2, jeansType.id, laundryUntil = now + 10_000),
            )
        assertTrue(generate(input(pieces = allDirty, tempC = 15.0, isRainy = true)).isEmpty())

        // 4. Partial wardrobe (upper only, missing lower and no full-body) -> empty list.
        assertTrue(generate(input(pieces = listOf(tee), tempC = 20.0, isRainy = false)).isEmpty())
    }

    @Test
    fun `more than sixty logged entries do not crowd out constructed outfits`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id, Material.LINEN)
        val jacket = SurveyHistoryFixtures.piece(2, jacketType.id, Material.WOOL)
        val jeans = SurveyHistoryFixtures.piece(3, jeansType.id, Material.COTTON)
        // 65 logged heavy entries at 2C, whereas target day is 24C (so constructed [tee, jeans] should win).
        val manyLogged =
            (1L..65L).map { id ->
                OutfitEntryWithPieces(entry(id, tempC = 2.0, score = 5), listOf(jacket, jeans))
            }

        val ranked =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(tee, jacket, jeans), entries = manyLogged, tempC = 24.0),
            )

        assertTrue(ranked.isNotEmpty())
        assertNull(ranked.first().loggedEntry)
        assertEquals(
            setOf(1L, 3L),
            ranked
                .first()
                .pieces
                .map { it.id }
                .toSet(),
        )
    }

    @Test
    fun `score-driven laundry replacement picks the replacement maximising predicted score`() {
        // Custom prior predicts feeling too warm at all warmth levels so idealWarmth hits MIN_IDEAL_WARMTH,
        // making linen tee (warmth 0.06) beat wool tee (warmth 0.30).
        val dirtyCottonTee = SurveyHistoryFixtures.piece(1, teeType.id, Material.COTTON, laundryUntil = now + 10_000)
        val woolTee = SurveyHistoryFixtures.piece(2, teeType.id, Material.WOOL)
        val linenTee = SurveyHistoryFixtures.piece(3, teeType.id, Material.LINEN)
        val jeans = SurveyHistoryFixtures.piece(4, jeansType.id, Material.COTTON)
        val logged = OutfitEntryWithPieces(entry(1, tempC = 15.0, score = 5), listOf(dirtyCottonTee, jeans))
        val scaler = FeatureScaler(15.0, 5.0, 0.2, 0.1, 0.36, 0.2, 0.0, 1.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.5, 0.56, 0.2)
        val customPrior =
            ComfortPrior(
                scaler = scaler,
                ratingWeights = DoubleArray(FeatureExtractor.CORE_FEATURE_COUNT) { idx -> if (idx == 0) 3.0 else 0.0 },
                thermalWeights = DoubleArray(FeatureExtractor.CORE_FEATURE_COUNT) { idx -> if (idx == 0) 2.0 else 0.0 },
            )

        val ranked =
            RecommendationEngine.recommendOutfits(
                input(
                    pieces = listOf(dirtyCottonTee, woolTee, linenTee, jeans),
                    entries = listOf(logged),
                    tempC = 15.0,
                ),
                prior = customPrior,
            )

        val loggedCandidate = assertNotNull(ranked.firstOrNull { it.loggedEntry?.entry?.id == 1L })
        assertTrue(loggedCandidate.pieces.any { it.id == 3L })
        assertFalse(loggedCandidate.pieces.any { it.id == 2L })
    }

    @Test
    fun `laundry replacement reserves all clean garments regardless of piece order`() {
        val dirtyShirt = SurveyHistoryFixtures.piece(1, teeType.id, Material.COTTON, laundryUntil = now + 10_000)
        val cleanJumper = SurveyHistoryFixtures.piece(2, sweaterType.id, Material.WOOL)
        val cleanShirt = SurveyHistoryFixtures.piece(3, teeType.id, Material.LINEN)
        val jeans = SurveyHistoryFixtures.piece(4, jeansType.id, Material.COTTON)
        val wardrobe = listOf(dirtyShirt, cleanJumper, cleanShirt, jeans)

        val orderings =
            listOf(
                listOf(dirtyShirt, cleanJumper, jeans),
                listOf(cleanJumper, dirtyShirt, jeans),
            )

        for ((index, orderedPieces) in orderings.withIndex()) {
            val logged = OutfitEntryWithPieces(entry(index + 1L, tempC = 12.0, score = 5), orderedPieces)
            val context =
                RecommendationEngine.prepareContext(
                    input(
                        pieces = wardrobe,
                        entries = listOf(logged),
                        tempC = 12.0,
                    ),
                )
            val generated = RecommendationEngine.generateCandidates(context, augmentWithDefaults = false)
            val loggedCandidate = generated.first { it.loggedEntry?.entry?.id == index + 1L }
            assertEquals(setOf(cleanShirt.id, cleanJumper.id, jeans.id), loggedCandidate.pieces.map { it.id }.toSet())
        }
    }

    @Test
    fun `narrow wardrobes never yield zero outfits due to hard temperature cut-offs`() {
        fun extendedInput(
            pieces: List<ClothingPiece>,
            tempC: Double,
        ) = SurveyHistoryFixtures.input(pieces = pieces, tempC = tempC, nowEpochMs = now)

        val tee = SurveyHistoryFixtures.piece(1, teeType.id, Material.COTTON)
        val jeans = SurveyHistoryFixtures.piece(2, jeansType.id, Material.COTTON)
        val sweater = SurveyHistoryFixtures.piece(3, sweaterType.id, Material.WOOL)
        val coat = SurveyHistoryFixtures.piece(4, SurveyHistoryFixtures.coatType.id, Material.WOOL)

        fun generate(
            pieces: List<ClothingPiece>,
            tempC: Double,
        ) = RecommendationEngine.generateCandidates(
            RecommendationEngine.prepareContext(extendedInput(pieces, tempC)),
            augmentWithDefaults = false,
        )

        // T-shirt-only upper wardrobe still produces complete outfits at 5C and 12C.
        for (coldTemp in listOf(5.0, 12.0)) {
            val result = generate(listOf(tee, jeans), coldTemp)
            assertTrue(result.isNotEmpty())
            assertTrue(result.first().pieces.any { it.id == tee.id })
        }

        // T-shirts remain eligible as base layers under sweaters and coats below 18C.
        val layered = generate(listOf(tee, sweater, coat, jeans), 5.0)
        assertTrue(layered.any { c -> c.pieces.map { it.id }.toSet() == setOf(tee.id, sweater.id, coat.id, jeans.id) })

        // Narrow lower wardrobes (leggings-only, joggers-only, shorts-only) still produce complete outfits at 20-22C.
        val leggings = SurveyHistoryFixtures.piece(10, SurveyHistoryFixtures.leggingsType.id, Material.COTTON)
        val joggers = SurveyHistoryFixtures.piece(11, SurveyHistoryFixtures.joggersType.id, Material.COTTON)
        val shorts = SurveyHistoryFixtures.piece(12, shortsType.id, Material.COTTON)
        for ((lower, tempC) in listOf(leggings to 22.0, joggers to 22.0, shorts to 20.0)) {
            val result = generate(listOf(tee, lower), tempC)
            assertTrue(result.isNotEmpty())
            assertTrue(result.first().pieces.any { it.id == lower.id })
        }

        // Hoodie-, sweater-, or jacket-only upper wardrobes still produce complete outfits at 21C.
        val hoodie = SurveyHistoryFixtures.piece(20, SurveyHistoryFixtures.hoodieType.id, Material.COTTON)
        val jacket = SurveyHistoryFixtures.piece(21, jacketType.id, Material.POLYESTER)
        for (upper in listOf(hoodie, sweater, jacket)) {
            val result = generate(listOf(upper, jeans), 21.0)
            assertTrue(result.isNotEmpty())
            assertTrue(result.first().pieces.any { it.id == upper.id })
        }
    }

    @Test
    fun `thermal accessories pair in cold weather beat non-thermal accessories and improve cold-day comfort`() {
        val extendedTypeById = SurveyHistoryFixtures.allTypeById
        val sweater = SurveyHistoryFixtures.piece(1, sweaterType.id, Material.WOOL)
        val jeans = SurveyHistoryFixtures.piece(2, jeansType.id, Material.COTTON)
        val scarf = SurveyHistoryFixtures.piece(5, scarfType.id, Material.WOOL)
        val gloves = SurveyHistoryFixtures.piece(6, SurveyHistoryFixtures.glovesType.id, Material.WOOL)
        val belt = SurveyHistoryFixtures.piece(7, SurveyHistoryFixtures.beltType.id, Material.LEATHER)
        val sunglasses = SurveyHistoryFixtures.piece(8, SurveyHistoryFixtures.sunglassesType.id, Material.UNKNOWN)
        val wardrobe = listOf(sweater, jeans, scarf, gloves, belt, sunglasses)

        val coldContext = RecommendationEngine.prepareContext(SurveyHistoryFixtures.input(wardrobe, tempC = 4.0, nowEpochMs = now))
        val coldCandidates = RecommendationEngine.generateCandidates(coldContext, augmentWithDefaults = false)
        assertTrue(coldCandidates.any { c -> c.pieces.any { it.id == scarf.id } && c.pieces.any { it.id == gloves.id } })
        assertFalse(coldCandidates.any { c -> c.pieces.any { it.id == belt.id || it.id == sunglasses.id } })

        val bareBody = listOf(sweater, jeans)
        val withWarmAccessories = listOf(sweater, jeans, scarf, gloves)
        val bareRaw = FeatureExtractor.extractRaw(4.0, isRainy = false, bareBody, extendedTypeById)
        val accRaw = FeatureExtractor.extractRaw(4.0, isRainy = false, withWarmAccessories, extendedTypeById)
        assertTrue(accRaw.warmthAccessories > bareRaw.warmthAccessories)
        val barePred = coldContext.model.predictForTest(4.0, isRainy = false, bareBody, extendedTypeById)
        val accPred = coldContext.model.predictForTest(4.0, isRainy = false, withWarmAccessories, extendedTypeById)
        assertTrue(accPred.combinedScore > barePred.combinedScore)
    }

    @Test
    fun `footwear warmth is tracked separately and has only a small effect on thermal sensation`() {
        val extendedTypeById = SurveyHistoryFixtures.allTypeById
        val sweater = SurveyHistoryFixtures.piece(1, sweaterType.id, Material.COTTON)
        val jeans = SurveyHistoryFixtures.piece(2, jeansType.id, Material.COTTON)
        val sneakers = SurveyHistoryFixtures.piece(3, sneakerType.id, Material.COTTON)
        val boots = SurveyHistoryFixtures.piece(4, SurveyHistoryFixtures.bootsType.id, Material.LEATHER)

        val bareRaw = FeatureExtractor.extractRaw(12.0, isRainy = false, listOf(sweater, jeans), extendedTypeById)
        val bootsRaw = FeatureExtractor.extractRaw(12.0, isRainy = false, listOf(sweater, jeans, boots), extendedTypeById)
        val expectedBootsWarmth = WarmthEncoding.warmth(boots, SurveyHistoryFixtures.bootsType)
        assertEquals(expectedBootsWarmth, bootsRaw.warmthFeet - bareRaw.warmthFeet, 1e-9)
        assertEquals(0.0, bootsRaw.warmthHead - bareRaw.warmthHead, 1e-9)
        assertEquals(0.0, bootsRaw.warmthAccessories - bareRaw.warmthAccessories, 1e-9)

        val model = FittedComfortModel.fromPrior(DefaultComfortPrior.prior)
        val withSneakers = model.predictForTest(12.0, isRainy = false, listOf(sweater, jeans, sneakers), extendedTypeById)
        val withBoots = model.predictForTest(12.0, isRainy = false, listOf(sweater, jeans, boots), extendedTypeById)
        val sensationDelta = abs(withBoots.thermalSensation - withSneakers.thermalSensation)
        assertTrue(sensationDelta > 0.0 && sensationDelta < 0.15, "Expected small footwear sensation delta, got $sensationDelta")
    }

    @Test
    fun `constructed candidate cap preserves body diversity ahead of optional-zone combinations`() {
        val extendedTypeById = SurveyHistoryFixtures.allTypeById
        val wardrobe =
            listOf(
                SurveyHistoryFixtures.piece(1, teeType.id, Material.COTTON),
                SurveyHistoryFixtures.piece(2, teeType.id, Material.WOOL),
                SurveyHistoryFixtures.piece(3, sweaterType.id, Material.COTTON),
                SurveyHistoryFixtures.piece(4, sweaterType.id, Material.WOOL),
                SurveyHistoryFixtures.piece(5, jacketType.id, Material.POLYESTER),
                SurveyHistoryFixtures.piece(6, jacketType.id, Material.WOOL),
                SurveyHistoryFixtures.piece(7, jeansType.id, Material.COTTON),
                SurveyHistoryFixtures.piece(8, jeansType.id, Material.WOOL),
                SurveyHistoryFixtures.piece(9, beanieType.id, Material.WOOL),
                SurveyHistoryFixtures.piece(10, beanieType.id, Material.COTTON),
                SurveyHistoryFixtures.piece(11, SurveyHistoryFixtures.bootsType.id, Material.LEATHER),
                SurveyHistoryFixtures.piece(12, SurveyHistoryFixtures.bootsType.id, Material.POLYESTER),
                SurveyHistoryFixtures.piece(13, scarfType.id, Material.WOOL),
                SurveyHistoryFixtures.piece(14, SurveyHistoryFixtures.glovesType.id, Material.WOOL),
            )
        val context = RecommendationEngine.prepareContext(SurveyHistoryFixtures.input(wardrobe, tempC = 3.0, nowEpochMs = now))
        val candidates = RecommendationEngine.generateCandidates(context, augmentWithDefaults = false)
        val distinctCores = candidates.mapNotNull { SlateSelector.coreBodyKey(it, extendedTypeById) }.toSet()
        assertTrue(distinctCores.size > 2, "Expected > 2 distinct core-body sets, got ${distinctCores.size}")
    }
}
