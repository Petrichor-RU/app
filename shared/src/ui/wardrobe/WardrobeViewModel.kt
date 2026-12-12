package nl.petrichor.app.ui.wardrobe

import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import nl.petrichor.app.data.media.MediaStorage
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.WardrobeRepository
import nl.petrichor.app.suspendRunCatching
import nl.petrichor.app.ui.failureMessage

/**
 * View model for the wardrobe screen. Repository failures are surfaced as snackbars;
 * [suspendRunCatching] keeps cancellation propagating.
 */
class WardrobeViewModel(
    private val repository: WardrobeRepository,
) : ViewModel() {
    val allClothing = repository.getAllClothing()
    val typeCatalog = repository.getClothingTypeCatalog()

    private val _snackbarMessage = mutableStateOf<String?>(null)
    val snackbarMessage: String? get() = _snackbarMessage.value

    fun showSnackbar(message: String) {
        _snackbarMessage.value = message
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    suspend fun addClothing(clothing: ClothingPiece): Boolean =
        suspendRunCatching(
            block = {
                repository.addClothing(clothing)
                showSnackbar("Clothing item added!")
                true
            },
            onFailure = { exception ->
                showSnackbar(failureMessage("add the item", exception))
                false
            },
        )

    fun markLaundry(
        pieceId: Long,
        days: Int,
    ) = viewModelScope.launch {
        suspendRunCatching(
            block = {
                repository.markLaundry(pieceId, days)
                showSnackbar("Marked in laundry for $days day${if (days == 1) "" else "s"}.")
            },
            onFailure = { exception -> showSnackbar(failureMessage("mark it as in the laundry", exception)) },
        )
    }

    fun clearLaundry(pieceId: Long) =
        viewModelScope.launch {
            suspendRunCatching(
                block = {
                    repository.clearLaundry(pieceId)
                    showSnackbar("Taken out of laundry.")
                },
                onFailure = { exception -> showSnackbar(failureMessage("take it out of the laundry", exception)) },
            )
        }

    fun deleteClothing(clothing: ClothingPiece) =
        viewModelScope.launch {
            suspendRunCatching(
                block = {
                    // Linked pieces are archived silently (image kept for the journal);
                    // unlinked pieces are hard-deleted with their image inside the repository.
                    repository.deletePieceWithArchive(clothing)
                    showSnackbar("Clothing item deleted!")
                },
                onFailure = { exception -> showSnackbar(failureMessage("delete the item", exception)) },
            )
        }

    suspend fun updateClothing(
        previous: ClothingPiece,
        clothing: ClothingPiece,
    ): Boolean =
        suspendRunCatching(
            block = {
                repository.updateClothing(clothing)
                if (previous.imagePath != clothing.imagePath) {
                    MediaStorage.deleteImage(previous.imagePath)
                }
                showSnackbar("Clothing item updated!")
                true
            },
            onFailure = { exception ->
                showSnackbar(failureMessage("update the item", exception))
                false
            },
        )
}
