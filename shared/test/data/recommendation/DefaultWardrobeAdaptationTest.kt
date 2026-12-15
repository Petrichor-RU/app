package nl.petrichor.app.data.recommendation

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.outfit.FakeOutfitDao
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.beanieType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.capType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.dressType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.glovesType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.jacketType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.jeansType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.piece
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.scarfType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.shortsType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.sneakerType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.sweaterType
import nl.petrichor.app.data.recommendation.SurveyHistoryFixtures.teeType
import nl.petrichor.app.data.recommendation.candidates.DefaultGarmentTemplates
import nl.petrichor.app.data.recommendation.candidates.DefaultWardrobeCatalogue
import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.model.PopulationPrior
import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.DefaultClothingIcon
import nl.petrichor.app.data.wardrobe.FakeClothingDao
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.WarmthLevel
import nl.petrichor.app.data.wardrobe.isDefaultPiece
import nl.petrichor.app.resources.Res
import nl.petrichor.app.resources.allDrawableResources
import nl.petrichor.app.ui.wardrobe.DEFAULT_DRAWABLE_PREFIX
import nl.petrichor.app.ui.wardrobe.drawableName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DefaultWardrobeAdaptationTest {
    private val realTee = piece(1, teeType.id)
    private val realJeans = piece(2, jeansType.id)
    private val realJacket = piece(3, jacketType.id, Material.WOOL)
    private val realSweater = piece(4, sweaterType.id, Material.WOOL)
    private val realBeanie = piece(8, beanieType.id, Material.WOOL)
    private val realScarf = piece(9, scarfType.id, Material.WOOL)
    private val realGloves = piece(10, glovesType.id, Material.WOOL)

    @Test
    fun `default garment templates icons and bundled drawables stay consistent`() {
        val slugs = DefaultClothingIcon.entries.map { it.slug }
        assertTrue(slugs.all { it.isNotBlank() })
        assertEquals(slugs.size, slugs.toSet().size)
        for (icon in DefaultClothingIcon.entries) {
            assertEquals(icon, DefaultClothingIcon.fromImagePath(icon.imagePath))
        }

        val specs = DefaultGarmentTemplates.specs
        assertEquals(15, specs.size)
        assertEquals(specs.size, specs.map { it.id }.toSet().size)
        assertTrue(specs.all { it.id < 0L })
        assertEquals(specs.size, specs.map { it.fallbackTypeId }.toSet().size)
        assertTrue(specs.all { it.fallbackTypeId < 0L })
        assertEquals(specs.size, specs.map { it.icon }.toSet().size)
        assertTrue(specs.all { it.builtInType in BuiltInClothingTypes.types })
        assertTrue(specs.all { it.warmthLevel in WarmthLevel.RANGE })

        val bundledDefaultDrawables =
            Res.allDrawableResources.keys
                .filter { it.startsWith(DEFAULT_DRAWABLE_PREFIX) }
                .toSet()
        val expectedDrawableNames = DefaultClothingIcon.entries.map { it.drawableName() }.toSet()
        assertTrue(
            bundledDefaultDrawables.all { it in expectedDrawableNames },
            "Unexpected default_* drawables not in DefaultClothingIcon: ${bundledDefaultDrawables - expectedDrawableNames}",
        )

        val pendingDefaultIcons =
            setOf(
                DefaultClothingIcon.COAT,
                DefaultClothingIcon.LONGSLEEVE,
                DefaultClothingIcon.VEST,
                DefaultClothingIcon.TROUSERS,
                DefaultClothingIcon.BEANIE,
                DefaultClothingIcon.SCARF,
                DefaultClothingIcon.GLOVES,
            )
        for (spec in specs) {
            if (spec.icon !in pendingDefaultIcons) {
                assertTrue(
                    spec.icon.drawableName() in Res.allDrawableResources,
                    "Missing bundled drawable ${spec.icon.drawableName()} for template ${spec.name}",
                )
            }
        }
    }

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
                    assertTrue(candidate.pieces.all { it.id < 0L && it.imagePath.startsWith(DefaultClothingIcon.IMAGE_PATH_PREFIX) })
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
    fun `an empty wardrobe gets cold outerwear and jeans in slot one at four degrees`() {
        val coldTop = RecommendationEngine.recommendOutfits(coldStartInput(4.0)).first()
        val coldTypes = defaultTypeNames(coldTop)
        assertTrue(
            coldTypes.any { it == "Coats" || it == "Jackets" } && "Jeans" in coldTypes,
            "Cold outfit types: $coldTypes",
        )
        assertTrue(
            coldTop.pieces.any { it.name == "Coat" } || coldTypes.any { it in setOf("Sweaters", "Hoodies", "Vests") },
            "Expected Coat or mid layer at 4C: ${coldTop.pieces.map { it.name }}",
        )
    }

    @Test
    fun `an empty wardrobe gets a light top and shorts in slot one at twenty eight degrees`() {
        val hotTypes = defaultTypeNames(RecommendationEngine.recommendOutfits(coldStartInput(28.0)).first())
        assertTrue("Shorts" in hotTypes && hotTypes.any { it == "T-Shirts" || it == "Shirts" }, "Hot outfit types: $hotTypes")
        assertTrue(hotTypes.none { it in setOf("Jackets", "Coats", "Sweaters", "Hoodies", "Vests") }, "Hot outfit types: $hotTypes")
    }

    @Test
    fun `a first real top replaces the default bases while virtual bottoms still cover the lower body`() {
        val input = coldStartInput(20.0, listOf(realTee), listOf(teeType))
        val candidates = RecommendationEngine.recommendOutfits(input)

        assertTrue(candidates.isNotEmpty())
        for (candidate in candidates) {
            assertTrue(realTee in candidate.pieces)
            assertTrue(defaultTypeNames(candidate).any { it == "Jeans" || it == "Pants" })
            assertTrue(
                defaultTypeNames(candidate).none {
                    it in setOf("T-Shirts", "Shirts", "Longsleeves", "Caps", "Shorts")
                },
            )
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
        assertTrue(backfilledTypes.all { it in setOf("Sweaters", "Hoodies", "Vests", "Beanies", "Scarves", "Gloves") })

        val completeCold =
            RecommendationEngine.recommendOutfits(
                coldInput.copy(
                    wardrobePieces = wardrobe + listOf(realSweater, realBeanie, realScarf, realGloves),
                    typeById = (types + listOf(sweaterType, beanieType, scarfType, glovesType)).associateBy { it.id },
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
    fun `full role coverage preserves constructed candidate options and ordering without sample pieces`() {
        val personalShorts = piece(5, shortsType.id, Material.COTTON)
        val personalDress = piece(6, dressType.id, Material.COTTON)
        val personalSneakers = piece(7, sneakerType.id, Material.LEATHER)
        val wardrobe =
            listOf(
                realTee,
                realSweater,
                realJacket,
                realJeans,
                personalShorts,
                personalDress,
                personalSneakers,
                realBeanie,
                realScarf,
                realGloves,
            )
        val types =
            listOf(
                teeType,
                sweaterType,
                jacketType,
                jeansType,
                shortsType,
                dressType,
                sneakerType,
                beanieType,
                scarfType,
                glovesType,
            )
        val input = coldStartInput(0.0, wardrobe, types)

        val context = RecommendationEngine.prepareContext(input, PopulationPrior.prior)
        val unaugmented = RecommendationEngine.generateCandidates(context, augmentWithDefaults = false)
        val augmented = RecommendationEngine.generateCandidates(context, augmentWithDefaults = true)

        assertEquals(unaugmented, augmented)
        assertTrue(
            augmented.any {
                setOf(realTee.id, realSweater.id, realJacket.id, realJeans.id, personalSneakers.id)
                    .all { id -> it.pieces.any { p -> p.id == id } }
            },
        )
        assertFalse(augmented.any { c -> c.pieces.any { it.id == personalShorts.id } })
        assertTrue(augmented.any { c -> c.pieces.any { it.id == personalDress.id } })
        assertTrue(augmented.flatMap { it.pieces }.none { it.isDefaultPiece })

        val warmInput = coldStartInput(26.0, wardrobe, types)
        val warmContext = RecommendationEngine.prepareContext(warmInput, PopulationPrior.prior)
        val warmUnaugmented = RecommendationEngine.generateCandidates(warmContext, augmentWithDefaults = false)
        val warmAugmented = RecommendationEngine.generateCandidates(warmContext, augmentWithDefaults = true)
        assertEquals(warmUnaugmented, warmAugmented)
        assertTrue(warmAugmented.any { c -> c.pieces.any { it.id == personalShorts.id } })
    }

    @Test
    fun `sample backfill leaves personal footwear optional and counts full-body as upper and lower coverage`() {
        val personalSneakers = piece(5, sneakerType.id, Material.LEATHER)
        val partialInput = coldStartInput(20.0, listOf(realTee, personalSneakers), listOf(teeType, sneakerType))
        val partialContext = RecommendationEngine.prepareContext(partialInput, PopulationPrior.prior)
        val partialCandidates = RecommendationEngine.generateCandidates(partialContext, augmentWithDefaults = true)
        assertTrue(partialCandidates.any { c -> c.pieces.any { it.isDefaultPiece } && c.pieces.any { it.id == personalSneakers.id } })
        assertTrue(partialCandidates.flatMap { it.pieces }.none { it.isDefaultPiece && it.typeId == sneakerType.id })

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
        val sampleTypes =
            augmentedPool
                .filter { it.isDefaultPiece }
                .map { DefaultGarmentTemplates.fallbackTypeById.getValue(it.typeId).name }
                .toSet()
        assertFalse("T-Shirts" in sampleTypes || "Shirts" in sampleTypes || "Longsleeves" in sampleTypes || "Jeans" in sampleTypes)
        assertTrue("Jackets" in sampleTypes && ("Sweaters" in sampleTypes || "Hoodies" in sampleTypes))
        assertTrue("Beanies" in sampleTypes && "Scarves" in sampleTypes)
        assertFalse("Gloves" in sampleTypes)
    }

    @Test
    fun `sample eligibility follows built-in type temperature bounds across dry and rainy forecasts`() {
        fun emptySamplesAt(
            tempC: Double,
            isRainy: Boolean,
        ): Set<String> =
            DefaultWardrobeCatalogue
                .augmentConstructedPool(emptyList(), emptyMap(), tempC, isRainy, idealWarmth = 1.0)
                .mapNotNull { it.name }
                .toSet()

        // Shorts withheld below 24C (dry and rainy) and eligible at >= 24C (dry and rainy); T-Shirt stays year-round.
        for ((tempC, rainy) in listOf(18.0 to false, 23.0 to false, 20.0 to true, 23.0 to true)) {
            val samples = emptySamplesAt(tempC, rainy)
            assertFalse("Shorts" in samples, "Unexpected Shorts at $tempC C rainy=$rainy")
            assertTrue("T-Shirt" in samples, "Expected T-Shirt base layer at $tempC C rainy=$rainy")
        }
        assertTrue("Shorts" in emptySamplesAt(24.0, false))
        assertTrue("Shorts" in emptySamplesAt(24.0, true))
        assertTrue("T-Shirt" in emptySamplesAt(2.0, false))

        // Coat (< 12C dry & rainy) vs Light Jacket (< 19C dry, < 22C rainy).
        val coldDry = emptySamplesAt(11.5, false)
        val coldRainy = emptySamplesAt(11.5, true)
        assertTrue("Coat" in coldDry && "Light Jacket" in coldDry)
        assertTrue("Coat" in coldRainy && "Light Jacket" in coldRainy)

        val boundaryDry = emptySamplesAt(12.0, false)
        val boundaryRainy = emptySamplesAt(12.0, true)
        assertFalse("Coat" in boundaryDry)
        assertFalse("Coat" in boundaryRainy)
        assertTrue("Light Jacket" in boundaryDry && "Light Jacket" in boundaryRainy)

        val warmBoundaryDry = emptySamplesAt(19.0, false)
        val warmBoundaryRainy = emptySamplesAt(19.0, true)
        assertFalse("Light Jacket" in warmBoundaryDry)
        assertFalse("Sweater" in warmBoundaryDry || "Hoodie" in warmBoundaryDry || "Vest" in warmBoundaryDry)
        assertTrue("Light Jacket" in warmBoundaryRainy)
        assertFalse("Light Jacket" in emptySamplesAt(22.0, true))

        // Headwear and accessories cut-offs: Cap >= 12C, Beanie < 12C, Scarf < 15C, Gloves < 10C.
        val crisp = emptySamplesAt(9.5, false)
        assertTrue(setOf("Beanie", "Scarf", "Gloves").all { it in crisp })
        assertFalse("Cap" in crisp)

        val atTen = emptySamplesAt(10.0, false)
        assertFalse("Gloves" in atTen)
        assertTrue("Beanie" in atTen && "Scarf" in atTen)

        val atTwelve = emptySamplesAt(12.0, false)
        assertFalse("Beanie" in atTwelve)
        assertTrue("Cap" in atTwelve && "Scarf" in atTwelve)

        val atFifteen = emptySamplesAt(15.0, false)
        assertFalse("Scarf" in atFifteen)
        assertTrue("Cap" in atFifteen)
    }

    @Test
    fun `partial wardrobe cold backfill adds Beanie Scarf and Gloves independently of summer Cap`() {
        val realCap = piece(11, capType.id, Material.COTTON)
        val coreWithCap = listOf(realTee, realSweater, realJacket, realJeans, realCap)
        val coreTypes = listOf(teeType, sweaterType, jacketType, jeansType, capType)

        fun backfilledNames(
            pieces: List<ClothingPiece>,
            types: List<ClothingTypeWithSupertype>,
            tempC: Double,
        ): Set<String> {
            val typeMap = types.associateBy { it.id }
            val augmented = DefaultWardrobeCatalogue.augmentConstructedPool(pieces, typeMap, tempC, false, idealWarmth = 1.8)
            return augmented.filter { it.isDefaultPiece }.mapNotNull { it.name }.toSet()
        }

        // Owning a summer Cap still backfills Beanie (<12), Scarf (<15), and Gloves (<10), never Cap.
        assertEquals(setOf("Beanie", "Scarf", "Gloves"), backfilledNames(coreWithCap, coreTypes, 4.0))
        assertEquals(setOf("Beanie", "Scarf"), backfilledNames(coreWithCap, coreTypes, 11.0))
        assertEquals(setOf("Scarf"), backfilledNames(coreWithCap, coreTypes, 14.0))
        assertTrue(backfilledNames(coreWithCap, coreTypes, 15.0).isEmpty())

        // Adding a real Beanie suppresses sample Beanie while keeping sample Scarf and Gloves.
        assertEquals(
            setOf("Scarf", "Gloves"),
            backfilledNames(coreWithCap + realBeanie, coreTypes + beanieType, 4.0),
        )

        // Adding a real Scarf suppresses sample Scarf while still backfilling sample Gloves below 10C.
        assertEquals(
            setOf("Beanie", "Gloves"),
            backfilledNames(coreWithCap + realScarf, coreTypes + scarfType, 4.0),
        )

        // Adding real Beanie, Scarf, and Gloves yields zero sample pieces at 3C.
        assertTrue(
            backfilledNames(
                coreWithCap + listOf(realBeanie, realScarf, realGloves),
                coreTypes + listOf(beanieType, scarfType, glovesType),
                3.0,
            ).isEmpty(),
        )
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
                .map { typeMap[it.typeId]?.name ?: DefaultGarmentTemplates.fallbackTypeById.getValue(it.typeId).name }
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

    @Test
    fun `cold-weather and transitional sample garments appear in top-3 slates across representative forecasts`() {
        val temps = listOf(-5.0, 0.0, 4.0, 8.0, 11.0, 14.0, 17.0, 20.0, 24.0, 28.0)
        val seenNames = HashSet<String>()
        for (rainy in listOf(false, true)) {
            for (tempC in temps) {
                val slate = RecommendationEngine.recommendOutfits(coldStartInput(tempC, isRainy = rainy))
                assertEquals(3, slate.size, "Expected 3 outfits at $tempC C rainy=$rainy")
                slate.flatMap { it.pieces }.mapNotNullTo(seenNames) { it.name }
            }
        }
        val expectedNewGarments = setOf("Coat", "Longsleeve", "Vest", "Trousers", "Beanie", "Scarf", "Gloves")
        assertTrue(
            expectedNewGarments.all { it in seenNames },
            "Missing new sample garments from empty-wardrobe top-3 slates: ${expectedNewGarments - seenNames}; seen=$seenNames",
        )
    }

    @Test
    fun `empty wardrobe cold start recommends winter extremities in cold weather omits them in mild weather and avoids flicker`() {
        assertColdExtremityInclusion(listOf(-10.0, -4.0, -2.0, 0.0, 2.0), isRainy = false)
        assertColdExtremityInclusion(listOf(-4.0, -2.0, 0.0), isRainy = true)
        assertPartialColdExtremityInclusion(listOf(4.0), isRainy = false, minCount = 2)
        assertPartialColdExtremityInclusion(listOf(2.0), isRainy = true, minCount = 2)
        assertPartialColdExtremityInclusion(listOf(4.0), isRainy = true, minCount = 1)
        assertWarmExtremityExclusion(listOf(14.0, 16.0, 20.0, 24.0, 28.0), isRainy = false)
        assertWarmExtremityExclusion(listOf(16.0, 20.0), isRainy = true)

        // Dry sweep (-10..28 C in 2 C steps): Slot 1 extremity warmth is monotonically non-increasing
        // and Gloves never flickers back on after dropping off (in Slot 1 or across all 3 slots).
        var prevExtremityWarmth = Double.POSITIVE_INFINITY
        var glovesDroppedInSlot1 = false
        var glovesDroppedInSlate = false
        for (tempStep in -10..28 step 2) {
            val tempC = tempStep.toDouble()
            val slate = RecommendationEngine.recommendOutfits(coldStartInput(tempC, isRainy = false))
            val slot1 = slate.first()
            val raw =
                FeatureExtractor.extractRaw(
                    tempC = tempC,
                    isRainy = false,
                    pieces = slot1.pieces,
                    typeById = DefaultGarmentTemplates.fallbackTypeById,
                )
            val extremityWarmth = raw.warmthHead + raw.warmthAccessories
            assertTrue(
                extremityWarmth <= prevExtremityWarmth + 1e-9,
                "Expected non-increasing Slot 1 extremity warmth at $tempC C: $extremityWarmth > $prevExtremityWarmth",
            )
            prevExtremityWarmth = extremityWarmth

            val hasGlovesInSlot1 = slot1.pieces.any { it.name == "Gloves" }
            assertFalse(glovesDroppedInSlot1 && hasGlovesInSlot1, "Gloves flickered back on in Slot 1 at $tempC C")
            if (!hasGlovesInSlot1) glovesDroppedInSlot1 = true

            val hasGlovesInSlate = slate.any { candidate -> candidate.pieces.any { it.name == "Gloves" } }
            assertFalse(glovesDroppedInSlate && hasGlovesInSlate, "Gloves flickered back on in top-3 slate at $tempC C")
            if (!hasGlovesInSlate) glovesDroppedInSlate = true
        }
    }

    private fun assertColdExtremityInclusion(
        temps: List<Double>,
        isRainy: Boolean,
    ) {
        val expectedNames = setOf("Beanie", "Scarf", "Gloves")
        for (tempC in temps) {
            val slot1 = RecommendationEngine.recommendOutfits(coldStartInput(tempC, isRainy = isRainy)).first()
            val slot1Names = slot1.pieces.mapNotNull { it.name }.toSet()
            assertTrue(
                expectedNames.all { it in slot1Names },
                "Expected Beanie, Scarf, and Gloves in Slot 1 at $tempC C rainy=$isRainy, got $slot1Names",
            )
        }
    }

    private fun assertPartialColdExtremityInclusion(
        temps: List<Double>,
        isRainy: Boolean,
        minCount: Int,
    ) {
        val winterNames = setOf("Beanie", "Scarf", "Gloves")
        for (tempC in temps) {
            val slot1 = RecommendationEngine.recommendOutfits(coldStartInput(tempC, isRainy = isRainy)).first()
            val slot1Names = slot1.pieces.mapNotNull { it.name }.toSet()
            val includedCount = winterNames.count { it in slot1Names }
            assertTrue(
                includedCount >= minCount,
                "Expected at least $minCount winter extremities in Slot 1 at $tempC C rainy=$isRainy, got $slot1Names",
            )
        }
    }

    private fun assertWarmExtremityExclusion(
        temps: List<Double>,
        isRainy: Boolean,
    ) {
        val winterTypes = setOf("Beanies", "Scarves", "Gloves")
        for (tempC in temps) {
            val slate = RecommendationEngine.recommendOutfits(coldStartInput(tempC, isRainy = isRainy))
            assertTrue(
                slate.all { candidate -> defaultTypeNames(candidate).none { it in winterTypes } },
                "Expected no winter extremities at $tempC C rainy=$isRainy, got ${slate.map(::defaultTypeNames)}",
            )
        }
    }

    private fun defaultTypeNames(candidate: OutfitCandidate): Set<String> =
        candidate.pieces
            .filter { it.isDefaultPiece }
            .map { DefaultGarmentTemplates.fallbackTypeById.getValue(it.typeId).name }
            .toSet()
}
