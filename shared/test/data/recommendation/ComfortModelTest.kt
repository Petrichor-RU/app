package nl.petrichor.app.data.recommendation

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.Material
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ComfortModelTest {
    private val wardrobe = SurveyHistoryFixtures.standardWardrobe()
    private val types = SurveyHistoryFixtures.types
    private val typeById = types.associateBy { it.id }

    private val tee = wardrobe[0]
    private val shirt = wardrobe[1]
    private val sweater = wardrobe[2]
    private val jacket = wardrobe[3]
    private val jeans = wardrobe[4]
    private val shorts = wardrobe[5]

    @Test
    fun `zero observations match ComfortPrior exactly`() {
        val prior = DefaultComfortPrior.prior
        val decodedPrior = DecodedModel.fromPrior(prior)
        assertEquals(0, decodedPrior.observationCount)
        assertTrue(decodedPrior.ratingWeights.contentEquals(prior.ratingWeights))
        assertTrue(decodedPrior.thermalWeights.contentEquals(prior.thermalWeights))

        val lambda = ComfortModelTrainer.regularisationVector(FeatureExtractor.CORE_FEATURE_COUNT)
        val solved =
            ComfortModelTrainer.solvePriorCentredRidge(
                featureRows = emptyList(),
                targets = DoubleArray(0),
                sampleWeights = DoubleArray(0),
                priorWeights = prior.ratingWeights,
                lambda = lambda,
            )
        assertTrue(solved.contentEquals(prior.ratingWeights))

        // Training on an empty history returns null so the coordinator can clear stale ModelState.
        val emptyState = ComfortModelTrainer.train(TrainingSnapshot(emptyList(), types, dataRevision = 1L, trainedAtEpochMs = 1L))
        assertNull(emptyState)
    }

    @Test
    fun `weather reversal favours warm outfit at 4C and light outfit at 26C`() {
        val history = SurveyHistoryFixtures.buildRichHistory(wardrobe)
        val state = ComfortModelTrainer.train(TrainingSnapshot(history, types, dataRevision = 1L, trainedAtEpochMs = 100L))
        val model = assertNotNull(DecodedModel.decode(state))

        val winterOutfit = listOf(jacket, sweater, jeans)
        val summerOutfit = listOf(tee, shorts)

        val winterAt4 = ComfortModel.predict(model, 4.0, isRainy = false, winterOutfit, typeById)
        val summerAt4 = ComfortModel.predict(model, 4.0, isRainy = false, summerOutfit, typeById)
        assertTrue(
            winterAt4.combinedScore > summerAt4.combinedScore,
            "At 4C expected winter=${winterAt4.combinedScore} > summer=${summerAt4.combinedScore}",
        )

        val winterAt26 = ComfortModel.predict(model, 26.0, isRainy = false, winterOutfit, typeById)
        val summerAt26 = ComfortModel.predict(model, 26.0, isRainy = false, summerOutfit, typeById)
        assertTrue(
            summerAt26.combinedScore > winterAt26.combinedScore,
            "At 26C expected summer=${summerAt26.combinedScore} > winter=${winterAt26.combinedScore}",
        )
    }

    @Test
    fun `single survey shifts thermal sensation directionally for TOO_COLD and TOO_WARM`() {
        val outfit = listOf(shirt, jeans)
        val priorModel = DecodedModel.fromPrior()
        val baselineSensation = ComfortModel.predict(priorModel, 15.0, isRainy = false, outfit, typeById).thermalSensation

        val coldEntry = listOf(SurveyHistoryFixtures.surveyedEntry(1L, 0, 15.0, outfit, score = 2, verdict = WarmthVerdict.TOO_COLD))
        val warmEntry = listOf(SurveyHistoryFixtures.surveyedEntry(2L, 0, 15.0, outfit, score = 2, verdict = WarmthVerdict.TOO_WARM))

        val coldModel = assertNotNull(DecodedModel.decode(ComfortModelTrainer.train(TrainingSnapshot(coldEntry, types, 1L, 1L))))
        val warmModel = assertNotNull(DecodedModel.decode(ComfortModelTrainer.train(TrainingSnapshot(warmEntry, types, 1L, 1L))))

        val coldSensation = ComfortModel.predict(coldModel, 15.0, isRainy = false, outfit, typeById).thermalSensation
        val warmSensation = ComfortModel.predict(warmModel, 15.0, isRainy = false, outfit, typeById).thermalSensation

        assertTrue(coldSensation < baselineSensation, "TOO_COLD should shift sensation lower: $coldSensation vs $baselineSensation")
        assertTrue(warmSensation > baselineSensation, "TOO_WARM should shift sensation higher: $warmSensation vs $baselineSensation")
    }

    @Test
    fun `predictions transition smoothly from n=0 through n=40 with no cliff at n=10`() {
        val dataset = SyntheticPersonas.generate(PersonaKind.COLD_SENSITIVE, seed = 11)
        val datasetTypeById = dataset.types.associateBy { it.id }
        val probeOutfit = listOf(dataset.wardrobe[3], dataset.wardrobe[6]) // woolSweater + jeans
        val scores = mutableListOf<Double>()

        scores += ComfortModel.predict(DecodedModel.fromPrior(), 12.0, isRainy = false, probeOutfit, datasetTypeById).combinedScore
        for (n in 1..dataset.entries.size) {
            val state =
                ComfortModelTrainer.train(
                    TrainingSnapshot(dataset.entries.take(n), dataset.types, dataRevision = n.toLong(), trainedAtEpochMs = n.toLong()),
                )
            val model = assertNotNull(DecodedModel.decode(state))
            scores += ComfortModel.predict(model, 12.0, isRainy = false, probeOutfit, datasetTypeById).combinedScore
        }

        // Fast initial offset adaptation at n=1 is bounded, and there is no cliff at n=10.
        val maxStepJump = scores.zipWithNext { a, b -> abs(b - a) }.max()
        val maxLaterStepJump = scores.drop(5).zipWithNext { a, b -> abs(b - a) }.max()
        val jumpAtTen = abs(scores[10] - scores[9])
        assertTrue(maxStepJump < 0.85, "Expected bounded trajectory without cliffs, maxStepJump=$maxStepJump")
        assertTrue(maxLaterStepJump < 0.35, "Expected smooth later trajectory, maxLaterStepJump=$maxLaterStepJump")
        assertTrue(jumpAtTen < 0.25, "Expected no cliff at n=10, jumpAtTen=$jumpAtTen")
    }

    @Test
    fun `recency weighting favours newer entries over much older conflicting surveys`() {
        val outfit = listOf(shirt, jeans)
        val oldLow =
            SurveyHistoryFixtures.surveyedEntry(
                1L,
                dayOffset = 0,
                tempC = 16.0,
                pieces = outfit,
                score = 1,
                verdict = WarmthVerdict.TOO_COLD,
            )
        val newHigh =
            SurveyHistoryFixtures.surveyedEntry(
                2L,
                dayOffset = 400,
                tempC = 16.0,
                pieces = outfit,
                score = 5,
                verdict = WarmthVerdict.TOO_WARM,
            )

        val stateRecentHigh = ComfortModelTrainer.train(TrainingSnapshot(listOf(oldLow, newHigh), types, 1L, 1L))
        val modelRecentHigh = assertNotNull(DecodedModel.decode(stateRecentHigh))

        val oldHigh =
            SurveyHistoryFixtures.surveyedEntry(
                3L,
                dayOffset = 0,
                tempC = 16.0,
                pieces = outfit,
                score = 5,
                verdict = WarmthVerdict.TOO_WARM,
            )
        val newLow =
            SurveyHistoryFixtures.surveyedEntry(
                4L,
                dayOffset = 400,
                tempC = 16.0,
                pieces = outfit,
                score = 1,
                verdict = WarmthVerdict.TOO_COLD,
            )

        val stateRecentLow = ComfortModelTrainer.train(TrainingSnapshot(listOf(oldHigh, newLow), types, 2L, 2L))
        val modelRecentLow = assertNotNull(DecodedModel.decode(stateRecentLow))

        val predRecentHigh = ComfortModel.predict(modelRecentHigh, 16.0, isRainy = false, outfit, typeById)
        val predRecentLow = ComfortModel.predict(modelRecentLow, 16.0, isRainy = false, outfit, typeById)

        assertTrue(
            predRecentHigh.predictedRating > predRecentLow.predictedRating,
            "Newer high rating should pull prediction up: ${predRecentHigh.predictedRating} vs ${predRecentLow.predictedRating}",
        )
        assertTrue(
            predRecentHigh.thermalSensation > predRecentLow.thermalSensation,
            "Newer warm verdict should pull thermal sensation up: ${predRecentHigh.thermalSensation} vs ${predRecentLow.thermalSensation}",
        )
    }

    @Test
    fun `collinear single-sample and extreme-temperature inputs produce finite bounded predictions`() {
        val outfit = listOf(sweater, jeans)
        val single = listOf(SurveyHistoryFixtures.surveyedEntry(1L, 0, 12.0, outfit, score = 4, verdict = WarmthVerdict.PERFECT))
        val collinear =
            List(5) { idx ->
                SurveyHistoryFixtures.surveyedEntry(idx + 1L, idx, 12.0, outfit, score = 4, verdict = WarmthVerdict.PERFECT)
            }

        for (entries in listOf(single, collinear)) {
            val model = assertNotNull(DecodedModel.decode(ComfortModelTrainer.train(TrainingSnapshot(entries, types, 1L, 1L))))
            for (extremeTemp in listOf(-30.0, 50.0)) {
                val pred = ComfortModel.predict(model, extremeTemp, isRainy = true, outfit, typeById)
                assertTrue(pred.predictedRating.isFinite() && pred.predictedRating in 1.0..5.0)
                assertTrue(pred.thermalSensation.isFinite())
                assertTrue(pred.thermalComfort.isFinite() && pred.thermalComfort in 0.0..1.0)
                assertTrue(pred.combinedScore.isFinite() && pred.combinedScore in 1.0..5.0)
            }
        }
    }

    @Test
    fun `custom ComfortPrior injection shifts training prior cleanly`() {
        val customPrior =
            ComfortPrior(
                scaler = DefaultComfortPrior.scaler,
                ratingWeights = doubleArrayOf(3.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -0.5, -0.2, 0.1),
                thermalWeights = doubleArrayOf(0.4, 0.8, -0.2, 0.7, 0.3, 0.0, 0.0, 0.0, 0.0, 0.0),
            )
        val single =
            listOf(
                SurveyHistoryFixtures.surveyedEntry(1L, 0, 15.0, listOf(shirt, jeans), score = 4, verdict = WarmthVerdict.PERFECT),
            )
        val defaultModel =
            assertNotNull(
                DecodedModel.decode(ComfortModelTrainer.train(TrainingSnapshot(single, types, 1L, 1L), DefaultComfortPrior.prior)),
            )
        val customModel =
            assertNotNull(DecodedModel.decode(ComfortModelTrainer.train(TrainingSnapshot(single, types, 1L, 1L), customPrior)))

        val defaultPred = ComfortModel.predict(defaultModel, 15.0, isRainy = false, listOf(shirt, jeans), typeById)
        val customPred = ComfortModel.predict(customModel, 15.0, isRainy = false, listOf(shirt, jeans), typeById)

        assertTrue(defaultPred.predictedRating > customPred.predictedRating)
        assertTrue(customPred.thermalSensation > defaultPred.thermalSensation)
    }

    @Test
    fun `edit and delete refits match training from scratch on the resulting history`() {
        val initial = SurveyHistoryFixtures.buildRichHistory(wardrobe)
        val editedEntry =
            initial[3].let { item ->
                OutfitEntryWithPieces(
                    entry = item.entry.copy(surveyFeelingScore = 2, surveyWarmthVerdict = WarmthVerdict.TOO_COLD),
                    pieces = item.pieces,
                )
            }
        val editedHistory = initial.toMutableList().apply { this[3] = editedEntry }
        val deletedHistory = editedHistory.filterNot { it.entry.id == 10L }

        val firstState = ComfortModelTrainer.train(TrainingSnapshot(initial, types, 1L, 1L))
        val refitAfterEdit = ComfortModelTrainer.train(TrainingSnapshot(editedHistory, types, 2L, 2L, previousState = firstState))
        val freshAfterEdit = ComfortModelTrainer.train(TrainingSnapshot(editedHistory, types, 2L, 2L, previousState = null))
        assertEquals(freshAfterEdit?.coefficientsJson, refitAfterEdit?.coefficientsJson)

        val refitAfterDelete = ComfortModelTrainer.train(TrainingSnapshot(deletedHistory, types, 3L, 3L, previousState = refitAfterEdit))
        val freshAfterDelete = ComfortModelTrainer.train(TrainingSnapshot(deletedHistory, types, 3L, 3L, previousState = null))
        assertEquals(freshAfterDelete?.coefficientsJson, refitAfterDelete?.coefficientsJson)
    }

    @Test
    fun `model idealWarmth matches DefaultComfortPrior idealWarmth across temperatures`() {
        val priorModel = DecodedModel.fromPrior()
        val baseInput =
            RecommendationInput(
                date = LocalDate(2026, 6, 1),
                today = LocalDate(2026, 6, 1),
                tempC = 15.0,
                isRainy = false,
                wardrobePieces = wardrobe,
                clothingTypes = types,
                entries = emptyList(),
                surveyedCount = 0,
                modelState = null,
            )
        for (temp in listOf(4.0, 15.0, 26.0)) {
            val scanned = Scoring.idealWarmth(baseInput.copy(tempC = temp, isRainy = false), typeById, priorModel)
            assertEquals(DefaultComfortPrior.idealWarmth(temp, isRainy = false), scanned, 0.02)
        }
        // Check a fresh piece's material still evaluates cleanly.
        val linenShorts = SurveyHistoryFixtures.piece(99L, SurveyHistoryFixtures.shortsType.id, Material.LINEN)
        assertEquals(0.04, WarmthEncoding.warmth(linenShorts, SurveyHistoryFixtures.shortsType), 1e-9)
        assertEquals(LocalDate(2026, 9, 2), SurveyHistoryFixtures.baseDate.plus(DatePeriod(days = 1)))
    }
}
