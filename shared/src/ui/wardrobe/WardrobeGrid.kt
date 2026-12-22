package nl.petrichor.app.ui.wardrobe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.ImmutableList
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.ui.BoxMessage
import nl.petrichor.app.ui.ScreenHorizontalMargin
import nl.petrichor.app.ui.wardrobe.affiliate.SponsoredClothingCard
import nl.petrichor.app.ui.wardrobe.affiliate.WardrobeGridEntry
import nl.petrichor.app.ui.wardrobe.localshop.LocalShopBanner

/**
 * The adaptive wardrobe grid of [WardrobeScreen]: the filter bar on top, the empty-wardrobe /
 * empty-filter message when there is nothing to show, the local-shop banner as a full-span row
 * beneath it when a shop geofence contains the location, and the merged user + sponsored entries
 * below. Sponsored cards fill the grid beneath the message with the same adaptive layout rules
 * as wardrobe items (two per row on phones, more when wide).
 */
@Composable
internal fun WardrobeGrid(
    modifier: Modifier = Modifier,
    clothingTypes: ImmutableList<ClothingTypeWithSupertype>,
    gridEntries: ImmutableList<WardrobeGridEntry>,
    emptyMessage: String?,
    onTypeSelect: (Long?) -> Unit,
    onClothingClick: (Long) -> Unit,
    // Not a trailing event lambda: the last slot is reserved for content lambdas.
    onSponsoredClick: (String) -> Unit = {},
    onShopClick: (String) -> Unit = {},
) {
    // The banner is always the first entry (WardrobeScreen prepends it) and spans the full row.
    val banner = gridEntries.firstOrNull() as? WardrobeGridEntry.ShopBanner
    val itemEntries = if (banner != null) gridEntries.drop(1) else gridEntries

    LazyVerticalGrid(
        columns = GridCells.Adaptive(160.dp),
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = ScreenHorizontalMargin, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            WardrobeFilterBar(
                clothingTypes = clothingTypes,
                onTypeSelect = onTypeSelect,
                modifier = Modifier.statusBarsPadding(),
            )
        }

        // The empty-wardrobe / empty-filter message stays first; sponsored cards fill the grid
        // beneath it.
        if (emptyMessage != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                BoxMessage(
                    message = emptyMessage,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // The shop banner sits beneath the empty message when a geofence contains the location;
        // it is independent of the type filter and of the sponsored cards.
        if (banner != null) {
            item(
                key = gridEntryKey(banner),
                span = { GridItemSpan(maxLineSpan) },
            ) {
                LocalShopBanner(
                    shop = banner.shop,
                    onClick = { onShopClick(banner.shop.id) },
                    modifier = Modifier.fillMaxWidth().aspectRatio(2f),
                )
            }
        }

        items(
            itemEntries,
            key = ::gridEntryKey,
        ) { entry ->
            WardrobeGridCell(
                entry = entry,
                onClothingClick = onClothingClick,
                onSponsoredClick = onSponsoredClick,
            )
        }
    }
}

/** One grid cell: the user's clothing card or a sponsored card, square like the wardrobe items. */
@Composable
private fun WardrobeGridCell(
    entry: WardrobeGridEntry,
    onClothingClick: (Long) -> Unit,
    onSponsoredClick: (String) -> Unit,
) {
    when (entry) {
        is WardrobeGridEntry.ShopBanner -> {
            // Rendered above as a full-span row; unreachable here.
        }

        is WardrobeGridEntry.UserItem -> {
            ClothingCard(
                clothing = entry.piece,
                onClick = { onClothingClick(entry.piece.id) },
                modifier = Modifier.aspectRatio(1f),
            )
        }

        is WardrobeGridEntry.SponsoredItem -> {
            SponsoredClothingCard(
                item = entry.item,
                onClick = { onSponsoredClick(entry.item.id) },
                modifier = Modifier.aspectRatio(1f),
            )
        }
    }
}

private fun gridEntryKey(entry: WardrobeGridEntry): String =
    when (entry) {
        is WardrobeGridEntry.ShopBanner -> "shop_${entry.shop.id}"
        is WardrobeGridEntry.UserItem -> "clothing_${entry.piece.id}"
        is WardrobeGridEntry.SponsoredItem -> "sponsored_${entry.item.id}"
    }
