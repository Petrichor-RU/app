package nl.petrichor.app.data.affiliate

import nl.petrichor.app.data.wardrobe.ClothingType
import nl.petrichor.app.data.weather.WeatherConditions
import nl.petrichor.app.data.weather.WeatherSnapshot

/**
 * The store the affiliate feed uses; revealed on the detail screen, not on the card.
 * [supportedCountries] gates the sponsored items: only users whose resolved country is in the
 * set see this store's recommendations. Null means worldwide — the store serves any resolved
 * country and even an unresolved one.
 */
enum class AffiliateStore(
    val displayName: String,
    val supportedCountries: Set<String>?,
) {
    FLIPKART("Flipkart", setOf("IN")),
    HM("H&M", null),

    // The EarnKaro bitli.in links point at uniqlo.com/nl, so UNIQLO is offered in the
    // Netherlands only.
    UNIQLO("UNIQLO", setOf("NL")),
    ;

    /** True when this store serves [countryCode]; null (unresolved) is served only by worldwide stores. */
    fun serves(countryCode: String?): Boolean = supportedCountries == null || (countryCode != null && countryCode in supportedCountries)
}

/**
 * One sponsored product. Never a Room entity and never enters WardrobeRepository; it lives only
 * in the affiliate state adjacent to the wardrobe. [url] is always a ready-to-go https affiliate
 * link (the adapter injected the affiliate code at build time — open it as-is);
 * [type] is the [ClothingType] row the adapter searched for, so the wardrobe type filter
 * applies to sponsored cards like to the user's own items.
 */
data class AffiliateItem(
    val id: String,
    val name: String,
    val store: AffiliateStore,
    val url: String,
    /** The product photo, or null when the item has none. */
    val image: AffiliateImage? = null,
    /** Display-ready price (e.g. "€12.00"); shown on the detail screen only, never on the card. */
    val price: String?,
    val description: String?,
    val type: ClothingType,
)

/**
 * A sponsored item's photo: exactly one source, either a [Remote] URL fetched over the network
 * (fails offline, and is usually CORS-blocked on WASM) or a [Bundled] app resource read from the
 * app bundle (no network at all).
 */
sealed interface AffiliateImage {
    /** Remote image URL; only https URLs are kept (enforced by [buildAffiliateItem]). */
    data class Remote(
        val url: String,
    ) : AffiliateImage

    /** Bundled photo; renders with no network request (offline, WASM/CORS). */
    data class Bundled(
        val image: BundledProductImage,
    ) : AffiliateImage
}

/**
 * A product photo bundled with the app as a compose resource (`composeResources/files`), used for
 * hand-picked static affiliate items. [resourcePath] is the compose-resources path that
 * [nl.petrichor.app.data.media.loadBundledImagePainter] reads via `Res.readBytes` — bundled into
 * the app, so rendering it needs no network request and works on WASM, where remote image fetches
 * are usually CORS-blocked.
 */
enum class BundledProductImage(
    val resourcePath: String,
) {
    /**
     * The H&M jeans product photo: a card-sized (683x1024) JPEG derivative of the image.hm.com
     * original, downloaded once and bundled as `composeResources/files/hm_jeans.jpg`.
     */
    HM_JEANS("files/hm_jeans.jpg"),

    /** UNIQLO E481040 Unisex Oversized Sweatshirt, colour 66 (bitli.in/aoilCa7). */
    UNIQLO_E481040("files/uniqlo_e481040.jpg"),

    /** UNIQLO E453754 Mens Milano Ribbed Crew Neck Jumper (bitli.in/plNgrgk). */
    UNIQLO_E453754("files/uniqlo_e453754.jpg"),

    /** UNIQLO E488824 Mens BLOCKTECH Parka (bitli.in/n43eke2). */
    UNIQLO_E488824("files/uniqlo_e488824.jpg"),

    /** UNIQLO E473791 Womens Linen Blend Easy Trousers (bitli.in/Kmg6Ep6). */
    UNIQLO_E473791("files/uniqlo_e473791.jpg"),

    /** UNIQLO E449753 Womens Fluffy Yarn Fleece Full-Zip Jacket, colour 36 (bitli.in/S0cyzx4). */
    UNIQLO_E449753_COL36("files/uniqlo_e449753_col36.jpg"),

    /** UNIQLO E449753 Womens Fluffy Yarn Fleece Full-Zip Jacket, colour 67 (bitli.in/5gki8az). */
    UNIQLO_E449753_COL67("files/uniqlo_e449753_col67.jpg"),

    /** UNIQLO E487517 Unisex Fleece Lined Stand Blouson (bitli.in/oKKIQBy). */
    UNIQLO_E487517("files/uniqlo_e487517.jpg"),

    /** UNIQLO E487515 Womens Lambswool V Neck Short Cardigan (bitli.in/ezb52eR). */
    UNIQLO_E487515("files/uniqlo_e487515.jpg"),

    /** UNIQLO E450540 Mens 100% Merino V Neck Cardigan (bitli.in/LL170O7). */
    UNIQLO_E450540("files/uniqlo_e450540.jpg"),
}

enum class TemperatureBand {
    WARM,
    MILD,
    COOL,
    COLD,
    ;

    companion object {
        // Default band mapping; bound as constants so tuning is one line.
        const val WARM_MIN_CELSIUS = 22
        const val MILD_MIN_CELSIUS = 15
        const val COOL_MIN_CELSIUS = 8

        fun fromCelsius(celsius: Int): TemperatureBand =
            when {
                celsius >= WARM_MIN_CELSIUS -> WARM
                celsius >= MILD_MIN_CELSIUS -> MILD
                celsius >= COOL_MIN_CELSIUS -> COOL
                else -> COLD
            }
    }
}

/**
 * What to shop for, derived from the 5-day forecast of the selected weather location.
 * [temperatureC] is the coldest of the current reading and the forecast minima (null when
 * there is no weather); [types] are the clothing-type rows from the database, and
 * [typeAmounts] turns the weather into a per-type shopping amount from their data columns.
 */
data class ShoppingContext(
    val rainExpected: Boolean,
    val temperatureBand: TemperatureBand,
    val temperatureC: Int? = null,
    val types: List<ClothingType> = emptyList(),
) {
    /**
     * Per-type amounts to look up, in catalog order. Types the weather does not suit are
     * omitted; every suited type keeps its row's [ClothingType.recommendedCount], even when
     * that count is 0 (the row says "never offer this", not "not suited by this weather").
     */
    fun typeAmounts(): List<Pair<ClothingType, Int>> =
        types.mapNotNull { type ->
            amountToShopFor(type)?.let { type to it }
        }

    /**
     * How many sponsored items of [type] to look up for this weather, or null when the weather
     * does not suit the type at all: when it is wet only [ClothingType.suitableWhenWet] types
     * (jackets) are shopped for, regardless of the offer bounds; otherwise the row's
     * [ClothingType.minOfferTempC]/[ClothingType.maxOfferTempC] decide (a null [temperatureC]
     * means no bound check). The amount itself is the row's [ClothingType.recommendedCount].
     */
    private fun amountToShopFor(type: ClothingType): Int? =
        when {
            rainExpected -> if (type.suitableWhenWet) type.recommendedCount else null
            temperatureC != null && type.maxOfferTempC != null && temperatureC >= type.maxOfferTempC -> null
            temperatureC != null && type.minOfferTempC != null && temperatureC < type.minOfferTempC -> null
            else -> type.recommendedCount
        }
}

/**
 * Derives the [ShoppingContext] from the full 5-day forecast plus current conditions of the
 * selected location and the [types] clothing-type rows from the database. A null/failed weather
 * snapshot degrades to the neutral default used by the weather tab (not rainy, MILD band) —
 * never crash, never block the wardrobe.
 */
fun deriveShoppingContext(
    weather: WeatherSnapshot?,
    types: List<ClothingType>,
): ShoppingContext {
    if (weather == null) {
        return ShoppingContext(rainExpected = false, temperatureBand = TemperatureBand.MILD, types = types)
    }
    val rainExpected =
        WeatherConditions.isRainy(weather.description, weather.conditionId, weather.icon) ||
            weather.forecast.any { WeatherConditions.from(it.conditionId, it.icon)?.isRainy == true }
    // The band comes from the coldest daily minimum alongside the current temperature; the
    // colder of the two wins, so a cold snap days out still surfaces warm layers.
    val forecastMin = weather.forecast.minOfOrNull { it.min }
    val bands =
        listOfNotNull(
            forecastMin?.let { TemperatureBand.fromCelsius(it) },
            TemperatureBand.fromCelsius(weather.temperature),
        )
    val band = bands.maxByOrNull { it.ordinal } ?: TemperatureBand.MILD
    // The effective temperature for the offer bounds is the coldest of the two, matching the band.
    val temperatureC = listOfNotNull(weather.temperature, forecastMin).minOrNull()
    return ShoppingContext(rainExpected = rainExpected, temperatureBand = band, temperatureC = temperatureC, types = types)
}
