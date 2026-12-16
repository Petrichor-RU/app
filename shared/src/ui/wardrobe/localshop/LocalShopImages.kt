package nl.petrichor.app.ui.wardrobe.localshop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.Painter
import nl.petrichor.app.data.media.loadBundledImagePainter

/**
 * The single map from a local shop's GeoJSON `image` key to its bundled image resource path
 * (`composeResources/files`). An unknown or missing key has no entry here, and
 * [rememberLocalShopPainter] returns null for it — callers then show the STOREFRONT
 * placeholder icon.
 */
object LocalShopImages {
    /** Image key of Het Duurzame Warenhuis, Nijmegen (see `local_shops.geojson`). */
    const val HET_DUURZAME_WARENHUIS = "het_duurzame_warenhuis"

    /** Image key of Vielgut, Eindhoven (see `local_shops.geojson`). */
    const val VIELGUT = "vielgut"

    private val resourcePaths: Map<String, String> =
        mapOf(
            HET_DUURZAME_WARENHUIS to "files/het_duurzame_warenhuis.jpg",
            VIELGUT to "files/vielgut.jpg",
        )

    /**
     * Loads the bundled image for [imageKey] into a [Painter]; null when the key is unknown or the
     * resource cannot be decoded (placeholder icon then). The bundled bytes come from the app
     * bundle via `Res.readBytes`, so no network is involved.
     */
    @Composable
    fun rememberLocalShopPainter(imageKey: String): Painter? {
        val resourcePath = resourcePaths[imageKey]
        var painter by remember(resourcePath) { mutableStateOf<Painter?>(null) }
        LaunchedEffect(resourcePath) {
            painter = resourcePath?.let { loadBundledImagePainter(it) }
        }
        return painter
    }
}
