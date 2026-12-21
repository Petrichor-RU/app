package nl.petrichor.app.ui.wardrobe.localshop

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import nl.petrichor.app.data.localshop.LocalShop
import nl.petrichor.app.data.localshop.LocalShopRepository
import nl.petrichor.app.data.location.SelectedLocationStore
import nl.petrichor.app.data.weather.Place

/**
 * The wardrobe's local-shop state, held next to the screen like
 * [nl.petrichor.app.ui.wardrobe.affiliate.AffiliateViewModel]: the shop whose geofence contains the
 * resolved location, exposed as [shop] for the banner and the detail overlay. A ViewModel because
 * the pager disposes the wardrobe page when another tab is shown, which would reset plain
 * `remember` state — the resolved shop (and an open detail overlay) must survive tab switches.
 *
 * Re-resolved whenever the selected location changes; [LocalShopRepository] caches per
 * coordinates, so repeat calls with unchanged coordinates are pure. Null while unresolved or
 * when no geofence contains the location (no banner then).
 */
class LocalShopViewModel(
    private val repository: LocalShopRepository = LocalShopRepository(),
    private val selectedPlaces: Flow<Place?> = SelectedLocationStore().selectedPlace,
) : ViewModel() {
    private val _shop = MutableStateFlow<LocalShop?>(null)
    val shop: StateFlow<LocalShop?> = _shop.asStateFlow()

    init {
        viewModelScope.launch {
            selectedPlaces.collectLatest { _shop.value = repository.currentShop() }
        }
    }
}
