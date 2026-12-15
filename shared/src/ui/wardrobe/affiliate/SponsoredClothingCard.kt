package nl.petrichor.app.ui.wardrobe.affiliate

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import nl.petrichor.app.data.affiliate.AffiliateItem
import nl.petrichor.app.ui.icons.ProductPlaceholderIcon
import nl.petrichor.app.ui.wardrobe.CardCornerBadge

/**
 * Grid card for a sponsored product: square product photo (remote, or a bundled base64 image
 * for hand-picked items), a "Sponsored" badge at the top-start
 * (theme secondary container colour), no name overlay and no price on the card (price is
 * shown on the detail screen only).
 */
@Composable
fun SponsoredClothingCard(
    item: AffiliateItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val painter = rememberAffiliateImagePainter(item)
    Card(
        modifier =
            modifier
                .aspectRatio(1f)
                .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            if (painter != null) {
                Image(
                    painter = painter,
                    contentDescription = "Sponsored: ${item.name}",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                // No image yet (still loading) or none loadable: centred placeholder.
                ProductPlaceholderIcon(
                    contentDescription = "Sponsored: ${item.name}",
                    modifier = Modifier.fillMaxSize(0.5f),
                )
            }
            CardCornerBadge(
                text = "Sponsored",
                containerColour = MaterialTheme.colorScheme.secondaryContainer,
                contentColour = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}
