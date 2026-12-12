package nl.petrichor.app.data.media

import androidx.compose.ui.graphics.painter.Painter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import nl.petrichor.app.resources.Res

/**
 * Decoded bundled resource images, keyed by resource path. Bundled images are immutable app
 * content and few in number, so each is decoded once and kept for the app's lifetime — no
 * eviction needed. Only touched from the UI thread (via composition-scoped coroutines).
 */
private val bundledImageCache = mutableMapOf<String, Painter?>()

/**
 * Loads a bundled image resource (`composeResources`, e.g. a hand-picked static affiliate item's
 * photo) into a [Painter]. The bytes come from the app bundle via [Res.readBytes], so no network
 * is involved — it also works offline and on WASM, where remote fetches are CORS-blocked. The
 * result (including null) is cached per [resourcePath]. Null when the bytes do not decode to an
 * image.
 */
internal suspend fun loadBundledImagePainter(resourcePath: String): Painter? =
    if (bundledImageCache.containsKey(resourcePath)) {
        bundledImageCache[resourcePath]
    } else {
        loadBundledOrNull(resourcePath).also { bundledImageCache[resourcePath] = it }
    }

/** Reads and decodes [resourcePath]; null when the resource is missing or not a decodable image. */
@Suppress("TooGenericExceptionCaught") // a missing/undecodable bundled resource just yields no painter
private suspend fun loadBundledOrNull(resourcePath: String): Painter? =
    try {
        loadImageBytesPainter(Res.readBytes(resourcePath))
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }
