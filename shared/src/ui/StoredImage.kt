package nl.petrichor.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.painter.Painter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.petrichor.app.data.media.LruByteCache
import nl.petrichor.app.data.media.loadImagePainter

private const val CACHE_BUDGET_BYTES = 48L * 1024 * 1024
private const val BYTES_PER_PIXEL = 4
private const val UNKNOWN_PAINTER_BYTES = 1024L * 1024

/** Estimated memory of a decoded image: its pixels at 4 bytes each. */
private fun estimatedBytes(painter: Painter): Long {
    val size = painter.intrinsicSize
    return if (size == Size.Unspecified) UNKNOWN_PAINTER_BYTES else (size.width * size.height).toLong() * BYTES_PER_PIXEL
}

/** Decoded stored photos, shared by every screen; only read and written on the UI thread. */
private val storedImageCache = LruByteCache(CACHE_BUDGET_BYTES, ::estimatedBytes)

/**
 * A stored photo ([path] as kept in the database) decoded at most [size] on its longest side.
 * Returns the cached painter immediately when this photo was shown before; otherwise null while
 * it decodes off the UI thread (callers show their placeholder meanwhile), then the painter, or
 * null for good when the file cannot be read.
 */
@Composable
internal fun rememberStoredImagePainter(
    path: String?,
    size: ImageSize,
): Painter? {
    if (path.isNullOrEmpty()) return null
    val key = "${size.maxDimension}:$path"
    val painter by produceState(initialValue = storedImageCache[key], key) {
        if (value == null) {
            val decoded = withContext(Dispatchers.Default) { decodeOrNull(path, size) }
            // Back on the UI thread here, so the cache is only ever touched from one thread.
            if (decoded != null) storedImageCache.put(key, decoded)
            value = decoded
        }
    }
    return painter
}

@Suppress("TooGenericExceptionCaught") // an unreadable or corrupt file just shows the placeholder
private fun decodeOrNull(
    path: String,
    size: ImageSize,
): Painter? =
    try {
        loadImagePainter(path, size.maxDimension)
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        null
    }
