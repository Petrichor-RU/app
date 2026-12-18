package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.candidates.LoggedCandidateBuilder
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GarmentEligibilityAndBuilderTest {
    private val tee = SurveyHistoryFixtures.piece(1, SurveyHistoryFixtures.teeType.id, Material.LINEN, "Tee")
    private val sweater = SurveyHistoryFixtures.piece(2, SurveyHistoryFixtures.sweaterType.id, Material.WOOL, "Sweater")
    private val hoodie = SurveyHistoryFixtures.piece(3, SurveyHistoryFixtures.hoodieType.id, Material.COTTON, "Hoodie")
    private val vest = SurveyHistoryFixtures.piece(4, SurveyHistoryFixtures.vestType.id, Material.POLYESTER, "Vest")
    private val blazer = SurveyHistoryFixtures.piece(5, SurveyHistoryFixtures.blazerType.id, Material.WOOL, "Blazer")
    private val jacket = SurveyHistoryFixtures.piece(6, SurveyHistoryFixtures.jacketType.id, Material.POLYESTER, "Jacket")
    private val coat = SurveyHistoryFixtures.piece(7, SurveyHistoryFixtures.coatType.id, Material.WOOL, "Coat")
    private val jeans = SurveyHistoryFixtures.piece(8, SurveyHistoryFixtures.jeansType.id, Material.COTTON, "Jeans")
    private val pants = SurveyHistoryFixtures.piece(9, SurveyHistoryFixtures.pantsType.id, Material.COTTON, "Trousers")
    private val shorts = SurveyHistoryFixtures.piece(10, SurveyHistoryFixtures.shortsType.id, Material.LINEN, "Shorts")
    private val skirt = SurveyHistoryFixtures.piece(11, SurveyHistoryFixtures.skirtType.id, Material.COTTON, "Skirt")
    private val leggings = SurveyHistoryFixtures.piece(12, SurveyHistoryFixtures.leggingsType.id, Material.COTTON, "Leggings")
    private val joggers = SurveyHistoryFixtures.piece(13, SurveyHistoryFixtures.joggersType.id, Material.COTTON, "Joggers")
    private val dress = SurveyHistoryFixtures.piece(14, SurveyHistoryFixtures.dressType.id, Material.COTTON, "Dress")
    private val sneakers = SurveyHistoryFixtures.piece(15, SurveyHistoryFixtures.sneakerType.id, Material.COTTON, "Sneakers")
    private val sneakers2 = SurveyHistoryFixtures.piece(16, SurveyHistoryFixtures.sneakerType.id, Material.LEATHER, "Sneakers 2")
    private val boots = SurveyHistoryFixtures.piece(17, SurveyHistoryFixtures.bootsType.id, Material.LEATHER, "Boots")
    private val rainBoots = SurveyHistoryFixtures.piece(18, SurveyHistoryFixtures.rainBootsType.id, Material.POLYESTER, "Rain Boots")
    private val beanie = SurveyHistoryFixtures.piece(19, SurveyHistoryFixtures.beanieType.id, Material.WOOL, "Beanie")
    private val scarf = SurveyHistoryFixtures.piece(20, SurveyHistoryFixtures.scarfType.id, Material.WOOL, "Scarf")
    private val gloves = SurveyHistoryFixtures.piece(21, SurveyHistoryFixtures.glovesType.id, Material.WOOL, "Gloves")
    private val sunglasses = SurveyHistoryFixtures.piece(22, SurveyHistoryFixtures.sunglassesType.id, Material.UNKNOWN, "Sunglasses")
    private val cap = SurveyHistoryFixtures.piece(23, SurveyHistoryFixtures.capType.id, Material.COTTON, "Cap")
    private val hat = SurveyHistoryFixtures.piece(24, SurveyHistoryFixtures.hatType.id, Material.COTTON, "Hat")
    private val belt = SurveyHistoryFixtures.piece(25, SurveyHistoryFixtures.beltType.id, Material.LEATHER, "Belt")
    private val tie = SurveyHistoryFixtures.piece(26, SurveyHistoryFixtures.tieType.id, Material.SILK, "Tie")

    private fun generate(
        pieces: List<ClothingPiece>,
        tempC: Double,
        isRainy: Boolean = false,
    ): List<OutfitCandidate> =
        RecommendationEngine.generateCandidates(
            RecommendationEngine.prepareContext(SurveyHistoryFixtures.input(pieces, tempC, isRainy = isRainy)),
            augmentWithDefaults = false,
        )

    private fun upperIdSets(
        upperPieces: List<ClothingPiece>,
        tempC: Double,
        isRainy: Boolean = false,
    ): Set<Set<Long>> =
        generate(upperPieces + jeans, tempC, isRainy)
            .map { candidate ->
                candidate.pieces
                    .filterNot { it.id == jeans.id }
                    .map { it.id }
                    .toSet()
            }.toSet()

    @Test
    fun `blocks bare open-mid and outer layers when a base exists while allowing standalone closed-mid`() {
        val stacks = upperIdSets(listOf(tee, sweater, hoodie, vest, blazer, jacket, coat), tempC = 6.0)
        assertFalse(setOf(jacket.id) in stacks)
        assertFalse(setOf(coat.id) in stacks)
        assertFalse(setOf(vest.id) in stacks)
        assertFalse(setOf(blazer.id) in stacks)

        val closedMidStacks = upperIdSets(listOf(tee, sweater, hoodie), tempC = 14.0)
        assertTrue(setOf(sweater.id) in closedMidStacks)
        assertTrue(setOf(hoodie.id) in closedMidStacks)
        assertTrue(setOf(tee.id, sweater.id) in closedMidStacks)
        assertTrue(setOf(tee.id, hoodie.id) in closedMidStacks)
    }

    @Test
    fun `blocks open-mid plus outer without a base while permitting base plus open-mid plus outer and closed-mid plus outer`() {
        val vestStacks = upperIdSets(listOf(tee, sweater, vest, jacket, coat), tempC = 4.0)
        assertFalse(setOf(vest.id, jacket.id) in vestStacks)
        assertFalse(setOf(vest.id, coat.id) in vestStacks)
        assertTrue(setOf(tee.id, vest.id, coat.id) in vestStacks)
        assertTrue(setOf(sweater.id, coat.id) in vestStacks)
        assertTrue(setOf(sweater.id, jacket.id) in vestStacks)

        val blazerStacks = upperIdSets(listOf(tee, sweater, blazer, jacket, coat), tempC = 4.0)
        assertFalse(setOf(blazer.id, coat.id) in blazerStacks)
        assertFalse(setOf(blazer.id, jacket.id) in blazerStacks)
        assertTrue(setOf(tee.id, blazer.id, coat.id) in blazerStacks)
    }

    @Test
    fun `rainy override at twenty degrees keeps jackets in bounds while keeping winter coats out of bounds`() {
        val stacks = upperIdSets(listOf(tee, jacket, coat), tempC = 20.0, isRainy = true)
        assertTrue(setOf(tee.id, jacket.id) in stacks)
        assertFalse(stacks.any { coat.id in it })
    }

    @Test
    fun `prefers wet-suitable outer layers on rainy days and supports custom database upper types`() {
        val customDryShell =
            TestClothingTypes
                .entry("Sweaters")
                .copy(id = 101L, name = "Heavy Fleece", warmth = 1.00, maxOfferTempC = 22.0, suitableWhenWet = false)
        val customRainShell =
            TestClothingTypes
                .entry("Sweaters")
                .copy(id = 102L, name = "Rain Shell", warmth = 1.00, maxOfferTempC = 22.0, suitableWhenWet = true)
        val customBase =
            TestClothingTypes
                .entry("T-Shirts")
                .copy(id = 103L, name = "Merino Base", warmth = 0.45, minOfferTempC = null)

        val basePiece = SurveyHistoryFixtures.piece(120, customBase.id, Material.WOOL, "Merino")
        val fleecePiece = SurveyHistoryFixtures.piece(121, customDryShell.id, Material.POLYESTER, "Fleece")
        val rainShellPiece = SurveyHistoryFixtures.piece(122, customRainShell.id, Material.POLYESTER, "Shell")

        val customTypes = SurveyHistoryFixtures.allTypes + listOf(customDryShell, customRainShell, customBase)
        val slate =
            SurveyHistoryFixtures.recommend(
                pieces = listOf(basePiece, fleecePiece, rainShellPiece, jeans),
                tempC = 14.0,
                isRainy = true,
                typeById = customTypes.associateBy { it.id },
            )
        assertTrue(slate.isNotEmpty())
        assertTrue(rainShellPiece in slate.first().pieces)
        assertTrue(basePiece in slate.first().pieces)
    }

    @Test
    fun `enforces lower temperature bounds when in-bounds options exist and falls back gracefully when none do`() {
        val fullLowers = listOf(tee, jeans, pants, shorts, skirt, leggings, joggers)

        val coolIds = generate(fullLowers, tempC = 12.0).flatMap { it.pieces }.map { it.id }.toSet()
        assertFalse(shorts.id in coolIds)
        assertFalse(skirt.id in coolIds)
        assertTrue(jeans.id in coolIds)

        val mildIds = generate(listOf(tee, jeans, shorts, skirt), tempC = 17.0).flatMap { it.pieces }.map { it.id }.toSet()
        assertTrue(skirt.id in mildIds)
        assertFalse(shorts.id in mildIds)

        val warmIds = generate(fullLowers, tempC = 22.0).flatMap { it.pieces }.map { it.id }.toSet()
        assertFalse(shorts.id in warmIds)
        assertFalse(leggings.id in warmIds)
        assertFalse(joggers.id in warmIds)
        assertTrue(pants.id in warmIds && skirt.id in warmIds)

        val hotIds = generate(fullLowers, tempC = 26.0).flatMap { it.pieces }.map { it.id }.toSet()
        assertTrue(shorts.id in hotIds)

        val shortsOnly = generate(listOf(tee, shorts), tempC = 18.0)
        assertTrue(shortsOnly.isNotEmpty())
        assertTrue(shortsOnly.all { shorts in it.pieces })
    }

    @Test
    fun `generates full-body stacks without mixing dress with bases or lowers and allows sweater in mild rain`() {
        val wardrobe = listOf(tee, sweater, jacket, coat, jeans, dress)

        val coldCandidates = generate(wardrobe, tempC = 5.0)
        assertTrue(coldCandidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(dress.id, jacket.id) })
        assertTrue(coldCandidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(dress.id, sweater.id, coat.id) })
        assertFalse(coldCandidates.any { c -> dress in c.pieces && (tee in c.pieces || jeans in c.pieces) })

        val rainyMild = generate(listOf(dress, sweater), tempC = 20.0, isRainy = true)
        assertTrue(rainyMild.any { it.pieces.map { p -> p.id }.toSet() == setOf(dress.id, sweater.id) })

        val warmSlate = SurveyHistoryFixtures.recommend(listOf(tee, jeans, dress), tempC = 23.0)
        assertTrue(warmSlate.any { dress in it.pieces })
    }

    @Test
    fun `footwear rules cover warm sneakers boots-only omission cold tiers rain boots and multiple pairs`() {
        val warmDry = SurveyHistoryFixtures.recommend(listOf(tee, shorts, sneakers), tempC = 26.0)
        assertTrue(sneakers in warmDry.first().pieces)

        val warmBootsOnly = SurveyHistoryFixtures.recommend(listOf(tee, shorts, boots), tempC = 26.0)
        assertTrue(warmBootsOnly.all { boots !in it.pieces })

        val coldDry = SurveyHistoryFixtures.recommend(listOf(sweater, jeans, sneakers, boots, rainBoots), tempC = 2.0)
        assertTrue(boots in coldDry.first().pieces)
        assertFalse(rainBoots in coldDry.first().pieces)
        assertFalse(sneakers in coldDry.first().pieces)

        for (tempC in listOf(12.0, 20.0)) {
            val rainy = SurveyHistoryFixtures.recommend(listOf(tee, sweater, jeans, sneakers, rainBoots), tempC = tempC, isRainy = true)
            assertTrue(rainBoots in rainy.first().pieces, "Expected Rain Boots in Slot 1 at $tempC C rainy")
        }

        val multiPair = generate(listOf(tee, jeans, sneakers, sneakers2), tempC = 22.0)
        assertTrue(multiPair.any { sneakers in it.pieces })
        assertTrue(multiPair.any { sneakers2 in it.pieces })
    }

    @Test
    fun `cold weather includes winter extremities and warm dry weather includes sunglasses`() {
        val coldSlate = SurveyHistoryFixtures.recommend(listOf(tee, sweater, jacket, coat, jeans, beanie, scarf, gloves), tempC = 2.0)
        val slot1 = coldSlate.first().pieces
        assertTrue(beanie in slot1 && scarf in slot1 && gloves in slot1)

        val sunglassesWardrobe = listOf(tee, shorts, sunglasses)
        assertTrue(sunglasses in SurveyHistoryFixtures.recommend(sunglassesWardrobe, tempC = 25.0).first().pieces)
        assertTrue(SurveyHistoryFixtures.recommend(sunglassesWardrobe, tempC = 25.0, isRainy = true).all { sunglasses !in it.pieces })
    }

    @Test
    fun `habit headwear and accessories stay omitted at cold start and unlock within their worn temperature window`() {
        val wardrobe = listOf(tee, jeans, shorts, cap, hat, belt, tie)
        val coldStart = SurveyHistoryFixtures.recommend(wardrobe, tempC = 22.0)
        assertTrue(coldStart.all { c -> listOf(cap, hat, belt, tie).none { it in c.pieces } })

        val history =
            listOf(
                SurveyHistoryFixtures.surveyedEntry(1L, -3, 22.0, listOf(tee, jeans, cap, belt), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(2L, -2, 23.0, listOf(tee, jeans, cap, belt), 5, WarmthVerdict.PERFECT),
                SurveyHistoryFixtures.surveyedEntry(3L, -1, 21.0, listOf(tee, jeans, cap, belt), 5, WarmthVerdict.PERFECT),
            )
        val warmed = SurveyHistoryFixtures.recommend(wardrobe, tempC = 22.0, entries = history)
        assertTrue(cap in warmed.first().pieces)
        assertTrue(belt in warmed.first().pieces)
        assertFalse(hat in warmed.first().pieces)
        assertFalse(tie in warmed.first().pieces)

        val coldWithWarmHabit =
            SurveyHistoryFixtures.recommend(
                listOf(tee, sweater, coat, jeans, cap, belt),
                tempC = 2.0,
                entries = history,
            )
        assertFalse(cap in coldWithWarmHabit.first().pieces)
        assertFalse(belt in coldWithWarmHabit.first().pieces)
    }

    @Test
    fun `laundry replacement prefers same upper role over an outer layer`() {
        val dirtyTee = tee.copy(id = 201L, laundryUntilEpochMs = SurveyHistoryFixtures.DEFAULT_NOW_EPOCH_MS + 10_000)
        val cleanTee = tee.copy(id = 202L, name = "Clean Tee")
        val logged = SurveyHistoryFixtures.surveyedEntry(1L, -5, 16.0, listOf(dirtyTee, jeans), 5, WarmthVerdict.PERFECT)

        val context =
            RecommendationEngine.prepareContext(
                SurveyHistoryFixtures.input(
                    pieces = listOf(dirtyTee, cleanTee, jacket, jeans),
                    tempC = 16.0,
                    entries = listOf(logged),
                ),
            )
        val replaced = assertNotNull(LoggedCandidateBuilder.build(context).firstOrNull { it.loggedEntry?.entry?.id == logged.entry.id })
        assertFalse(jacket in replaced.pieces)
        assertEquals(setOf(cleanTee.id, jeans.id), replaced.pieces.map { it.id }.toSet())
    }

    @Test
    fun `laundry replacement prefers clean jacket whose learned effectiveWarmth fits forecast`() {
        val dirtyJacket =
            jacket.copy(
                id = 210L,
                name = "Dirty Jacket",
                laundryUntilEpochMs = SurveyHistoryFixtures.DEFAULT_NOW_EPOCH_MS + 10_000,
            )
        val warmParka = jacket.copy(id = 211L, name = "Warm Parka")
        val lightShell = jacket.copy(id = 212L, name = "Light Shell")

        val history =
            (0 until 5).flatMap { idx ->
                listOf(
                    SurveyHistoryFixtures.surveyedEntry(
                        id = idx * 2L + 1L,
                        dayOffset = idx * 2 - 20,
                        tempC = 10.0,
                        pieces = listOf(tee, warmParka, jeans),
                        score = 3,
                        verdict = WarmthVerdict.TOO_WARM,
                    ),
                    SurveyHistoryFixtures.surveyedEntry(
                        id = idx * 2L + 2L,
                        dayOffset = idx * 2 - 19,
                        tempC = 10.0,
                        pieces = listOf(tee, lightShell, jeans),
                        score = 3,
                        verdict = WarmthVerdict.TOO_COLD,
                    ),
                )
            }
        val loggedDirty = SurveyHistoryFixtures.surveyedEntry(99L, -1, 4.0, listOf(tee, dirtyJacket, jeans), 5, WarmthVerdict.PERFECT)

        val coldContext =
            RecommendationEngine.prepareContext(
                SurveyHistoryFixtures.input(
                    pieces = listOf(tee, dirtyJacket, warmParka, lightShell, jeans),
                    tempC = 4.0,
                    entries = history + loggedDirty,
                ),
            )
        val coldReplaced = assertNotNull(LoggedCandidateBuilder.build(coldContext).firstOrNull { it.loggedEntry?.entry?.id == 99L })
        assertTrue(warmParka in coldReplaced.pieces, "Expected Warm Parka replacement at 4C, got ${coldReplaced.pieces.map { it.name }}")

        val mildContext =
            RecommendationEngine.prepareContext(
                SurveyHistoryFixtures.input(
                    pieces = listOf(tee, dirtyJacket, warmParka, lightShell, jeans),
                    tempC = 15.0,
                    entries = history + loggedDirty,
                ),
            )
        val mildReplaced = assertNotNull(LoggedCandidateBuilder.build(mildContext).firstOrNull { it.loggedEntry?.entry?.id == 99L })
        assertTrue(lightShell in mildReplaced.pieces, "Expected Light Shell replacement at 15C, got ${mildReplaced.pieces.map { it.name }}")
    }
}
