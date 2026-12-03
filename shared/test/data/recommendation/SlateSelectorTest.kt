package nl.petrichor.app.data.recommendation

import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingSupertype
import nl.petrichor.app.data.wardrobe.ClothingType
import nl.petrichor.app.data.wardrobe.Material
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SlateSelectorTest {
    private val today = LocalDate(2026, 10, 15)
    private val teeType = ClothingType(id = 1L, name = "T-Shirts", supertype = ClothingSupertype.UPPER_BODY)
    private val shirtType = ClothingType(id = 2L, name = "Shirts", supertype = ClothingSupertype.UPPER_BODY)
    private val jeansType = ClothingType(id = 3L, name = "Jeans", supertype = ClothingSupertype.LOWER_BODY)
    private val capType = ClothingType(id = 4L, name = "Caps", supertype = ClothingSupertype.HEADWEAR)
    private val sneakerType = ClothingType(id = 5L, name = "Sneakers", supertype = ClothingSupertype.FOOTWEAR)
    private val types = listOf(teeType, shirtType, jeansType, capType, sneakerType)
    private val typeById = types.associateBy { it.id }

    private fun piece(
        id: Long,
        typeId: Long,
        material: Material = Material.COTTON,
    ) = ClothingPiece(
        id = id,
        name = "p$id",
        typeId = typeId,
        material = material,
        notes = null,
        imagePath = "",
        thumbnailPath = "",
    )

    private fun loggedEntry(
        id: Long,
        pieces: List<ClothingPiece>,
        score: Int = 5,
        photoPath: String? = null,
    ) = OutfitEntryWithPieces(
        entry =
            OutfitEntry(
                id = id,
                wornOnDate = today,
                photoPath = photoPath,
                notes = null,
                temperatureC = 16.0,
                feelsLikeC = 16.0,
                minTempC = 14.0,
                maxTempC = 18.0,
                weatherDescription = "Clear",
                weatherIcon = "01d",
                isRainy = false,
                surveyFeelingScore = score,
                surveyWarmthVerdict = WarmthVerdict.PERFECT,
                surveyedAtEpochMs = 1_000L + id,
                createdAtEpochMs = 1_000L + id,
            ),
        pieces = pieces,
    )

    private fun context(
        entries: List<OutfitEntryWithPieces> = emptyList(),
        mode: RecommendationMode = RecommendationMode.MODEL,
    ): RecommendationScoringContext {
        val input =
            RecommendationInput(
                date = today,
                today = today,
                tempC = 16.0,
                isRainy = false,
                wardrobePieces = emptyList(),
                clothingTypes = types,
                entries = entries,
                surveyedCount = entries.size,
                modelState = null,
            )
        return RecommendationScoringContext(
            input = input,
            pool = emptyList(),
            typeById = typeById,
            mode = mode,
            decodedModel = DecodedModel.fromPrior(),
            idealWarmth = 1.0,
        )
    }

    private fun evaluated(
        pieces: List<ClothingPiece>,
        score: Double,
        thermalComfort: Double = 0.9,
        logged: OutfitEntryWithPieces? = null,
    ): EvaluatedCandidate =
        EvaluatedCandidate(
            candidate =
                OutfitCandidate(
                    loggedEntry = logged,
                    pieces = pieces,
                    selfiePath = logged?.entry?.photoPath,
                    generalSuggestion = null,
                    source = RecommendationSource.MODEL,
                ),
            score = score,
            comfort =
                if (pieces.isEmpty()) {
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
        val tee = piece(1L, teeType.id)
        val jeans = piece(2L, jeansType.id)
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
    fun `core-body diversity prevents accessory-only swaps from taking multiple slots`() {
        val tee1 = piece(1L, teeType.id)
        val tee2 = piece(2L, teeType.id)
        val shirt = piece(3L, shirtType.id)
        val jeans = piece(4L, jeansType.id)
        val cap = piece(5L, capType.id)
        val sneakers = piece(6L, sneakerType.id)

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
    fun `slot 3 gives deterministic novelty bonus only to thermally safe outfits with unlogged pieces`() {
        val tee1 = piece(1L, teeType.id)
        val tee2 = piece(2L, teeType.id)
        val tee3 = piece(3L, teeType.id)
        val novelShirt = piece(4L, shirtType.id)
        val unsafeNovelShirt = piece(5L, shirtType.id)
        val jeans = piece(6L, jeansType.id)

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
}
