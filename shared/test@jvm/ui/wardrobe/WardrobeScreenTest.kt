package nl.petrichor.app.ui.wardrobe

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import dev.catbit.material_symbols.MaterialSymbolsRenderingScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import nl.petrichor.app.data.affiliate.AffiliateFeed
import nl.petrichor.app.data.localshop.LocalShopRepository
import nl.petrichor.app.data.localshop.TestLocalShops
import nl.petrichor.app.data.outfit.FakeOutfitDao
import nl.petrichor.app.data.wardrobe.FakeClothingDao
import nl.petrichor.app.data.wardrobe.WardrobeRepository
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.ui.background.AppWeatherState
import nl.petrichor.app.ui.wardrobe.affiliate.AffiliateViewModel
import nl.petrichor.app.ui.wardrobe.localshop.LocalShopViewModel
import kotlin.test.Test

/**
 * Regression test for the wardrobe's add ("+") button vanishing after a tab switch: with no GPS
 * fix the selected place drives the local-shop banner, and when the shop detail overlay was open
 * while the location changed on another tab, the overlay's exit transition could no longer settle
 * after the page was rebuilt, so `showShopDetail` stayed true and the FAB stayed hidden.
 *
 * The harness mirrors the app shell: a `SaveableStateProvider` per tab reproduces the pager
 * disposing the off-screen tab while keeping its `rememberSaveable` state (plain `remember`
 * state such as the closing-shop capture is lost, exactly as in production). The view models are
 * remembered at the harness root, as the pager retains them across tab switches.
 */
@OptIn(ExperimentalTestApi::class)
class WardrobeScreenTest {
    private val eindhoven = Place("Eindhoven", Coordinates(51.4416, 5.4697), "NL")
    private val amsterdam = Place("Amsterdam", Coordinates(52.3676, 4.9041), "NL")

    @Test
    fun `the add button is shown again after changing location on the weather tab while a shop detail was open`() =
        runDesktopComposeUiTest(width = 800, height = 1200) {
            // No device fix: the selected place supplies the coordinates (the no-GPS case).
            val selected = MutableStateFlow<Place?>(eindhoven)
            var onWardrobeTab by mutableStateOf(true)
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        TabHarness(
                            selected = selected,
                            onWardrobeTab = onWardrobeTab,
                            onTabSelect = { onWardrobeTab = it },
                            onSwitchLocation = { selected.value = amsterdam },
                        )
                    }
                }
            }

            // The shop banner for the selected location is shown; open its detail overlay.
            waitUntil(timeoutMillis = 5_000) {
                onAllNodesWithContentDescription("Local store").fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithContentDescription("Add clothing").assertIsDisplayed()
            onNodeWithContentDescription("Local store").performClick()
            waitForIdle()
            onNodeWithText("Shop Eindhoven").assertIsDisplayed()
            onNodeWithContentDescription("Add clothing").assertDoesNotExist()

            // Go to the weather tab, switch the location there, and come back to the wardrobe.
            onWardrobeTab = false
            waitForIdle()
            onNodeWithText("Switch location").performClick()
            waitForIdle()
            onWardrobeTab = true
            waitForIdle()

            // Regression: the open shop no longer matches the new location, so the add button
            // must be visible again instead of staying hidden behind the stale detail flag.
            waitUntil(timeoutMillis = 5_000) {
                onAllNodesWithContentDescription("Add clothing").fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithContentDescription("Add clothing").assertIsDisplayed()
        }

    /**
     * The two-tab shell: a tab row plus one `SaveableStateProvider` per tab. Switching tabs
     * disposes the hidden tab's content but retains its saveable state, like the app pager.
     * All data dependencies are fakes; the selected place is the only location source.
     */
    @Composable
    private fun TabHarness(
        selected: MutableStateFlow<Place?>,
        onWardrobeTab: Boolean,
        onTabSelect: (Boolean) -> Unit,
        onSwitchLocation: () -> Unit,
    ) {
        val shops =
            mapOf(
                eindhoven.coordinates to TestLocalShops.shop("Eindhoven", eindhoven.coordinates),
                amsterdam.coordinates to TestLocalShops.shop("Amsterdam", amsterdam.coordinates),
            )
        val localShopRepository =
            remember {
                LocalShopRepository(
                    resolveCoordinates = { selected.value?.coordinates },
                    shopFor = { coordinates -> shops[coordinates] },
                    ioDispatcher = Dispatchers.Unconfined,
                )
            }
        val wardrobeRepository =
            remember {
                WardrobeRepository(FakeClothingDao(), FakeOutfitDao(), Dispatchers.Unconfined) {}
            }
        val affiliateFeed = remember { AffiliateFeed(adapters = emptyList(), typesProvider = { emptyList() }) }
        val wardrobeViewModel = remember { WardrobeViewModel(wardrobeRepository) }
        val affiliateViewModel = remember { AffiliateViewModel(feed = affiliateFeed) }
        val localShopViewModel = remember { LocalShopViewModel(repository = localShopRepository, selectedPlaces = selected) }

        val holder = rememberSaveableStateHolder()
        Column {
            Row {
                Button(onClick = { onTabSelect(true) }) { Text("Wardrobe tab") }
                Button(onClick = { onTabSelect(false) }) { Text("Weather tab") }
            }
            holder.SaveableStateProvider(if (onWardrobeTab) "wardrobe" else "weather") {
                if (onWardrobeTab) {
                    WardrobeScreen(
                        weatherState = AppWeatherState(),
                        affiliateFeed = affiliateFeed,
                        wardrobeRepository = wardrobeRepository,
                        wardrobeViewModel = wardrobeViewModel,
                        affiliateViewModel = affiliateViewModel,
                        localShopRepository = localShopRepository,
                        localShopViewModel = localShopViewModel,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(Modifier.fillMaxSize()) {
                        Button(onClick = onSwitchLocation, modifier = Modifier.fillMaxWidth()) {
                            Text("Switch location")
                        }
                    }
                }
            }
        }
    }
}
