package nl.petrichor.app.data.recommendation

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingSupertype
import nl.petrichor.app.data.wardrobe.ClothingType
import nl.petrichor.app.data.wardrobe.Material
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GarmentResidualsTest {
    private val baseDate = LocalDate(2026, 5, 1)
    private val teeType = ClothingType(id = 1L, name = "T-Shirts", supertype = ClothingSupertype.UPPER_BODY)
    private val jacketType = ClothingType(id = 4L, name = "Jackets", supertype = ClothingSupertype.UPPER_BODY)
    private val jeansType = ClothingType(id = 5L, name = "Jeans", supertype = ClothingSupertype.LOWER_BODY)
    private val types = listOf(teeType, jacketType, jeansType)
    private val typeById = types.associateBy { it.id }

    private fun piece(
        id: Long,
        typeId: Long,
        material: Material = Material.COTTON,
    ) = ClothingPiece(
        id = id,
        name = "piece-$id",
        typeId = typeId,
        material = material,
        notes = null,
        imagePath = "",
        thumbnailPath = "",
    )

    @Suppress("LongParameterList") // concise observation builder for garment adjustment tests
    private fun observation(
        id: Long,
        dayOffset: Int,
        tempC: Double,
        pieces: List<ClothingPiece>,
        score: Int,
        verdict: WarmthVerdict,
        isRainy: Boolean = false,
    ): OutfitEntryWithPieces {
        val ts = 1_785_000_000_000L + dayOffset * 86_400_000L
        return OutfitEntryWithPieces(
            entry =
                OutfitEntry(
                    id = id,
                    wornOnDate = baseDate.plus(DatePeriod(days = dayOffset)),
                    photoPath = null,
                    notes = null,
                    temperatureC = tempC,
                    feelsLikeC = tempC,
                    minTempC = tempC - 2.0,
                    maxTempC = tempC + 2.0,
                    weatherDescription = if (isRainy) "Rain" else "Clear",
                    weatherIcon = if (isRainy) "10d" else "01d",
                    isRainy = isRainy,
                    surveyFeelingScore = score,
                    surveyWarmthVerdict = verdict,
                    surveyedAtEpochMs = ts,
                    createdAtEpochMs = ts,
                ),
            pieces = pieces,
        )
    }

    @Test
    fun `same-type garments separate cleanly after repeated wearings`() {
        // Two jackets with identical type & material (so identical prior warmth), but one is a
        // warm winter parka and the other is a light rain shell.
        val warmParka = piece(10L, jacketType.id, Material.POLYESTER)
        val lightShell = piece(11L, jacketType.id, Material.POLYESTER)
        val jeans = piece(12L, jeansType.id, Material.COTTON)

        val entries = mutableListOf<OutfitEntryWithPieces>()
        repeat(5) { idx ->
            entries += observation(idx + 1L, idx * 2, 10.0, listOf(warmParka, jeans), score = 5, verdict = WarmthVerdict.TOO_WARM)
            entries += observation(100L + idx, idx * 2 + 1, 10.0, listOf(lightShell, jeans), score = 2, verdict = WarmthVerdict.TOO_COLD)
        }

        val model = assertNotNull(DecodedModel.decode(ComfortModelTrainer.train(TrainingSnapshot(entries, types, 1L, 1L))))
        val parkaCol = FeatureExtractor.CORE_FEATURE_COUNT + model.activePieceIndexById.getValue(warmParka.id)
        val shellCol = FeatureExtractor.CORE_FEATURE_COUNT + model.activePieceIndexById.getValue(lightShell.id)

        assertTrue(
            model.thermalWeights[parkaCol] > model.thermalWeights[shellCol],
            "Expected parka thermal weight (${model.thermalWeights[parkaCol]}) > shell (${model.thermalWeights[shellCol]})",
        )
        assertTrue(
            model.ratingWeights[parkaCol] > model.ratingWeights[shellCol],
            "Expected parka rating weight (${model.ratingWeights[parkaCol]}) > shell (${model.ratingWeights[shellCol]})",
        )

        val parkaPred = ComfortModel.predict(model, 10.0, isRainy = false, listOf(warmParka, jeans), typeById)
        val shellPred = ComfortModel.predict(model, 10.0, isRainy = false, listOf(lightShell, jeans), typeById)
        assertTrue(parkaPred.thermalSensation > shellPred.thermalSensation)
        assertTrue(parkaPred.predictedRating > shellPred.predictedRating)
    }

    @Test
    fun `unseen and once-worn pieces inherit zero adjustment while capping active pieces at 24`() {
        val baseJeans = piece(100L, jeansType.id, Material.COTTON)
        val repeatedTees = (1L..28L).map { id -> piece(id, teeType.id, Material.COTTON) }
        val onceWornTee = piece(200L, teeType.id, Material.COTTON)
        val unseenTee = piece(201L, teeType.id, Material.COTTON)

        val entries = mutableListOf<OutfitEntryWithPieces>()
        var nextId = 1L
        repeatedTees.forEachIndexed { idx, tee ->
            repeat(2) { rep ->
                val temp = 15.0 + ((idx + rep) % 8)
                entries += observation(nextId, nextId.toInt(), temp, listOf(tee, baseJeans), 5, WarmthVerdict.PERFECT)
                nextId++
            }
        }
        entries += observation(nextId, nextId.toInt(), 18.0, listOf(onceWornTee, baseJeans), 4, WarmthVerdict.PERFECT)

        val model = assertNotNull(DecodedModel.decode(ComfortModelTrainer.train(TrainingSnapshot(entries, types, 1L, 1L))))
        assertEquals(FeatureExtractor.MAX_ACTIVE_PIECES, model.activePieceIds.size)
        assertEquals(FeatureExtractor.MAX_TOTAL_FEATURES, model.dimension)
        assertFalse(onceWornTee.id in model.activePieceIndexById)
        assertFalse(unseenTee.id in model.activePieceIndexById)

        // Once-worn and unseen pieces of identical type/material produce identical predictions (0.0 garment adjustment).
        val unseenPred = ComfortModel.predict(model, 18.0, false, listOf(unseenTee, baseJeans), typeById)
        val onceWornPred = ComfortModel.predict(model, 18.0, false, listOf(onceWornTee, baseJeans), typeById)
        assertEquals(unseenPred.predictedRating, onceWornPred.predictedRating, 1e-12)
        assertEquals(unseenPred.thermalSensation, onceWornPred.thermalSensation, 1e-12)

        val unseenRaw = FeatureExtractor.extractRaw(18.0, false, listOf(unseenTee, baseJeans), typeById)
        val unseenFeatures =
            FeatureExtractor.buildFeatures(unseenRaw, model.scaler, listOf(unseenTee, baseJeans), model.activePieceIndexById)
        val baseJeansSlot = FeatureExtractor.CORE_FEATURE_COUNT + model.activePieceIndexById.getValue(baseJeans.id)
        for (slot in FeatureExtractor.CORE_FEATURE_COUNT until model.dimension) {
            if (slot != baseJeansSlot) {
                assertEquals(0.0, unseenFeatures[slot])
            }
        }
    }

    @Test
    fun `negative virtual piece IDs are ignored by selectActivePieceIds and training`() {
        val virtualTee = piece(-1L, teeType.id, Material.COTTON)
        val virtualJeans = piece(-2L, jeansType.id, Material.COTTON)
        val realTee = piece(10L, teeType.id, Material.COTTON)
        val realJeans = piece(11L, jeansType.id, Material.COTTON)

        val entries =
            listOf(
                observation(1L, 0, 18.0, listOf(virtualTee, virtualJeans), 5, WarmthVerdict.PERFECT),
                observation(2L, 1, 18.0, listOf(virtualTee, virtualJeans), 5, WarmthVerdict.PERFECT),
                observation(3L, 2, 18.0, listOf(realTee, realJeans), 5, WarmthVerdict.PERFECT),
                observation(4L, 3, 18.0, listOf(realTee, realJeans), 5, WarmthVerdict.PERFECT),
            )

        val activeIds = FeatureExtractor.selectActivePieceIds(entries)
        assertEquals(listOf(10L, 11L), activeIds)

        val model = assertNotNull(DecodedModel.decode(ComfortModelTrainer.train(TrainingSnapshot(entries, types, 1L, 1L))))
        assertTrue(model.activePieceIds.all { it >= 0L })
        assertFalse(-1L in model.activePieceIndexById)
        assertFalse(-2L in model.activePieceIndexById)
    }

    @Test
    fun `maximum feature dimension training and ranking latency stays within 16ms frame budget`() {
        val latency = EvaluationHarness.benchmarkMaxDimensionLatency()
        assertTrue(latency.trainP95Ms < 16.0, "d=${FeatureExtractor.MAX_TOTAL_FEATURES} train p95=${latency.trainP95Ms}ms")
        assertTrue(latency.rankingP95Ms < 16.0, "d=${FeatureExtractor.MAX_TOTAL_FEATURES} ranking p95=${latency.rankingP95Ms}ms")
    }
}
