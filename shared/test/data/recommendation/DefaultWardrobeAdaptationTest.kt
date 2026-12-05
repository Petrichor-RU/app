package nl.petrichor.app.data.recommendation

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.outfit.FakeOutfitDao
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.capType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.dressType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.jacketType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.jeansType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.piece
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.shortsType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.sneakerType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.sweaterType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.teeType
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.FakeClothingDao
import nl.petrichor.app.data.wardrobe.Material
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
                coldStartInput(4.0, clothingDao.getAll().first(), clothingDao.getTypesWithSupertypes().first()).copy(
                    entries = outfitDao.getAll().first(),
                )

            val cold = RecommendationEngine.recommendOutfits(emptyWardrobe)
            val hot = RecommendationEngine.recommendOutfits(emptyWardrobe.copy(tempC = 28.0))
            for (slate in listOf(cold, hot)) {
                assertEquals(3, slate.size)
                for (candidate in slate) {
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
                coldInput.copy(
                    wardrobePieces = wardrobe + realSweater,
                    typeById = (types + sweaterType).associateBy { it.id },
                ),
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
            )

        val backfilled = RecommendationEngine.recommendOutfits(input)
        assertTrue(backfilled.none { it.loggedEntry != null })
        assertTrue(backfilled.any { candidate -> candidate.pieces.any { it.isDefaultPiece } })

        val cleanTee = piece(5, teeType.id)
        val withReplacement = RecommendationEngine.recommendOutfits(input.copy(wardrobePieces = input.wardrobePieces + cleanTee))
        val loggedCandidate = assertNotNull(withReplacement.firstOrNull { it.loggedEntry?.entry?.id == logged.entry.id })
        assertEquals(setOf(cleanTee, realJeans), loggedCandidate.pieces.toSet())
    }

    @Test
    fun `full role coverage preserves PET-49 candidate options and ordering without sample pieces`() {
        val personalShorts = piece(5, shortsType.id, Material.COTTON)
        val personalDress = piece(6, dressType.id, Material.COTTON)
        val personalSneakers = piece(7, sneakerType.id, Material.LEATHER)
        val wardrobe = listOf(realTee, realSweater, realJacket, realJeans, personalShorts, personalDress, personalSneakers)
        val types = listOf(teeType, sweaterType, jacketType, jeansType, shortsType, dressType, sneakerType)
        val input = coldStartInput(3.0, wardrobe, types)

        val context = RecommendationEngine.prepareContext(input, PopulationPrior.prior)
        val unaugmented = CandidateGenerator.generate(context)
        val augmented =
            CandidateGenerator.generate(context) { pool, typeMap ->
                DefaultWardrobeCatalogue.augmentConstructedPool(pool, typeMap, 3.0, false, context.idealWarmth) to typeMap
            }

        assertEquals(unaugmented, augmented)
        assertTrue(augmented.any { it.pieces.map { p -> p.id }.toSet() == setOf(realTee.id, realJeans.id) })
        assertTrue(augmented.any { c -> c.pieces.any { it.id == personalShorts.id } })
        assertTrue(augmented.any { c -> c.pieces.any { it.id == personalDress.id } })
        assertTrue(augmented.any { c -> c.pieces.none { it.id == personalSneakers.id } })
        assertTrue(augmented.flatMap { it.pieces }.none { it.isDefaultPiece })
    }

    @Test
    fun `sample backfill leaves personal footwear optional and counts full-body as upper and lower coverage`() {
        val personalSneakers = piece(5, sneakerType.id, Material.LEATHER)
        val partialInput = coldStartInput(20.0, listOf(realTee, personalSneakers), listOf(teeType, sneakerType))
        val partialContext = RecommendationEngine.prepareContext(partialInput, PopulationPrior.prior)
        val partialCandidates =
            CandidateGenerator.generate(partialContext) { pool, typeMap ->
                DefaultWardrobeCatalogue.augmentConstructedPool(pool, typeMap, 20.0, false, partialContext.idealWarmth) to typeMap
            }
        assertTrue(partialCandidates.any { c -> c.pieces.any { it.isDefaultPiece } && c.pieces.none { it.id == personalSneakers.id } })
        assertTrue(partialCandidates.any { c -> c.pieces.any { it.isDefaultPiece } && c.pieces.any { it.id == personalSneakers.id } })

        val personalDress = piece(6, dressType.id, Material.COTTON)
        val dressWardrobe = listOf(personalDress, realTee, realJeans)
        val dressTypes = listOf(dressType, teeType, jeansType)
        val coolDressInput = coldStartInput(10.0, dressWardrobe, dressTypes)
        val coolContext = RecommendationEngine.prepareContext(coolDressInput, PopulationPrior.prior)
        val augmentedPool =
            DefaultWardrobeCatalogue.augmentConstructedPool(
                coolContext.pool,
                coolContext.typeById,
                10.0,
                isRainy = false,
                idealWarmth = coolContext.idealWarmth,
            )
        val sampleRoles =
            augmentedPool
                .filter { it.isDefaultPiece }
                .map { DefaultWardrobeCatalogue.fallbackTypeById.getValue(it.typeId).name }
                .toSet()
        assertFalse("T-Shirts" in sampleRoles || "Shirts" in sampleRoles || "Jeans" in sampleRoles)
        assertTrue("Jackets" in sampleRoles && ("Sweaters" in sampleRoles || "Hoodies" in sampleRoles))
    }

    @Test
    fun `synchronous and suspending entry points match and gate first-slot summary on usable surveys`() =
        runTest {
            val wardrobe = listOf(realTee, realJeans, realJacket, realSweater)
            val types = listOf(teeType, jeansType, jacketType, sweaterType)
            val coldStart = coldStartInput(15.0, wardrobe, types)

            val syncSlate = RecommendationEngine.recommendOutfits(coldStart)
            val asyncSlate = RecommendationEngine.recommendOutfitsSuspending(coldStart)
            assertEquals(syncSlate, asyncSlate)
            assertEquals(RecommendationEngine.bandSuggestion(15.0, isRainy = false), syncSlate.first().generalSuggestion)
            assertTrue(syncSlate.drop(1).all { it.generalSuggestion == null })

            // Unusable survey (missing feeling score) still counts as zero usable observations.
            val unusable =
                OutfitEntryWithPieces(
                    SurveyHistoryFixtures.entry(id = 10L, tempC = 15.0, score = null, verdict = null),
                    listOf(realTee, realJeans),
                )
            val withUnusable = RecommendationEngine.recommendOutfits(coldStart.copy(entries = listOf(unusable)))
            assertNotNull(withUnusable.first().generalSuggestion)

            // First usable survey clears the first-use summary.
            val usable = SurveyHistoryFixtures.surveyedEntry(11L, -1, 15.0, listOf(realTee, realJeans), 4, WarmthVerdict.PERFECT)
            val afterSurvey = RecommendationEngine.recommendOutfits(coldStart.copy(entries = listOf(usable)))
            assertNull(afterSurvey.first().generalSuggestion)

            // Missing weather keeps logged/textual fallback without injecting sample pieces.
            val noWeather = RecommendationEngine.recommendOutfits(coldStart.copy(tempC = null))
            assertTrue(noWeather.flatMap { it.pieces }.none { it.isDefaultPiece })
            assertEquals(RecommendationEngine.bandSuggestion(null), noWeather.first().generalSuggestion)
        }

    @Test
    fun `sample shorts are withheld in cold weather and cool rain while staying eligible when warm`() {
        val coldDry = RecommendationEngine.recommendOutfits(coldStartInput(12.0, isRainy = false))
        assertTrue(coldDry.flatMap(::defaultTypeNames).none { it == "Shorts" }, "Unexpected sample shorts at 12C dry")
        assertTrue("Jeans" in defaultTypeNames(coldDry.first()))

        val coolRainy = RecommendationEngine.recommendOutfits(coldStartInput(15.0, isRainy = true))
        assertTrue(coolRainy.flatMap(::defaultTypeNames).none { it == "Shorts" }, "Unexpected sample shorts at 15C rainy")

        val mildRainy = RecommendationEngine.recommendOutfits(coldStartInput(20.0, isRainy = true))
        assertTrue(mildRainy.flatMap(::defaultTypeNames).none { it == "Shorts" }, "Unexpected sample shorts at 20C rainy")
    }

    @Test
    fun `rainy mild forecast offers a sample jacket when wardrobe has a sweater but no outer layer`() {
        val wardrobe = listOf(realTee, realSweater, realJeans)
        val types = listOf(teeType, sweaterType, jeansType, jacketType)
        val typeMap = types.associateBy { it.id }
        val rainyInput = coldStartInput(16.0, wardrobe, types, isRainy = true)
        val context = RecommendationEngine.prepareContext(rainyInput, PopulationPrior.prior)
        val augmentedPool =
            DefaultWardrobeCatalogue.augmentConstructedPool(
                context.pool,
                context.typeById,
                16.0,
                isRainy = true,
                idealWarmth = context.idealWarmth,
            )
        val addedTypes =
            augmentedPool
                .filter { it.isDefaultPiece }
                .map { typeMap[it.typeId]?.name ?: DefaultWardrobeCatalogue.fallbackTypeById.getValue(it.typeId).name }
                .toSet()
        assertEquals(setOf("Jackets"), addedTypes)

        val withRealJacket =
            DefaultWardrobeCatalogue.augmentConstructedPool(
                context.pool + realJacket,
                context.typeById,
                16.0,
                isRainy = true,
                idealWarmth = context.idealWarmth,
            )
        assertTrue(withRealJacket.none { it.isDefaultPiece })
    }

    @Test
    fun `all-archived wardrobe falls back to sample outfits without sample headwear once populated`() {
        val archivedCap = piece(9, capType.id, archived = true)
        val archivedOnly = coldStartInput(20.0, listOf(archivedCap), listOf(capType))
        val slate = RecommendationEngine.recommendOutfits(archivedOnly)
        assertEquals(3, slate.size)
        assertTrue(slate.all { c -> c.pieces.all { it.isDefaultPiece } })
    }

    private fun defaultTypeNames(candidate: OutfitCandidate): Set<String> =
        candidate.pieces
            .filter { it.isDefaultPiece }
            .map { DefaultWardrobeCatalogue.fallbackTypeById.getValue(it.typeId).name }
            .toSet()
}
