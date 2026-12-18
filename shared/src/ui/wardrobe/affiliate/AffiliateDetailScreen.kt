package nl.petrichor.app.ui.wardrobe.affiliate

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import nl.petrichor.app.data.affiliate.AffiliateItem

/**
 * Full-screen detail overlay for a sponsored product, layout-compatible with
 * [nl.petrichor.app.ui.wardrobe.ClothingDetailScreen]: compact screens get a single scrolling column (photo above the
 * details); at >=600 dp the photo sits fixed on the left beside an independently scrolling
 * details' column. Rows: Store, Price (when present) and Type; the body carries the description
 * when present. The primary action, "Shop at <Store>", is handled by [onShop] — WardrobeScreen
 * opens the item's URL (already affiliate-tagged by the adapter) in the external browser via
 * PlatformBrowser.
 */
@Composable
fun AffiliateDetailScreen(
    item: AffiliateItem,
    onDismiss: () -> Unit,
    onShop: (AffiliateItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val painter = rememberAffiliateImagePainter(item)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        // The app shell owns the system-bar insets (the overlay sits above the app navigation
        // bar), so the default bottom inset must not reserve a strip under the scroll container.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { paddingValues ->
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().padding(paddingValues),
        ) {
            val wideLayout = maxWidth >= 600.dp
            val contentScrollState = rememberScrollState()
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .then(if (wideLayout) Modifier else Modifier.verticalScroll(contentScrollState))
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AffiliateDetailHeader(item = item, onDismiss = onDismiss)

                if (wideLayout) {
                    WideAffiliateLayout(
                        item = item,
                        painter = painter,
                        onShop = onShop,
                        scrollState = contentScrollState,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                } else {
                    AffiliateDetailImage(item = item, painter = painter, modifier = Modifier.fillMaxWidth().aspectRatio(1f))
                    AffiliateDetailBody(
                        item = item,
                        onShop = onShop,
                        modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                    )
                }
            }
        }
    }
}

/** Wide-screen variant: fixed hero image beside an independently scrolling body column. */
@Composable
private fun WideAffiliateLayout(
    item: AffiliateItem,
    painter: Painter?,
    onShop: (AffiliateItem) -> Unit,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val imageSize = minOf(560.dp, (maxWidth - 24.dp) / 2, maxHeight)
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            AffiliateDetailImage(item = item, painter = painter, modifier = Modifier.size(imageSize))
            AffiliateDetailBody(
                item = item,
                onShop = onShop,
                modifier =
                    Modifier
                        .weight(1f)
                        .verticalScroll(scrollState)
                        .padding(bottom = 16.dp),
            )
        }
    }
}
