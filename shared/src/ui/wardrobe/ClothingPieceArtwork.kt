package nl.petrichor.app.ui.wardrobe

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.DefaultClothingIcon
import nl.petrichor.app.data.wardrobe.isDefaultPiece
import nl.petrichor.app.resources.Res
import nl.petrichor.app.resources.allDrawableResources
import nl.petrichor.app.ui.ImageSize
import nl.petrichor.app.ui.icons.PhotoPlaceholderIcon
import nl.petrichor.app.ui.rememberStoredImagePainter
import org.jetbrains.compose.resources.painterResource

internal const val DEFAULT_DRAWABLE_PREFIX = "default_"

/** Expected Compose Multiplatform drawable resource name (`"default_<slug>"`). */
internal fun DefaultClothingIcon.drawableName(): String = "$DEFAULT_DRAWABLE_PREFIX$slug"

/**
 * Renders a garment's visual artwork — either its bundled default illustration (on a
 * `surfaceContainerLow` backdrop with [defaultPadding] and [ContentScale.Fit]) or its stored
 * wardrobe photo ([ContentScale.Crop]), falling back to [PhotoPlaceholderIcon] when unavailable
 * or still pending.
 */
@Composable
internal fun ClothingPieceArtwork(
    clothing: ClothingPiece,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    defaultPadding: Dp = 18.dp,
) {
    val isDefault = clothing.isDefaultPiece
    val boxModifier =
        if (isDefault) {
            modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)
        } else {
            modifier
        }
    Box(
        modifier = boxModifier,
        contentAlignment = Alignment.Center,
    ) {
        val painter =
            if (isDefault) {
                rememberDefaultClothingPainter(clothing.imagePath)
            } else {
                rememberStoredImagePainter(clothing.imagePath, ImageSize.THUMBNAIL)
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

@Composable
private fun rememberDefaultClothingPainter(imagePath: String): Painter? {
    val drawable =
        remember(imagePath) {
            DefaultClothingIcon
                .fromImagePath(imagePath)
                ?.let { Res.allDrawableResources[it.drawableName()] }
        } ?: return null
    return painterResource(drawable)
}
