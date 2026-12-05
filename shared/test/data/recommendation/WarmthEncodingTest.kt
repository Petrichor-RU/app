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
    ) = ClothingPiece(id = id, name = "p$id", typeId = typeId, material = material, notes = null, imagePath = "", thumbnailPath = "")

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
    fun `zone warmth sums the pieces covering the zone and full body covers both`() {
        val tee = piece(1, teeTypeId, Material.COTTON) // 0.18
        val jacket = piece(2, jacketTypeId, Material.WOOL) // 1.0
        val jeans = piece(3, jeansTypeId, Material.COTTON) // 0.6 * 0.6 = 0.36
        val dress = piece(4, dressTypeId, Material.SILK) // 0.4 * 0.9 = 0.36, covers UPPER and LOWER

        assertEquals(1.18, WarmthEncoding.zoneWarmth(listOf(tee, jacket, jeans), typeById, CoverageZone.UPPER), 1e-9)
        assertEquals(0.36, WarmthEncoding.zoneWarmth(listOf(tee, jacket, jeans), typeById, CoverageZone.LOWER), 1e-9)
        assertEquals(
            0.72,
            WarmthEncoding.zoneWarmth(listOf(dress), typeById, CoverageZone.UPPER) +
                WarmthEncoding.zoneWarmth(listOf(dress), typeById, CoverageZone.LOWER),
            1e-9,
        )
        assertEquals(2, WarmthEncoding.layerCount(listOf(tee, jacket), typeById, CoverageZone.UPPER))
    }

    @Test
    fun `feature vector has bias first and eight features`() {
        val pieces = listOf(piece(1, teeTypeId, Material.COTTON), piece(3, jeansTypeId, Material.COTTON))
        val features = WarmthEncoding.featureVector(15.0, true, pieces, typeById)
        assertEquals(8, features.size)
        assertEquals(1.0, features[0], 1e-9)
        assertEquals(15.0, features[1], 1e-9)
        assertEquals(0.18, features[2], 1e-9) // upper warmth
        assertEquals(0.36, features[3], 1e-9) // lower warmth
        assertEquals(1.0, features[7], 1e-9) // rainy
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
}
