package nl.petrichor.app.data.recommendation

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.outfit.FakeOutfitDao
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.jacketType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.jeansType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.piece
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.sweaterType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.teeType
import nl.petrichor.app.data.wardrobe.FakeClothingDao
import nl.petrichor.app.data.wardrobe.Material
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DefaultWardrobeAdaptationTest {
    private val realTee = piece(1, teeType.id)
    private val realJeans = piece(2, jeansType.id)
    private val realJacket = piece(3, jacketType.id, Material.WOOL)
    private val realSweater = piece(4, sweaterType.id, Material.WOOL)

    @Test
    fun `empty unseeded wardrobe gets wearable warm and cool slates without database writes`() =
        runTest {
            val clothingDao = FakeClothingDao().apply { types.value = emptyList() }
            val outfitDao = FakeOutfitDao()
            val emptyWardrobe =
                coldStartInput(4.0, clothingDao.getAll().first(), clothingDao.getTypes().first()).copy(
                    entries = outfitDao.getAll().first(),
                    surveyedCount = outfitDao.countSurveyed().first(),
                    modelState = outfitDao.getModelState(),
                )

            val cold = RecommendationEngine.recommendOutfits(emptyWardrobe)
            val hot = RecommendationEngine.recommendOutfits(emptyWardrobe.copy(tempC = 28.0))
            for (slate in listOf(cold, hot)) {
                assertEquals(3, slate.size)
                for (candidate in slate) {
                    assertEquals(RecommendationSource.PRIOR, candidate.source)
                    assertTrue(candidate.pieces.all { it.id < 0L && it.imagePath.startsWith("default:") })
                    val zones = RecommendationEngine.groupsFor(candidate.pieces, emptyMap()).map { it.zone }.toSet()
                    assertTrue(setOf(CoverageZone.UPPER, CoverageZone.LOWER).all { it in zones }, "Missing body coverage: $zones")
                }
            }

            assertTrue(clothingDao.getAll().first().isEmpty())
            assertTrue(clothingDao.inserted.isEmpty())
            assertTrue(outfitDao.getAll().first().isEmpty())
            assertTrue(outfitDao.insertedEntries.isEmpty())
            assertTrue(outfitDao.insertedLinks.isEmpty())
            assertEquals(null, outfitDao.getModelState())
        }

    @Test
    fun `an empty wardrobe gets a jacket mid layer and jeans in slot one at four degrees`() {
        val coldTypes = defaultTypeNames(RecommendationEngine.recommendOutfits(coldStartInput(4.0)).first())
        assertTrue("Jackets" in coldTypes && "Jeans" in coldTypes, "Cold outfit types: $coldTypes")
        assertTrue(coldTypes.any { it == "Sweaters" || it == "Hoodies" }, "Cold outfit types: $coldTypes")
    }

    @Test
    fun `an empty wardrobe gets a light top and shorts in slot one at twenty eight degrees`() {
        val hotTypes = defaultTypeNames(RecommendationEngine.recommendOutfits(coldStartInput(28.0)).first())
        assertTrue("Shorts" in hotTypes && hotTypes.any { it == "T-Shirts" || it == "Shirts" }, "Hot outfit types: $hotTypes")
        assertTrue(hotTypes.none { it in setOf("Jackets", "Sweaters", "Hoodies") }, "Hot outfit types: $hotTypes")
    }

    @Test
    fun `a first real top replaces the default bases while virtual bottoms still cover the lower body`() {
        val input = coldStartInput(20.0, listOf(realTee), listOf(teeType))
        val candidates = RecommendationEngine.recommendOutfits(input)

        assertTrue(candidates.isNotEmpty())
        for (candidate in candidates) {
            assertTrue(realTee in candidate.pieces)
            assertTrue(defaultTypeNames(candidate).any { it == "Jeans" || it == "Shorts" })
            assertTrue(defaultTypeNames(candidate).none { it == "T-Shirts" || it == "Shirts" || it == "Caps" })
        }
    }

    @Test
    fun `defaults step aside as the wardrobe covers each weather critical role`() {
        val wardrobe = listOf(realTee, realJeans, realJacket)
        val types = listOf(teeType, jeansType, jacketType)
        val mildInput = coldStartInput(15.0, wardrobe, types)
        val mild = RecommendationEngine.recommendOutfits(mildInput)
        assertTrue(mild.isNotEmpty())
        assertTrue(mild.flatMap { it.pieces }.none { it.isDefaultPiece })

        val coldInput = mildInput.copy(tempC = 4.0)
        val partialCold = RecommendationEngine.recommendOutfits(coldInput)
        val backfilledTypes = partialCold.flatMap(::defaultTypeNames).toSet()
        assertTrue(backfilledTypes.isNotEmpty())
        assertTrue(backfilledTypes.all { it == "Sweaters" || it == "Hoodies" })

        val completeCold =
            RecommendationEngine.recommendOutfits(
                coldInput.copy(wardrobePieces = wardrobe + realSweater, clothingTypes = types + sweaterType),
            )
        assertTrue(completeCold.isNotEmpty())
        assertTrue(completeCold.flatMap { it.pieces }.none { it.isDefaultPiece })
    }

    @Test
    fun `a dirty logged top is skipped without a real replacement and replaced when one is available`() {
        val dirtyTee = realTee.copy(laundryUntilEpochMs = 2L)
        val logged = SurveyHistoryFixtures.surveyedEntry(1, -1, 20.0, listOf(dirtyTee, realJeans), 5, WarmthVerdict.PERFECT)
        val input =
            coldStartInput(20.0, listOf(dirtyTee, realJeans), listOf(teeType, jeansType)).copy(
                entries = listOf(logged),
                surveyedCount = 1,
            )

        val backfilled = RecommendationEngine.recommendOutfits(input)
        assertTrue(backfilled.none { it.loggedEntry != null })
        assertTrue(backfilled.any { candidate -> candidate.pieces.any { it.isDefaultPiece } })

        val cleanTee = piece(5, teeType.id)
        val withReplacement = RecommendationEngine.recommendOutfits(input.copy(wardrobePieces = input.wardrobePieces + cleanTee))
        val loggedCandidate = assertNotNull(withReplacement.firstOrNull { it.loggedEntry?.entry?.id == logged.entry.id })
        assertEquals(setOf(cleanTee, realJeans), loggedCandidate.pieces.toSet())
    }

    private fun defaultTypeNames(candidate: OutfitCandidate): Set<String> =
        candidate.pieces
            .filter { it.isDefaultPiece }
            .map { DefaultWardrobeCatalogue.fallbackTypeById.getValue(it.typeId).name }
            .toSet()
}
