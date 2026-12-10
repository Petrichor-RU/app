package nl.petrichor.app.data.affiliate

import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.affiliate.adapters.StaticAffiliateAdapter
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import nl.petrichor.app.resources.Res
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The shipped hand-picked entry must carry a bundled photo resource that is a real image, so its
 * card renders with no network request. Lives in `test@jvm` because compose resources cannot be
 * read in Android local unit tests (no app assets there).
 */
class StaticAffiliateBundledImageTest {
    @Test
    fun `the shipped entry bundles its photo as an app resource so the card needs no network`() =
        runTest {
            val item =
                StaticAffiliateAdapter(
                    types = { TestClothingTypes.types },
                ).fetch(TestClothingTypes.type("Jeans"), MAX_AFFILIATE_ITEMS).single()
            val bundled = assertNotNull(item.image as? AffiliateImage.Bundled)
            assertEquals(BundledProductImage.HM_JEANS, bundled.image)
            val bytes = Res.readBytes(bundled.image.resourcePath)
            // JPEG magic bytes (FF D8) — the bundled photo is a real image, not a stub.
            assertEquals(0xFF.toByte(), bytes[0])
            assertEquals(0xD8.toByte(), bytes[1])
            assertTrue(bytes.size > 40_000, "expected the card-sized JPEG, got ${bytes.size} bytes")
        }
}
