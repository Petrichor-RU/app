package nl.petrichor.app.data.media

import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.affiliate.BundledProductImage
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class BundledImagePainterTest {
    @Test
    fun `loadBundledImagePainter decodes every bundled photo into a painter without network`() =
        runTest {
            for (image in BundledProductImage.entries) {
                assertNotNull(loadBundledImagePainter(image.resourcePath), image.name)
            }
        }

    @Test
    fun `loadBundledImagePainter caches the decoded painter per resource path`() =
        runTest {
            val path = BundledProductImage.entries.first().resourcePath
            val first = loadBundledImagePainter(path)
            val second = loadBundledImagePainter(path)
            assertSame(first, second)
        }

    @Test
    fun `loadBundledImagePainter returns null for a missing resource`() =
        runTest {
            assertNull(loadBundledImagePainter("files/does_not_exist.jpg"))
        }
}
