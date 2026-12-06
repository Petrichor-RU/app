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
    fun `explicit warmthLevel uses zone-calibrated curves with gentle material nudge and preserves non-thermal zero`() {
        val parka = piece(1, jacketTypeId, Material.POLYESTER, warmthLevel = 5)
        val windbreaker = piece(2, jacketTypeId, Material.POLYESTER, warmthLevel = 2)
        val jeans = piece(3, jeansTypeId, Material.COTTON, warmthLevel = 3)
        val shorts = piece(4, SurveyHistoryFixtures.shortsType.id, Material.COTTON, warmthLevel = 1)
        val woolSweater = piece(5, SurveyHistoryFixtures.sweaterType.id, Material.WOOL, warmthLevel = 4)
        val ratedBelt = piece(6, SurveyHistoryFixtures.beltType.id, Material.LEATHER, warmthLevel = 5)
        val ratedSunglasses = piece(7, SurveyHistoryFixtures.sunglassesType.id, Material.UNKNOWN, warmthLevel = 5)

        assertEquals(1.05, WarmthEncoding.warmth(parka, jacketType), 1e-9)
        assertEquals(0.35, WarmthEncoding.warmth(windbreaker, jacketType), 1e-9)
        assertEquals(0.36 * 1.016, WarmthEncoding.warmth(jeans, jeansType), 1e-9)
        assertEquals(0.10 * 1.016, WarmthEncoding.warmth(shorts, SurveyHistoryFixtures.shortsType), 1e-9)
        assertEquals(0.80 * 1.08, WarmthEncoding.warmth(woolSweater, SurveyHistoryFixtures.sweaterType), 1e-9)
        assertEquals(0.0, WarmthEncoding.warmth(ratedBelt, SurveyHistoryFixtures.beltType), 1e-9)
        assertEquals(0.0, WarmthEncoding.warmth(ratedSunglasses, SurveyHistoryFixtures.sunglassesType), 1e-9)
    }

    @Test
    fun `upperRole uses effective warmth for custom upper types while keeping sweaters as mid`() {
        val customUpper = TestClothingTypes.entry("T-Shirts").copy(id = 99L, name = "Parka Shell", warmth = 0.50)
        val extendedTypeById = (SurveyHistoryFixtures.allTypes + customUpper).associateBy { it.id }

        assertEquals(UpperRole.OUTER, upperRole(piece(1, customUpper.id, Material.POLYESTER, warmthLevel = 5), extendedTypeById))
        val ratedSweater = piece(2, SurveyHistoryFixtures.sweaterType.id, Material.WOOL, warmthLevel = 5)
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
