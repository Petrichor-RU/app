package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WarmthEncodingTest {
    private val teeType = TestClothingTypes.entry("T-Shirts")
    private val jacketType = TestClothingTypes.entry("Jackets")
    private val jeansType = TestClothingTypes.entry("Jeans")
    private val dressType = TestClothingTypes.entry("Dresses")

    private val teeTypeId = 10L
    private val jacketTypeId = 11L
    private val jeansTypeId = 12L
    private val dressTypeId = 13L

    private val typeById =
        mapOf(
            teeTypeId to teeType,
            jacketTypeId to jacketType,
            jeansTypeId to jeansType,
            dressTypeId to dressType,
        )

    private fun piece(
        id: Long,
        typeId: Long,
        material: Material = Material.UNKNOWN,
        warmthLevel: Int? = null,
    ) = ClothingPiece(
        id = id,
        name = "p$id",
        typeId = typeId,
        material = material,
        notes = null,
        imagePath = "",
        thumbnailPath = "",
        warmthLevel = warmthLevel,
    )

    @Test
    fun `piece warmth is material warmth times type warmth`() {
        val cottonTee = piece(1, teeTypeId, Material.COTTON)
        // COTTON 0.60 * T-Shirts 0.30
        assertEquals(0.18, WarmthEncoding.warmth(cottonTee, teeType), 1e-9)
        val woolJacket = piece(2, jacketTypeId, Material.WOOL)
        // WOOL 1.00 * Jackets 1.00
        assertEquals(1.0, WarmthEncoding.warmth(woolJacket, jacketType), 1e-9)
    }

    @Test
    fun `unknown type contributes zero warmth`() {
        assertEquals(0.0, WarmthEncoding.warmth(piece(3, 999), null), 1e-9)
    }

    @Test
    fun `cotton shorts contribute less lower body warmth than cotton jeans`() {
        val shortsType = SurveyHistoryFixtures.shortsType
        val shorts = piece(1, shortsType.id, Material.COTTON)
        val jeans = piece(2, jeansType.id, Material.COTTON)
        val shortsWarmth = WarmthEncoding.warmth(shorts, shortsType)
        assertEquals(0.12, shortsWarmth, 1e-9)
        assertTrue(shortsWarmth < WarmthEncoding.warmth(jeans, jeansType))
    }

    @Test
    fun `zones for supertypes map as documented`() {
        assertEquals(setOf(CoverageZone.HEAD), BuiltInClothingTypes.supertypes.single { it.name == "HEADWEAR" }.coveredZones)
        assertEquals(setOf(CoverageZone.UPPER), BuiltInClothingTypes.supertypes.single { it.name == "UPPER_BODY" }.coveredZones)
        assertEquals(setOf(CoverageZone.LOWER), BuiltInClothingTypes.supertypes.single { it.name == "LOWER_BODY" }.coveredZones)
        assertEquals(
            setOf(CoverageZone.UPPER, CoverageZone.LOWER),
            BuiltInClothingTypes.supertypes.single { it.name == "FULL_BODY" }.coveredZones,
        )
        assertEquals(setOf(CoverageZone.FEET), BuiltInClothingTypes.supertypes.single { it.name == "FOOTWEAR" }.coveredZones)
        assertTrue(
            BuiltInClothingTypes.supertypes
                .single { it.name == "ACCESSORIES" }
                .coveredZones
                .isEmpty(),
        )
    }

    @Test
    fun `zone warmth sums the pieces covering the zone and splits full body equally across upper and lower`() {
        val tee = piece(1, teeTypeId, Material.COTTON) // 0.18
        val jacket = piece(2, jacketTypeId, Material.WOOL) // 1.0
        val jeans = piece(3, jeansTypeId, Material.COTTON) // 0.6 * 0.6 = 0.36
        val dress = piece(4, dressTypeId, Material.SILK) // 0.4 * 0.9 = 0.36, split 50/50 across UPPER and LOWER

        assertEquals(1.18, WarmthEncoding.zoneWarmth(listOf(tee, jacket, jeans), typeById, CoverageZone.UPPER), 1e-9)
        assertEquals(0.36, WarmthEncoding.zoneWarmth(listOf(tee, jacket, jeans), typeById, CoverageZone.LOWER), 1e-9)
        assertEquals(0.18, WarmthEncoding.zoneWarmth(listOf(dress), typeById, CoverageZone.UPPER), 1e-9)
        assertEquals(0.18, WarmthEncoding.zoneWarmth(listOf(dress), typeById, CoverageZone.LOWER), 1e-9)
        assertEquals(
            0.36,
            WarmthEncoding.zoneWarmth(listOf(dress), typeById, CoverageZone.UPPER) +
                WarmthEncoding.zoneWarmth(listOf(dress), typeById, CoverageZone.LOWER),
            1e-9,
        )
        assertEquals(2, WarmthEncoding.layerCount(listOf(tee, jacket), typeById, CoverageZone.UPPER))
    }

    @Test
    fun `explicit warmthLevel scales type warmth with gentle material nudge and preserves non-thermal zero`() {
        val parka = piece(1, jacketTypeId, Material.POLYESTER, warmthLevel = 5)
        val windbreaker = piece(2, jacketTypeId, Material.POLYESTER, warmthLevel = 2)
        val jeans = piece(3, jeansTypeId, Material.COTTON, warmthLevel = 3)
        val shorts = piece(4, SurveyHistoryFixtures.shortsType.id, Material.COTTON, warmthLevel = 1)
        val woolSweater = piece(5, SurveyHistoryFixtures.sweaterType.id, Material.WOOL, warmthLevel = 4)
        val ratedBelt = piece(6, SurveyHistoryFixtures.beltType.id, Material.LEATHER, warmthLevel = 5)
        val ratedSunglasses = piece(7, SurveyHistoryFixtures.sunglassesType.id, Material.UNKNOWN, warmthLevel = 5)

        // Polyester is neutral (0.50 -> 1.00x): 1.00 * 1.00 = 1.00, 1.00 * 0.55 = 0.55
        assertEquals(1.00, WarmthEncoding.warmth(parka, jacketType), 1e-9)
        assertEquals(0.55, WarmthEncoding.warmth(windbreaker, jacketType), 1e-9)
        // Cotton is 0.60 -> 1.016x nudge: 0.60 * 0.70 * 1.016, 0.20 * 0.40 * 1.016
        assertEquals(0.42 * 1.016, WarmthEncoding.warmth(jeans, jeansType), 1e-9)
        assertEquals(0.08 * 1.016, WarmthEncoding.warmth(shorts, SurveyHistoryFixtures.shortsType), 1e-9)
        // Wool is 1.00 -> 1.08x nudge: 0.75 * 0.85 * 1.08
        assertEquals(0.75 * 0.85 * 1.08, WarmthEncoding.warmth(woolSweater, SurveyHistoryFixtures.sweaterType), 1e-9)
        assertEquals(0.0, WarmthEncoding.warmth(ratedBelt, SurveyHistoryFixtures.beltType), 1e-9)
        assertEquals(0.0, WarmthEncoding.warmth(ratedSunglasses, SurveyHistoryFixtures.sunglassesType), 1e-9)
    }

    @Test
    fun `type-relative warmth keeps jackets warmer than t-shirts and jeans warmer than shorts`() {
        val heavyWoolTee = piece(1, teeTypeId, Material.WOOL, warmthLevel = 5)
        val lightLinenJacket = piece(2, jacketTypeId, Material.LINEN, warmthLevel = 1)
        assertEquals(0.30 * 1.00 * 1.08, WarmthEncoding.warmth(heavyWoolTee, teeType), 1e-9)
        assertEquals(1.00 * 0.40 * 0.952, WarmthEncoding.warmth(lightLinenJacket, jacketType), 1e-9)
        assertTrue(WarmthEncoding.warmth(heavyWoolTee, teeType) < WarmthEncoding.warmth(lightLinenJacket, jacketType))

        val heavyWoolShorts = piece(3, SurveyHistoryFixtures.shortsType.id, Material.WOOL, warmthLevel = 5)
        val lightLinenJeans = piece(4, jeansTypeId, Material.LINEN, warmthLevel = 1)
        assertEquals(0.20 * 1.00 * 1.08, WarmthEncoding.warmth(heavyWoolShorts, SurveyHistoryFixtures.shortsType), 1e-9)
        assertEquals(0.60 * 0.40 * 0.952, WarmthEncoding.warmth(lightLinenJeans, jeansType), 1e-9)
        assertTrue(
            WarmthEncoding.warmth(heavyWoolShorts, SurveyHistoryFixtures.shortsType) <
                WarmthEncoding.warmth(lightLinenJeans, jeansType),
        )
    }

    @Test
    fun `upperRole keeps custom base types in BASE at 5 of 5 while heavy custom outer types reach OUTER`() {
        val customBase = TestClothingTypes.entry("T-Shirts").copy(id = 99L, name = "Thermal Tunic", warmth = 0.50)
        val customHeavyOuter = TestClothingTypes.entry("T-Shirts").copy(id = 100L, name = "Parka Shell", warmth = 0.90)
        val extendedTypeById = (SurveyHistoryFixtures.allTypes + customBase + customHeavyOuter).associateBy { it.id }

        assertEquals(UpperRole.BASE, upperRole(piece(1, customBase.id, Material.WOOL, warmthLevel = 5), extendedTypeById))
        assertEquals(UpperRole.OUTER, upperRole(piece(2, customHeavyOuter.id, Material.WOOL, warmthLevel = 5), extendedTypeById))
        val ratedSweater = piece(3, SurveyHistoryFixtures.sweaterType.id, Material.WOOL, warmthLevel = 5)
        assertEquals(UpperRole.MID, upperRole(ratedSweater, extendedTypeById))
    }

    @Test
    fun `group zones and labels follow the fixed display order`() {
        assertEquals(CoverageZone.FULL_BODY, BuiltInClothingTypes.supertypes.single { it.name == "FULL_BODY" }.groupZone)
        assertEquals(CoverageZone.ACCESSORIES, BuiltInClothingTypes.supertypes.single { it.name == "ACCESSORIES" }.groupZone)
        assertEquals("Full body", groupLabel(CoverageZone.FULL_BODY))
        assertEquals(
            listOf(
                CoverageZone.HEAD,
                CoverageZone.UPPER,
                CoverageZone.LOWER,
                CoverageZone.FULL_BODY,
                CoverageZone.FEET,
                CoverageZone.ACCESSORIES,
            ),
            groupDisplayOrder,
        )
    }

    @Test
    fun `upperRole classifies all nine upper-body types and falls back to base for lighter custom types`() {
        val customUpper = TestClothingTypes.entry("T-Shirts").copy(id = 99L, name = "Tunics")
        val extendedTypeById = (SurveyHistoryFixtures.allTypes + customUpper).associateBy { it.id }

        val baseTypes =
            listOf(
                SurveyHistoryFixtures.teeType,
                SurveyHistoryFixtures.shirtType,
                SurveyHistoryFixtures.longsleeveType,
                customUpper,
            )
        val midTypes =
            listOf(
                SurveyHistoryFixtures.sweaterType,
                SurveyHistoryFixtures.hoodieType,
                SurveyHistoryFixtures.vestType,
                SurveyHistoryFixtures.blazerType,
            )
        val outerTypes = listOf(SurveyHistoryFixtures.jacketType, SurveyHistoryFixtures.coatType)

        for (type in baseTypes) {
            assertEquals(UpperRole.BASE, upperRole(piece(1, type.id), extendedTypeById), "Expected BASE for ${type.name}")
        }
        for (type in midTypes) {
            assertEquals(UpperRole.MID, upperRole(piece(1, type.id), extendedTypeById), "Expected MID for ${type.name}")
        }
        for (type in outerTypes) {
            assertEquals(UpperRole.OUTER, upperRole(piece(1, type.id), extendedTypeById), "Expected OUTER for ${type.name}")
        }
    }

    @Test
    fun `accessoryWarmth sums thermal accessories only and excludes non-thermal or non-accessory pieces`() {
        val extendedTypeById = SurveyHistoryFixtures.allTypes.associateBy { it.id }
        val woolScarf = piece(1, SurveyHistoryFixtures.scarvesType.id, Material.WOOL) // 1.0 * 0.20 = 0.20
        val woolGloves = piece(2, SurveyHistoryFixtures.glovesType.id, Material.WOOL) // 1.0 * 0.30 = 0.30
        val leatherBelt = piece(3, SurveyHistoryFixtures.beltType.id, Material.LEATHER) // 0.0
        val silkTie = piece(4, SurveyHistoryFixtures.tieType.id, Material.SILK) // 0.0
        val sunglasses = piece(5, SurveyHistoryFixtures.sunglassesType.id, Material.UNKNOWN) // 0.0
        val woolJacket = piece(6, SurveyHistoryFixtures.jacketType.id, Material.WOOL) // UPPER, not accessory

        assertEquals(
            0.50,
            WarmthEncoding.accessoryWarmth(
                listOf(woolScarf, woolGloves, leatherBelt, silkTie, sunglasses, woolJacket),
                extendedTypeById,
            ),
            1e-9,
        )
        assertEquals(
            0.0,
            WarmthEncoding.accessoryWarmth(listOf(leatherBelt, silkTie, sunglasses, woolJacket), extendedTypeById),
            1e-9,
        )
    }
}
