package nl.petrichor.app.ui.wardrobe.affiliate

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nl.petrichor.app.data.affiliate.AffiliateItem
import nl.petrichor.app.ui.icons.ProductPlaceholderIcon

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
            GridCardBadge(
                text = "Sponsored",
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}

/** Compact corner tag on a grid card, in the theme's secondary container colour. Internal so the local-shop banner reuses it too. */
@Composable
internal fun GridCardBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .padding(6.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
