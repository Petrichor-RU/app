package nl.petrichor.app.data.affiliate

import nl.petrichor.app.data.wardrobe.TestClothingTypes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * [buildAffiliateItem] is store-agnostic: it uses the url exactly as the adapter passed it.
 * Affiliate-code injection is the adapter's job (the Flipkart adapter tags urls via
 * flipkartAffiliateLink before calling this — covered by FlipkartAffiliateLinkTest).
 */
class AffiliateAdapterTest {
    private val baseUrl = "https://www.flipkart.com/p/itm1?pid=X"

    @Test
    fun `buildAffiliateItem keeps an already affiliate-tagged url unchanged`() {
        val tagged = "$baseUrl&affid=fk-1"
        val item =
            buildAffiliateItem(
                store = AffiliateStore.FLIPKART,
                name = "Hoodie",
                url = tagged,
                image = null,
                price = null,
                description = null,
                type = TestClothingTypes.type("T-Shirts"),
            )
        assertEquals(tagged, item?.url)
        assertEquals(tagged, item?.id)
    }

    @Test
    fun `buildAffiliateItem keeps a plain url unchanged`() {
        val item =
            buildAffiliateItem(
                store = AffiliateStore.FLIPKART,
                name = "Hoodie",
                url = baseUrl,
                image = null,
                price = null,
                description = null,
                type = TestClothingTypes.type("T-Shirts"),
            )
        assertEquals(baseUrl, item?.url)
        assertEquals(baseUrl, item?.id)
    }

    @Test
    fun `buildAffiliateItem drops non-https urls`() {
        val item =
            buildAffiliateItem(
                store = AffiliateStore.FLIPKART,
                name = "Hoodie",
                url = "http://www.flipkart.com/p/itm1",
                image = null,
                price = null,
                description = null,
                type = TestClothingTypes.type("T-Shirts"),
            )
        assertNull(item)
    }

    @Test
    fun `buildAffiliateItem carries a bundled image through`() {
        val item =
            buildAffiliateItem(
                store = AffiliateStore.HM,
                name = "Picked item",
                url = baseUrl,
                image = AffiliateImage.Bundled(BundledProductImage.UNIQLO_E481040),
                price = null,
                description = null,
                type = TestClothingTypes.type("Jeans"),
            )
        assertEquals(AffiliateImage.Bundled(BundledProductImage.UNIQLO_E481040), item?.image)
        assertEquals(baseUrl, item?.url)
    }

    @Test
    fun `buildAffiliateItem drops a non-https remote image`() {
        val item =
            buildAffiliateItem(
                store = AffiliateStore.FLIPKART,
                name = "Hoodie",
                url = baseUrl,
                image = AffiliateImage.Remote("http://rukmini1.flixcart.com/image/400/400/hoodie.jpeg"),
                price = null,
                description = null,
                type = TestClothingTypes.type("T-Shirts"),
            )
        assertEquals(baseUrl, item?.url)
        assertNull(item?.image)
    }

    @Test
    fun `buildAffiliateItem tags the item with the type the adapter searched for`() {
        val item =
            buildAffiliateItem(
                store = AffiliateStore.FLIPKART,
                name = "Hoodie",
                url = baseUrl,
                image = null,
                price = null,
                description = null,
                type = TestClothingTypes.type("Hoodies"),
            )
        assertEquals(TestClothingTypes.type("Hoodies"), item?.type)
    }
}
