package nl.petrichor.app.ui.wardrobe

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.ui.ImageSize
import nl.petrichor.app.ui.icons.LaundryIcon
import nl.petrichor.app.ui.icons.PhotoPlaceholderIcon
import nl.petrichor.app.ui.icons.SelectionIcon
import nl.petrichor.app.ui.rememberStoredImagePainter

/**
 * Card component for displaying a clothing item in the wardrobe.
 * When [onLaundryClick] is provided (recommendation screen), a laundry badge is shown
 * at the top right of the card.
 * When [isSelected] is non-null (piece picker), a selection badge is shown
 * at the top right of the card instead, and the tap should toggle selection.
 */
@Composable
fun ClothingCard(
    clothing: ClothingPiece,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSelected: Boolean? = null,
    onLaundryClick: (() -> Unit)? = null,
) {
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
            val defaultPainter = rememberDefaultClothingPainter(clothing.imagePath)
            val contentDescription = clothing.name ?: "Clothing item"
            if (defaultPainter != null) {
                DefaultClothingArtwork(
                    painter = defaultPainter,
                    contentDescription = contentDescription,
                )
                DefaultPieceBadge(modifier = Modifier.align(Alignment.TopStart))
            } else {
                UserClothingArtwork(
                    imagePath = clothing.imagePath,
                    contentDescription = contentDescription,
                )
            }

            // Optional selection badge at the top right (piece picker only)
            if (isSelected != null) {
                SelectionBadge(
                    isSelected = isSelected,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            } else {
                // Optional laundry badge at the top right (recommendation screen only)
                onLaundryClick?.let { onLaundry ->
                    LaundryBadge(
                        pieceName = clothing.name,
                        onClick = onLaundry,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
            }

            // Optional name overlay at bottom
            clothing.name?.let { name ->
                NameOverlay(
                    name = name,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

@Composable
private fun DefaultClothingArtwork(
    painter: Painter,
    contentDescription: String,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painter,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize().padding(18.dp),
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
private fun UserClothingArtwork(
    imagePath: String,
    contentDescription: String,
) {
    val painter = rememberStoredImagePainter(imagePath, ImageSize.THUMBNAIL)
    if (painter != null) {
        Image(
            painter = painter,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
    } else {
        PhotoPlaceholderIcon(
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(0.5f),
        )
    }
}

/** Compact corner tag indicating a sample default garment not yet in the user's wardrobe. */
@Composable
private fun DefaultPieceBadge(modifier: Modifier = Modifier) {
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

@Composable
private fun SelectionBadge(
    isSelected: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .padding(6.dp)
                .size(32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center,
    ) {
        SelectionIcon(isSelected = isSelected)
    }
}

@Composable
private fun NameOverlay(
    name: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(8.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)),
    ) {
        Text(
            text = name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun LaundryBadge(
    pieceName: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .padding(6.dp)
                .size(32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LaundryIcon(
            isInLaundry = false,
            contentDescription = "Mark ${pieceName ?: "piece"} in laundry",
        )
    }
}
