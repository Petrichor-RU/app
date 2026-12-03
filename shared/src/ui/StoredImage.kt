package nl.petrichor.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.painter.Painter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.petrichor.app.data.media.LruByteCache
import nl.petrichor.app.data.media.decodesAtRequestedSize
import nl.petrichor.app.data.media.loadImagePainter

private const val CACHE_BUDGET_BYTES = 48L * 1024 * 1024
private const val BYTES_PER_PIXEL = 4
private const val UNKNOWN_PAINTER_BYTES = 1024L * 1024

/**
 * Cache key of one decoded photo. Holds a reference to [path] rather than a concatenated copy,
 * which matters on Web where a stored path is a whole base64 data URL.
 */
private data class StoredImageKey(
    val path: String,
    val maxDimension: Int,
)

/** Estimated memory of a decoded image: its pixels at 4 bytes each. */
private fun estimatedBytes(painter: Painter): Long {
    val size = painter.intrinsicSize
    return if (size == Size.Unspecified) UNKNOWN_PAINTER_BYTES else (size.width * size.height).toLong() * BYTES_PER_PIXEL
}

/** Decoded stored photos, shared by every screen; only read and written on the UI thread. */
private val storedImageCache = LruByteCache<StoredImageKey, Painter>(CACHE_BUDGET_BYTES, ::estimatedBytes)

/**
 * A stored photo ([path] as kept in the database) decoded at most [size] on its longest side.
 * Returns the cached painter immediately when this photo was shown before; otherwise null while
 * it decodes off the UI thread (callers show their placeholder meanwhile), then the painter, or
 * null for good when the file cannot be read. A new [path] or [size] (for example after editing
 * an item's photo) always shows that photo, never the previous one.
 */
@Composable
internal fun rememberStoredImagePainter(
    path: String?,
    size: ImageSize,
): Painter? {
    if (path.isNullOrEmpty()) return null
    // Platforms that cannot decode at a reduced size would otherwise cache the same full-size
    // photo twice (once per ImageSize), so they share one entry.
    val maxDimension = if (decodesAtRequestedSize) size.maxDimension else ImageSize.FULL.maxDimension
    val key = remember(path, maxDimension) { StoredImageKey(path, maxDimension) }
    // Keyed state: a new path starts from that photo's cache entry (or nothing), never the old photo.
    var painter by remember(key) { mutableStateOf(storedImageCache.peek(key)) }
    LaunchedEffect(key) {
        if (painter != null) {
            storedImageCache[key] // mark as recently used; outside composition
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.Default) { decodeOrNull(path, maxDimension) }
        // Back on the UI thread here, so the cache is only ever touched from one thread.
        if (decoded != null) storedImageCache.put(key, decoded)
        painter = decoded
    }
    return painter
}

@Suppress("TooGenericExceptionCaught") // an unreadable or corrupt file just shows the placeholder
private fun decodeOrNull(
    path: String,
    maxDimension: Int,
): Painter? =
    try {
        loadImagePainter(path, maxDimension)
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        null
    }
