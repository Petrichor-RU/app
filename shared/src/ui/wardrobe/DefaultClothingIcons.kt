package nl.petrichor.app.ui.wardrobe

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import nl.petrichor.app.resources.Res
import nl.petrichor.app.resources.default_cap
import nl.petrichor.app.resources.default_hoodie
import nl.petrichor.app.resources.default_jacket
import nl.petrichor.app.resources.default_jeans
import nl.petrichor.app.resources.default_shirt
import nl.petrichor.app.resources.default_shorts
import nl.petrichor.app.resources.default_sweater
import nl.petrichor.app.resources.default_t_shirt
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

private val defaultClothingDrawables: Map<String, DrawableResource> =
    mapOf(
        "default:t_shirt" to Res.drawable.default_t_shirt,
        "default:shirt" to Res.drawable.default_shirt,
        "default:sweater" to Res.drawable.default_sweater,
        "default:hoodie" to Res.drawable.default_hoodie,
        "default:jacket" to Res.drawable.default_jacket,
        "default:jeans" to Res.drawable.default_jeans,
        "default:shorts" to Res.drawable.default_shorts,
        "default:cap" to Res.drawable.default_cap,
    )

/**
 * Resolves a virtual default garment's `"default:<slug>"` [imagePath] to its bundled
 * [Painter], returning `null` for real user garment paths.
 */
@Composable
fun rememberDefaultClothingPainter(imagePath: String): Painter? {
    val drawable = defaultClothingDrawables[imagePath] ?: return null
    return painterResource(drawable)
}
