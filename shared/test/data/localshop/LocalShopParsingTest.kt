package nl.petrichor.app.data.localshop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocalShopParsingTest {
    private val bundledSchemaFixture =
        """{
            "type": "FeatureCollection",
            "features": [
                {
                    "type": "Feature",
                    "properties": {
                        "id": "het_duurzame_warenhuis",
                        "name": "Het Duurzame Warenhuis",
                        "address": "Burchtstraat 126, 6511 RK Nijmegen",
                        "description": "A sustainable department store.",
                        "openingHours": "Mon–Fri 10:00–18:00; Sat 10:00–17:00; Sun 12:00–17:00",
                        "image": "het_duurzame_warenhuis",
                        "point": [5.868306, 51.846329]
                    },
                    "geometry": {
                        "type": "Polygon",
                        "coordinates": [[[5.79, 51.80], [5.95, 51.80], [5.95, 51.87], [5.79, 51.87], [5.79, 51.80]]]
                    }
                }
            ]
        }"""

    @Test
    fun `bundled-schema fixture parses into local shop properties`() {
        val features = LocalShopLocator.parseShops(bundledSchemaFixture)

        assertEquals(1, features.size)
        val properties = features.single().properties
        assertEquals("het_duurzame_warenhuis", properties.id)
        assertEquals("Het Duurzame Warenhuis", properties.name)
        assertEquals("Burchtstraat 126, 6511 RK Nijmegen", properties.address)
        assertEquals("A sustainable department store.", properties.description)
        assertEquals("Mon–Fri 10:00–18:00; Sat 10:00–17:00; Sun 12:00–17:00", properties.openingHours)
        assertEquals("het_duurzame_warenhuis", properties.image)
        assertEquals(listOf(5.868306, 51.846329), properties.point)
    }

    @Test
    fun `a feature maps to a local shop with point in longitude latitude order`() {
        val shop =
            LocalShopLocator
                .parseShops(bundledSchemaFixture)
                .single()
                .properties
                .toLocalShop()

        assertEquals("het_duurzame_warenhuis", shop?.id)
        assertEquals("het_duurzame_warenhuis", shop?.imageKey)
        // GeoJSON point is [longitude, latitude]: 5.868306 is the longitude, not the latitude.
        assertEquals(5.868306, shop?.longitude)
        assertEquals(51.846329, shop?.latitude)
    }

    @Test
    fun `opening hours split into one trimmed line per semicolon-separated entry`() {
        val shop =
            LocalShop(
                id = "shop",
                name = "Shop",
                address = "1 Main Street",
                description = "A local shop.",
                openingHours = "Mon–Fri 10:00–18:00; Sat 10:00–17:00; Sun 12:00–17:00",
                imageKey = "shop",
                longitude = 5.0,
                latitude = 52.0,
            )

        assertEquals(listOf("Mon–Fri 10:00–18:00", "Sat 10:00–17:00", "Sun 12:00–17:00"), shop.openingHoursLines())
    }

    @Test
    fun `opening hours without separators stay a single line and empty entries are dropped`() {
        val shop =
            LocalShop(
                id = "shop",
                name = "Shop",
                address = "1 Main Street",
                description = "A local shop.",
                openingHours = "Mon–Fri 9:00–17:00; ; Closed on holidays",
                imageKey = "shop",
                longitude = 5.0,
                latitude = 52.0,
            )

        assertEquals(listOf("Mon–Fri 9:00–17:00", "Closed on holidays"), shop.openingHoursLines())
    }

    @Test
    fun `a feature whose point has no coordinate pair maps to no shop`() {
        val properties =
            LocalShopProperties(
                id = "broken",
                name = "Broken",
                address = "Nowhere",
                description = "No point.",
                openingHours = "Never",
                image = "broken",
                point = listOf(5.0),
            )

        assertNull(properties.toLocalShop())
    }
}
