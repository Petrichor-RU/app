package nl.petrichor.app.data.recommendation

import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecommendationEngineTest {
    private val today = LocalDate(2026, 6, 10)
    private val now = SurveyHistoryFixtures.DEFAULT_NOW_EPOCH_MS

    private val teeType = SurveyHistoryFixtures.teeType
    private val sweaterType = SurveyHistoryFixtures.sweaterType
    private val jacketType = SurveyHistoryFixtures.jacketType
    private val jeansType = SurveyHistoryFixtures.jeansType
    private val shortsType = SurveyHistoryFixtures.shortsType
    private val dressType = SurveyHistoryFixtures.dressType
    private val types = listOf(teeType, sweaterType, jacketType, jeansType, shortsType, dressType)
    private val typeById = types.associateBy { it.id }

    @Suppress("LongParameterList") // concise test fixture with named defaults
    private fun entry(
        id: Long,
        verdict: WarmthVerdict? = null,
        tempC: Double? = 15.0,
        feelsLikeC: Double? = tempC,
        minTempC: Double? = null,
        maxTempC: Double? = null,
        score: Int? = null,
        laundryUntil: Long = 0,
        photoPath: String? = null,
    ) = SurveyHistoryFixtures.entry(
        id = id,
        wornOnDate = today,
        tempC = tempC,
        feelsLikeC = feelsLikeC,
        minTempC = minTempC,
        maxTempC = maxTempC,
        score = score,
        verdict = verdict,
        laundryUntil = laundryUntil,
        photoPath = photoPath,
        createdAtEpochMs = now,
    )

    private fun withPieces(
        entry: OutfitEntry,
        pieces: List<ClothingPiece>,
    ) = OutfitEntryWithPieces(entry, pieces)

    private fun input(
        pieces: List<ClothingPiece> = emptyList(),
        entries: List<OutfitEntryWithPieces> = emptyList(),
        tempC: Double? = 15.0,
        isRainy: Boolean = false,
    ) = RecommendationInput(
        date = today,
        today = today,
        tempC = tempC,
        isRainy = isRainy,
        wardrobePieces = pieces,
        typeById = typeById,
        entries = entries,
        nowEpochMs = now,
    )

    // --- Day-0 prior scoring ---

    @Test
    fun `day-0 recommendations use ComfortPrior directly with a forecast summary when wardrobe is complete`() {
        val linenTee = SurveyHistoryFixtures.piece(1, teeType.id, Material.LINEN)
        val woolSweater = SurveyHistoryFixtures.piece(2, sweaterType.id, Material.WOOL)
        val woolJacket = SurveyHistoryFixtures.piece(3, jacketType.id, Material.WOOL)
        val cottonJeans = SurveyHistoryFixtures.piece(4, jeansType.id, Material.COTTON)
        val linenShorts = SurveyHistoryFixtures.piece(5, shortsType.id, Material.LINEN)
        val wardrobe = listOf(linenTee, woolSweater, woolJacket, cottonJeans, linenShorts)

        val coldResult = RecommendationEngine.recommendOutfits(input(pieces = wardrobe, tempC = 4.0))
        val hotResult = RecommendationEngine.recommendOutfits(input(pieces = wardrobe, tempC = 28.0))

        assertTrue(coldResult.isNotEmpty())
        assertTrue(hotResult.isNotEmpty())
        assertTrue(coldResult.first().generalSuggestion != null && coldResult.drop(1).all { it.generalSuggestion == null })
        assertTrue(hotResult.first().generalSuggestion != null && hotResult.drop(1).all { it.generalSuggestion == null })
        assertTrue(
            outfitWarmth(coldResult.first().pieces, typeById) > outfitWarmth(hotResult.first().pieces, typeById),
            "Day-0 cold top pick should be warmer than hot top pick",
        )
    }

    // --- candidate generation and laundry ---

    @Test
    fun `logged entry becomes a candidate with its pieces`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id)
        val jeans = SurveyHistoryFixtures.piece(2, jeansType.id)
        val logged = withPieces(entry(1), listOf(tee, jeans))
        val result = RecommendationEngine.recommendOutfits(input(pieces = listOf(tee, jeans), entries = listOf(logged), tempC = 15.0))
        assertTrue(result.any { it.loggedEntry?.entry?.id == 1L && it.pieces.map { p -> p.id } == listOf(1L, 2L) })
    }

    @Test
    fun `entry in laundry is skipped entirely including selfie-only entries`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id)
        val laundryEntry = withPieces(entry(1, laundryUntil = now + 10_000), listOf(tee))
        val selfieLaundry = withPieces(entry(2, laundryUntil = now + 10_000, photoPath = "/tmp/selfie.jpg"), emptyList())
        val cleanSelfie = withPieces(entry(3, photoPath = "/tmp/ok.jpg"), emptyList())
        val result =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(tee), entries = listOf(laundryEntry, selfieLaundry, cleanSelfie), tempC = 15.0),
            )
        assertTrue(result.none { it.loggedEntry?.entry?.id == 1L })
        assertTrue(result.none { it.loggedEntry?.entry?.id == 2L })
        assertTrue(result.any { it.loggedEntry?.entry?.id == 3L && it.selfiePath == "/tmp/ok.jpg" })
    }

    @Test
    fun `laundry piece is replaced by the best same-zone alternative`() {
        val dirtyTee = SurveyHistoryFixtures.piece(1, teeType.id, laundryUntil = now + 10_000)
        val backupTee = SurveyHistoryFixtures.piece(2, teeType.id, material = Material.WOOL)
        val jeans = SurveyHistoryFixtures.piece(3, jeansType.id)
        val logged = withPieces(entry(1), listOf(dirtyTee, jeans))
        val result =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(dirtyTee, backupTee, jeans), entries = listOf(logged), tempC = 15.0),
            )
        val candidate = result.first { it.loggedEntry?.entry?.id == 1L }
        assertEquals(listOf(2L, 3L), candidate.pieces.map { it.id }.sorted())
    }

    @Test
    fun `candidate is skipped when an upper piece is in laundry without alternative`() {
        val dirtyTee = SurveyHistoryFixtures.piece(1, teeType.id, laundryUntil = now + 10_000)
        val jeans = SurveyHistoryFixtures.piece(3, jeansType.id)
        val logged = withPieces(entry(1), listOf(dirtyTee, jeans))
        val result = RecommendationEngine.recommendOutfits(input(pieces = listOf(dirtyTee, jeans), entries = listOf(logged), tempC = 15.0))
        assertTrue(result.none { it.loggedEntry?.entry?.id == 1L })
    }

    @Test
    fun `candidate with archived piece is skipped`() {
        val archivedTee = SurveyHistoryFixtures.piece(1, teeType.id, archived = true)
        val jeans = SurveyHistoryFixtures.piece(3, jeansType.id)
        val logged = withPieces(entry(1), listOf(archivedTee, jeans))
        val result =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(archivedTee, jeans), entries = listOf(logged), tempC = 15.0),
            )
        assertTrue(result.none { it.loggedEntry?.entry?.id == 1L })
    }

    @Test
    fun `band suggestion transitions cleanly across temperature thresholds and extends copy when rainy`() {
        val cold = RecommendationEngine.bandSuggestion(4.9)
        val coolLow = RecommendationEngine.bandSuggestion(5.0)
        val coolHigh = RecommendationEngine.bandSuggestion(11.9)
        val mild = RecommendationEngine.bandSuggestion(12.0)
        val warm = RecommendationEngine.bandSuggestion(18.0)
        val hot = RecommendationEngine.bandSuggestion(24.0)
        val missingDry = RecommendationEngine.bandSuggestion(null, isRainy = false)
        val missingRainy = RecommendationEngine.bandSuggestion(null, isRainy = true)

        assertEquals(coolLow, coolHigh)
        val distinctBands = listOf(cold, coolLow, mild, warm, hot, missingDry)
        assertEquals(distinctBands.size, distinctBands.toSet().size)
        assertTrue(distinctBands.all { it.isNotBlank() })
        assertEquals(missingDry, missingRainy)

        for (temp in listOf(2.0, 8.0, 15.0, 21.0, 28.0)) {
            val dry = RecommendationEngine.bandSuggestion(temp, isRainy = false)
            val rainy = RecommendationEngine.bandSuggestion(temp, isRainy = true)
            assertTrue(rainy.startsWith(dry))
            assertNotEquals(dry, rainy)
            assertTrue(rainy.length > dry.length)
        }
    }

    @Test
    fun `at most three candidates are returned`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id)
        val jeans = SurveyHistoryFixtures.piece(2, jeansType.id)
        val entries = (1..6L).map { withPieces(entry(it), listOf(tee, jeans)) }
        val result =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(tee, jeans), entries = entries, tempC = 15.0),
            )
        assertTrue(result.size <= RecommendationEngine.MAX_CANDIDATES)
    }

    @Test
    fun `missing forecast ranks logged outfits above textual suggestion`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id)
        val jeans = SurveyHistoryFixtures.piece(2, jeansType.id)
        val logged = withPieces(entry(1, WarmthVerdict.PERFECT, tempC = 15.0, score = 5), listOf(tee, jeans))
        val result =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(tee, jeans), entries = listOf(logged), tempC = null),
            )
        assertEquals(2, result.size)
        assertEquals(1L, result[0].loggedEntry?.entry?.id)
        assertNull(result[1].loggedEntry)
        assertEquals(RecommendationEngine.bandSuggestion(null), result[1].generalSuggestion)
    }

    @Test
    fun `partial-wardrobe fallback scores via fallbackRank below logged outfits and stays distinct`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id)
        val logged = withPieces(entry(1, WarmthVerdict.PERFECT, tempC = 20.0, score = 5), listOf(tee))
        val ctx = RecommendationEngine.prepareContext(input(pieces = listOf(tee), entries = listOf(logged), tempC = 20.0))
        val partialFallback =
            OutfitCandidate(
                loggedEntry = null,
                pieces = listOf(tee),
                selfiePath = null,
                generalSuggestion = RecommendationEngine.bandSuggestion(20.0),
            )
        val evaluatedFallback = Scoring.evaluateCandidate(ctx, partialFallback)
        assertEquals(Scoring.fallbackRank(partialFallback), evaluatedFallback.score, 1e-12)
        assertNull(evaluatedFallback.comfort)

        val evaluatedLogged = Scoring.evaluateCandidate(ctx, OutfitCandidate(logged, listOf(tee), null, null))
        val result = SlateSelector.select(ctx, listOf(evaluatedFallback, evaluatedLogged))
        assertEquals(2, result.size)
        assertEquals(1L, result[0].loggedEntry?.entry?.id)
        assertEquals(RecommendationEngine.bandSuggestion(20.0), result[1].generalSuggestion)
        assertEquals(listOf(tee.id), result[1].pieces.map { it.id })
    }

    // --- temperature extraction & penalty ---

    @Test
    fun `entryTemperature prefers feelsLikeC then temperatureC then min-max midpoint then single bound`() {
        assertEquals(9.0, entryTemperature(entry(1, tempC = 12.0, feelsLikeC = 9.0, minTempC = 6.0, maxTempC = 14.0)))
        assertEquals(12.0, entryTemperature(entry(2, tempC = 12.0, feelsLikeC = null, minTempC = 6.0, maxTempC = 14.0)))
        assertEquals(10.0, entryTemperature(entry(3, tempC = null, feelsLikeC = null, minTempC = 6.0, maxTempC = 14.0)))
        assertEquals(6.0, entryTemperature(entry(4, tempC = null, feelsLikeC = null, minTempC = 6.0, maxTempC = null)))
        assertEquals(14.0, entryTemperature(entry(5, tempC = null, feelsLikeC = null, minTempC = null, maxTempC = 14.0)))
        assertNull(entryTemperature(entry(6, tempC = null, feelsLikeC = null, minTempC = null, maxTempC = null)))
    }

    @Test
    fun `temperature penalty is zero within the margin and grows linearly beyond it`() {
        val logged = withPieces(entry(1, tempC = 10.0), listOf(SurveyHistoryFixtures.piece(1, teeType.id)))
        val candidate = OutfitCandidate(logged, logged.pieces, null, null)
        assertEquals(0.0, temperaturePenalty(candidate, 14.0), 1e-9)
        assertEquals(0.25 * 5.0, temperaturePenalty(candidate, 20.0), 1e-9)
        assertEquals(0.25 * 7.0, temperaturePenalty(candidate, 22.0), 1e-9)
        val constructed = OutfitCandidate(null, emptyList(), null, null)
        assertEquals(0.0, temperaturePenalty(constructed, 22.0), 1e-9)
        val noWeather = OutfitCandidate(withPieces(entry(2, tempC = null), emptyList()), emptyList(), null, null)
        assertEquals(0.0, temperaturePenalty(noWeather, 22.0), 1e-9)
    }

    @Test
    fun `logged outfit worn far colder loses to lighter constructed outfit at a warm target`() {
        val jacket1 = SurveyHistoryFixtures.piece(1, jacketType.id, Material.WOOL)
        val jacket2 = SurveyHistoryFixtures.piece(2, jacketType.id, Material.WOOL)
        val tee = SurveyHistoryFixtures.piece(3, teeType.id, Material.COTTON)
        val jeans = SurveyHistoryFixtures.piece(4, jeansType.id, Material.COTTON)
        val logged = withPieces(entry(1, WarmthVerdict.PERFECT, tempC = 4.0, score = 5), listOf(jacket1, jacket2, jeans))
        val result =
            RecommendationEngine.recommendOutfits(
                input(
                    pieces = listOf(jacket1, jacket2, tee, jeans),
                    entries = listOf(logged),
                    tempC = 22.0,
                ),
            )
        assertNull(result.first().loggedEntry)
        assertNull(result.first().generalSuggestion)
        val topPieceIds =
            result
                .first()
                .pieces
                .map { it.id }
                .toSet()
        assertEquals(setOf(tee.id, jeans.id), topPieceIds)
    }

    @Test
    fun `garment outfits are not double-penalised with temperaturePenalty`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id, Material.LINEN)
        val jeans = SurveyHistoryFixtures.piece(2, jeansType.id, Material.COTTON)
        val logged = withPieces(entry(1, WarmthVerdict.PERFECT, tempC = 2.0, score = 5), listOf(tee, jeans))
        val ctx =
            RecommendationEngine.prepareContext(
                input(
                    pieces = listOf(tee, jeans),
                    entries = listOf(logged),
                    tempC = 22.0,
                ),
            )
        val loggedCandidate = OutfitCandidate(logged, listOf(tee, jeans), null, null)
        val constructedCandidate = OutfitCandidate(null, listOf(tee, jeans), null, null)

        assertEquals(
            Scoring.scoreCandidate(ctx, constructedCandidate),
            Scoring.scoreCandidate(ctx, loggedCandidate),
            1e-12,
        )
    }

    @Test
    fun `selfie-only entry is excluded from model fitting while competing via past score and temperature penalty`() {
        val selfieOnly = withPieces(entry(1, WarmthVerdict.PERFECT, tempC = 15.0, score = 5, photoPath = "selfie.jpg"), emptyList())
        val tee = SurveyHistoryFixtures.piece(1, teeType.id)
        val jeans = SurveyHistoryFixtures.piece(2, jeansType.id)

        assertFalse(ComfortModel.isUsableTrainingEntry(selfieOnly))
        val ctx = RecommendationEngine.prepareContext(input(pieces = listOf(tee, jeans), entries = listOf(selfieOnly), tempC = 15.0))
        assertEquals(0, ctx.model.observationCount)

        val lowGarmentPrior =
            ComfortPrior(
                scaler = DefaultComfortPrior.scaler,
                ratingWeights = DoubleArray(FeatureExtractor.CORE_FEATURE_COUNT) { idx -> if (idx == 0) 1.0 else 0.0 },
                thermalWeights = DoubleArray(FeatureExtractor.CORE_FEATURE_COUNT) { idx -> if (idx == 0) 3.0 else 0.0 },
            )
        val result =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(tee, jeans), entries = listOf(selfieOnly), tempC = 15.0),
                prior = lowGarmentPrior,
            )
        val topLoggedId =
            result
                .first()
                .loggedEntry
                ?.entry
                ?.id
        assertEquals(1L, topLoggedId)
        assertEquals("selfie.jpg", result.first().selfiePath)
    }

    // --- display groups ---

    @Test
    fun `groups follow fixed order and full body suppresses base upper and lower while preserving outer layers`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id)
        val jeans = SurveyHistoryFixtures.piece(2, jeansType.id)
        val dress = SurveyHistoryFixtures.piece(3, dressType.id)
        val jacket = SurveyHistoryFixtures.piece(4, jacketType.id, Material.WOOL)
        val split = RecommendationEngine.groupsFor(listOf(tee, jeans), typeById)
        assertEquals(listOf(CoverageZone.UPPER, CoverageZone.LOWER), split.map { it.zone })
        val withDress = RecommendationEngine.groupsFor(listOf(tee, jeans, dress), typeById)
        assertEquals(listOf(CoverageZone.FULL_BODY), withDress.map { it.zone })
        val dressWithJacket = RecommendationEngine.groupsFor(listOf(tee, jeans, dress, jacket), typeById)
        assertEquals(listOf(CoverageZone.UPPER, CoverageZone.FULL_BODY), dressWithJacket.map { it.zone })
        assertEquals(setOf(4L, 3L), dressWithJacket.flatMap { it.pieces }.map { it.id }.toSet())
    }

    @Test
    fun `generated dress-and-jacket candidate reaches display groups with both garment IDs`() {
        val dress = SurveyHistoryFixtures.piece(1, dressType.id, Material.COTTON)
        val jacket = SurveyHistoryFixtures.piece(2, jacketType.id, Material.WOOL)
        val coldInput = input(pieces = listOf(dress, jacket), tempC = 5.0)
        val candidates = CandidateGenerator.generate(RecommendationEngine.prepareContext(coldInput))
        val dressAndJacket = candidates.firstOrNull { it.pieces.map { p -> p.id }.toSet() == setOf(1L, 2L) }
        assertNotNull(dressAndJacket)

        val groups = RecommendationEngine.groupsFor(dressAndJacket.pieces, typeById)
        assertEquals(listOf(CoverageZone.UPPER, CoverageZone.FULL_BODY), groups.map { it.zone })
        assertEquals(setOf(1L, 2L), groups.flatMap { it.pieces }.map { it.id }.toSet())
    }

    @Test
    fun `recommendOutfitsSuspending matches recommendOutfits`() =
        runTest {
            val tee = SurveyHistoryFixtures.piece(1, teeType.id)
            val jacket = SurveyHistoryFixtures.piece(2, jacketType.id, Material.WOOL)
            val jeans = SurveyHistoryFixtures.piece(3, jeansType.id)
            val logged = withPieces(entry(1, WarmthVerdict.PERFECT, tempC = 12.0, score = 5), listOf(tee, jacket, jeans))
            val testInput = input(pieces = listOf(tee, jacket, jeans), entries = listOf(logged), tempC = 12.0)

            assertEquals(RecommendationEngine.recommendOutfits(testInput), RecommendationEngine.recommendOutfitsSuspending(testInput))
        }

    @Test
    fun `prior-weighted ridge evaluates cleanly across all synthetic personas and beats legacy baseline`() {
        for (persona in PersonaKind.entries) {
            val dataset = SyntheticPersonas.generate(persona, seed = 42)
            val additive = EvaluationHarness.evaluate(dataset, EvaluationPolicy.ADDITIVE_LINEAR_V1)
            val ridge = EvaluationHarness.evaluate(dataset, EvaluationPolicy.PRIOR_WEIGHTED_RIDGE)

            assertEquals(1.0, ridge.weatherReversalAccuracy, 1e-9, "Persona $persona should pass weather reversal")
            assertTrue(ridge.overall.mae.isFinite() && ridge.overall.rmse.isFinite(), "Persona $persona metrics must be finite")
            assertTrue(ridge.trainLatencyP95Ms < 50.0, "Persona $persona train p95=${ridge.trainLatencyP95Ms}ms")
            assertTrue(ridge.rankingLatencyP95Ms < 50.0, "Persona $persona ranking p95=${ridge.rankingLatencyP95Ms}ms")
            if (persona != PersonaKind.SPARSE_COLLINEAR) {
                assertTrue(
                    ridge.weatherReversalAccuracy > additive.weatherReversalAccuracy,
                    "Persona $persona: ridge reversal (${ridge.weatherReversalAccuracy}) > additive (${additive.weatherReversalAccuracy})",
                )
                assertTrue(
                    ridge.overall.mae < additive.overall.mae,
                    "Persona $persona: ridge MAE (${ridge.overall.mae}) < additive (${additive.overall.mae})",
                )
                assertTrue(
                    ridge.thermalAccuracy > 0.5,
                    "Persona $persona: expected thermal accuracy > 0.5, got ${ridge.thermalAccuracy}",
                )
            }
        }
    }
}
