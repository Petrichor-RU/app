package nl.petrichor.app.ui.weather

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import nl.petrichor.app.data.guide.ClimateProfile
import nl.petrichor.app.data.guide.HandWrittenGuide
import nl.petrichor.app.data.location.SelectedLocationStore
import nl.petrichor.app.data.weather.ForecastDay
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.data.weather.WeatherSnapshot
import nl.petrichor.app.data.weather.windSpeedKmh
import nl.petrichor.app.platform.BackHandler
import nl.petrichor.app.ui.BoxMessage
import nl.petrichor.app.ui.ScreenHorizontalMargin
import nl.petrichor.app.ui.background.AppWeatherState
import nl.petrichor.app.ui.background.locationNameOrStatus
import nl.petrichor.app.ui.centredWithMaxWidth
import kotlin.time.Clock

private val forecastCardWidth = 108.dp
private val forecastSpacing = 10.dp
private val forecastWidth = forecastCardWidth * 5 + forecastSpacing * 4

/**
 * Weather tab: shows the current weather for the picked location. Consumes the app-shell-shared
 * [AppWeatherState] (loaded once per selected place by AppBackgroundController in App.kt) instead
 * of issuing its own request; only the location picker state is local to this screen.
 */
@Composable
fun WeatherScreen(
    weatherState: AppWeatherState,
    guideViewModel: GuideViewModel? = null,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
    // Injectable for tests/previews; created via the default factory per project convention.
    locationController: LocationPickerController = viewModel { LocationPickerController() },
) {
    val locationStore = remember { SelectedLocationStore() }
    val coroutineScope = rememberCoroutineScope()
    var pickerOpen by remember { mutableStateOf(false) }

    fun closePicker() {
        pickerOpen = false
        locationController.search("")
    }

    fun select(place: Place?) {
        coroutineScope.launch {
            if (place == null) locationStore.clear() else locationStore.select(place)
        }
        closePicker()
    }

    BackHandler(enabled = pickerOpen, onBack = ::closePicker)

    Column(modifier.fillMaxSize().padding(horizontal = ScreenHorizontalMargin, vertical = 18.dp).centredWithMaxWidth(forecastWidth)) {
        Spacer(Modifier.height(16.dp))
        LocationHeader(
            locationName = weatherState.locationNameOrStatus,
            isCurrentLocation = weatherState.isCurrentLocation,
            pickerOpen = pickerOpen,
            onTogglePicker = {
                if (pickerOpen) closePicker() else pickerOpen = true
            },
        )
        Spacer(Modifier.height(16.dp))
        WeatherScreenBody(
            pickerOpen = pickerOpen,
            state = weatherState,
            guideViewModel = guideViewModel,
            locationController = locationController,
            onLocationSelect = ::select,
            onCurrentLocationSelect = { select(null) },
            onRetry = onRetry,
        )
    }
}

@Composable
private fun WeatherScreenBody(
    pickerOpen: Boolean,
    state: AppWeatherState,
    guideViewModel: GuideViewModel?,
    locationController: LocationPickerController,
    onLocationSelect: (Place) -> Unit,
    onCurrentLocationSelect: () -> Unit,
    onRetry: () -> Unit,
) {
    Box(Modifier.fillMaxSize().clipToBounds()) {
        AnimatedVisibility(
            visible = !pickerOpen,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            ForecastBody(state, guideViewModel, onRetry)
        }
        AnimatedVisibility(
            visible = pickerOpen,
            enter = fadeIn() + slideInVertically { it / 12 },
            exit = fadeOut() + slideOutVertically { it / 12 },
        ) {
            LocationPicker(
                onLocationSelect = onLocationSelect,
                onCurrentLocationSelect = onCurrentLocationSelect,
                controller = locationController,
            )
        }
    }
}

/**
 * Scrollable forecast area — loading spinner, "No location available" message, error message or
 * [WeatherContent] as the shared state settles — with the location guide below it. The guide sits deliberately outside the
 * [AnimatedContent] swap: the section is always visible (no switches on its visibility) and keeps
 * updating with the forecast while a new place loads. Width is capped at the forecast row's width
 * so the tab stays readable on tablets and desktop, and the column scrolls vertically so the
 * season cards stay reachable on short windows.
 */
@Composable
internal fun ForecastBody(
    state: AppWeatherState,
    guideViewModel: GuideViewModel?,
    onRetry: () -> Unit = {},
) {
    // Guide state lives in the app-shell [GuideViewModel] (like the forecast in
    // AppBackgroundController), so the profile, the in-flight fetch and the expansion flag survive
    // the pager disposing this page on tab switches and the location picker opening. When the
    // place changes, the previous profile stays on screen while the new one loads (spinner in the
    // header), then swaps in.
    val guide = rememberGuideState(guideViewModel)
    val weather = state.weather
    LaunchedEffect(weather?.place) {
        if (weather != null) guideViewModel?.ensureClimateLoaded(weather.place, weather.humidity)
    }
    Column(Modifier.widthIn(max = forecastWidth).verticalScroll(rememberScrollState())) {
        // Keyed on what is shown, not on every status change: cached weather stays put while a
        // refresh runs or fails, and only the status line below it changes.
        AnimatedContent(targetState = state, contentKey = { it.forecastSlot() }) { current ->
            when {
                current.weather != null -> {
                    Column {
                        WeatherContent(current.weather)
                        WeatherStatusLine(current, onRetry)
                    }
                }

                current.noLocationAvailable -> {
                    Column(Modifier.fillMaxWidth().padding(top = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        BoxMessage("No location available", Modifier.fillMaxWidth())
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Enable location access or pick a location.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                current.loading -> {
                    Column(Modifier.fillMaxWidth().padding(top = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("Updating forecast...")
                    }
                }

                current.error != null -> {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        BoxMessage(current.error, Modifier.fillMaxWidth().padding(top = 28.dp))
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = onRetry) { Text("Retry") }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        LocationGuide(
            profile = guide.profile,
            guide = guide.handWrittenGuide,
            loading = guide.loading,
            expanded = guide.expanded,
            onToggleExpand = guide.onToggleExpand,
        )
    }
}

/** Which of the forecast-area layouts [ForecastBody] shows for this state. */
private fun AppWeatherState.forecastSlot(): Int =
    when {
        weather != null -> 0
        noLocationAvailable -> 1
        loading -> 2
        else -> 3
    }

/**
 * Status under weather that is not fresh from this session: its age while a refresh runs, and
 * after a failed refresh the error with a Retry button. Shows nothing for fresh weather.
 */
@Composable
private fun WeatherStatusLine(
    state: AppWeatherState,
    onRetry: () -> Unit,
) {
    val loadedAt = state.loadedAt
    if (!state.stale || loadedAt == null) return
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val age = updatedAgoText(loadedAt, Clock.System.now())
        Text(
            text = if (state.loading) "$age · refreshing…" else age,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.error?.let { error ->
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) { Text("Retry") }
        }
    }
}

/**
 * Current-weather card plus the 5-day forecast row. Root must be a single node: callers may place
 * this inside Box-scoped containers (e.g. AnimatedContent), where multiple roots would overlap at
 * TopStart.
 */
@Composable
internal fun WeatherContent(
    weather: WeatherSnapshot,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        CurrentWeatherCard(weather = weather)
        Spacer(Modifier.height(24.dp))
        Text("5-day forecast", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        ForecastRow(forecast = weather.forecast.toImmutableList())
    }
}

@Composable
private fun CurrentWeatherCard(weather: WeatherSnapshot) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f)),
    ) {
        Column(Modifier.padding(22.dp)) {
            Text(weather.description, style = MaterialTheme.typography.titleMedium)
            TemperatureRow(weather = weather)
            Text(
                "Humidity ${weather.humidity}%  |  Wind ${weather.windSpeedKmh} km/h",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TemperatureRow(weather: WeatherSnapshot) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text("${weather.temperature}°", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(12.dp))
        Text("Feels like ${weather.feelsLike}°", modifier = Modifier.padding(bottom = 10.dp))
    }
}

@Composable
private fun ForecastRow(forecast: ImmutableList<ForecastDay>) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(forecastSpacing)) {
        items(forecast) { day ->
            ForecastCard(day = day)
        }
    }
}

@Composable
private fun ForecastCard(day: ForecastDay) {
    Card(
        Modifier.width(forecastCardWidth),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f)),
    ) {
        Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(day.label.substringAfter("-"), fontWeight = FontWeight.SemiBold)
            Text("${day.max}°", style = MaterialTheme.typography.titleLarge)
            Text("${day.min}°", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Guide inputs collected from the app-shell [GuideViewModel]; falls back to local state without one (tests). */
private data class GuideState(
    val profile: ClimateProfile?,
    val handWrittenGuide: HandWrittenGuide?,
    val loading: Boolean,
    val expanded: Boolean,
    val onToggleExpand: () -> Unit,
)

@Composable
private fun rememberGuideState(guideViewModel: GuideViewModel?): GuideState {
    var localExpanded by rememberSaveable { mutableStateOf(false) }
    return if (guideViewModel != null) {
        GuideState(
            profile = guideViewModel.profile.collectAsStateWithLifecycle().value,
            handWrittenGuide = guideViewModel.handWrittenGuide.collectAsStateWithLifecycle().value,
            loading = guideViewModel.loading.collectAsStateWithLifecycle().value,
            expanded = guideViewModel.expanded.collectAsStateWithLifecycle().value,
            onToggleExpand = guideViewModel::toggleExpanded,
        )
    } else {
        GuideState(profile = null, handWrittenGuide = null, loading = false, expanded = localExpanded) { localExpanded = !localExpanded }
    }
}
