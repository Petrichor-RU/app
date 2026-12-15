package nl.petrichor.app.data.media

import kotlinx.coroutines.test.runTest
import nl.petrichor.app.data.affiliate.BundledProductImage
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class BundledImagePainterTest {
    @Test
    fun `loadBundledImagePainter decodes the shipped bundled photo into a painter without network`() =
        runTest {
            assertNotNull(loadBundledImagePainter(BundledProductImage.HM_JEANS.resourcePath))
        }

    @Test
    fun `loadBundledImagePainter caches the decoded painter per resource path`() =
        runTest {
            val first = loadBundledImagePainter(BundledProductImage.HM_JEANS.resourcePath)
            val second = loadBundledImagePainter(BundledProductImage.HM_JEANS.resourcePath)
            assertSame(first, second)
        }

    @Test
    fun `loadBundledImagePainter returns null for a missing resource`() =
        runTest {
            assertNull(loadBundledImagePainter("files/does_not_exist.jpg"))
        }
}
