package nl.petrichor.app.data.recommendation

import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.model.ComfortModel
import nl.petrichor.app.data.recommendation.model.ComfortPrior
import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.scoring.Scoring
import nl.petrichor.app.data.recommendation.scoring.entryTemperature
import nl.petrichor.app.data.recommendation.scoring.temperaturePenalty
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        pieces: List<ClothingPiece>,
        tempC: Double?,
        entries: List<OutfitEntryWithPieces> = emptyList(),
    ) = SurveyHistoryFixtures.input(
        pieces = pieces,
        tempC = tempC,
        typeById = typeById,
        entries = entries,
        nowEpochMs = now,
    )

    // --- Day-0 prior scoring ---

    @Test
    fun `day-0 recommendations use ComfortPrior directly when wardrobe is complete`() {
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
        val result = RecommendationEngine.recommendOutfits(input(pieces = listOf(tee, jeans), entries = listOf(logged), tempC = 20.0))
        assertTrue(result.any { it.loggedEntry?.entry?.id == 1L && it.pieces.map { p -> p.id } == listOf(1L, 2L) })
    }

    @Test
    fun `entry in laundry is skipped entirely including selfie-only entries`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id)
        val laundryEntry = withPieces(entry(1, laundryUntil = now + 10_000), listOf(tee))
        val selfieLaundry = withPieces(entry(2, laundryUntil = now + 10_000, photoPath = "/tmp/selfie.jpg"), emptyList())
        val cleanSelfie = withPieces(entry(3, tempC = 20.0, score = 5, photoPath = "/tmp/ok.jpg"), emptyList())
        val blankEntry = withPieces(entry(4, tempC = 20.0, score = 5, photoPath = null), emptyList())
        val result =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(tee), entries = listOf(laundryEntry, selfieLaundry, cleanSelfie, blankEntry), tempC = 20.0),
            )
        assertTrue(result.none { it.loggedEntry?.entry?.id == 1L })
        assertTrue(result.none { it.loggedEntry?.entry?.id == 2L })
        assertTrue(result.any { it.loggedEntry?.entry?.id == 3L && it.selfiePath == "/tmp/ok.jpg" })
        assertTrue(result.none { it.loggedEntry?.entry?.id == 4L })
    }

    @Test
    fun `laundry piece is replaced by the best same-zone alternative`() {
        val dirtyTee = SurveyHistoryFixtures.piece(1, teeType.id, laundryUntil = now + 10_000)
        val backupTee = SurveyHistoryFixtures.piece(2, teeType.id, material = Material.WOOL)
        val jeans = SurveyHistoryFixtures.piece(3, jeansType.id)
        val logged = withPieces(entry(1), listOf(dirtyTee, jeans))
        val result =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(dirtyTee, backupTee, jeans), entries = listOf(logged), tempC = 20.0),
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
    fun `missing forecast returns logged outfits only without constructing synthetic advice`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id)
        val jeans = SurveyHistoryFixtures.piece(2, jeansType.id)
        val logged = withPieces(entry(1, WarmthVerdict.PERFECT, tempC = 15.0, score = 5), listOf(tee, jeans))
        val result =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(tee, jeans), entries = listOf(logged), tempC = null),
            )
        assertEquals(1, result.size)
        val loggedId =
            result
                .single()
                .loggedEntry
                ?.entry
                ?.id
        assertEquals(1L, loggedId)

        val noLogged =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(tee, jeans), entries = emptyList(), tempC = null),
            )
        assertTrue(noLogged.isEmpty())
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
        val candidate = OutfitCandidate(logged, logged.pieces, null)
        assertEquals(0.0, temperaturePenalty(candidate, 14.0), 1e-9)
        assertEquals(0.25 * 5.0, temperaturePenalty(candidate, 20.0), 1e-9)
        assertEquals(0.25 * 7.0, temperaturePenalty(candidate, 22.0), 1e-9)
        val constructed = OutfitCandidate(null, emptyList(), null)
        assertEquals(0.0, temperaturePenalty(constructed, 22.0), 1e-9)
        val noWeather = OutfitCandidate(withPieces(entry(2, tempC = null), emptyList()), emptyList(), null)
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
        val loggedCandidate = OutfitCandidate(logged, listOf(tee, jeans), null)
        val constructedCandidate = OutfitCandidate(null, listOf(tee, jeans), null)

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
        val candidates =
            RecommendationEngine.generateCandidates(
                RecommendationEngine.prepareContext(coldInput),
                augmentWithDefaults = false,
            )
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

    // --- piece-aware warmth learning ---

    @Test
    fun `identical-spec jackets with opposite warmth verdicts swap recommendations between cold and mild weather`() {
        val vestType = SurveyHistoryFixtures.vestType
        val localTypeById = typeById + (vestType.id to vestType)
        val tee = SurveyHistoryFixtures.piece(1, teeType.id, Material.COTTON, "Tee")
        val lightVest = SurveyHistoryFixtures.piece(5, vestType.id, Material.LINEN, "Light Vest")
        val jacketA = SurveyHistoryFixtures.piece(2, jacketType.id, Material.POLYESTER, "Warm Parka")
        val jacketB = SurveyHistoryFixtures.piece(3, jacketType.id, Material.POLYESTER, "Light Shell")
        val jeans = SurveyHistoryFixtures.piece(4, jeansType.id, Material.COTTON, "Jeans")
        val wardrobe = listOf(tee, lightVest, jacketA, jacketB, jeans)

        // Log Jacket A as TOO_WARM and Jacket B as TOO_COLD at 10C with identical feeling scores so
        // only learned effective warmth separates them.
        val history =
            (0 until 5).flatMap { idx ->
                listOf(
                    SurveyHistoryFixtures.surveyedEntry(
                        id = idx * 2L + 1L,
                        dayOffset = idx * 2,
                        tempC = 10.0,
                        pieces = listOf(tee, jacketA, jeans),
                        score = 3,
                        verdict = WarmthVerdict.TOO_WARM,
                    ),
                    SurveyHistoryFixtures.surveyedEntry(
                        id = idx * 2L + 2L,
                        dayOffset = idx * 2 + 1,
                        tempC = 10.0,
                        pieces = listOf(tee, jacketB, jeans),
                        score = 3,
                        verdict = WarmthVerdict.TOO_COLD,
                    ),
                )
            }

        val coldSlate =
            RecommendationEngine.recommendOutfits(
                SurveyHistoryFixtures.input(pieces = wardrobe, tempC = 2.0, typeById = localTypeById, entries = history, nowEpochMs = now),
            )
        val mildSlate =
            RecommendationEngine.recommendOutfits(
                SurveyHistoryFixtures.input(pieces = wardrobe, tempC = 14.0, typeById = localTypeById, entries = history, nowEpochMs = now),
            )

        assertTrue(
            jacketA in coldSlate.first().pieces && jacketB !in coldSlate.first().pieces,
            "Expected warmer-learned Jacket A in Slot 1 at 2C, got ${coldSlate.first().pieces.map { it.name }}",
        )
        assertTrue(
            jacketB in mildSlate.first().pieces && jacketA !in mildSlate.first().pieces,
            "Expected cooler-learned Jacket B in Slot 1 at 14C, got ${mildSlate.first().pieces.map { it.name }}",
        )
    }

    @Test
    fun `anomalous warm jacket does not distort recommendations or target warmth for unrelated outfits`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id, Material.COTTON, "Tee")
        val sweater = SurveyHistoryFixtures.piece(2, sweaterType.id, Material.WOOL, "Sweater", warmthLevel = 3)
        val anomalousParka = SurveyHistoryFixtures.piece(3, jacketType.id, Material.POLYESTER, "Heavy Parka", warmthLevel = 2)
        val jeans = SurveyHistoryFixtures.piece(4, jeansType.id, Material.COTTON, "Jeans")
        val shorts = SurveyHistoryFixtures.piece(5, shortsType.id, Material.COTTON, "Shorts")
        val wardrobe = listOf(tee, sweater, anomalousParka, jeans, shorts)

        val baselineHistory =
            listOf(
                SurveyHistoryFixtures.surveyedEntry(1L, 0, 12.0, listOf(tee, sweater, jeans), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(2L, 1, 12.0, listOf(tee, sweater, jeans), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(3L, 2, 13.0, listOf(tee, sweater, jeans), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(4L, 3, 24.0, listOf(tee, shorts), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(5L, 4, 25.0, listOf(tee, shorts), 5, WarmthVerdict.PERFECT),
            )
        val anomalousLogs =
            (0 until 4).map { idx ->
                SurveyHistoryFixtures.surveyedEntry(
                    id = 20L + idx,
                    dayOffset = 10 + idx,
                    tempC = 12.0,
                    pieces = listOf(tee, anomalousParka, jeans),
                    score = 2,
                    verdict = WarmthVerdict.TOO_WARM,
                )
            }

        val baselineCtx = RecommendationEngine.prepareContext(input(pieces = wardrobe, tempC = 12.0, entries = baselineHistory))
        val anomalyCtx =
            RecommendationEngine.prepareContext(input(pieces = wardrobe, tempC = 12.0, entries = baselineHistory + anomalousLogs))

        assertTrue(
            anomalyCtx.model.effectiveWarmth(anomalousParka, jacketType) >
                baselineCtx.model.effectiveWarmth(anomalousParka, jacketType),
            "Anomalous parka should absorb its own TOO_WARM residual into effectiveWarmth",
        )
        assertTrue(
            abs(anomalyCtx.idealWarmth - baselineCtx.idealWarmth) < 0.25,
            "Unrelated target warmth should stay close to baseline: ${anomalyCtx.idealWarmth} vs ${baselineCtx.idealWarmth}",
        )

        val slateAt12 =
            RecommendationEngine.recommendOutfits(
                input(pieces = wardrobe, tempC = 12.0, entries = baselineHistory + anomalousLogs),
            )
        assertTrue(
            sweater in slateAt12.first().pieces && jeans in slateAt12.first().pieces,
            "Expected unrelated sweater + jeans outfit to remain Slot 1 at 12C, got ${slateAt12.first().pieces.map { it.name }}",
        )
        assertFalse(anomalousParka in slateAt12.first().pieces)
    }

    @Test
    fun `very warm learned parka preserves region independence and never causes shorts in winter`() {
        val tee = SurveyHistoryFixtures.piece(1, teeType.id, Material.COTTON, "Tee")
        val parka = SurveyHistoryFixtures.piece(2, jacketType.id, Material.WOOL, "Arctic Parka", warmthLevel = 5)
        val jeans = SurveyHistoryFixtures.piece(3, jeansType.id, Material.COTTON, "Jeans")
        val shorts = SurveyHistoryFixtures.piece(4, shortsType.id, Material.LINEN, "Shorts")
        val wardrobe = listOf(tee, parka, jeans, shorts)

        val history =
            (0 until 6).map { idx ->
                SurveyHistoryFixtures.surveyedEntry(
                    id = idx + 1L,
                    dayOffset = idx,
                    tempC = 2.0,
                    pieces = listOf(tee, parka, jeans),
                    score = 3,
                    verdict = WarmthVerdict.TOO_WARM,
                )
            }

        val winterInput = input(pieces = wardrobe, tempC = 2.0, entries = history)
        val winterCtx = RecommendationEngine.prepareContext(winterInput)
        val (_, shortsLower) = Scoring.scoreBodyRegions(listOf(tee, parka, shorts), winterCtx, 2.0)
        val (_, jeansLower) = Scoring.scoreBodyRegions(listOf(tee, parka, jeans), winterCtx, 2.0)
        assertTrue(jeansLower > shortsLower, "Jeans lower score ($jeansLower) must beat shorts ($shortsLower) in winter")

        val withJeansScore = Scoring.scoreCandidate(winterCtx, OutfitCandidate(null, listOf(tee, parka, jeans), null))
        val withShortsScore = Scoring.scoreCandidate(winterCtx, OutfitCandidate(null, listOf(tee, parka, shorts), null))
        assertTrue(withJeansScore > withShortsScore)

        val slate = RecommendationEngine.recommendOutfits(winterInput)
        assertTrue(jeans in slate.first().pieces)
        assertTrue(slate.none { candidate -> shorts in candidate.pieces })
    }

    @Test
    fun `prior-weighted ridge evaluates cleanly across all synthetic personas and beats legacy baseline`() {
        for (persona in PersonaKind.entries) {
            val dataset = SyntheticPersonas.generate(persona, seed = 42)
            val additive = EvaluationHarness.evaluate(dataset, EvaluationPolicy.ADDITIVE_LINEAR_V1)
            val ridge = EvaluationHarness.evaluate(dataset, EvaluationPolicy.PRIOR_WEIGHTED_RIDGE)

            assertEquals(1.0, ridge.weatherReversalAccuracy, 1e-9, "Persona $persona should pass weather reversal")
            assertTrue(ridge.overall.mae.isFinite() && ridge.overall.rmse.isFinite(), "Persona $persona metrics must be finite")
            assertTrue(ridge.trainLatencyP95Ms < 500.0, "Persona $persona train p95=${ridge.trainLatencyP95Ms}ms")
            assertTrue(ridge.rankingLatencyP95Ms < 500.0, "Persona $persona ranking p95=${ridge.rankingLatencyP95Ms}ms")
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
