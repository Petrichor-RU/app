package nl.petrichor.app.data.wardrobe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BuiltInClothingTypesTest {
    @Test
    fun `clothing types have unique names`() {
        val names = BuiltInClothingTypes.types.map { it.name }

        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun `supertypes are the fixed built-in set with ids 1 to 6 and every type references one`() {
        val supertypeNames = BuiltInClothingTypes.supertypes.map { it.name }
        val supertypeIds = BuiltInClothingTypes.supertypes.map { it.id }.toSet()

        // Supertypes are a fixed seed (ids 1..6, matching MIGRATION_2_3), never user-added.
        assertEquals(6, BuiltInClothingTypes.supertypes.size)
        assertEquals((1L..6L).toSet(), supertypeIds)
        assertEquals(supertypeNames.size, supertypeNames.toSet().size)
        assertTrue(BuiltInClothingTypes.types.all { it.supertypeId in supertypeIds })
    }

    @Test
    fun `clothing types cover every supertype`() {
        assertEquals(
            BuiltInClothingTypes.supertypes.map { it.id }.toSet(),
            BuiltInClothingTypes.types.map { it.supertypeId }.toSet(),
        )
    }

    @Test
    fun `clothing types have non-blank names and warmth in range`() {
        assertTrue(BuiltInClothingTypes.types.all { it.name.isNotBlank() })
        assertTrue(BuiltInClothingTypes.types.all { it.warmth in 0.0..1.0 })
    }

    @Test
    fun `clothing types have non-blank distinct store search terms`() {
        val terms = BuiltInClothingTypes.types.map { it.searchTerm }

        assertTrue(terms.all { it.isNotBlank() })
        assertEquals(terms.size, terms.toSet().size)
        // The term is what the affiliate adapters search the store for, e.g. T-Shirts.
        assertEquals("t-shirt", BuiltInClothingTypes.types.single { it.name == "T-Shirts" }.searchTerm)
        assertEquals("rain boots", BuiltInClothingTypes.types.single { it.name == "Rain Boots" }.searchTerm)
    }

    @Test
    fun `supertype zone mappings are carried by the supertype rows`() {
        fun supertype(name: String) = BuiltInClothingTypes.supertypes.single { it.name == name }

        assertEquals(setOf(CoverageZone.HEAD), supertype("HEADWEAR").coveredZones)
        assertEquals(setOf(CoverageZone.UPPER), supertype("UPPER_BODY").coveredZones)
        assertEquals(setOf(CoverageZone.LOWER), supertype("LOWER_BODY").coveredZones)
        assertEquals(setOf(CoverageZone.UPPER, CoverageZone.LOWER), supertype("FULL_BODY").coveredZones)
        assertEquals(setOf(CoverageZone.FEET), supertype("FOOTWEAR").coveredZones)
        assertTrue(supertype("ACCESSORIES").coveredZones.isEmpty())
        assertEquals(setOf(CoverageZone.LOWER), TestClothingTypes.entry("Jeans").supertype.coveredZones)
    }

    @Test
    fun `group zone is derived from the covered zones for every fixed supertype`() {
        val expected =
            mapOf(
                "UPPER_BODY" to CoverageZone.UPPER,
                "LOWER_BODY" to CoverageZone.LOWER,
                "FULL_BODY" to CoverageZone.FULL_BODY,
                "FOOTWEAR" to CoverageZone.FEET,
                "HEADWEAR" to CoverageZone.HEAD,
                "ACCESSORIES" to CoverageZone.ACCESSORIES,
            )
        for ((name, zone) in expected) {
            assertEquals(zone, BuiltInClothingTypes.supertypes.single { it.name == name }.groupZone)
        }
    }

    @Test
    fun `offer bounds and wet flag live on the type rows`() {
        fun type(name: String) = BuiltInClothingTypes.types.single { it.name == name }

        assertEquals(18.0, type("T-Shirts").minOfferTempC)
        assertEquals(24.0, type("Shorts").minOfferTempC)
        assertTrue(type("Jackets").suitableWhenWet)
        assertTrue(type("Coats").suitableWhenWet)
        assertTrue(type("Rain Boots").suitableWhenWet)
        // Rain gear is the only wet-suitable kind: summer-only types are never offered in the rain.
        assertTrue(BuiltInClothingTypes.types.filter { it.minOfferTempC != null }.none { it.suitableWhenWet })
    }

    @Test
    fun `named built-in type constants match types list in exact seed order`() {
        val expectedOrder =
            listOf(
                BuiltInClothingTypes.T_SHIRTS,
                BuiltInClothingTypes.HOODIES,
                BuiltInClothingTypes.SWEATERS,
                BuiltInClothingTypes.SHIRTS,
                BuiltInClothingTypes.JACKETS,
                BuiltInClothingTypes.JEANS,
                BuiltInClothingTypes.PANTS,
                BuiltInClothingTypes.SHORTS,
                BuiltInClothingTypes.DRESSES,
                BuiltInClothingTypes.SNEAKERS,
                BuiltInClothingTypes.CAPS,
                BuiltInClothingTypes.TIES,
                BuiltInClothingTypes.LONGSLEEVES,
                BuiltInClothingTypes.VESTS,
                BuiltInClothingTypes.BLAZERS,
                BuiltInClothingTypes.COATS,
                BuiltInClothingTypes.SKIRTS,
                BuiltInClothingTypes.LEGGINGS,
                BuiltInClothingTypes.JOGGERS,
                BuiltInClothingTypes.BOOTS,
                BuiltInClothingTypes.RAIN_BOOTS,
                BuiltInClothingTypes.BEANIES,
                BuiltInClothingTypes.HATS,
                BuiltInClothingTypes.BELTS,
                BuiltInClothingTypes.SCARVES,
                BuiltInClothingTypes.GLOVES,
                BuiltInClothingTypes.SUNGLASSES,
            )
        assertEquals(expectedOrder, BuiltInClothingTypes.types)
    }

    @Test
    fun `withSupertype preserves every column round-trips via toEntity and checks supertypeId`() {
        val supertype = BuiltInClothingTypes.supertypes.single { it.name == "UPPER_BODY" }
        val joined = BuiltInClothingTypes.COATS.withSupertype(supertype, id = 42L)
        assertEquals(42L, joined.id)
        assertEquals(BuiltInClothingTypes.COATS.copy(id = 42L), joined.toEntity())
        assertEquals(BuiltInClothingTypes.COATS.typeKey, joined.typeKey)
        assertNotEquals(BuiltInClothingTypes.JACKETS.typeKey, joined.typeKey)

        val wrongSupertype = BuiltInClothingTypes.supertypes.single { it.name == "LOWER_BODY" }
        assertFailsWith<IllegalArgumentException> {
            BuiltInClothingTypes.COATS.withSupertype(wrongSupertype)
        }
    }
}
