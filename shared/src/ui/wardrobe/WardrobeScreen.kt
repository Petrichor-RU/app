package nl.petrichor.app.ui.wardrobe

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import nl.petrichor.app.data.affiliate.AffiliateFeed
import nl.petrichor.app.data.affiliate.AffiliateItem
import nl.petrichor.app.data.localshop.LocalShop
import nl.petrichor.app.data.localshop.LocalShopRepository
import nl.petrichor.app.data.localshop.geoUri
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeCatalog
import nl.petrichor.app.data.wardrobe.WardrobeRepository
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.data.weather.WeatherSnapshot
import nl.petrichor.app.platform.BackHandler
import nl.petrichor.app.platform.PlatformBrowser
import nl.petrichor.app.ui.BoxMessage
import nl.petrichor.app.ui.SnackbarEffect
import nl.petrichor.app.ui.background.AppWeatherState
import nl.petrichor.app.ui.rememberSettlingTransition
import nl.petrichor.app.ui.wardrobe.affiliate.AffiliateDetailOverlay
import nl.petrichor.app.ui.wardrobe.affiliate.AffiliateViewModel
import nl.petrichor.app.ui.wardrobe.affiliate.WardrobeGridEntry
import nl.petrichor.app.ui.wardrobe.affiliate.filterSponsoredByType
import nl.petrichor.app.ui.wardrobe.affiliate.mergeSponsoredIntoGrid
import nl.petrichor.app.ui.wardrobe.localshop.LocalShopDetailOverlay
import nl.petrichor.app.ui.wardrobe.localshop.LocalShopViewModel

/**
 * The main wardrobe screen showing clothing items in an adaptive grid. Owns all wardrobe state
 * per project convention (held in [WardrobeUiState]) and wires the pieces: [WardrobeBody] renders
 * the grid, the detail overlays and the dialogs.
 */
@Composable
fun WardrobeScreen(
    weatherState: AppWeatherState = AppWeatherState(),
    affiliateFeed: AffiliateFeed,
    wardrobeRepository: WardrobeRepository,
    modifier: Modifier = Modifier,
    // Injectable for tests/previews; created via the default factories per project convention.
    wardrobeViewModel: WardrobeViewModel = viewModel { WardrobeViewModel(wardrobeRepository) },
    // The feed is shared with the app shell, which pre-warms its cache on app load.
    affiliateViewModel: AffiliateViewModel = viewModel { AffiliateViewModel(feed = affiliateFeed) },
    localShopRepository: LocalShopRepository = LocalShopRepository(),
    // The resolved shop lives in a view model so it survives tab switches (the pager disposes
    // this page when another tab is shown, which would reset plain `remember` state).
    localShopViewModel: LocalShopViewModel = viewModel { LocalShopViewModel(localShopRepository) },
) {
    if (LocalInspectionMode.current) {
        BoxMessage(
            message = "Wardrobe preview",
            modifier = modifier.fillMaxSize(),
        )
        return
    }

    val allClothing by wardrobeViewModel.allClothing.collectAsStateWithLifecycle(emptyList())
    val typeCatalog by wardrobeViewModel.typeCatalog.collectAsStateWithLifecycle(ClothingTypeCatalog.EMPTY)
    val sponsoredItems by affiliateViewModel.items.collectAsStateWithLifecycle(emptyList())

    val uiState = rememberWardrobeUiState()
    var selectedClothingId by uiState.selectedClothingId
    var selectedAffiliateId by uiState.selectedAffiliateId
    var selectedShopId by uiState.selectedShopId
    val selectedClothing = allClothing.firstOrNull { it.id == selectedClothingId }
    val selectedAffiliate = sponsoredItems.firstOrNull { it.id == selectedAffiliateId }
    val displayedAffiliate = selectedAffiliate ?: uiState.closingAffiliate

    // The local shop whose geofence contains the resolved location, from the view model so the
    // detail overlay survives tab switches. While unresolved or null, no banner item is emitted.
    val currentShop by localShopViewModel.shop.collectAsStateWithLifecycle()
    val selectedShop = currentShop?.takeIf { it.id == selectedShopId }
    val displayedShop = selectedShop ?: uiState.closingShop

    // After a tab switch the closing animation cannot run when the shop is gone (the overlay is
    // no longer composed, so its transition never settles and onDismiss never fires), so clear
    // the selection here to bring the add button back.
    LaunchedEffect(selectedShopId, displayedShop) {
        if (selectedShopId != null && displayedShop == null) {
            uiState.showShopDetail.value = false
            selectedShopId = null
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val transitions = rememberWardrobeTransitions(uiState, selectedClothing, displayedAffiliate, selectedShop)

    // Fresh affiliate fetch whenever the selected place or its weather settle.
    AffiliateRefreshEffect(
        weatherState = weatherState,
        onRefresh = { place, weather -> affiliateViewModel.refresh(place, weather) },
    )
    SnackbarEffect(
        hostState = snackbarHostState,
        message = wardrobeViewModel.snackbarMessage,
        onClear = wardrobeViewModel::clearSnackbar,
    )

    val grid = rememberWardrobeGrid(allClothing.toImmutableList(), sponsoredItems.toImmutableList(), uiState.selectedType, currentShop)

    WardrobeBody(
        modifier = modifier,
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        typeCatalog = typeCatalog,
        grid = grid,
        sponsoredItems = sponsoredItems.toImmutableList(),
        transitions = transitions,
        selectedClothing = selectedClothing,
        displayedAffiliate = displayedAffiliate,
        currentShop = currentShop,
        displayedShop = displayedShop,
        onAddClothing = wardrobeViewModel::addClothing,
        onUpdateClothing = wardrobeViewModel::updateClothing,
        onDeleteClothing = wardrobeViewModel::deleteClothing,
        onMarkLaundry = wardrobeViewModel::markLaundry,
        onClearLaundry = wardrobeViewModel::clearLaundry,
    )
}

/**
 * All wardrobe UI state, owned by [WardrobeScreen] per project convention. The selection and
 * dialog flags are saveable so they survive process death; the rest is plain remembered state.
 */
private class WardrobeUiState(
    val selectedClothingId: MutableState<Long?>,
    val showDetailDialog: MutableState<Boolean>,
    val animateDetail: MutableState<Boolean>,
    val selectedAffiliateId: MutableState<String?>,
    val showAffiliateDetail: MutableState<Boolean>,
    val animateAffiliateDetail: MutableState<Boolean>,
    val selectedShopId: MutableState<String?>,
    val showShopDetail: MutableState<Boolean>,
    val animateShopDetail: MutableState<Boolean>,
) {
    var selectedType by mutableStateOf<Long?>(null)
    var showAddDialog by mutableStateOf(false)
    var closingClothing by mutableStateOf<ClothingPiece?>(null)
    var showEditDialog by mutableStateOf(false)

    // Captured when the affiliate detail opens, so a feed refresh mid-open/close cannot make the
    // overlay vanish before its exit animation finishes (mirrors closingClothing).
    var closingAffiliate by mutableStateOf<AffiliateItem?>(null)

    // Captured when the local-shop detail opens, so a shop change mid-open/close cannot make the
    // overlay vanish before its exit animation finishes (mirrors closingAffiliate).
    var closingShop by mutableStateOf<LocalShop?>(null)
}

@Composable
private fun rememberWardrobeUiState(): WardrobeUiState {
    val selectedClothingId = rememberSaveable { mutableStateOf<Long?>(null) }
    val showDetailDialog = rememberSaveable { mutableStateOf(false) }
    val animateDetail = rememberSaveable { mutableStateOf(false) }
    val selectedAffiliateId = rememberSaveable { mutableStateOf<String?>(null) }
    val showAffiliateDetail = rememberSaveable { mutableStateOf(false) }
    val animateAffiliateDetail = rememberSaveable { mutableStateOf(false) }
    val selectedShopId = rememberSaveable { mutableStateOf<String?>(null) }
    val showShopDetail = rememberSaveable { mutableStateOf(false) }
    val animateShopDetail = rememberSaveable { mutableStateOf(false) }
    return remember(
        selectedClothingId,
        showDetailDialog,
        animateDetail,
        selectedAffiliateId,
        showAffiliateDetail,
        animateAffiliateDetail,
        selectedShopId,
        showShopDetail,
        animateShopDetail,
    ) {
        WardrobeUiState(
            selectedClothingId = selectedClothingId,
            showDetailDialog = showDetailDialog,
            animateDetail = animateDetail,
            selectedAffiliateId = selectedAffiliateId,
            showAffiliateDetail = showAffiliateDetail,
            animateAffiliateDetail = animateAffiliateDetail,
            selectedShopId = selectedShopId,
            showShopDetail = showShopDetail,
            animateShopDetail = animateShopDetail,
        )
    }
}

/** The detail overlay transitions of the wardrobe screen. */
private data class WardrobeTransitions(
    val detail: MutableTransitionState<Boolean>,
    val affiliate: MutableTransitionState<Boolean>,
    val shop: MutableTransitionState<Boolean>,
)

/**
 * Detail overlay transitions. A selection is only cleared once its exit transition has
 * finished, so the closing animation plays in full.
 */
@Composable
private fun rememberWardrobeTransitions(
    uiState: WardrobeUiState,
    selectedClothing: ClothingPiece?,
    displayedAffiliate: AffiliateItem?,
    selectedShop: LocalShop?,
): WardrobeTransitions {
    var selectedClothingId by uiState.selectedClothingId
    var animateDetail by uiState.animateDetail
    var showDetailDialog by uiState.showDetailDialog
    var selectedAffiliateId by uiState.selectedAffiliateId
    var animateAffiliateDetail by uiState.animateAffiliateDetail
    var showAffiliateDetail by uiState.showAffiliateDetail
    var selectedShopId by uiState.selectedShopId
    var animateShopDetail by uiState.animateShopDetail
    var showShopDetail by uiState.showShopDetail
    val detail =
        rememberSettlingTransition(
            selectionKey = selectedClothingId,
            animate = animateDetail,
            visible = showDetailDialog && selectedClothing != null,
            onShow = { animateDetail = false },
            onDismiss = {
                selectedClothingId = null
                uiState.closingClothing = null
            },
        )
    val affiliate =
        rememberSettlingTransition(
            selectionKey = selectedAffiliateId,
            animate = animateAffiliateDetail,
            visible = showAffiliateDetail && displayedAffiliate != null,
            onShow = { animateAffiliateDetail = false },
            onDismiss = {
                selectedAffiliateId = null
                uiState.closingAffiliate = null
            },
        )
    val shop =
        rememberSettlingTransition(
            selectionKey = selectedShopId,
            animate = animateShopDetail,
            // Selection-based visibility: when the shop no longer matches (the location changed,
            // or the page was rebuilt after a tab switch), the exit animation must start at once;
            // the closingShop content keeps the overlay rendered while it plays.
            visible = showShopDetail && selectedShop != null,
            onShow = { animateShopDetail = false },
            onDismiss = {
                selectedShopId = null
                // Also clear the flag so the FAB and back handler return once the shop is gone.
                showShopDetail = false
                uiState.closingShop = null
            },
        )
    return WardrobeTransitions(detail = detail, affiliate = affiliate, shop = shop)
}

/** The grid model: sponsored cards merged into the filtered items, plus the empty-state message. */
private data class WardrobeGridModel(
    val entries: ImmutableList<WardrobeGridEntry>,
    val emptyMessage: String?,
)

/**
 * The grid shows the user's items filtered by the selected type, with sponsored cards
 * filtered like the user's own items (via their mapped type) and sprinkled throughout.
 * The local-shop banner is prepended to the merged entries, so it always occupies the first row and
 * sponsored placement is untouched; the banner ignores the selected type filter entirely.
 * The merge is remembered so the grid does not reshuffle on unrelated recompositions.
 */
@Composable
private fun rememberWardrobeGrid(
    allClothing: ImmutableList<ClothingPiece>,
    sponsoredItems: ImmutableList<AffiliateItem>,
    selectedType: Long?,
    shop: LocalShop?,
): WardrobeGridModel {
    val filteredClothing = filterClothingByType(allClothing, selectedType)
    val filteredSponsored = filterSponsoredByType(sponsoredItems, selectedType)
    val entries =
        remember(filteredClothing, filteredSponsored, shop) {
            val merged = mergeSponsoredIntoGrid(filteredClothing, filteredSponsored)
            if (shop != null) listOf(WardrobeGridEntry.ShopBanner(shop)) + merged else merged
        }
    val emptyMessage =
        if (filteredClothing.isEmpty()) {
            if (allClothing.isEmpty()) {
                "Your wardrobe is empty. Add your first clothing item!"
            } else {
                "No items found for this type."
            }
        } else {
            null
        }
    return WardrobeGridModel(entries = entries.toImmutableList(), emptyMessage = emptyMessage)
}

/**
 * Fresh affiliate fetch on first composition and whenever the selected place or its
 * weather settle; nothing is persisted between launches.
 */
@Composable
private fun AffiliateRefreshEffect(
    weatherState: AppWeatherState,
    onRefresh: (Place?, WeatherSnapshot?) -> Unit,
) {
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    LaunchedEffect(weatherState.place, weatherState.weather) {
        // Only fetch once the weather snapshot exists: the shopping context comes from it, and a
        // null-weather fetch must not populate the feed cache (mirrors the app-shell pre-warm).
        val weather = weatherState.weather
        if (weather != null) {
            currentOnRefresh(weatherState.place, weather)
        }
    }
}

/** The screen body: back handler, grid content, and the overlays/dialogs above it. */
@Composable
private fun WardrobeBody(
    uiState: WardrobeUiState,
    snackbarHostState: SnackbarHostState,
    typeCatalog: ClothingTypeCatalog,
    grid: WardrobeGridModel,
    sponsoredItems: ImmutableList<AffiliateItem>,
    transitions: WardrobeTransitions,
    selectedClothing: ClothingPiece?,
    displayedAffiliate: AffiliateItem?,
    currentShop: LocalShop?,
    displayedShop: LocalShop?,
    onAddClothing: suspend (ClothingPiece) -> Boolean,
    onUpdateClothing: suspend (ClothingPiece, ClothingPiece) -> Boolean,
    onDeleteClothing: (ClothingPiece) -> Unit,
    onMarkLaundry: (Long, Int) -> Unit,
    onClearLaundry: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showDetailDialog by uiState.showDetailDialog
    var showAffiliateDetail by uiState.showAffiliateDetail
    var showShopDetail by uiState.showShopDetail
    Box(modifier = modifier.fillMaxSize()) {
        BackHandler(
            enabled = backHandlerEnabled(showDetailDialog, uiState.showEditDialog, showAffiliateDetail, showShopDetail),
            onBack = {
                when {
                    showShopDetail -> showShopDetail = false
                    showAffiliateDetail -> showAffiliateDetail = false
                    else -> showDetailDialog = false
                }
            },
        )

        WardrobeContent(
            snackbarHostState = snackbarHostState,
            clothingTypes = typeCatalog.types.toImmutableList(),
            gridEntries = grid.entries,
            emptyMessage = grid.emptyMessage,
            showFab = !showDetailDialog && !showAffiliateDetail && !showShopDetail,
            onAddClick = { uiState.showAddDialog = true },
            onTypeSelect = { type -> uiState.selectedType = type },
            onClothingClick = { clothingId ->
                uiState.selectedClothingId.value = clothingId
                uiState.animateDetail.value = true
                showDetailDialog = true
            },
            onSponsoredClick = { itemId ->
                uiState.closingAffiliate = sponsoredItems.firstOrNull { it.id == itemId }
                uiState.selectedAffiliateId.value = itemId
                uiState.animateAffiliateDetail.value = true
                showAffiliateDetail = true
            },
            onShopClick = { shopId ->
                uiState.closingShop = currentShop?.takeIf { it.id == shopId }
                uiState.selectedShopId.value = shopId
                uiState.animateShopDetail.value = true
                showShopDetail = true
            },
        )

        WardrobeOverlays(
            uiState = uiState,
            typeCatalog = typeCatalog,
            transitions = transitions,
            selectedClothing = selectedClothing,
            displayedAffiliate = displayedAffiliate,
            displayedShop = displayedShop,
            onAddClothing = onAddClothing,
            onUpdateClothing = onUpdateClothing,
            onDeleteClothing = onDeleteClothing,
            onMarkLaundry = onMarkLaundry,
            onClearLaundry = onClearLaundry,
        )
    }
}

/** The layers above the grid: the clothing detail overlay, the affiliate detail overlay and the add/edit dialogs. */
@Composable
private fun WardrobeOverlays(
    uiState: WardrobeUiState,
    typeCatalog: ClothingTypeCatalog,
    transitions: WardrobeTransitions,
    selectedClothing: ClothingPiece?,
    displayedAffiliate: AffiliateItem?,
    displayedShop: LocalShop?,
    onAddClothing: suspend (ClothingPiece) -> Boolean,
    onUpdateClothing: suspend (ClothingPiece, ClothingPiece) -> Boolean,
    onDeleteClothing: (ClothingPiece) -> Unit,
    onMarkLaundry: (Long, Int) -> Unit,
    onClearLaundry: (Long) -> Unit,
) {
    var showDetailDialog by uiState.showDetailDialog
    var showAffiliateDetail by uiState.showAffiliateDetail
    var showShopDetail by uiState.showShopDetail
    ClothingDetailOverlay(
        clothing = selectedClothing ?: uiState.closingClothing,
        typeById = typeCatalog.byId.toImmutableMap(),
        transition = transitions.detail,
        onDismiss = { showDetailDialog = false },
        onEdit = { uiState.showEditDialog = true },
        onDelete = { deletedClothing ->
            uiState.closingClothing = deletedClothing
            onDeleteClothing(deletedClothing)
            showDetailDialog = false
        },
        onMarkLaundry = { piece, days -> onMarkLaundry(piece.id, days) },
        onClearLaundry = { piece -> onClearLaundry(piece.id) },
    )

    AffiliateDetailOverlay(
        item = displayedAffiliate,
        transition = transitions.affiliate,
        onDismiss = { showAffiliateDetail = false },
        onShop = { affiliate ->
            // The adapter already injected the affiliate code, so the url is ready to go.
            PlatformBrowser.open(affiliate.url)
        },
    )

    LocalShopDetailOverlay(
        shop = displayedShop,
        transition = transitions.shop,
        onDismiss = { showShopDetail = false },
        onNavigate = { shop ->
            // Opens the platform's maps app at the shop's stored point (`geo:` URI; iOS rewrites
            // it to Apple Maps in PlatformBrowser).
            PlatformBrowser.open(shop.geoUri())
        },
    )

    WardrobeDialogs(
        showAddDialog = uiState.showAddDialog,
        showEditDialog = uiState.showEditDialog,
        editingClothing = selectedClothing,
        typeCatalog = typeCatalog,
        onDismissAdd = { uiState.showAddDialog = false },
        onDismissEdit = { uiState.showEditDialog = false },
        onSaveAdd = { clothing ->
            if (onAddClothing(clothing)) {
                uiState.showAddDialog = false
            }
        },
        onSaveEdit = { updatedClothing ->
            selectedClothing?.let { current ->
                if (onUpdateClothing(current, updatedClothing)) {
                    uiState.showEditDialog = false
                }
            }
        },
    )
}

/** Filters the wardrobe by the selected type id; `null` means "All Types". */
private fun filterClothingByType(
    items: List<ClothingPiece>,
    selectedTypeId: Long?,
): List<ClothingPiece> = if (selectedTypeId == null) items else items.filter { it.typeId == selectedTypeId }

/** The back handler covers the detail overlays, except while the edit dialog is on top. */
private fun backHandlerEnabled(
    detailShown: Boolean,
    editShown: Boolean,
    affiliateDetailShown: Boolean,
    shopDetailShown: Boolean,
): Boolean = (detailShown && !editShown) || affiliateDetailShown || shopDetailShown
