package nl.petrichor.app.ui.weather

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import nl.petrichor.app.data.location.LocationResult
import nl.petrichor.app.data.location.deviceLocationAvailable
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.ui.BoxMessage
import nl.petrichor.app.ui.icons.SaveLocationIcon
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.ReorderableLazyListState
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
fun LocationPicker(
    onLocationSelect: (Place) -> Unit,
    onCurrentLocationSelect: () -> Unit,
    modifier: Modifier = Modifier,
    controller: LocationPickerController = viewModel { LocationPickerController() },
    // Injectable for tests; defaults to the platform check. False on desktop and when Android
    // holds no location permission — no device fix can exist then, so the "Use current location"
    // entry is hidden instead of leading to "No location available".
    currentLocationAvailable: Boolean = deviceLocationAvailable(),
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val savedKeys = remember(state.saved) { state.saved.mapTo(HashSet()) { it.key } }

    val lazyListState = rememberLazyListState()
    val reorderState =
        rememberReorderableLazyListState(lazyListState) { from, to ->
            val fromIndex = state.saved.indexOfFirst { it.key == from.key }
            val toIndex = state.saved.indexOfFirst { it.key == to.key }
            controller.move(fromIndex, toIndex)
        }

    Column(modifier.fillMaxSize()) {
        LocationSearchField(
            query = state.query,
            onQueryChange = controller::search,
            onClear = { controller.search("") },
        )

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            state = lazyListState,
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            if (state.query.isBlank()) {
                if (currentLocationAvailable) {
                    item(key = "current-location") {
                        LocationListItem(
                            title = "Use current location",
                            icon = MaterialSymbols.MY_LOCATION,
                            iconTint = MaterialTheme.colorScheme.primary,
                            onClick = onCurrentLocationSelect,
                            modifier = Modifier.animateItem(),
                        )
                    }
                }

                savedLocations(
                    saved = state.saved,
                    reorderState = reorderState,
                    controller = controller,
                    onLocationSelect = onLocationSelect,
                )
            } else {
                searchResults(
                    search = state.search,
                    savedKeys = savedKeys,
                    onSelect = { location ->
                        controller.search("")
                        onLocationSelect(location.toPlace())
                    },
                    onAdd = controller::add,
                    onRemove = controller::remove,
                )
            }
        }
    }
}

@Composable
private fun LocationSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("Search for a city or area") },
        leadingIcon = { MaterialSymbol(iconName = MaterialSymbols.SEARCH, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = onClear) {
                    MaterialSymbol(iconName = MaterialSymbols.CLOSE, contentDescription = "Clear search")
                }
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.large,
    )
}

private fun LazyListScope.savedLocations(
    saved: List<LocationResult>,
    reorderState: ReorderableLazyListState,
    controller: LocationPickerController,
    onLocationSelect: (Place) -> Unit,
) {
    item(key = "saved-header") {
        Text(
            text = "Saved locations",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier =
                Modifier
                    .animateItem()
                    .padding(start = 16.dp, top = 24.dp, bottom = 8.dp),
        )
    }

    if (saved.isEmpty()) {
        item(key = "saved-empty") {
            BoxMessage("Search for a city above to save it here.", Modifier.animateItem())
        }
    }

    items(saved, key = { it.key }) { location ->
        ReorderableItem(reorderState, key = location.key) { isDragging ->
            LocationListItem(
                title = location.name,
                subtitle = location.region,
                highlighted = isDragging,
                onClick = { onLocationSelect(location.toPlace()) },
                modifier =
                    Modifier.longPressDraggableHandle(
                        onDragStopped = { controller.commitOrder() },
                    ),
                trailingAction = {
                    IconButton(onClick = { controller.remove(location) }) {
                        MaterialSymbol(iconName = MaterialSymbols.CLOSE, contentDescription = "Remove ${location.name}")
                    }
                },
            )
        }
    }
}

private fun LazyListScope.searchResults(
    search: LocationSearchState,
    savedKeys: Set<String>,
    onSelect: (LocationResult) -> Unit,
    onAdd: (LocationResult) -> Unit,
    onRemove: (LocationResult) -> Unit,
) {
    when (search) {
        LocationSearchState.Idle -> {}

        LocationSearchState.Loading -> {
            item(key = "search-loading") {
                Column(
                    Modifier.animateItem().fillMaxWidth().padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Searching locations...")
                }
            }
        }

        is LocationSearchState.Error -> {
            item(key = "search-error") {
                BoxMessage(search.message, Modifier.animateItem())
            }
        }

        is LocationSearchState.Ready -> {
            if (search.results.isEmpty()) {
                item(key = "search-empty") {
                    BoxMessage("No locations found.", Modifier.animateItem())
                }
            }
            items(search.results, key = { result -> "result-${result.key}" }) { location ->
                val isSaved = location.key in savedKeys

                LocationListItem(
                    title = location.name,
                    subtitle = location.region,
                    iconTint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = { onSelect(location) },
                    modifier = Modifier.animateItem(),
                    trailingAction = {
                        IconButton(
                            onClick = {
                                if (isSaved) onRemove(location) else onAdd(location)
                            },
                        ) {
                            SaveLocationIcon(isSaved = isSaved, locationName = location.name)
                        }
                    },
                )
            }
        }
    }
}
