package nl.petrichor.app.ui.wardrobe.affiliate

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.Painter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import nl.petrichor.app.data.affiliate.AffiliateImage
import nl.petrichor.app.data.affiliate.AffiliateItem
import nl.petrichor.app.data.media.loadBundledImagePainter
import nl.petrichor.app.data.media.loadRemoteImagePainter

/**
 * Loads a sponsored item's [AffiliateItem.image] into a [Painter]: a [AffiliateImage.Bundled] photo
 * is read from the app bundle (no network, works offline and on WASM), a [AffiliateImage.Remote]
 * URL is fetched. Null when there is no image or loading fails (no network, CORS on WASM,
 * undecodable) — callers fall back to a placeholder icon.
 */
@Composable
internal fun rememberAffiliateImagePainter(item: AffiliateItem): Painter? {
    var painter by remember(item.image) { mutableStateOf<Painter?>(null) }
    LaunchedEffect(item.image) {
        painter =
            when (val image = item.image) {
                is AffiliateImage.Bundled -> {
                    loadBundledImagePainter(image.image.resourcePath)
                }

                is AffiliateImage.Remote -> {
                    try {
                        loadRemoteImagePainter(image.url)
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (_: Exception) {
                        ensureActive()
                        null // no network / CORS / undecodable: placeholder icon
                    }
                }

                null -> {
                    null
                }
            }
    }
    return painter
}
