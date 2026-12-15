package nl.petrichor.app.data.affiliate

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScrapeUtilsTest {
    @Test
    fun `extracts balanced json objects honouring string escapes`() {
        val html = """prefix {"a":{"b":"x}y{"},"c":[1,2]} suffix"""
        assertEquals("""{"a":{"b":"x}y{"},"c":[1,2]}""", extractJsonObject(html, "prefix"))
        assertNull(extractJsonObject(html, "missing-marker"))
    }
}
