package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.model.ComfortModel
import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.model.FittedComfortModel
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GarmentResidualsTest {
    private val teeType = SurveyHistoryFixtures.teeType
    private val hoodieType = SurveyHistoryFixtures.hoodieType
    private val sweaterType = SurveyHistoryFixtures.sweaterType
    private val jacketType = SurveyHistoryFixtures.jacketType
    private val jeansType = SurveyHistoryFixtures.jeansType
    private val types = listOf(teeType, hoodieType, sweaterType, jacketType, jeansType)
    private val typeById = types.associateBy { it.id }

    @Test
    fun `cbf type and material preferences and warmth transfer to brand-new unseen garments on day 0`() {
        val oldCottonHoodie1 = SurveyHistoryFixtures.piece(1L, hoodieType.id, Material.COTTON)
        val oldCottonHoodie2 = SurveyHistoryFixtures.piece(2L, hoodieType.id, Material.COTTON)
        val oldWoolSweater1 = SurveyHistoryFixtures.piece(3L, sweaterType.id, Material.WOOL)
        val oldWoolSweater2 = SurveyHistoryFixtures.piece(4L, sweaterType.id, Material.WOOL)
        val jeans = SurveyHistoryFixtures.piece(5L, jeansType.id, Material.POLYESTER)

        // User consistently loves cotton hoodies (5, PERFECT) and finds wool sweaters itchy/too warm (2, TOO_WARM).
        val entries = mutableListOf<OutfitEntryWithPieces>()
        repeat(4) { idx ->
            val hoodie = if (idx % 2 == 0) oldCottonHoodie1 else oldCottonHoodie2
            val sweater = if (idx % 2 == 0) oldWoolSweater1 else oldWoolSweater2
            entries += SurveyHistoryFixtures.surveyedEntry(idx + 1L, idx * 2, 13.0, listOf(hoodie, jeans), 5, WarmthVerdict.PERFECT)
            entries += SurveyHistoryFixtures.surveyedEntry(50L + idx, idx * 2 + 1, 13.0, listOf(sweater, jeans), 2, WarmthVerdict.TOO_WARM)
        }

        val model = ComfortModel.fit(entries, typeById)
        assertTrue(hoodieType.id in model.activeTypeIds)
        assertTrue(sweaterType.id in model.activeTypeIds)
        assertTrue(Material.COTTON in model.activeMaterials)
        assertTrue(Material.WOOL in model.activeMaterials)

        // Brand-new garments never seen in the journal must inherit the learned CBF rating and warmth priors.
        val brandNewCottonHoodie = SurveyHistoryFixtures.piece(900L, hoodieType.id, Material.COTTON)
        val brandNewWoolSweater = SurveyHistoryFixtures.piece(901L, sweaterType.id, Material.WOOL)
        assertFalse(brandNewCottonHoodie.id in model.featureIndex.pieceSlotById)
        assertFalse(brandNewWoolSweater.id in model.featureIndex.pieceSlotById)

        val newHoodiePred = model.predictForTest(13.0, isRainy = false, listOf(brandNewCottonHoodie, jeans), typeById)
        val newSweaterPred = model.predictForTest(13.0, isRainy = false, listOf(brandNewWoolSweater, jeans), typeById)

        assertTrue(
            newHoodiePred.predictedRating > newSweaterPred.predictedRating,
            "Brand-new cotton hoodie (${newHoodiePred.predictedRating}) should outrate " +
                "brand-new wool sweater (${newSweaterPred.predictedRating})",
        )
        assertTrue(
            newSweaterPred.thermalSensation > newHoodiePred.thermalSensation,
            "Brand-new wool sweater (${newSweaterPred.thermalSensation}) should predict warmer " +
                "than hoodie (${newHoodiePred.thermalSensation})",
        )
        assertTrue(model.pieceAffinity(brandNewCottonHoodie) > model.pieceAffinity(brandNewWoolSweater))
    }

    @Test
    fun `same-type garments separate cleanly after repeated wearings on top of cbf priors`() {
        // Two jackets with identical type & material (so identical prior warmth & CBF priors),
        // but one is a warm winter parka and the other is a light rain shell.
        val warmParka = SurveyHistoryFixtures.piece(10L, jacketType.id, Material.POLYESTER)
        val lightShell = SurveyHistoryFixtures.piece(11L, jacketType.id, Material.POLYESTER)
        val jeans = SurveyHistoryFixtures.piece(12L, jeansType.id, Material.COTTON)

        val entries = mutableListOf<OutfitEntryWithPieces>()
        repeat(5) { idx ->
            entries += SurveyHistoryFixtures.surveyedEntry(idx + 1L, idx * 2, 10.0, listOf(warmParka, jeans), 5, WarmthVerdict.TOO_WARM)
            entries +=
                SurveyHistoryFixtures.surveyedEntry(100L + idx, idx * 2 + 1, 10.0, listOf(lightShell, jeans), 2, WarmthVerdict.TOO_COLD)
        }

        val model = ComfortModel.fit(entries, typeById)
        val parkaCol = model.featureIndex.pieceSlotById.getValue(warmParka.id)
        val shellCol = model.featureIndex.pieceSlotById.getValue(lightShell.id)

        assertTrue(
            model.thermalWeights[parkaCol] > model.thermalWeights[shellCol],
            "Expected parka thermal weight (${model.thermalWeights[parkaCol]}) > shell (${model.thermalWeights[shellCol]})",
        )
        assertTrue(
            model.ratingWeights[parkaCol] > model.ratingWeights[shellCol],
            "Expected parka rating weight (${model.ratingWeights[parkaCol]}) > shell (${model.ratingWeights[shellCol]})",
        )

        val parkaPred = model.predictForTest(10.0, isRainy = false, listOf(warmParka, jeans), typeById)
        val shellPred = model.predictForTest(10.0, isRainy = false, listOf(lightShell, jeans), typeById)
        assertTrue(parkaPred.thermalSensation > shellPred.thermalSensation)
        assertTrue(parkaPred.predictedRating > shellPred.predictedRating)
        assertTrue(model.pieceAffinity(warmParka) > model.pieceAffinity(lightShell))
        assertTrue(
            model.effectiveWarmth(warmParka, jacketType) > model.effectiveWarmth(lightShell, jacketType),
            "Expected effectiveWarmth(warmParka)=${model.effectiveWarmth(warmParka, jacketType)} > " +
                "effectiveWarmth(lightShell)=${model.effectiveWarmth(lightShell, jacketType)}",
        )
        assertTrue(
            WarmthEncoding.zoneWarmth(listOf(warmParka), typeById, CoverageZone.UPPER, model) >
                WarmthEncoding.zoneWarmth(listOf(lightShell), typeById, CoverageZone.UPPER, model),
        )
    }

    @Test
    fun `cbf thermal residual transfers to unseen garments via type and material effectiveWarmth`() {
        val warmType = TestClothingTypes.entry("Jackets").copy(id = 40L, name = "Down Jackets", warmth = 0.80)
        val coolType = TestClothingTypes.entry("Jackets").copy(id = 41L, name = "Wind Shells", warmth = 0.80)
        val localTypes = mapOf(warmType.id to warmType, coolType.id to coolType, jeansType.id to jeansType)

        val loggedWarm1 = SurveyHistoryFixtures.piece(401L, warmType.id, Material.POLYESTER)
        val loggedWarm2 = SurveyHistoryFixtures.piece(402L, warmType.id, Material.POLYESTER)
        val loggedCool1 = SurveyHistoryFixtures.piece(403L, coolType.id, Material.POLYESTER)
        val loggedCool2 = SurveyHistoryFixtures.piece(404L, coolType.id, Material.POLYESTER)
        val jeans = SurveyHistoryFixtures.piece(405L, jeansType.id, Material.COTTON)

        val entries = mutableListOf<OutfitEntryWithPieces>()
        repeat(4) { idx ->
            val warm = if (idx % 2 == 0) loggedWarm1 else loggedWarm2
            val cool = if (idx % 2 == 0) loggedCool1 else loggedCool2
            entries += SurveyHistoryFixtures.surveyedEntry(idx + 1L, idx * 2, 10.0, listOf(warm, jeans), 3, WarmthVerdict.TOO_WARM)
            entries += SurveyHistoryFixtures.surveyedEntry(50L + idx, idx * 2 + 1, 10.0, listOf(cool, jeans), 3, WarmthVerdict.TOO_COLD)
        }

        val model = ComfortModel.fit(entries, localTypes)
        val unseenWarm = SurveyHistoryFixtures.piece(950L, warmType.id, Material.POLYESTER)
        val unseenCool = SurveyHistoryFixtures.piece(951L, coolType.id, Material.POLYESTER)
        assertFalse(unseenWarm.id in model.featureIndex.pieceSlotById)
        assertFalse(unseenCool.id in model.featureIndex.pieceSlotById)

        val staticWarmth = WarmthEncoding.warmth(unseenWarm, warmType)
        assertEquals(staticWarmth, WarmthEncoding.warmth(unseenCool, coolType), 1e-12)
        assertTrue(model.effectiveWarmth(unseenWarm, warmType) > staticWarmth)
        assertTrue(model.effectiveWarmth(unseenCool, coolType) < staticWarmth)
        assertTrue(model.effectiveWarmth(unseenWarm, warmType) > model.effectiveWarmth(unseenCool, coolType))
    }

    @Test
    fun `non-thermal accessories stay zero and extreme verdicts stay within effectiveWarmth clamping bounds`() {
        val beltType = SurveyHistoryFixtures.beltType
        val sunglassesType = SurveyHistoryFixtures.sunglassesType
        val localTypes =
            mapOf(
                jacketType.id to jacketType,
                jeansType.id to jeansType,
                beltType.id to beltType,
                sunglassesType.id to sunglassesType,
            )
        val hotJacket = SurveyHistoryFixtures.piece(501L, jacketType.id, Material.POLYESTER)
        val coldJacket = SurveyHistoryFixtures.piece(502L, jacketType.id, Material.POLYESTER)
        val belt = SurveyHistoryFixtures.piece(503L, beltType.id, Material.LEATHER)
        val sunglasses = SurveyHistoryFixtures.piece(504L, sunglassesType.id, Material.UNKNOWN)
        val jeans = SurveyHistoryFixtures.piece(505L, jeansType.id, Material.COTTON)

        val entries = mutableListOf<OutfitEntryWithPieces>()
        repeat(20) { idx ->
            entries +=
                SurveyHistoryFixtures.surveyedEntry(
                    idx + 1L,
                    idx * 2,
                    -5.0,
                    listOf(hotJacket, belt, sunglasses, jeans),
                    1,
                    WarmthVerdict.TOO_WARM,
                )
            entries +=
                SurveyHistoryFixtures.surveyedEntry(
                    100L + idx,
                    idx * 2 + 1,
                    25.0,
                    listOf(coldJacket, jeans),
                    1,
                    WarmthVerdict.TOO_COLD,
                )
        }

        val model = ComfortModel.fit(entries, localTypes)
        assertEquals(0.0, model.effectiveWarmth(belt, beltType), 1e-12)
        assertEquals(0.0, model.effectiveWarmth(sunglasses, sunglassesType), 1e-12)
        assertEquals(0.0, model.effectiveWarmth(hotJacket, null), 1e-12)

        val minBound = FittedComfortModel.MIN_WARMTH_SCALE * jacketType.warmth
        val maxBound = FittedComfortModel.MAX_WARMTH_SCALE * jacketType.warmth
        val hotEffective = model.effectiveWarmth(hotJacket, jacketType)
        val coldEffective = model.effectiveWarmth(coldJacket, jacketType)
        assertTrue(hotEffective in minBound..maxBound, "hotEffective=$hotEffective outside [$minBound, $maxBound]")
        assertTrue(coldEffective in minBound..maxBound, "coldEffective=$coldEffective outside [$minBound, $maxBound]")
        assertTrue(hotEffective > coldEffective)

        // Zero observations and virtual default pieces preserve static WarmthEncoding.warmth exactly.
        val zeroModel = FittedComfortModel.fromPrior()
        val linenTee = SurveyHistoryFixtures.piece(510L, teeType.id, Material.LINEN)
        val virtualJacket = SurveyHistoryFixtures.piece(-5L, jacketType.id, Material.POLYESTER)
        assertEquals(WarmthEncoding.warmth(linenTee, teeType), zeroModel.effectiveWarmth(linenTee, teeType), 1e-12)
        assertEquals(WarmthEncoding.warmth(virtualJacket, jacketType), model.effectiveWarmth(virtualJacket, jacketType), 1e-12)
    }

    @Test
    fun `buildFeatures encodes type and material indicators as piece counts rather than binary flags`() {
        val cottonTee1 = SurveyHistoryFixtures.piece(601L, teeType.id, Material.COTTON)
        val cottonTee2 = SurveyHistoryFixtures.piece(602L, teeType.id, Material.COTTON)
        val cottonJeans = SurveyHistoryFixtures.piece(603L, jeansType.id, Material.COTTON)

        val entries =
            List(3) { idx ->
                SurveyHistoryFixtures.surveyedEntry(
                    idx + 1L,
                    idx,
                    16.0,
                    listOf(cottonTee1, cottonTee2, cottonJeans),
                    4,
                    WarmthVerdict.PERFECT,
                )
            }
        val model = ComfortModel.fit(entries, typeById)
        val outfit = listOf(cottonTee1, cottonTee2, cottonJeans)
        val raw = FeatureExtractor.extractRaw(16.0, isRainy = false, outfit, typeById)
        val features = FeatureExtractor.buildFeatures(raw, model.scaler, outfit, model.featureIndex)

        val teeSlot = model.featureIndex.typeSlotById.getValue(teeType.id)
        val jeansSlot = model.featureIndex.typeSlotById.getValue(jeansType.id)
        val cottonSlot = model.featureIndex.materialSlotByMaterial.getValue(Material.COTTON)
        val tee1Slot = model.featureIndex.pieceSlotById.getValue(cottonTee1.id)
        val tee2Slot = model.featureIndex.pieceSlotById.getValue(cottonTee2.id)

        assertEquals(2.0, features[teeSlot], 1e-12)
        assertEquals(1.0, features[jeansSlot], 1e-12)
        assertEquals(3.0, features[cottonSlot], 1e-12)
        assertEquals(1.0, features[tee1Slot], 1e-12)
        assertEquals(1.0, features[tee2Slot], 1e-12)
    }

    @Test
    fun `unseen and once-worn pieces inherit zero piece residual while capping active types materials and pieces`() {
        val customTypes = (1L..24L).map { id -> TestClothingTypes.entry("T-Shirts").copy(id = id, name = "Type$id") }
        val lowerType = TestClothingTypes.entry("Jeans").copy(id = 100L)
        val allTypes = customTypes + lowerType
        val allTypeById = allTypes.associateBy { it.id }

        val baseJeans = SurveyHistoryFixtures.piece(100L, lowerType.id, Material.UNKNOWN)
        val materials = Material.entries
        val repeatedPieces =
            (1L..68L).map { id ->
                SurveyHistoryFixtures.piece(
                    id,
                    customTypes[((id - 1) % customTypes.size).toInt()].id,
                    materials[(id % materials.size).toInt()],
                )
            }
        val onceWornTee = SurveyHistoryFixtures.piece(200L, customTypes[0].id, Material.COTTON)
        val unseenTee = SurveyHistoryFixtures.piece(201L, customTypes[0].id, Material.COTTON)

        val entries = mutableListOf<OutfitEntryWithPieces>()
        var nextId = 1L
        repeatedPieces.forEachIndexed { idx, upper ->
            repeat(2) { rep ->
                val temp = 15.0 + ((idx + rep) % 8)
                entries +=
                    SurveyHistoryFixtures.surveyedEntry(nextId, nextId.toInt(), temp, listOf(upper, baseJeans), 5, WarmthVerdict.PERFECT)
                nextId++
            }
        }
        entries +=
            SurveyHistoryFixtures.surveyedEntry(nextId, nextId.toInt(), 18.0, listOf(onceWornTee, baseJeans), 4, WarmthVerdict.PERFECT)

        val model = ComfortModel.fit(entries, allTypeById)
        assertEquals(FeatureExtractor.MAX_ACTIVE_TYPES, model.activeTypeIds.size)
        assertEquals(FeatureExtractor.MAX_ACTIVE_MATERIALS, model.activeMaterials.size)
        assertFalse(Material.UNKNOWN in model.activeMaterials)
        assertEquals(FeatureExtractor.MAX_ACTIVE_PIECES, model.activePieceIds.size)
        assertEquals(FeatureExtractor.MAX_TOTAL_FEATURES, model.dimension)
        assertFalse(onceWornTee.id in model.featureIndex.pieceSlotById)
        assertFalse(unseenTee.id in model.featureIndex.pieceSlotById)

        // Once-worn and unseen pieces of identical type/material produce identical predictions (0.0 piece residual).
        val unseenPred = model.predictForTest(18.0, false, listOf(unseenTee, baseJeans), allTypeById)
        val onceWornPred = model.predictForTest(18.0, false, listOf(onceWornTee, baseJeans), allTypeById)
        assertEquals(unseenPred.predictedRating, onceWornPred.predictedRating, 1e-12)
        assertEquals(unseenPred.thermalSensation, onceWornPred.thermalSensation, 1e-12)
    }

    @Test
    fun `negative virtual piece IDs are ignored in both virtual-only and mixed real-plus-virtual entries`() {
        val virtualHoodie = SurveyHistoryFixtures.piece(-1L, hoodieType.id, Material.WOOL)
        val virtualJeans = SurveyHistoryFixtures.piece(-2L, jeansType.id, Material.WOOL)
        val realTee = SurveyHistoryFixtures.piece(10L, teeType.id, Material.COTTON)
        val realJeans = SurveyHistoryFixtures.piece(11L, jeansType.id, Material.COTTON)

        val entries =
            listOf(
                SurveyHistoryFixtures.surveyedEntry(1L, 0, 18.0, listOf(virtualHoodie, virtualJeans), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(2L, 1, 18.0, listOf(virtualHoodie, virtualJeans), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(3L, 2, 18.0, listOf(realTee, virtualHoodie), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(4L, 3, 18.0, listOf(realTee, realJeans, virtualHoodie), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(5L, 4, 18.0, listOf(realTee, realJeans), 5, WarmthVerdict.PERFECT),
            )

        assertEquals(listOf(10L, 11L), FeatureExtractor.selectActivePieceIds(entries))
        assertEquals(listOf(teeType.id, jeansType.id), FeatureExtractor.selectActiveTypeIds(entries))
        assertEquals(listOf(Material.COTTON), FeatureExtractor.selectActiveMaterials(entries))

        val mixedModel = ComfortModel.fit(entries, typeById)
        // Virtual-only entries (1, 2) are excluded; mixed entries (3, 4) and real entry (5) train on real pieces only.
        assertEquals(3, mixedModel.observationCount)
        assertTrue(mixedModel.activePieceIds.all { it >= 0L })
        assertFalse(-1L in mixedModel.featureIndex.pieceSlotById)
        assertFalse(hoodieType.id in mixedModel.activeTypeIds)
        assertFalse(Material.WOOL in mixedModel.activeMaterials)

        // Stripping the virtual piece from mixed entries yields identical fitted weights.
        val realOnlyEntries =
            listOf(
                SurveyHistoryFixtures.surveyedEntry(3L, 2, 18.0, listOf(realTee), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(4L, 3, 18.0, listOf(realTee, realJeans), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(5L, 4, 18.0, listOf(realTee, realJeans), 5, WarmthVerdict.PERFECT),
            )
        val realOnlyModel = ComfortModel.fit(realOnlyEntries, typeById)
        for (i in mixedModel.ratingWeights.indices) {
            assertEquals(realOnlyModel.ratingWeights[i], mixedModel.ratingWeights[i], 1e-12)
            assertEquals(realOnlyModel.thermalWeights[i], mixedModel.thermalWeights[i], 1e-12)
        }
    }

    @Test
    fun `maximum feature dimension end-to-end fit and 120-candidate ranking stays under CI regression threshold`() {
        val latency = EvaluationHarness.benchmarkMaxDimensionLatency()
        assertEquals(FeatureExtractor.MAX_TOTAL_FEATURES, latency.dimension)
        assertTrue(
            latency.combinedP95Ms < 500.0,
            "d=${latency.dimension} combined fit+rank p95=${latency.combinedP95Ms}ms " +
                "(train=${latency.trainP95Ms}ms, rank=${latency.rankingP95Ms}ms)",
        )
    }
}
