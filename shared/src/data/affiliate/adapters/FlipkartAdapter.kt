package nl.petrichor.app.data.affiliate.adapters

import io.ktor.client.HttpClient
import io.ktor.http.URLBuilder
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import nl.petrichor.app.AppConfig
import nl.petrichor.app.data.affiliate.AffiliateAdapter
import nl.petrichor.app.data.affiliate.AffiliateImage
import nl.petrichor.app.data.affiliate.AffiliateItem
import nl.petrichor.app.data.affiliate.AffiliateStore
import nl.petrichor.app.data.affiliate.affiliateHttpClient
import nl.petrichor.app.data.affiliate.buildAffiliateItem
import nl.petrichor.app.data.affiliate.currencySymbol
import nl.petrichor.app.data.affiliate.extractJsonObject
import nl.petrichor.app.data.affiliate.getHtml
import nl.petrichor.app.data.affiliate.scrapeJson
import nl.petrichor.app.data.wardrobe.ClothingType

/**
 * Flipkart adapter. Searches Flipkart for the wanted [ClothingType]'s search term and tags every
 * returned item with that type, assuming the query returns only it. Prefers the official
 * Flipkart Affiliate API (no scraping) when the affiliate tracking id + API token are configured
 * in AppConfig; otherwise it scrapes the search page, whose product cards are embedded as plain
 * `"productInfo":{...}` JSON blocks (baseUrl, titles, pricing, media). It injects the Flipkart
 * affiliate code into every product URL itself ([affiliateUrl]), so returned items carry
 * ready-to-go affiliate links. Any failure returns an empty list — the feed degrades silently.
 */
internal class FlipkartAdapter(
    private val client: HttpClient = affiliateHttpClient(),
    private val affiliateApi: FlipkartAffiliateApi =
        FlipkartAffiliateApi(client, AppConfig.AffiliateCodes.FLIPKART_CODE, AppConfig.AffiliateCodes.FLIPKART_AFFILIATE_TOKEN),
) : AffiliateAdapter {
    override suspend fun fetch(
        type: ClothingType,
        maxItems: Int,
    ): List<AffiliateItem> {
        // Nothing to look up for this type (e.g. its row's recommendedCount is 0): skip the
        // store entirely rather than search for zero items.
        if (maxItems <= 0) return emptyList()
        // One search per wanted type, using the row's own search term; the results are tagged
        // with [type] — we assume the store query for its search term returns only that type.
        // A failing search degrades to empty.
        val term = type.searchTerm
        val items =
            runCatching { fetchTerm(term, type, maxItems) }
                .onFailure {
                    if (it is CancellationException) {
                        currentCoroutineContext().ensureActive()
                    }
                }.getOrDefault(emptyList())
        return items.distinctBy { it.url }.take(maxItems)
    }

    private suspend fun fetchTerm(
        term: String,
        type: ClothingType,
        remaining: Int,
    ): List<AffiliateItem> {
        if (affiliateApi.isConfigured() && remaining > 0) {
            val raw = affiliateApi.search(term, minOf(FlipkartAffiliateApi.RESULT_COUNT, remaining))
            if (raw != null) {
                return raw.mapNotNull { item ->
                    buildAffiliateItem(
                        store = AffiliateStore.FLIPKART,
                        name = item.title,
                        url = affiliateUrl(item.url),
                        image = item.imageUrl?.let { AffiliateImage.Remote(it) },
                        price = item.price,
                        description = item.description,
                        type = type,
                    )
                }
            }
            // API configured but failed: fall through to the scraper.
        }
        return scrapeTerm(term, type)
    }

    @Suppress("TooGenericExceptionCaught") // any scrape failure degrades to no items
    private suspend fun scrapeTerm(
        term: String,
        type: ClothingType,
    ): List<AffiliateItem> {
        val html =
            try {
                client.getHtml(
                    "https://www.flipkart.com/search?q=${term.encodeURLParameter()}&marketplace=FLIPKART",
                    acceptLanguage = "en-IN,en;q=0.9",
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                return emptyList() // blocked or unreachable: stay silent
            }
        return parseSearchPage(html, type)
    }

    private fun parseSearchPage(
        html: String,
        type: ClothingType,
    ): List<AffiliateItem> {
        val items = mutableListOf<AffiliateItem>()
        var fromIndex = 0
        while (items.size < MAX_PARSE_BLOCKS) {
            val markerIndex = html.indexOf(PRODUCT_INFO_MARKER, fromIndex)
            val blockJson = if (markerIndex < 0) null else extractJsonObject(html, PRODUCT_INFO_MARKER, fromIndex)
            if (blockJson == null) break
            // Advance past the extracted block by locating it in the source, robust to any
            // whitespace between the marker and the opening brace.
            fromIndex = html.indexOf(blockJson, markerIndex) + blockJson.length
            parseBlock(blockJson, type)?.let { items += it }
        }
        return items
    }

    /** Parses one `"productInfo":{...}` JSON block; null when the block has no usable product. */
    private fun parseBlock(
        blockJson: String,
        type: ClothingType,
    ): AffiliateItem? {
        val value =
            runCatching { scrapeJson.decodeFromString<FlipkartProductInfo>(blockJson) }
                .getOrNull()
                ?.value ?: return null
        val name =
            value.titles
                ?.newTitle
                ?.trim()
                .orEmpty()
                .ifEmpty {
                    value.titles
                        ?.title
                        ?.trim()
                        .orEmpty()
                }
        val path = value.baseUrl
        return if (name.isEmpty() || path.isNullOrBlank()) {
            null
        } else {
            val url =
                when {
                    path.startsWith("https://") -> path
                    path.startsWith("http://") -> path.replaceFirst("http://", "https://")
                    path.startsWith("//") -> "https:$path"
                    else -> "https://www.flipkart.com$path"
                }
            val price = value.pricing?.prices?.effectivePrice()
            val image =
                value.media
                    ?.images
                    ?.firstOrNull()
                    ?.url
                    ?.resolveImageTemplate()
            buildAffiliateItem(
                store = AffiliateStore.FLIPKART,
                name = name,
                url = affiliateUrl(url),
                image = image?.let { AffiliateImage.Remote(it) },
                price = price,
                description = null,
                type = type,
            )
        }
    }

    /**
     * Injects the Flipkart affiliate tracking id into a product link via [flipkartAffiliateLink].
     * This adapter owns all Flipkart-specific tagging: every item it builds carries a ready-to-go
     * affiliate URL, and the feed/UI just open [AffiliateItem.url] as-is.
     */
    private fun affiliateUrl(url: String): String = flipkartAffiliateLink(url, AppConfig.AffiliateCodes.FLIPKART_CODE)

    /** Flipkart image URLs are templates: http://rukmini1.flixcart.com/image/{@width}/{@height}/...?q={@quality}. */
    private fun String.resolveImageTemplate(): String =
        replace("{@width}", "416")
            .replace("{@height}", "416")
            .replace("{@quality}", "90")
            .replace("http://", "https://")

    companion object {
        private const val MAX_PARSE_BLOCKS = 40

        // The key only; extractJsonObject scans forward to the opening '{', tolerating any
        // whitespace or colon formatting Flipkart applies after the key.
        private const val PRODUCT_INFO_MARKER = "\"productInfo\""
    }
}

/**
 * Appends the Flipkart affiliate tracking id to a product link as `?affid=<code>` — the
 * Flipkart-specific tagging lives here, inside the Flipkart adapter, not in shared code.
 * An empty/blank code returns the link unchanged (no-op) — never a broken URL. Only https
 * links are ever decorated, and it is idempotent: links that already carry `affid` (the Affiliate
 * API may return them pre-tagged) are left unchanged, never double-tagged.
 */
internal fun flipkartAffiliateLink(
    link: String,
    code: String?,
): String =
    if (link.startsWith("https://") && !code.isNullOrBlank()) {
        val builder = URLBuilder(link)
        if (builder.parameters["affid"] != null) link else builder.apply { parameters.append("affid", code) }.buildString()
    } else {
        link
    }

/**
 * Formats the effective price from a search-page `pricing.prices` array. The array lists the MRP
 * and — for items on sale — a lower "Special Price"/"Selling Price"; the lowest entry is what the
 * customer actually pays, so it wins over the struck-through before-sale MRP.
 */
internal fun List<FlipkartPrice>.effectivePrice(): String? =
    mapNotNull { p ->
        // Drop entries with no numeric amount (e.g. a non-numeric decimalValue) so they can
        // neither win the minimum nor render as a non-numeric price.
        (p.value ?: p.decimalValue?.replace(",", "")?.toDoubleOrNull())?.let { p to it }
    }.minByOrNull { it.second }
        ?.let { [p, _] ->
            p.decimalValue?.let { d -> "${currencySymbol(p.currency)} $d" }
                ?: p.value?.let { "${currencySymbol(p.currency)} $it" }
        }

@Serializable
private data class FlipkartProductInfo(
    val value: FlipkartProductValue? = null,
)

@Serializable
private data class FlipkartProductValue(
    val baseUrl: String? = null,
    val titles: FlipkartTitles? = null,
    val pricing: FlipkartPricing? = null,
    val media: FlipkartMedia? = null,
)

@Serializable
private data class FlipkartTitles(
    val newTitle: String? = null,
    val title: String? = null,
)

@Serializable
private data class FlipkartPricing(
    val prices: List<FlipkartPrice>? = null,
)

@Serializable
internal data class FlipkartPrice(
    val name: String? = null,
    val value: Double? = null,
    val decimalValue: String? = null,
    val currency: String? = null,
)

@Serializable
private data class FlipkartMedia(
    val images: List<FlipkartImage>? = null,
)

@Serializable
private data class FlipkartImage(
    val url: String? = null,
)
