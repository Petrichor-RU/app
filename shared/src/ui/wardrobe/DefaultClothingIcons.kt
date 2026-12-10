package nl.petrichor.app.ui.wardrobe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.Painter
import nl.petrichor.app.data.recommendation.DefaultClothingIcon
import nl.petrichor.app.resources.Res
import nl.petrichor.app.resources.allDrawableResources
import org.jetbrains.compose.resources.painterResource

/**
 * Resolves a virtual default garment's `"default:<slug>"` [imagePath] to its bundled
 * [Painter], returning `null` for real user garment paths or pending sample drawables.
 */
@Composable
fun rememberDefaultClothingPainter(imagePath: String): Painter? {
    val drawable =
        remember(imagePath) {
            DefaultClothingIcon
                .fromImagePath(imagePath)
                ?.let { Res.allDrawableResources[it.drawableName] }
        } ?: return null
    return painterResource(drawable)
}
