package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.ModelState
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.jeansType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.piece
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.teeType
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingSupertype
import nl.petrichor.app.data.wardrobe.ClothingType
import nl.petrichor.app.data.wardrobe.Material
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PopulationPriorColdStartTest {
    private val feedbackTemperature = 8.0
    private val dressType = ClothingType(7, "Dresses", ClothingSupertype.FULL_BODY)
    private val types = SurveyHistoryFixtures.types + dressType
    private val materials = listOf(Material.LINEN, Material.COTTON, Material.POLYESTER, Material.WOOL)
    private val wardrobe =
        SurveyHistoryFixtures.types.flatMapIndexed { index, type ->
            materials.mapIndexed { offset, material -> piece(4L * index + offset + 1L, type.id, material) }
        }
    private val dress = piece(25, dressType.id, Material.SILK)
    private val typeById = DefaultWardrobeCatalogue.fallbackTypeById + types.associateBy { it.id }

    @Test
    fun `cold start evaluation uses the same fixed prior even when training history is available`() {
        val dataset = SyntheticPersonas.generate(PersonaKind.COLD_SENSITIVE)
        val heldOut = dataset.entries.takeLast(5)
        val withoutHistory =
            EvaluationHarness.evaluateHoldout(emptyList(), heldOut, dataset.types, dataset.wardrobe, EvaluationPolicy.PRIOR_COLD_START)
        val withHistory =
            EvaluationHarness.evaluateHoldout(
                dataset.entries.dropLast(5),
                heldOut,
                dataset.types,
                dataset.wardrobe,
                EvaluationPolicy.PRIOR_COLD_START,
            )
        assertEquals(heldOut.size, withoutHistory.rating.count)
        assertEquals(heldOut.size, withoutHistory.thermal.count)
        assertEquals(withoutHistory, withHistory)
    }

    @Test
    fun `identical forecasts and wardrobes expose legacy dress lockout and prior diversity`() {
        for (pieces in listOf(wardrobe, wardrobe + dress)) {
            for (rainy in listOf(false, true)) {
                for (tempC in listOf(-5.0, 4.0, 12.0, 18.0, 26.0, 32.0)) {
                    assertColdStartComparison(coldStartInput(tempC, pieces, types, rainy))
                }
            }
        }
    }

    private fun assertColdStartComparison(input: RecommendationInput) {
        val tempC = assertNotNull(input.tempC)
        val hasDress = dress in input.wardrobePieces
        val forecast = "$tempC °C, rain=${input.isRainy}, dress=$hasDress"
        val comparison = EvaluationHarness.compareColdStart(input)
        val fallback = comparison.fallback.single()
        assertEquals(RecommendationSource.FALLBACK, fallback.source)
        assertPriorSlate(comparison.prior, forecast)
        if (tempC < 10 && hasDress) {
            assertEquals(listOf(dress), fallback.pieces, forecast)
            val top = comparison.prior.first()
            val firstTypes = top.pieces.map { typeById.getValue(it.typeId) }
            assertTrue(firstTypes.any { it.supertype == ClothingSupertype.UPPER_BODY }, "$forecast, pieces=${top.pieces}")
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
                        val comparison = EvaluationHarness.compareColdStart(coldStartInput(tempC, pieces, availableTypes, rainy))
                        assertPriorSlate(comparison.prior, "$forecast at $tempC °C")
                        warmth(comparison.prior.first())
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
        val state = assertNotNull(train(listOf(baseline.pieces), WarmthVerdict.TOO_COLD))
        val trained = input.copy(modelState = state, surveyedCount = 1)
        val model = assertNotNull(DecodedModel.decode(state))
        val context = RecommendationScoringContext(trained, wardrobe, typeById, RecommendationMode.HEURISTIC, model)
        val scored = CandidateGenerator.generate(context).map { Scoring.evaluateCandidate(context, it) }
        val ratingOnly =
            scored.map {
                val comfort = assertNotNull(it.comfort)
                it.copy(baseScore = it.baseScore - comfort.combinedScore + comfort.rating.mean)
            }
        val combinedWinner = RecommendationEngine.recommendOutfits(trained).first()
        val ratingWinner = ExplorationPolicy.rankAndSelectSlate(context, ratingOnly).candidates.first()

        assertTrue(warmth(combinedWinner) > warmth(baseline), "Combined: ${warmth(baseline)} to ${warmth(combinedWinner)}")
        assertTrue(warmth(ratingWinner) <= warmth(baseline), "Rating only: ${warmth(baseline)} to ${warmth(ratingWinner)}")
    }

    @Test
    fun `repeated virtual IDs are excluded from personal residuals`() {
        val defaultPieces = RecommendationEngine.recommendOutfits(coldStartInput(12.0)).first().pieces
        val personalPieces = listOf(wardrobe.first { it.typeId == teeType.id }, wardrobe.first { it.typeId == jeansType.id })
        val state = train(List(10) { personalPieces + defaultPieces }, WarmthVerdict.TOO_COLD)
        val model = assertNotNull(DecodedModel.decode(state))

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
                val state = train(List(count) { baseline.pieces }, verdict)
                if (count == 0) {
                    assertNull(state)
                    assertTrue(PopulationPrior.defaultDecodedModel.activePieceIds.isEmpty())
                } else {
                    val decoded = assertNotNull(DecodedModel.decode(state))
                    assertEquals(count, decoded.observationCount)
                    assertTrue(decoded.activePieceIds.all { id -> baseline.pieces.any { it.id == id && id > 0L } })
                }
                val top = RecommendationEngine.recommendOutfits(input.copy(modelState = state, surveyedCount = count)).first()
                assertEquals(expectedSource(count), top.source)
                warmth(top)
            }
        val trace = "$verdict: ${histories.zip(measurements)}"
        val directionalChanges = measurements.take(5).zipWithNext { before, after -> direction * (after - before) }
        assertTrue(directionalChanges.first() > 0, trace)
        assertTrue(directionalChanges.drop(1).all { it >= 0 }, trace)
    }

    private fun expectedSource(surveys: Int): RecommendationSource =
        when {
            surveys == 0 -> RecommendationSource.PRIOR
            surveys < 10 -> RecommendationSource.HEURISTIC
            else -> RecommendationSource.MODEL
        }

    private fun train(
        surveyedOutfits: List<List<ClothingPiece>>,
        verdict: WarmthVerdict,
    ): ModelState? {
        val entries =
            surveyedOutfits.mapIndexed { index, pieces ->
                SurveyHistoryFixtures.surveyedEntry(index + 1L, index - surveyedOutfits.size, feedbackTemperature, pieces, 2, verdict)
            }
        return BayesianModelTrainer.train(
            TrainingSnapshot(
                entries = entries,
                clothingTypes = types,
                dataRevision = entries.size.toLong(),
                trainedAtEpochMs = entries.lastOrNull()?.entry?.surveyedAtEpochMs ?: 0L,
            ),
        )
    }

    private fun warmth(candidate: OutfitCandidate): Double = outfitWarmth(candidate.pieces, typeById)

    private fun assertPriorSlate(
        candidates: List<OutfitCandidate>,
        forecast: String,
    ) {
        assertEquals(3, candidates.size, forecast)
        assertTrue(candidates.all { it.source == RecommendationSource.PRIOR }, forecast)
        val cores =
            candidates.map { candidate ->
                candidate.pieces
                    .filter { typeById[it.typeId]?.supertype in bodySupertypes }
                    .map { it.id }
                    .sorted()
            }
        assertEquals(3, cores.toSet().size, "$forecast: $cores")
    }

    private val bodySupertypes = setOf(ClothingSupertype.UPPER_BODY, ClothingSupertype.LOWER_BODY, ClothingSupertype.FULL_BODY)
}
