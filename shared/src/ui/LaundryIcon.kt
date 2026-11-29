package nl.petrichor.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols

/**
 * The laundry icon: a plain washing machine for "mark in laundry", or the same icon with a
 * diagonal cross through it while [isInLaundry] is true, for "take out of laundry".
 * Like every [MaterialSymbol], call inside the app-wide MaterialSymbolsRenderingScope.
 */
@Composable
fun LaundryIcon(
    isInLaundry: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    Box(modifier = modifier.size(size)) {
        MaterialSymbol(
            iconName = MaterialSymbols.LOCAL_LAUNDRY_SERVICE,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
        )
        if (isInLaundry) {
            val crossColor = LocalContentColor.current
            Canvas(modifier = Modifier.fillMaxSize()) {
                val start = Offset(size.toPx() * 0.12f, size.toPx() * 0.12f)
                val end = Offset(size.toPx() * 0.88f, size.toPx() * 0.88f)
                val strokeWidth = size.toPx() * 0.1f
                // Knock out a transparent halo around the cross first, so the line reads as a
                // material-style overlay that interrupts the glyph strokes instead of merging
                // into them.
                drawLine(
                    color = Color.Transparent,
                    start = start,
                    end = end,
                    strokeWidth = strokeWidth * 2.6f,
                    cap = StrokeCap.Round,
                    blendMode = BlendMode.Clear,
                )
                drawLine(
                    color = crossColor,
                    start = start,
                    end = end,
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
