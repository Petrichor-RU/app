package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.dressType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.jeansType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.piece
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.teeType
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PopulationPriorColdStartTest {
    private val feedbackTemperature = 8.0
    private val types = SurveyHistoryFixtures.types + dressType
    private val materials = listOf(Material.LINEN, Material.COTTON, Material.POLYESTER, Material.WOOL)
    private val wardrobe =
        SurveyHistoryFixtures.types.flatMapIndexed { index, type ->
            materials.mapIndexed { offset, material -> piece(4L * index + offset + 1L, type.id, material) }
        }
    private val dress = piece(25, dressType.id, Material.SILK)
    private val typeById = DefaultGarmentTemplates.fallbackTypeById + types.associateBy { it.id }

    @Test
    fun `cold start evaluation uses the same fixed prior even when training history is available`() {
        val dataset = SyntheticPersonas.generate(PersonaKind.COLD_SENSITIVE)
        val heldOut = dataset.copy(entries = dataset.entries.takeLast(5))
        val withoutHistory = EvaluationHarness.evaluate(heldOut, EvaluationPolicy.PRIOR_COLD_START, prior = PopulationPrior.prior)
        val withHistory =
            EvaluationHarness.evaluate(heldOut, EvaluationPolicy.PRIOR_COLD_START, dataset.entries.dropLast(5), PopulationPrior.prior)
        assertEquals(heldOut.entries.size, withoutHistory.overall.count)
        assertEquals(withoutHistory.overall, withHistory.overall)
        assertEquals(withoutHistory.thermalAccuracy, withHistory.thermalAccuracy)
    }

    @Test
    fun `cold starts produce diverse outfits and layer for cold weather`() {
        for (pieces in listOf(wardrobe, wardrobe + dress)) {
            for (rainy in listOf(false, true)) {
                for (tempC in listOf(-5.0, 4.0, 12.0, 18.0, 26.0, 32.0)) {
                    assertColdStartOutfits(coldStartInput(tempC, pieces, types, rainy))
                }
            }
        }
    }

    private fun assertColdStartOutfits(input: RecommendationInput) {
        val tempC = assertNotNull(input.tempC)
        val hasDress = dress in input.wardrobePieces
        val forecast = "$tempC °C, rain=${input.isRainy}, dress=$hasDress"
        val slate = RecommendationEngine.recommendOutfits(input)
        assertPriorSlate(slate, forecast)
        if (tempC < 10 && hasDress) {
            val top = slate.first()
            val firstTypes = top.pieces.map { typeById.getValue(it.typeId) }
            assertTrue(firstTypes.any { it.supertype.groupZone == CoverageZone.UPPER }, "$forecast, pieces=${top.pieces}")
            assertTrue(jeansType in firstTypes && dressType !in firstTypes, "$forecast, pieces=${top.pieces}")
        }
    }

    @Test
    fun `slot one warmth strictly decreases through the same wardrobe as the weather warms`() {
        val reversals = mutableListOf<String>()
        for (pieces in listOf(emptyList(), wardrobe, wardrobe + dress)) {
            for (rainy in listOf(false, true)) {
                val forecast = "Wardrobe size=${pieces.size}, rain=$rainy"
                val availableTypes = if (pieces.isEmpty()) emptyList() else types
                val warmth =
                    listOf(4.0, 15.0, 28.0).map { tempC ->
                        val slate = RecommendationEngine.recommendOutfits(coldStartInput(tempC, pieces, availableTypes, rainy))
                        assertPriorSlate(slate, "$forecast at $tempC °C")
                        warmth(slate.first())
                    }
                if (warmth.zipWithNext().any { (cold, warm) -> cold <= warm }) reversals += "$forecast: $warmth"
            }
        }
        assertTrue(reversals.isEmpty(), reversals.joinToString("\n"))
    }

    @Test
    fun `first cold survey increases slot one warmth and subsequent feedback sustains that direction`() {
        assertDirectionalAdaptation(WarmthVerdict.TOO_COLD, direction = 1)
    }

    @Test
    fun `first warm survey decreases slot one warmth and subsequent feedback sustains that direction`() {
        assertDirectionalAdaptation(WarmthVerdict.TOO_WARM, direction = -1)
    }

    @Test
    fun `combined scoring shifts ranking after one cold survey where rating alone does not`() {
        val input = coldStartInput(feedbackTemperature, wardrobe, types)
        val baseline = RecommendationEngine.recommendOutfits(input).first()
        val entries = history(listOf(baseline.pieces), WarmthVerdict.TOO_COLD)
        val trained = input.copy(entries = entries)
        val context = RecommendationEngine.prepareContext(trained)
        val scored = CandidateGenerator.generate(context).map { Scoring.evaluateCandidate(context, it) }
        val ratingOnly =
            scored.map {
                val comfort = assertNotNull(it.comfort)
                it.copy(score = it.score - comfort.combinedScore + comfort.predictedRating)
            }
        val combinedWinner = RecommendationEngine.recommendOutfits(trained).first()
        val ratingWinner = SlateSelector.select(context, ratingOnly).first()

        assertTrue(warmth(combinedWinner) > warmth(baseline), "Combined: ${warmth(baseline)} to ${warmth(combinedWinner)}")
        assertTrue(warmth(ratingWinner) <= warmth(baseline), "Rating only: ${warmth(baseline)} to ${warmth(ratingWinner)}")
    }

    @Test
    fun `chronological ridge fit adapts cleanly from population prior across synthetic personas`() {
        for (kind in listOf(PersonaKind.COLD_SENSITIVE, PersonaKind.WARM_RUNNING, PersonaKind.RAIN_AVERSE)) {
            val dataset = SyntheticPersonas.generate(kind)
            val popCold = EvaluationHarness.evaluate(dataset, EvaluationPolicy.PRIOR_COLD_START, prior = PopulationPrior.prior)
            val popRidge = EvaluationHarness.evaluate(dataset, EvaluationPolicy.PRIOR_WEIGHTED_RIDGE, prior = PopulationPrior.prior)
            val analyticalRidge =
                EvaluationHarness.evaluate(dataset, EvaluationPolicy.PRIOR_WEIGHTED_RIDGE, prior = DefaultComfortPrior.prior)

            assertTrue(popRidge.sparseHistory.count > 0 && popRidge.richHistory.count > 0, "$kind counts")
            assertTrue(popRidge.overall.mae.isFinite() && analyticalRidge.overall.mae.isFinite(), "$kind finite MAE")
            assertTrue(
                popRidge.richHistory.mae < popCold.richHistory.mae,
                "$kind expected ridge adaptation to improve rich-history MAE: ${popRidge.richHistory.mae} vs ${popCold.richHistory.mae}",
            )
            assertEquals(1.0, popRidge.weatherReversalAccuracy, "$kind weather reversal")
            assertEquals(1.0, analyticalRidge.weatherReversalAccuracy, "$kind analytical reversal")
        }
    }

    @Test
    fun `repeated virtual IDs are excluded from personal residuals`() {
        val defaultPieces = RecommendationEngine.recommendOutfits(coldStartInput(12.0)).first().pieces
        val personalPieces = listOf(wardrobe.first { it.typeId == teeType.id }, wardrobe.first { it.typeId == jeansType.id })
        val entries = history(List(10) { personalPieces + defaultPieces }, WarmthVerdict.TOO_COLD)
        val model = ComfortModel.fit(entries, typeById, PopulationPrior.prior)

        assertEquals(personalPieces.map { it.id }.toSet(), model.activePieceIds.toSet())
        assertEquals(10, model.observationCount)
    }

    private fun assertDirectionalAdaptation(
        verdict: WarmthVerdict,
        direction: Int,
    ) {
        val input = coldStartInput(feedbackTemperature, wardrobe, types)
        val baseline = RecommendationEngine.recommendOutfits(input).first()
        val histories = listOf(0, 1, 2, 3, 5, 10)
        val measurements =
            histories.map { count ->
                val entries = history(List(count) { baseline.pieces }, verdict)
                val model = ComfortModel.fit(entries, typeById, PopulationPrior.prior)
                assertEquals(count, model.observationCount)
                assertTrue(model.activePieceIds.all { id -> baseline.pieces.any { it.id == id && id > 0L } })
                val top = RecommendationEngine.recommendOutfits(input.copy(entries = entries)).first()
                warmth(top)
            }
        val trace = "$verdict: ${histories.zip(measurements)}"
        val baselineWarmth = measurements.first()
        assertTrue(measurements.drop(1).all { direction * (it - baselineWarmth) > 0 }, trace)
    }

    private fun history(
        surveyedOutfits: List<List<ClothingPiece>>,
        verdict: WarmthVerdict,
    ): List<OutfitEntryWithPieces> =
        surveyedOutfits.mapIndexed { index, pieces ->
            SurveyHistoryFixtures.surveyedEntry(index + 1L, index - surveyedOutfits.size, feedbackTemperature, pieces, 2, verdict)
        }

    private fun warmth(candidate: OutfitCandidate): Double = outfitWarmth(candidate.pieces, typeById)

    private fun assertPriorSlate(
        candidates: List<OutfitCandidate>,
        forecast: String,
    ) {
        assertEquals(3, candidates.size, forecast)
        val cores =
            candidates.map { candidate ->
                candidate.pieces
                    .filter { typeById[it.typeId]?.supertype?.groupZone in bodyZones }
                    .map { it.id }
                    .sorted()
            }
        assertEquals(3, cores.toSet().size, "$forecast: $cores")
    }

    private val bodyZones = setOf(CoverageZone.UPPER, CoverageZone.LOWER, CoverageZone.FULL_BODY)
}
