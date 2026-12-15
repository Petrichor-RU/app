package nl.petrichor.app.data.affiliate

import nl.petrichor.app.data.wardrobe.ClothingType

/**
 * The store adapter. Adapters are thick: each decides its own query strategy for its store and
 * searches it for the wanted [ClothingType] (via the type's [ClothingType.searchTerm] column).
 * The adapter ASSUMES
 * the store query returns only that type and tags every returned item with it — no store-text
 * mapping anymore. It returns only https product links already carrying the store's affiliate
 * code (the adapter injects it itself — store-specific tagging is the adapter's job, not the
 * feed's). Adapters must not surface errors to the UI — [AffiliateFeed] catches everything and
 * degrades silently.
 */
fun interface AffiliateAdapter {
    suspend fun fetch(
        type: ClothingType,
        maxItems: Int,
    ): List<AffiliateItem>
}

/**
 * Binds a [store] to the [adapter] serving it. The feed runs the bindings whose store serves the
 * user's country in list order and merges their items in that order, so bindings earlier in the
 * list take precedence for the limited sponsored slots (e.g. hand-picked static recommendations
 * before scraped store results). [isStatic] marks the hand-picked static bindings: their items
 * are placed at the front of the feed's result array, ahead of the shuffled scraped items.
 */
data class StoreAdapter(
    val store: AffiliateStore,
    val adapter: AffiliateAdapter,
    val isStatic: Boolean = false,
)

/**
 * Builds an [AffiliateItem] tagged with the [type] the adapter searched for, dropping it when
 * the link is not https (and dropping a non-https [AffiliateImage.Remote] photo). The [url] is
 * used exactly as given: each adapter injects its own
 * store-specific affiliate code *before* calling this (see e.g. the Flipkart adapter), so the
 * returned [AffiliateItem.url] is a ready-to-go affiliate link — callers open it as-is.
 */
@Suppress("LongParameterList") // one field per AffiliateItem property; a builder would obscure the mapping
internal fun buildAffiliateItem(
    store: AffiliateStore,
    name: String,
    url: String,
    image: AffiliateImage? = null,
    price: String?,
    description: String?,
    type: ClothingType,
): AffiliateItem? =
    if (!url.startsWith("https://")) {
        null
    } else {
        AffiliateItem(
            id = url,
            name = name,
            store = store,
            url = url,
            image =
                when (image) {
                    // Remote photos must be https too; anything else is dropped like a non-https url.
                    is AffiliateImage.Remote -> image.takeIf { it.url.startsWith("https://") }

                    is AffiliateImage.Bundled, null -> image
                },
            price = price,
            description = description,
            type = type,
        )
    }
