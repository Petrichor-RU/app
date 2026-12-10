package nl.petrichor.app.ui.wardrobe

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import nl.petrichor.app.data.recommendation.DefaultClothingIcon
import nl.petrichor.app.resources.Res
import nl.petrichor.app.resources.allDrawableResources
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** Resolves a default garment's `"default:<slug>"` [imagePath] to its bundled [DrawableResource], or `null`. */
internal fun resolveDefaultClothingDrawable(imagePath: String): DrawableResource? {
    val icon = DefaultClothingIcon.fromImagePath(imagePath) ?: return null
    return Res.allDrawableResources[icon.drawableName]
}

/**
 * Resolves a virtual default garment's `"default:<slug>"` [imagePath] to its bundled
 * [Painter], returning `null` for real user garment paths or pending sample drawables.
 */
@Composable
fun rememberDefaultClothingPainter(imagePath: String): Painter? {
    val drawable = resolveDefaultClothingDrawable(imagePath) ?: return null
    return painterResource(drawable)
}
