package nl.petrichor.app.data.localshop

import kotlin.test.Test
import kotlin.test.assertEquals

class LocalShopGeoUriTest {
    private fun shop(name: String) =
        LocalShop(
            id = "shop",
            name = name,
            address = "Burchtstraat 126, 6511 RK Nijmegen",
            description = "A sustainable department store.",
            openingHours = "Mon–Fri 10:00–18:00",
            imageKey = "shop",
            longitude = 5.868306,
            latitude = 51.846329,
        )

    @Test
    fun `the geo uri carries latitude longitude and the encoded store name`() {
        assertEquals(
            "geo:51.846329,5.868306?q=Het%20Duurzame%20Warenhuis",
            shop("Het Duurzame Warenhuis").geoUri(),
        )
    }

    @Test
    fun `non-ascii characters in the store name are percent-encoded as utf-8`() {
        assertEquals("geo:51.846329,5.868306?q=Caf%C3%A9", shop("Café").geoUri())
    }

    @Test
    fun `uri query characters that would break the uri are encoded`() {
        assertEquals("geo:51.846329,5.868306?q=a%26b%3Dc%23d", shop("a&b=c#d").geoUri())
    }
}
