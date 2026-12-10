package nl.petrichor.app.ui.recommendation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import nl.petrichor.app.data.recommendation.DefaultClothingIcon
import nl.petrichor.app.data.recommendation.isDefaultPiece
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.ui.ImageSize
import nl.petrichor.app.ui.icons.PhotoPlaceholderIcon
import nl.petrichor.app.ui.rememberStoredImagePainter
import nl.petrichor.app.ui.wardrobe.rememberDefaultClothingPainter

private val SIDE_PREVIEW_SIZE = 58.dp
private const val PREVIEW_ARTWORK_ALPHA = 0.55f

/** Direction a [SidePiecePreview] steps when tapped. */
internal enum class StepDirection {
    PREVIOUS,
    NEXT,
}

/**
 * Tappable dimmed mini-preview of an adjacent garment flanking the active [ClothingCard]
 * in a multi-piece clothing zone. Purely click-driven so horizontal swipes pass through to
 * the outer outfit pager.
 */
@Composable
internal fun SidePiecePreview(
    piece: ClothingPiece,
    direction: StepDirection,
    groupLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val directionPrefix = if (direction == StepDirection.PREVIOUS) "Previous" else "Next"
    val actionLabel = "$directionPrefix $groupLabel"

    Column(
        modifier =
            modifier
                .width(SIDE_PREVIEW_SIZE)
                .clip(MaterialTheme.shapes.small)
                .semantics { contentDescription = actionLabel }
                .clickable(
                    role = Role.Button,
                    onClickLabel = actionLabel,
                    onClick = onClick,
                ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SidePreviewThumbnail(piece = piece, direction = direction)
        val pieceName = piece.name
        if (!pieceName.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = pieceName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SidePreviewThumbnail(
    piece: ClothingPiece,
    direction: StepDirection,
) {
    Box(
        modifier =
            Modifier
                .size(SIDE_PREVIEW_SIZE)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
        contentAlignment = Alignment.Center,
    ) {
        SidePreviewArtwork(piece = piece)
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.28f)),
        )
        Box(
            modifier =
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.90f)),
            contentAlignment = Alignment.Center,
        ) {
            MaterialSymbol(
                iconName =
                    if (direction == StepDirection.PREVIOUS) {
                        MaterialSymbols.CHEVRON_LEFT
                    } else {
                        MaterialSymbols.CHEVRON_RIGHT
                    },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun SidePreviewArtwork(piece: ClothingPiece) {
    val isDefaultGarment = piece.isDefaultPiece || DefaultClothingIcon.fromImagePath(piece.imagePath) != null
    if (isDefaultGarment) {
        val defaultPainter = rememberDefaultClothingPainter(piece.imagePath)
        if (defaultPainter != null) {
            Image(
                painter = defaultPainter,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().padding(6.dp).alpha(PREVIEW_ARTWORK_ALPHA),
                contentScale = ContentScale.Fit,
            )
        } else {
            PhotoPlaceholderIcon(
                contentDescription = null,
                modifier = Modifier.fillMaxSize(0.5f).alpha(PREVIEW_ARTWORK_ALPHA),
            )
        }
        return
    }
    val storedPainter = rememberStoredImagePainter(piece.imagePath, ImageSize.THUMBNAIL)
    if (storedPainter != null) {
        Image(
            painter = storedPainter,
            contentDescription = null,
            modifier = Modifier.fillMaxSize().alpha(PREVIEW_ARTWORK_ALPHA),
            contentScale = ContentScale.Crop,
        )
    } else {
        PhotoPlaceholderIcon(
            contentDescription = null,
            modifier = Modifier.fillMaxSize(0.5f).alpha(PREVIEW_ARTWORK_ALPHA),
        )
    }
}
