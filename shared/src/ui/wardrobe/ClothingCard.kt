package nl.petrichor.app.ui.wardrobe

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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.isDefaultPiece
import nl.petrichor.app.ui.icons.LaundryIcon
import nl.petrichor.app.ui.icons.SelectionIcon

/**
 * Card component for displaying a clothing item in the wardrobe or suggestions tab.
 * Virtual default garments render bundled artwork (or a placeholder when pending) with a
 * "Sample" badge at the top-start; user garments render their stored photo.
 * When [onLaundryClick] is provided (recommendation screen), a laundry badge is shown
 * at the top right of the card.
 * When [isSelected] is non-null (piece picker), a selection badge is shown
 * at the top right of the card instead, and the tap should toggle selection.
 */
@Composable
fun ClothingCard(
    clothing: ClothingPiece,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    isSelected: Boolean? = null,
    onLaundryClick: (() -> Unit)? = null,
) {
    val clickModifier =
        if (onClick != null) {
            Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick)
        } else {
            Modifier.semantics(mergeDescendants = true) {}
        }
    Card(
        modifier =
            modifier
                .aspectRatio(1f)
                .then(clickModifier),
        shape = MaterialTheme.shapes.medium,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            ClothingPieceArtwork(
                clothing = clothing,
                contentDescription = clothing.name ?: "Clothing item",
                modifier = Modifier.fillMaxSize(),
            )
            if (clothing.isDefaultPiece) {
                CardCornerBadge(
                    text = "Sample",
                    containerColour = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColour = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.align(Alignment.TopStart),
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
