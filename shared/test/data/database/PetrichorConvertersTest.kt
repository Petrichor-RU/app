package nl.petrichor.app.data.database

import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PetrichorConvertersTest {
    private val converters = PetrichorConverters()

    @Test
    fun `material conversion round trips every material`() {
        Material.entries.forEach { material ->
            assertEquals(material, converters.stringToMaterial(converters.materialToString(material)))
        }
    }

    @Test
    fun `unknown material values use unknown`() {
        assertEquals(Material.UNKNOWN, converters.stringToMaterial("not-a-material"))
    }

    @Test
    fun `coverage zone set conversion round trips as a comma-separated list`() {
        val zones = setOf(CoverageZone.UPPER, CoverageZone.LOWER)
        assertEquals("UPPER,LOWER", converters.coverageZoneSetToString(zones))
        assertEquals(zones, converters.stringToCoverageZoneSet(converters.coverageZoneSetToString(zones)))
        assertEquals(emptySet(), converters.stringToCoverageZoneSet(converters.coverageZoneSetToString(emptySet())))
        assertEquals(emptySet(), converters.stringToCoverageZoneSet(""))
    }

    @Test
    fun `unknown coverage zone values in a set fail loudly`() {
        assertFailsWith<IllegalStateException> {
            converters.stringToCoverageZoneSet("UPPER,not-a-zone")
        }
    }
}
