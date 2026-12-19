package nl.petrichor.app.data.affiliate

import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.affiliate.adapters.STATIC_ENTRIES
import nl.petrichor.app.resources.Res
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every shipped static entry must bundle its photo as an app resource, and every bundled product
 * photo must be a real image, so sponsored cards render with no network request. Lives in
 * `test@jvm` because compose resources cannot be read in Android local unit tests (no app assets
 * there).
 */
class StaticAffiliateBundledImageTest {
    @Test
    fun `every shipped static entry bundles its photo as an app resource`() {
        assertTrue(STATIC_ENTRIES.isNotEmpty())
        for (entry in STATIC_ENTRIES) {
            assertTrue(entry.image is AffiliateImage.Bundled, "entry ${entry.url} has no bundled photo")
        }
    }

    @Test
    fun `every bundled product image is a real JPEG resource so the card needs no network`() =
        runTest {
            assertTrue(BundledProductImage.entries.isNotEmpty())
            for (image in BundledProductImage.entries) {
                val bytes = Res.readBytes(image.resourcePath)
                // JPEG magic bytes (FF D8) — the bundled photo is a real image, not a stub.
                assertEquals(0xFF.toByte(), bytes[0], image.name)
                assertEquals(0xD8.toByte(), bytes[1], image.name)
                assertTrue(bytes.size > 40_000, "expected the card-sized JPEG for ${image.name}, got ${bytes.size} bytes")
            }
        }
}
