package nl.petrichor.app.data.localshop

import nl.petrichor.app.data.weather.Coordinates

/** Test fixtures for [LocalShop], mirroring TestClothingTypes for the clothing-type tables. */
object TestLocalShops {
    /**
     * A shop with fixed display data at [at]; the display name defaults to "Shop <id>" and the
     * image key to "img_<id>" (unknown to [nl.petrichor.app.ui.wardrobe.localshop.LocalShopImages], so the placeholder glyph shows).
     */
    fun shop(
        id: String,
        at: Coordinates,
        name: String = "Shop $id",
    ) = LocalShop(
        id = id,
        name = name,
        address = "1 Main Street",
        description = "A local shop.",
        openingHours = "Mon–Fri 9:00–17:00",
        imageKey = "img_$id",
        longitude = at.longitude,
        latitude = at.latitude,
    )
}
