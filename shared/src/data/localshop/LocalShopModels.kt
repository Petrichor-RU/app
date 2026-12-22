package nl.petrichor.app.data.localshop

import kotlinx.serialization.Serializable

/**
 * GeoJSON feature properties of a bundled local shop, as authored in
 * `composeResources/files/local_shops.geojson`. [point] is the store's actual location used for
 * the `geo:` navigate URI — NOT the polygon centroid (a centroid can land in the middle of a
 * block) — in GeoJSON order: [longitude, latitude].
 */
@Serializable
data class LocalShopProperties(
    val id: String,
    val name: String,
    val address: String,
    val description: String,
    val openingHours: String,
    val image: String,
    val point: List<Double>,
)

/**
 * One bundled local shop: a geofence polygon (kept on the GeoJSON feature in
 * [LocalShopLocator]) plus the display data and the store's coordinates. [longitude]/[latitude]
 * come from the feature's `point` property, in GeoJSON [longitude, latitude] order.
 */
data class LocalShop(
    val id: String,
    val name: String,
    val address: String,
    val description: String,
    val openingHours: String,
    val imageKey: String,
    val longitude: Double,
    val latitude: Double,
)

/**
 * Maps a parsed GeoJSON feature to a [LocalShop], or null when the feature's `point` does not hold
 * a [longitude, latitude] pair. The polygon itself stays with the feature (see [LocalShopLocator]).
 */
internal fun LocalShopProperties.toLocalShop(): LocalShop? {
    if (point.size < 2) return null
    return LocalShop(
        id = id,
        name = name,
        address = address,
        description = description,
        openingHours = openingHours,
        imageKey = image,
        longitude = point[0],
        latitude = point[1],
    )
}

/**
 * A `geo:` URI for [this] shop's stored [LocalShop.longitude]/[LocalShop.latitude] coordinates:
 * `geo:<latitude>,<longitude>?q=<URL-encoded store name>`. Opens the user's default maps app on
 * Android; on iOS [nl.petrichor.app.platform.PlatformBrowser] rewrites it to an Apple Maps URL,
 * since iOS does not support the `geo:` scheme.
 */
fun LocalShop.geoUri(): String = "geo:$latitude,$longitude?q=${urlEncodeQuery(name)}"

/**
 * [LocalShop.openingHours] as display lines: the bundled text lists the days separated by
 * semicolons ("Mon–Fri 10:00–18:00; Sat 10:00–17:00"), and each entry gets its own line.
 */
fun LocalShop.openingHoursLines(): List<String> = openingHours.split(';').map { it.trim() }.filter { it.isNotEmpty() }

/** Percent-encodes [value] for use as a URI query component (UTF-8; unreserved characters kept). */
internal fun urlEncodeQuery(value: String): String {
    val bytes = value.encodeToByteArray()
    val builder = StringBuilder(bytes.size)
    for (byte in bytes) {
        val c = byte.toInt() and 0xFF
        val unreserved = c in 0x41..0x5A || c in 0x61..0x7A || c in 0x30..0x39 || c == 0x2D || c == 0x5F || c == 0x2E || c == 0x7E
        if (unreserved) {
            builder.append(c.toChar())
        } else {
            builder.append('%').append(c.toString(16).uppercase().padStart(2, '0'))
        }
    }
    return builder.toString()
}
