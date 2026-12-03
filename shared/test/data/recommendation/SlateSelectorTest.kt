package nl.petrichor.app.data.recommendation

import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SlateSelectorTest {
    private val today = LocalDate(2026, 10, 15)
    private val teeType = SurveyHistoryFixtures.teeType
    private val shirtType = SurveyHistoryFixtures.shirtType
    private val jeansType = SurveyHistoryFixtures.jeansType
    private val capType = SurveyHistoryFixtures.capType
    private val sneakerType = SurveyHistoryFixtures.sneakerType
    private val types = listOf(teeType, shirtType, jeansType, capType, sneakerType)
    private val typeById = types.associateBy { it.id }

    private fun loggedEntry(
        id: Long,
        pieces: List<ClothingPiece>,
        score: Int = 5,
        photoPath: String? = null,
        wornOnDate: LocalDate = today,
        createdAtEpochMs: Long = 1_000L + id,
    ) = OutfitEntryWithPieces(
        entry =
            SurveyHistoryFixtures.entry(
                id = id,
                wornOnDate = wornOnDate,
                tempC = 16.0,
                minTempC = 14.0,
                maxTempC = 18.0,
                score = score,
                verdict = WarmthVerdict.PERFECT,
                surveyedAtEpochMs = createdAtEpochMs,
                photoPath = photoPath,
                createdAtEpochMs = createdAtEpochMs,
            ),
        pieces = pieces,
    )

    private fun context(
        entries: List<OutfitEntryWithPieces> = emptyList(),
        tempC: Double? = 16.0,
    ): RecommendationScoringContext {
        val input =
            RecommendationInput(
                date = today,
                today = today,
                tempC = tempC,
                isRainy = false,
                wardrobePieces = emptyList(),
                clothingTypes = types,
                entries = entries,
            )
        return RecommendationScoringContext(
            input = input,
            pool = emptyList(),
            typeById = typeById,
            model = FittedComfortModel.fromPrior(),
            idealWarmth = 1.0,
        )
    }

    private fun evaluated(
        pieces: List<ClothingPiece>,
        score: Double,
        thermalComfort: Double = 0.9,
        logged: OutfitEntryWithPieces? = null,
        generalSuggestion: String? = null,
    ): EvaluatedCandidate =
        EvaluatedCandidate(
            candidate =
                OutfitCandidate(
                    loggedEntry = logged,
                    pieces = pieces,
                    selfiePath = logged?.entry?.photoPath,
                    generalSuggestion = generalSuggestion,
                ),
            score = score,
            comfort =
                if (pieces.isEmpty() || generalSuggestion != null) {
                    null
                } else {
                    ComfortPrediction(
                        predictedRating = score,
                        thermalSensation = 0.0,
                        thermalComfort = thermalComfort,
                        combinedScore = score,
                    )
                },
        )

    @Test
    fun `deduplicates identical piece sets while preserving distinct selfie-only entries`() {
        val tee = SurveyHistoryFixtures.piece(1L, teeType.id)
        val jeans = SurveyHistoryFixtures.piece(2L, jeansType.id)
        val dupHigh = loggedEntry(1L, listOf(tee, jeans), score = 5)
        val dupLow = loggedEntry(2L, listOf(jeans, tee), score = 3)
        val selfie1 = loggedEntry(3L, emptyList(), score = 5, photoPath = "a.jpg")
        val selfie2 = loggedEntry(4L, emptyList(), score = 4, photoPath = "b.jpg")

        val selected =
            SlateSelector.select(
                context(entries = listOf(dupHigh, dupLow, selfie1, selfie2)),
                listOf(
                    evaluated(listOf(jeans, tee), score = 4.2, logged = dupLow),
                    evaluated(listOf(tee, jeans), score = 4.8, logged = dupHigh),
                    evaluated(emptyList(), score = 4.5, logged = selfie1),
                    evaluated(emptyList(), score = 4.1, logged = selfie2),
                ),
            )

        assertEquals(3, selected.size)
        assertEquals(1L, selected[0].loggedEntry?.entry?.id)
        assertEquals(setOf(3L, 4L), selected.drop(1).mapNotNull { it.loggedEntry?.entry?.id }.toSet())
    }

    @Test
    fun `suggestion-bearing partial fallback is not collapsed into a logged entry sharing the same piece`() {
        val tee = SurveyHistoryFixtures.piece(1L, teeType.id)
        val logged = loggedEntry(1L, listOf(tee), score = 4)

        val selected =
            SlateSelector.select(
                context(entries = listOf(logged)),
                listOf(
                    evaluated(listOf(tee), score = 3.5, logged = logged),
                    evaluated(listOf(tee), score = 1.0, generalSuggestion = RecommendationEngine.bandSuggestion(16.0)),
                ),
            )

        assertEquals(2, selected.size)
        assertEquals(1L, selected[0].loggedEntry?.entry?.id)
        assertEquals(RecommendationEngine.bandSuggestion(16.0), selected[1].generalSuggestion)
        assertEquals(listOf(tee.id), selected[1].pieces.map { it.id })
    }

    @Test
    fun `core-body diversity prevents accessory-only swaps from taking multiple slots`() {
        val tee1 = SurveyHistoryFixtures.piece(1L, teeType.id)
        val tee2 = SurveyHistoryFixtures.piece(2L, teeType.id)
        val shirt = SurveyHistoryFixtures.piece(3L, shirtType.id)
        val jeans = SurveyHistoryFixtures.piece(4L, jeansType.id)
        val cap = SurveyHistoryFixtures.piece(5L, capType.id)
        val sneakers = SurveyHistoryFixtures.piece(6L, sneakerType.id)

        val candidates =
            listOf(
                evaluated(listOf(tee1, jeans), score = 4.9),
                evaluated(listOf(tee1, jeans, cap), score = 4.85),
                evaluated(listOf(tee1, jeans, sneakers), score = 4.80),
                evaluated(listOf(tee2, jeans), score = 4.60),
                evaluated(listOf(shirt, jeans), score = 4.50),
            )

        val selected = SlateSelector.select(context(), candidates)
        val coreKeys = selected.map { SlateSelector.coreBodyKey(it, typeById) }

        assertEquals(3, selected.size)
        assertEquals(3, coreKeys.distinct().size)
        assertEquals(listOf(1L, 4L), coreKeys[0])
        assertEquals(listOf(2L, 4L), coreKeys[1])
        assertEquals(listOf(3L, 4L), coreKeys[2])
    }

    @Test
    fun `slot 3 gives deterministic novelty bonus only to thermally safe outfits with real unlogged pieces`() {
        val tee1 = SurveyHistoryFixtures.piece(1L, teeType.id)
        val tee2 = SurveyHistoryFixtures.piece(2L, teeType.id)
        val tee3 = SurveyHistoryFixtures.piece(3L, teeType.id)
        val novelShirt = SurveyHistoryFixtures.piece(4L, shirtType.id)
        val unsafeNovelShirt = SurveyHistoryFixtures.piece(5L, shirtType.id)
        val jeans = SurveyHistoryFixtures.piece(6L, jeansType.id)

        val history =
            listOf(
                loggedEntry(1L, listOf(tee1, jeans)),
                loggedEntry(2L, listOf(tee2, jeans)),
                loggedEntry(3L, listOf(tee3, jeans)),
            )
        val candidates =
            listOf(
                evaluated(listOf(tee1, jeans), score = 4.80),
                evaluated(listOf(tee2, jeans), score = 4.70),
                evaluated(listOf(tee3, jeans), score = 4.60),
                // Slightly lower base score (4.48), but +0.20 novelty bonus = 4.68 > 4.60 and thermally safe.
                evaluated(listOf(novelShirt, jeans), score = 4.48, thermalComfort = 0.85),
                // Higher base score (4.65) and novel, but thermally unsafe (thermalComfort < 0.40).
                evaluated(listOf(unsafeNovelShirt, jeans), score = 4.65, thermalComfort = 0.25),
            )

        val ctx = context(entries = history)
        val firstRun = SlateSelector.select(ctx, candidates)
        val secondRun = SlateSelector.select(ctx, candidates)

        assertEquals(firstRun, secondRun)
        assertEquals(3, firstRun.size)
        assertTrue(firstRun[2].pieces.any { it.id == novelShirt.id })
    }

    @Test
    fun `virtual negative piece IDs do not trigger slot 3 novelty bonus`() {
        val tee1 = SurveyHistoryFixtures.piece(1L, teeType.id)
        val tee2 = SurveyHistoryFixtures.piece(2L, teeType.id)
        val tee3 = SurveyHistoryFixtures.piece(3L, teeType.id)
        val virtualShirt = SurveyHistoryFixtures.piece(-10L, shirtType.id)
        val jeans = SurveyHistoryFixtures.piece(6L, jeansType.id)

        val history =
            listOf(
                loggedEntry(1L, listOf(tee1, jeans)),
                loggedEntry(2L, listOf(tee2, jeans)),
                loggedEntry(3L, listOf(tee3, jeans)),
            )
        val candidates =
            listOf(
                evaluated(listOf(tee1, jeans), score = 4.80),
                evaluated(listOf(tee2, jeans), score = 4.70),
                evaluated(listOf(tee3, jeans), score = 4.60),
                // Would beat tee3 if virtual piece (-10L) wrongly received +0.20 novelty bonus (4.50 + 0.20 > 4.60).
                evaluated(listOf(virtualShirt, jeans), score = 4.50, thermalComfort = 0.95),
            )

        val selected = SlateSelector.select(context(entries = history), candidates)
        assertEquals(3, selected.size)
        assertTrue(selected[2].pieces.any { it.id == tee3.id })
        assertFalse(selected[2].pieces.any { it.id == virtualShirt.id })
    }

    @Test
    fun `missing temperature disables slot 3 novelty bonus and score gap rejects overly weak novel candidates`() {
        val tee1 = SurveyHistoryFixtures.piece(1L, teeType.id)
        val tee2 = SurveyHistoryFixtures.piece(2L, teeType.id)
        val tee3 = SurveyHistoryFixtures.piece(3L, teeType.id)
        val novelShirt = SurveyHistoryFixtures.piece(4L, shirtType.id)
        val jeans = SurveyHistoryFixtures.piece(6L, jeansType.id)

        val history =
            listOf(
                loggedEntry(1L, listOf(tee1, jeans)),
                loggedEntry(2L, listOf(tee2, jeans)),
                loggedEntry(3L, listOf(tee3, jeans)),
            )

        // 1. tempC == null disables novelty bonus so tee3 (4.60) beats novelShirt (4.50).
        val noTempSelected =
            SlateSelector.select(
                context(entries = history, tempC = null),
                listOf(
                    evaluated(listOf(tee1, jeans), score = 4.80),
                    evaluated(listOf(tee2, jeans), score = 4.70),
                    evaluated(listOf(tee3, jeans), score = 4.60),
                    evaluated(listOf(novelShirt, jeans), score = 4.50, thermalComfort = 0.95),
                ),
            )
        assertTrue(noTempSelected[2].pieces.any { it.id == tee3.id })

        // 2. Score gap > SLOT3_MAX_SCORE_GAP (0.75) excludes novelShirt (3.95 < 4.80 - 0.75 = 4.05).
        val wideGapSelected =
            SlateSelector.select(
                context(entries = history, tempC = 16.0),
                listOf(
                    evaluated(listOf(tee1, jeans), score = 4.80),
                    evaluated(listOf(tee2, jeans), score = 4.70),
                    evaluated(listOf(tee3, jeans), score = 4.10),
                    evaluated(listOf(novelShirt, jeans), score = 3.95, thermalComfort = 0.95),
                ),
            )
        assertTrue(wideGapSelected[2].pieces.any { it.id == tee3.id })
    }

    @Test
    fun `multi-key tie-breaking favours logged then survey score then newer date then newer creation timestamp`() {
        val tee1 = SurveyHistoryFixtures.piece(1L, teeType.id)
        val tee2 = SurveyHistoryFixtures.piece(2L, teeType.id)
        val tee3 = SurveyHistoryFixtures.piece(3L, teeType.id)
        val tee4 = SurveyHistoryFixtures.piece(4L, teeType.id)
        val jeans = SurveyHistoryFixtures.piece(10L, jeansType.id)

        // 1. Logged beats constructed on identical score.
        val loggedSameScore = loggedEntry(1L, listOf(tee1, jeans), score = 3)
        val loggedVsConstructed =
            SlateSelector.select(
                context(),
                listOf(
                    evaluated(listOf(tee2, jeans), score = 4.5, logged = null),
                    evaluated(listOf(tee1, jeans), score = 4.5, logged = loggedSameScore),
                ),
            )
        assertEquals(
            1L,
            loggedVsConstructed
                .first()
                .loggedEntry
                ?.entry
                ?.id,
        )

        // 2. Higher surveyFeelingScore beats newer date, then newer wornOnDate beats newer createdAtEpochMs.
        val highScoreOldDate =
            loggedEntry(10L, listOf(tee1, jeans), score = 5, wornOnDate = LocalDate(2026, 10, 1), createdAtEpochMs = 100L)
        val midScoreNewDateNewer =
            loggedEntry(11L, listOf(tee2, jeans), score = 4, wornOnDate = LocalDate(2026, 10, 10), createdAtEpochMs = 500L)
        val midScoreNewDateOlder =
            loggedEntry(12L, listOf(tee3, jeans), score = 4, wornOnDate = LocalDate(2026, 10, 10), createdAtEpochMs = 200L)
        val midScoreOlderDate =
            loggedEntry(13L, listOf(tee4, jeans), score = 4, wornOnDate = LocalDate(2026, 10, 5), createdAtEpochMs = 999L)

        val history = listOf(highScoreOldDate, midScoreNewDateNewer, midScoreNewDateOlder, midScoreOlderDate)
        val ordered =
            SlateSelector.select(
                context(entries = history),
                listOf(
                    evaluated(listOf(tee4, jeans), score = 4.5, logged = midScoreOlderDate),
                    evaluated(listOf(tee3, jeans), score = 4.5, logged = midScoreNewDateOlder),
                    evaluated(listOf(tee2, jeans), score = 4.5, logged = midScoreNewDateNewer),
                    evaluated(listOf(tee1, jeans), score = 4.5, logged = highScoreOldDate),
                ),
            )
        assertEquals(listOf(10L, 11L, 12L), ordered.mapNotNull { it.loggedEntry?.entry?.id })
    }
}
