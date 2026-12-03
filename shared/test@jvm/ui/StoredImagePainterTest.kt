package nl.petrichor.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull

@OptIn(ExperimentalTestApi::class)
class StoredImagePainterTest {
    private val files = mutableListOf<File>()

    @AfterTest
    fun cleanUp() {
        files.forEach { it.delete() }
    }

    /** A stored photo of the given shape, so tests can tell two photos apart by size. */
    private fun storedPhoto(
        width: Int,
        height: Int,
    ): String {
        val bytes =
            assertNotNull(
                Surface.makeRasterN32Premul(width, height).makeImageSnapshot().encodeToData(EncodedImageFormat.PNG),
            ).bytes
        return File
            .createTempFile("petrichor-photo", ".png")
            .also {
                it.writeBytes(bytes)
                files += it
            }.absolutePath
    }

    @Test
    fun `changing the photo path shows the new photo, not the previous one`() =
        runDesktopComposeUiTest {
            val wide = storedPhoto(300, 100)
            val tall = storedPhoto(100, 300)
            var path by mutableStateOf(wide)
            var shown: Painter? = null
            setContent { shown = rememberStoredImagePainter(path, ImageSize.FULL) }
            waitUntil(timeoutMillis = 5_000) { shown?.intrinsicSize?.width == 300f }

            // As when an existing item's photo is replaced while its card stays on screen.
            path = tall

            waitUntil(timeoutMillis = 5_000) { shown?.intrinsicSize?.width == 100f }
        }
}
