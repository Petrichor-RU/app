package nl.petrichor.app.ui.wardrobe.localshop

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import nl.petrichor.app.data.localshop.LocalShop
import nl.petrichor.app.ui.wardrobe.CardCornerBadge

/**
 * The local-shop banner: a wide sibling of
 * [nl.petrichor.app.ui.wardrobe.affiliate.SponsoredClothingCard], shown as the wardrobe grid's
 * first row when the user's location is inside a bundled shop geofence. The card shows the store
 * image (bundled photo via [LocalShopImages], STOREFRONT placeholder icon when the key is unknown)
 * and a "Store" badge — no store name or other text on the card; the name appears in the detail
 * overlay. The whole card is clickable and opens that overlay. Icons use the app-wide
 * MaterialSymbolsRenderingScope from App.kt.
 */
@Composable
fun LocalShopBanner(
    shop: LocalShop,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val painter = LocalShopImages.rememberLocalShopPainter(shop.imageKey)
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            if (painter != null) {
                Image(
                    painter = painter,
                    contentDescription = "Local store",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                // Unknown or missing image key: centred placeholder glyph.
                MaterialSymbol(
                    iconName = MaterialSymbols.STOREFRONT,
                    contentDescription = "Local store",
                    modifier = Modifier.size(48.dp),
                )
            }
            CardCornerBadge(
                text = "Store",
                containerColour = MaterialTheme.colorScheme.secondaryContainer,
                contentColour = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}
