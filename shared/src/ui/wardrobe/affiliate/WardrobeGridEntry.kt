package nl.petrichor.app.ui.wardrobe.affiliate

import nl.petrichor.app.data.affiliate.AffiliateItem
import nl.petrichor.app.data.wardrobe.ClothingPiece

/** One cell of the wardrobe grid: either the user's own item or a sponsored card. */
sealed interface WardrobeGridEntry {
    data class UserItem(
        val piece: ClothingPiece,
    ) : WardrobeGridEntry

    data class SponsoredItem(
        val item: AffiliateItem,
    ) : WardrobeGridEntry
}
