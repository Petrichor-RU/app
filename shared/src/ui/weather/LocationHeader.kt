package nl.petrichor.app.ui.weather

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import nl.petrichor.app.ui.icons.LocationPickerToggleIcon
import nl.petrichor.app.ui.icons.locationIcon

/**
 * Header of the Weather tab showing the location the forecast is for, with a button that opens
 * or closes the location picker.
 *
 * @param locationName name of the shown place; for the current location this is its
 *   reverse-geocoded name.
 * @param isCurrentLocation true when [locationName] is the device's current location, which is
 *   then labelled as such (see [labelsCurrentLocation]) and marked with a crosshair icon so it is
 *   clear where "current location" actually is.
 */
@Composable
fun LocationHeader(
    locationName: String,
    pickerOpen: Boolean,
    onTogglePicker: () -> Unit,
    modifier: Modifier = Modifier,
    isCurrentLocation: Boolean = false,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = if (labelsCurrentLocation(locationName, isCurrentLocation)) "Current location" else "Location",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                MaterialSymbol(
                    iconName = locationIcon(isCurrentLocation),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(6.dp))
                AnimatedContent(
                    targetState = locationName,
                    transitionSpec = {
                        (slideInVertically { it / 2 } + fadeIn())
                            .togetherWith(slideOutVertically { -it / 2 } + fadeOut())
                    },
                ) { name ->
                    Text(
                        text = name,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        FilledTonalIconButton(onClick = onTogglePicker) {
            Crossfade(targetState = pickerOpen) { open ->
                LocationPickerToggleIcon(isOpen = open)
            }
        }
    }
}
