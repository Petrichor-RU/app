package nl.petrichor.app.ui.wardrobe

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.petrichor.app.data.recommendation.DefaultClothingIcon
import nl.petrichor.app.data.recommendation.isDefaultPiece
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.ui.ImageSize
import nl.petrichor.app.ui.icons.PhotoPlaceholderIcon
import nl.petrichor.app.ui.rememberStoredImagePainter

/** True when [ClothingPiece] should render bundled default artwork instead of a stored user photo. */
internal fun ClothingPiece.usesDefaultArtwork(): Boolean = isDefaultPiece || DefaultClothingIcon.fromImagePath(imagePath) != null

/**
 * Renders a garment's visual artwork — either its bundled default illustration (with
 * [defaultPadding] and [ContentScale.Fit]) or its stored wardrobe photo ([ContentScale.Crop]),
 * falling back to [PhotoPlaceholderIcon] when unavailable or still pending.
 */
@Composable
internal fun ClothingPieceArtwork(
    clothing: ClothingPiece,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    defaultPadding: Dp = 18.dp,
    imageSize: ImageSize = ImageSize.THUMBNAIL,
) {
    val isDefault = clothing.usesDefaultArtwork()
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        val painter =
            if (isDefault) {
                rememberDefaultClothingPainter(clothing.imagePath)
            } else {
                rememberStoredImagePainter(clothing.imagePath, imageSize)
            }
        if (painter != null) {
            Image(
                painter = painter,
                contentDescription = contentDescription,
                modifier = if (isDefault) Modifier.fillMaxSize().padding(defaultPadding) else Modifier.fillMaxSize(),
                contentScale = if (isDefault) ContentScale.Fit else ContentScale.Crop,
            )
        } else {
            PhotoPlaceholderIcon(
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(0.5f),
            )
        }
    }
}

/** Compact corner tag indicating a sample default garment not yet in the user's wardrobe. */
@Composable
internal fun DefaultPieceBadge(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .padding(6.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Text(
            text = "Sample",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
