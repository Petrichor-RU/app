package nl.petrichor.app.ui.recommendation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import nl.petrichor.app.data.recommendation.DayWeather
import nl.petrichor.app.ui.icons.locationIcon
import nl.petrichor.app.ui.weather.labelsCurrentLocation

/**
 * One-line note above the suggestions naming the place they are for, with the selected day's
 * temperature range when known.
 *
 * @param isCurrentLocation true when [locationName] is the device's current location; it is then
 *   prefixed with "Current location" (see [labelsCurrentLocation]) and marked with a crosshair
 *   icon, as in the Weather tab's header.
 */
@Composable
internal fun LocationNote(
    locationName: String,
    dayWeather: DayWeather,
    modifier: Modifier = Modifier,
    isCurrentLocation: Boolean = false,
) {
    val prefix = if (labelsCurrentLocation(locationName, isCurrentLocation)) "Current location · " else ""
    val tempSuffix =
        if (dayWeather.maxTemperature != null && dayWeather.minTemperature != null) {
            " • ${dayWeather.maxTemperature}° / ${dayWeather.minTemperature}°"
        } else {
            ""
        }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MaterialSymbol(
            iconName = locationIcon(isCurrentLocation),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "$prefix$locationName$tempSuffix",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
