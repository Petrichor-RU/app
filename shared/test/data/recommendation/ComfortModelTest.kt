package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.model.ActiveFeatureIndex
import nl.petrichor.app.data.recommendation.model.ComfortModel
import nl.petrichor.app.data.recommendation.model.ComfortPrior
import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.model.FittedComfortModel
import nl.petrichor.app.data.recommendation.scoring.WarmthTargets
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
    fun `zero observations match ComfortPrior exactly and produce monotonic warming and cooling`() {
        val prior = DefaultComfortPrior.prior
        val fittedEmpty = ComfortModel.fit(emptyList(), typeById, prior)
        assertEquals(0, fittedEmpty.observationCount)
        assertEquals(FeatureExtractor.CORE_FEATURE_COUNT, fittedEmpty.dimension)
        assertTrue(fittedEmpty.ratingWeights.contentEquals(prior.ratingWeights))
        assertTrue(fittedEmpty.thermalWeights.contentEquals(prior.thermalWeights))

        val lambda = ComfortModel.regularisationVector(ActiveFeatureIndex())
        val solved =
            ComfortModel.solvePriorCentredRidge(
                featureRows = emptyList(),
                targets = DoubleArray(0),
                priorWeights = prior.ratingWeights,
                lambda = lambda,
            )
        assertTrue(solved.contentEquals(prior.ratingWeights))

        // Day-0 ideal warmth decreases monotonically as temperature increases.
        val temps = listOf(0.0, 6.0, 12.0, 18.0, 24.0, 30.0)
        val ideals = temps.map { temp -> WarmthTargets.modelIdealWarmth(fittedEmpty, temp, isRainy = false) }
        for (i in 0 until ideals.lastIndex) {
            assertTrue(ideals[i] >= ideals[i + 1], "Expected monotonic cooling: ${ideals[i]} >= ${ideals[i + 1]}")
        }
        assertTrue(ideals.first() > ideals.last())

        // Even at 0 surveys, Day-0 prior favours winter outfit at 4C and summer outfit at 26C.
        val winterOutfit = listOf(jacket, sweater, jeans)
        val summerOutfit = listOf(tee, shorts)
        assertTrue(
            fittedEmpty.predictForTest(4.0, false, winterOutfit, typeById).combinedScore >
                fittedEmpty.predictForTest(4.0, false, summerOutfit, typeById).combinedScore,
        )
        assertTrue(
            fittedEmpty.predictForTest(26.0, false, summerOutfit, typeById).combinedScore >
                fittedEmpty.predictForTest(26.0, false, winterOutfit, typeById).combinedScore,
        )
    }

    @Test
    fun `weather reversal favours warm outfit at 4C and light outfit at 26C`() {
        val history = SurveyHistoryFixtures.buildRichHistory(wardrobe)
        val model = ComfortModel.fit(history, typeById)

        val winterOutfit = listOf(jacket, sweater, jeans)
        val summerOutfit = listOf(tee, shorts)

        val winterAt4 = model.predictForTest(4.0, isRainy = false, winterOutfit, typeById)
        val summerAt4 = model.predictForTest(4.0, isRainy = false, summerOutfit, typeById)
        assertTrue(
            winterAt4.combinedScore > summerAt4.combinedScore,
            "At 4C expected winter=${winterAt4.combinedScore} > summer=${summerAt4.combinedScore}",
        )

        val winterAt26 = model.predictForTest(26.0, isRainy = false, winterOutfit, typeById)
        val summerAt26 = model.predictForTest(26.0, isRainy = false, summerOutfit, typeById)
        assertTrue(
            summerAt26.combinedScore > winterAt26.combinedScore,
            "At 26C expected summer=${summerAt26.combinedScore} > winter=${winterAt26.combinedScore}",
        )
    }

    @Test
    fun `single survey shifts thermal sensation directionally for TOO_COLD and TOO_WARM`() {
        val outfit = listOf(shirt, jeans)
        val priorModel = FittedComfortModel.fromPrior()
        val baselineSensation = priorModel.predictForTest(15.0, isRainy = false, outfit, typeById).thermalSensation

        val coldEntry = listOf(SurveyHistoryFixtures.surveyedEntry(1L, 0, 15.0, outfit, score = 2, verdict = WarmthVerdict.TOO_COLD))
        val warmEntry = listOf(SurveyHistoryFixtures.surveyedEntry(2L, 0, 15.0, outfit, score = 2, verdict = WarmthVerdict.TOO_WARM))

        val coldModel = ComfortModel.fit(coldEntry, typeById)
        val warmModel = ComfortModel.fit(warmEntry, typeById)

        val coldSensation = coldModel.predictForTest(15.0, isRainy = false, outfit, typeById).thermalSensation
        val warmSensation = warmModel.predictForTest(15.0, isRainy = false, outfit, typeById).thermalSensation

        assertTrue(coldSensation < baselineSensation, "TOO_COLD should shift sensation lower: $coldSensation vs $baselineSensation")
        assertTrue(warmSensation > baselineSensation, "TOO_WARM should shift sensation higher: $warmSensation vs $baselineSensation")
    }

    @Test
    fun `personal thermal profiles adapt for cold-sensitive warm-running and rain-averse personas`() {
        val coldDataset = SyntheticPersonas.generate(PersonaKind.COLD_SENSITIVE, seed = 17)
        val warmDataset = SyntheticPersonas.generate(PersonaKind.WARM_RUNNING, seed = 17)
        val rainDataset = SyntheticPersonas.generate(PersonaKind.RAIN_AVERSE, seed = 17)

        val coldModel = ComfortModel.fit(coldDataset.entries, coldDataset.types.associateBy { it.id })
        val warmModel = ComfortModel.fit(warmDataset.entries, warmDataset.types.associateBy { it.id })
        val rainModel = ComfortModel.fit(rainDataset.entries, rainDataset.types.associateBy { it.id })

        val coldIdeal15 = WarmthTargets.modelIdealWarmth(coldModel, 15.0, isRainy = false)
        val warmIdeal15 = WarmthTargets.modelIdealWarmth(warmModel, 15.0, isRainy = false)
        assertTrue(
            coldIdeal15 > warmIdeal15,
            "Cold-sensitive user should need higher warmth than warm-running user: $coldIdeal15 vs $warmIdeal15",
        )

        val rainTypeById = rainDataset.types.associateBy { it.id }
        val jacketOutfit = listOf(rainDataset.wardrobe[4], rainDataset.wardrobe[6]) // woolJacket + jeans
        val teeOutfit = listOf(rainDataset.wardrobe[1], rainDataset.wardrobe[6]) // cottonTee + jeans
        val jacketInRain = rainModel.predictForTest(14.0, isRainy = true, jacketOutfit, rainTypeById)
        val teeInRain = rainModel.predictForTest(14.0, isRainy = true, teeOutfit, rainTypeById)
        assertTrue(
            jacketInRain.combinedScore > teeInRain.combinedScore,
            "Rain-averse persona should prefer jacket in rain: ${jacketInRain.combinedScore} vs ${teeInRain.combinedScore}",
        )
    }

    @Test
    fun `predictions transition smoothly from 0 through 40 observations with no cliff at 10`() {
        val dataset = SyntheticPersonas.generate(PersonaKind.COLD_SENSITIVE, seed = 11)
        val datasetTypeById = dataset.types.associateBy { it.id }
        val probeOutfit = listOf(dataset.wardrobe[3], dataset.wardrobe[6]) // woolSweater + jeans
        val scores = mutableListOf<Double>()

        scores += FittedComfortModel.fromPrior().predictForTest(12.0, isRainy = false, probeOutfit, datasetTypeById).combinedScore
        for (n in 1..dataset.entries.size) {
            val model = ComfortModel.fit(dataset.entries.take(n), datasetTypeById)
            scores += model.predictForTest(12.0, isRainy = false, probeOutfit, datasetTypeById).combinedScore
        }

        val maxStepJump = scores.zipWithNext { a, b -> abs(b - a) }.max()
        val maxLaterStepJump = scores.drop(5).zipWithNext { a, b -> abs(b - a) }.max()
        val jumpAtTen = abs(scores[10] - scores[9])
        assertTrue(maxStepJump < 0.85, "Expected bounded trajectory without cliffs, maxStepJump=$maxStepJump")
        assertTrue(maxLaterStepJump < 0.35, "Expected smooth later trajectory, maxLaterStepJump=$maxLaterStepJump")
        assertTrue(jumpAtTen < 0.25, "Expected no cliff at n=10, jumpAtTen=$jumpAtTen")
    }

    @Test
    fun `equal weighting preserves older seasonal entries without recency decay`() {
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

        val modelA = ComfortModel.fit(listOf(oldLow, newHigh), typeById)
        val modelB = ComfortModel.fit(listOf(oldHigh, newLow), typeById)

        for (i in modelA.ratingWeights.indices) {
            assertEquals(modelA.ratingWeights[i], modelB.ratingWeights[i], 1e-10)
            assertEquals(modelA.thermalWeights[i], modelB.thermalWeights[i], 1e-10)
        }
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
            val model = ComfortModel.fit(entries, typeById)
            for (extremeTemp in listOf(-30.0, 50.0)) {
                val pred = model.predictForTest(extremeTemp, isRainy = true, outfit, typeById)
                assertTrue(pred.predictedRating.isFinite() && pred.predictedRating in 1.0..5.0)
                assertTrue(pred.thermalSensation.isFinite())
                assertTrue(pred.thermalComfort.isFinite() && pred.thermalComfort in 0.0..1.0)
                assertTrue(pred.combinedScore.isFinite() && pred.combinedScore in 1.0..5.0)
            }
        }
    }

    @Test
    fun `custom core ComfortPrior drops in cleanly at zero surveys and with history`() {
        val customPrior =
            ComfortPrior(
                scaler = DefaultComfortPrior.scaler,
                ratingWeights = doubleArrayOf(3.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -0.5, -0.2, 0.1, 0.0, 0.0, 0.0),
                thermalWeights = doubleArrayOf(0.4, 0.8, -0.2, 0.7, 0.3, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
            )

        // Day 0: exact prior drop-in.
        val zeroDefault = ComfortModel.fit(emptyList(), typeById, DefaultComfortPrior.prior)
        val zeroCustom = ComfortModel.fit(emptyList(), typeById, customPrior)
        val zeroDefaultPred = zeroDefault.predictForTest(15.0, isRainy = false, listOf(shirt, jeans), typeById)
        val zeroCustomPred = zeroCustom.predictForTest(15.0, isRainy = false, listOf(shirt, jeans), typeById)
        assertTrue(zeroDefaultPred.predictedRating > zeroCustomPred.predictedRating)
        assertTrue(zeroCustomPred.thermalSensation > zeroDefaultPred.thermalSensation)

        // With personal observations: prior shifts both rating and thermal posterior cleanly.
        val single =
            listOf(
                SurveyHistoryFixtures.surveyedEntry(1L, 0, 15.0, listOf(shirt, jeans), score = 4, verdict = WarmthVerdict.PERFECT),
            )
        val defaultModel = ComfortModel.fit(single, typeById, DefaultComfortPrior.prior)
        val customModel = ComfortModel.fit(single, typeById, customPrior)
        val defaultPred = defaultModel.predictForTest(15.0, isRainy = false, listOf(shirt, jeans), typeById)
        val customPred = customModel.predictForTest(15.0, isRainy = false, listOf(shirt, jeans), typeById)
        assertTrue(defaultPred.predictedRating > customPred.predictedRating)
        assertTrue(customPred.thermalSensation > defaultPred.thermalSensation)
    }

    @Test
    fun `editing or deleting entries updates on-the-fly predictions immediately`() {
        val initial = SurveyHistoryFixtures.buildRichHistory(wardrobe)
        val editedEntry =
            initial[3].let { item ->
                OutfitEntryWithPieces(
                    entry = item.entry.copy(surveyFeelingScore = 1, surveyWarmthVerdict = WarmthVerdict.TOO_COLD),
                    pieces = item.pieces,
                )
            }
        val editedHistory = initial.toMutableList().apply { this[3] = editedEntry }
        val deletedHistory = editedHistory.filterNot { it.entry.id == 10L }

        val initialModel = ComfortModel.fit(initial, typeById)
        val editedModel = ComfortModel.fit(editedHistory, typeById)
        val deletedModel = ComfortModel.fit(deletedHistory, typeById)

        assertEquals(initial.size, initialModel.observationCount)
        assertEquals(editedHistory.size, editedModel.observationCount)
        assertEquals(deletedHistory.size, deletedModel.observationCount)

        val initialPred = initialModel.predictForTest(17.0, isRainy = false, listOf(shirt, jeans), typeById)
        val editedPred = editedModel.predictForTest(17.0, isRainy = false, listOf(shirt, jeans), typeById)
        assertTrue(editedPred.predictedRating < initialPred.predictedRating)
        assertTrue(editedPred.thermalSensation < initialPred.thermalSensation)
    }

    @Test
    fun `model idealWarmth matches DefaultComfortPrior idealWarmth across temperatures`() {
        val priorModel = FittedComfortModel.fromPrior(DefaultComfortPrior.prior)
        for (temp in listOf(4.0, 15.0, 26.0)) {
            val scanned = WarmthTargets.idealWarmth(priorModel, tempC = temp, isRainy = false)
            assertEquals(DefaultComfortPrior.idealWarmth(temp, isRainy = false), scanned, 0.02)
        }
    }

    @Test
    fun `verdict-less surveyed entries update ratingWeights while preserving thermal prior`() {
        val outfit = listOf(shirt, jeans)
        val entries =
            listOf(
                SurveyHistoryFixtures.surveyedEntry(1L, 0, 15.0, outfit, score = 1, verdict = null),
                SurveyHistoryFixtures.surveyedEntry(2L, 1, 15.0, outfit, score = 1, verdict = null),
            )
        val prior = DefaultComfortPrior.prior
        val model = ComfortModel.fit(entries, typeById, prior)

        assertEquals(2, model.observationCount)
        assertFalse(model.ratingWeights.copyOf(FeatureExtractor.CORE_FEATURE_COUNT).contentEquals(prior.ratingWeights))
        assertTrue(model.thermalWeights.copyOf(FeatureExtractor.CORE_FEATURE_COUNT).contentEquals(prior.thermalWeights))
        for (i in FeatureExtractor.CORE_FEATURE_COUNT until model.dimension) {
            assertEquals(0.0, model.thermalWeights[i], 1e-12)
        }
    }

    @Test
    fun `training uses feelsLikeC when it diverges sharply from temperatureC`() {
        val outfit = listOf(jacket, sweater, jeans)

        fun pair(
            startId: Long,
            tempC: Double,
            feelsLikeC: Double,
        ) = listOf(0, 1).map { offset ->
            SurveyHistoryFixtures.surveyedEntry(
                id = startId + offset,
                dayOffset = offset,
                tempC = tempC,
                feelsLikeC = feelsLikeC,
                pieces = outfit,
                score = 5,
                verdict = WarmthVerdict.PERFECT,
            )
        }

        val windChillModel = ComfortModel.fit(pair(1L, tempC = 18.0, feelsLikeC = 4.0), typeById)
        val coldAirModel = ComfortModel.fit(pair(3L, tempC = 4.0, feelsLikeC = 4.0), typeById)
        val mildAirModel = ComfortModel.fit(pair(5L, tempC = 18.0, feelsLikeC = 18.0), typeById)

        for (i in windChillModel.ratingWeights.indices) {
            assertEquals(coldAirModel.ratingWeights[i], windChillModel.ratingWeights[i], 1e-12)
            assertEquals(coldAirModel.thermalWeights[i], windChillModel.thermalWeights[i], 1e-12)
        }
        assertFalse(windChillModel.thermalWeights.contentEquals(mildAirModel.thermalWeights))
    }

    @Test
    fun `ComfortPrior rejects invalid scaler wrong weight lengths and non-finite weights`() {
        val valid = DefaultComfortPrior.prior

        assertFailsWith<IllegalArgumentException> {
            ComfortPrior(valid.scaler.copy(tempCStd = 0.0), valid.ratingWeights, valid.thermalWeights)
        }
        assertFailsWith<IllegalArgumentException> {
            ComfortPrior(valid.scaler.copy(tempCStd = -1.0), valid.ratingWeights, valid.thermalWeights)
        }
        assertFailsWith<IllegalArgumentException> {
            ComfortPrior(valid.scaler.copy(warmthUpperStd = Double.NaN), valid.ratingWeights, valid.thermalWeights)
        }
        assertFailsWith<IllegalArgumentException> {
            ComfortPrior(valid.scaler.copy(tempCMean = Double.POSITIVE_INFINITY), valid.ratingWeights, valid.thermalWeights)
        }
        assertFailsWith<IllegalArgumentException> {
            ComfortPrior(valid.scaler, DoubleArray(FeatureExtractor.CORE_FEATURE_COUNT - 1), valid.thermalWeights)
        }
        assertFailsWith<IllegalArgumentException> {
            ComfortPrior(valid.scaler, valid.ratingWeights, DoubleArray(FeatureExtractor.CORE_FEATURE_COUNT + 1))
        }
        assertFailsWith<IllegalArgumentException> {
            val nanRating = valid.ratingWeights.copyOf().also { it[0] = Double.NaN }
            ComfortPrior(valid.scaler, nanRating, valid.thermalWeights)
        }
        assertFailsWith<IllegalArgumentException> {
            val infThermal = valid.thermalWeights.copyOf().also { it[1] = Double.NEGATIVE_INFINITY }
            ComfortPrior(valid.scaler, valid.ratingWeights, infThermal)
        }
    }
}
