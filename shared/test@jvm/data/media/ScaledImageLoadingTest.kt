package nl.petrichor.app.data.media

import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ScaledImageLoadingTest {
    private val stored = File.createTempFile("petrichor-scaled", ".png")

    @AfterTest
    fun cleanUp() {
        stored.delete()
    }

    /** A 2000x1000 PNG on disk, standing in for a large stored camera photo. */
    private fun writeWidePhoto(): String {
        val surface = Surface.makeRasterN32Premul(2000, 1000)
        surface.canvas.drawRect(Rect.makeWH(2000f, 1000f), Paint().apply { color = Color.BLUE })
        val bytes = assertNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes
        stored.writeBytes(bytes)
        return stored.absolutePath
    }

    @Test
    fun `a stored photo is decoded no larger than the requested size, keeping its shape`() {
        val painter = assertNotNull(loadImagePainter(writeWidePhoto(), maxDimension = 512))

        assertEquals(512f, painter.intrinsicSize.width)
        assertEquals(256f, painter.intrinsicSize.height)
    }

    @Test
    fun `a photo smaller than the requested size is not enlarged`() {
        val painter = assertNotNull(loadImagePainter(writeWidePhoto(), maxDimension = 4096))

        assertEquals(2000f, painter.intrinsicSize.width)
    }

    @Test
    fun `a missing file decodes to nothing instead of failing`() {
        assertNull(loadImagePainter(File(stored.parentFile, "does-not-exist.png").absolutePath, maxDimension = 512))
    }
}
