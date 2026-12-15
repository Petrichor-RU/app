package nl.petrichor.app.data.media

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.CancellationException
import org.jetbrains.skia.Image

internal actual suspend fun loadRemoteImagePainter(url: String): Painter? = remoteImageBytes(url)?.let { loadImageBytesPainter(it) }

internal actual suspend fun loadImageBytesPainter(bytes: ByteArray): Painter? =
    try {
        BitmapPainter(Image.makeFromEncoded(bytes).toComposeImageBitmap())
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        null
    }
