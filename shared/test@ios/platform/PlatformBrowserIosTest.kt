package nl.petrichor.app.platform

import kotlin.test.Test
import kotlin.test.assertEquals

class PlatformBrowserIosTest {
    @Test
    fun `a geo uri with a query becomes an apple maps url`() {
        assertEquals(
            "https://maps.apple.com/?ll=51.846329,5.868306&q=Caf%C3%A9",
            "geo:51.846329,5.868306?q=Caf%C3%A9".toAppleMapsUrlIfGeo(),
        )
    }

    @Test
    fun `a geo uri without a query keeps just the coordinates`() {
        assertEquals(
            "https://maps.apple.com/?ll=51.8426,5.8618",
            "geo:51.8426,5.8618".toAppleMapsUrlIfGeo(),
        )
    }

    @Test
    fun `non-geo urls are left unchanged`() {
        assertEquals("https://example.com/shop", "https://example.com/shop".toAppleMapsUrlIfGeo())
        assertEquals("tel:123", "tel:123".toAppleMapsUrlIfGeo())
    }
}
