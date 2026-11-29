package nl.petrichor.app.ui.icons

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/**
 * The selection indicator icon: a ring that carries the accessibility state, with a check
 * that scales in while [isSelected] is true. Like every [MaterialSymbol], call inside the
 * app-wide MaterialSymbolsRenderingScope.
 */
@Composable
fun SelectionIcon(
    isSelected: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        // Static ring layer; carries the accessibility state so it stays stable while the
        // check slides in and out on top of it.
        MaterialSymbol(
            iconName = MaterialSymbols.RADIO_BUTTON_UNCHECKED,
            contentDescription = if (isSelected) "Selected" else "Not selected",
            size = 24.dp,
        )
        // Check layer: scales into the circle from the left edge and back out on deselect.
        AnimatedContent(
            targetState = isSelected,
            transitionSpec = {
                scaleIn(transformOrigin = TransformOrigin(0f, 0f)) togetherWith
                    scaleOut(transformOrigin = TransformOrigin(0f, 0f))
            },
            label = "SelectionCheck",
        ) { selected ->
            if (selected) {
                MaterialSymbol(
                    iconName = MaterialSymbols.CHECK_SMALL,
                    contentDescription = null,
                    size = 20.dp,
                )
            }
        }
    }
}
