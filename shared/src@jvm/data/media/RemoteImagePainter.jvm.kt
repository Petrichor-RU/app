package nl.petrichor.app.data.media

import androidx.compose.ui.graphics.painter.Painter
import kotlinx.coroutines.CancellationException

internal actual suspend fun loadRemoteImagePainter(url: String): Painter? = remoteImageBytes(url)?.let { loadImageBytesPainter(it) }

internal actual suspend fun loadImageBytesPainter(bytes: ByteArray): Painter? =
    try {
        decodeExifOrientedImagePainter(bytes)
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        null
    }
