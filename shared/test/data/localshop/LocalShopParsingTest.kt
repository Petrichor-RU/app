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
                        "id": "vielgut",
                        "name": "Vielgut",
                        "address": "Nieuwe Emmasingel 38, 5611 AM Eindhoven",
                        "description": "A sustainable clothing store.",
                        "openingHours": "Mon 13:00–18:00; Tue–Thu 10:00–18:00; Fri 10:00–18:00",
                        "image": "vielgut",
                        "point": [5.476008, 51.439441]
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
        assertEquals("vielgut", properties.id)
        assertEquals("Vielgut", properties.name)
        assertEquals("Nieuwe Emmasingel 38, 5611 AM Eindhoven", properties.address)
        assertEquals("A sustainable clothing store.", properties.description)
        assertEquals("Mon 13:00–18:00; Tue–Thu 10:00–18:00; Fri 10:00–18:00", properties.openingHours)
        assertEquals("vielgut", properties.image)
        assertEquals(listOf(5.476008, 51.439441), properties.point)
    }

    @Test
    fun `a feature maps to a local shop with point in longitude latitude order`() {
        val shop =
            LocalShopLocator
                .parseShops(bundledSchemaFixture)
                .single()
                .properties
                .toLocalShop()

        assertEquals("vielgut", shop?.id)
        assertEquals("vielgut", shop?.imageKey)
        // GeoJSON point is [longitude, latitude]: 5.476008 is the longitude, not the latitude.
        assertEquals(5.476008, shop?.longitude)
        assertEquals(51.439441, shop?.latitude)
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
