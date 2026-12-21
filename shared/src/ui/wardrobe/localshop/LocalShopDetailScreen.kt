package nl.petrichor.app.ui.wardrobe.localshop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import nl.petrichor.app.data.localshop.LocalShop
import nl.petrichor.app.data.localshop.openingHoursLines
import nl.petrichor.app.ui.wardrobe.DetailRow

/** Screen width from which the detail image is considered wide. */
private val WideScreenMinWidth = 600.dp

/** Height of the detail image on wide screens: full width at the 2:1 ratio would make it very tall, so the height is capped instead. */
private val ShopDetailImageWideHeight = 320.dp

/**
 * Full-screen detail of a local shop, mirroring
 * [nl.petrichor.app.ui.wardrobe.affiliate.AffiliateDetailScreen]: a single scrolling column with
 * the store image, the name, the address and opening-hours rows, the description and a primary
 * "Navigate to store" button handled by [onNavigate] — WardrobeScreen opens the shop's `geo:` URI
 * in the system maps app via PlatformBrowser (rewritten to Apple Maps on iOS).
 */
@Composable
fun LocalShopDetailScreen(
    shop: LocalShop,
    onDismiss: () -> Unit,
    onNavigate: (LocalShop) -> Unit,
    modifier: Modifier = Modifier,
) {
    val painter = LocalShopImages.rememberLocalShopPainter(shop.imageKey)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        // The app shell owns the system-bar insets (the overlay sits above the app navigation
        // bar), so the default bottom inset must not reserve a strip under the scroll container.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { paddingValues ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LocalShopDetailImage(
                shop = shop,
                painter = painter,
                modifier = Modifier.fillMaxWidth(),
            )

            LocalShopDetailHeader(
                shop = shop,
                onDismiss = onDismiss,
            )

            DetailRow(
                icon = MaterialSymbols.LOCATION_ON,
                label = "Address",
                value = shop.address,
                isMultiline = true,
            )

            DetailRow(
                icon = MaterialSymbols.INFO,
                label = "Description",
                value = shop.description,
                isMultiline = true,
            )

            DetailRow(
                icon = MaterialSymbols.SCHEDULE,
                label = "Opening hours",
                value = shop.openingHoursLines().joinToString("\n"),
                isMultiline = true,
            )

            Button(
                onClick = { onNavigate(shop) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Navigate to store")
            }
        }
    }
}

/**
 * Full-width photo card for the store, or a placeholder glyph when the image key is unknown. The
 * card always spans the full width; on narrow screens its height follows the 2:1 ratio, on wide
 * screens the height is capped at [ShopDetailImageWideHeight] so the image does not become very tall.
 */
@Composable
private fun LocalShopDetailImage(
    shop: LocalShop,
    painter: Painter?,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val imageModifier =
            if (maxWidth >= WideScreenMinWidth) {
                Modifier.height(ShopDetailImageWideHeight)
            } else {
                Modifier.aspectRatio(2f)
            }
        Card(
            modifier = imageModifier,
            shape = MaterialTheme.shapes.medium,
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                if (painter != null) {
                    Image(
                        painter = painter,
                        contentDescription = shop.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    MaterialSymbol(
                        iconName = MaterialSymbols.STOREFRONT,
                        contentDescription = shop.name,
                        modifier = Modifier.size(64.dp),
                    )
                }
            }
        }
    }
}

/** Title row with the store name and the close button. */
@Composable
private fun LocalShopDetailHeader(
    shop: LocalShop,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = shop.name,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDismiss) {
            MaterialSymbol(
                iconName = MaterialSymbols.CLOSE,
                contentDescription = "Close",
            )
        }
    }
}
