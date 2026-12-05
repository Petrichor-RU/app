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
                imageUrl = null,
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
                imageUrl = null,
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
                imageUrl = null,
                price = null,
                description = null,
                type = TestClothingTypes.type("T-Shirts"),
            )
        assertNull(item)
    }

    @Test
    fun `buildAffiliateItem carries a bundled base64 image through`() {
        val item =
            buildAffiliateItem(
                store = AffiliateStore.HM,
                name = "H&M Jeans",
                url = baseUrl,
                imageUrl = null,
                imageBase64 = "aGVsbG8=",
                price = null,
                description = null,
                type = TestClothingTypes.type("Jeans"),
            )
        assertEquals("aGVsbG8=", item?.imageBase64)
        assertEquals(baseUrl, item?.url)
    }

    @Test
    fun `buildAffiliateItem tags the item with the type the adapter searched for`() {
        val item =
            buildAffiliateItem(
                store = AffiliateStore.FLIPKART,
                name = "Hoodie",
                url = baseUrl,
                imageUrl = null,
                price = null,
                description = null,
                type = TestClothingTypes.type("Hoodies"),
            )
        assertEquals(TestClothingTypes.type("Hoodies"), item?.type)
    }
}
