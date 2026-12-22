package nl.petrichor.app.ui.wardrobe.localshop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import nl.petrichor.app.data.localshop.LocalShopRepository
import nl.petrichor.app.data.localshop.TestLocalShops
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.Place
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class LocalShopViewModelTest {
    private val nijmegen = Place("Nijmegen", Coordinates(51.8426, 5.8618), "NL")
    private val amsterdam = Place("Amsterdam", Coordinates(52.3676, 4.9041), "NL")

    private val shopsByCoordinates =
        mapOf(
            nijmegen.coordinates to TestLocalShops.shop("nijmegen", nijmegen.coordinates),
            amsterdam.coordinates to TestLocalShops.shop("amsterdam", amsterdam.coordinates),
        )

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `the shop is re-resolved whenever the selected location changes`() =
        runTest {
            val selected = MutableStateFlow<Place?>(nijmegen)
            val repository =
                LocalShopRepository(
                    resolveCoordinates = { selected.value?.coordinates },
                    shopFor = { coordinates -> shopsByCoordinates[coordinates] },
                    ioDispatcher = Dispatchers.Unconfined,
                )
            val viewModel = LocalShopViewModel(repository = repository, selectedPlaces = selected)
            advanceUntilIdle()

            assertEquals("nijmegen", viewModel.shop.value?.id)

            selected.value = amsterdam
            advanceUntilIdle()

            assertEquals("amsterdam", viewModel.shop.value?.id)

            // "Current location" with no coordinates resolving: no shop, no banner.
            selected.value = null
            advanceUntilIdle()

            assertNull(viewModel.shop.value)
        }
}
