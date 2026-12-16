package nl.petrichor.app.ui.journal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.petrichor.app.data.media.MediaStorage
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.OutfitLogRepository
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeCatalog
import nl.petrichor.app.data.wardrobe.WardrobeRepository
import nl.petrichor.app.suspendRunCatching
import nl.petrichor.app.ui.failureMessage

/**
 * Lightweight view model for the Journal tab, created with `viewModel` at the call site
 * (same convention as WardrobeViewModel). Exposes repository flows and suspend actions with
 * error surfacing via [snackbarMessage].
 */
class JournalViewModel(
    private val repository: OutfitLogRepository = OutfitLogRepository(),
    wardrobeRepository: WardrobeRepository = WardrobeRepository(),
) : ViewModel() {
    val entries: Flow<List<OutfitEntryWithPieces>> = repository.entries
    val wardrobePieces: Flow<List<ClothingPiece>> = wardrobeRepository.getAllClothing()
    val typeCatalog: Flow<ClothingTypeCatalog> = wardrobeRepository.getClothingTypeCatalog()
    val laundryVersion: Flow<Int> =
        combine(repository.laundryVersion, wardrobeRepository.laundryVersion) { outfit, piece -> outfit + piece }

    private var _snackbarMessage by mutableStateOf<String?>(null)
    val snackbarMessage: String? get() = _snackbarMessage

    fun showSnackbar(message: String) {
        _snackbarMessage = message
    }

    fun clearSnackbar() {
        _snackbarMessage = null
    }

    /** @return the new entry id, or null when saving failed (snackbar set). */
    suspend fun logOutfit(
        entry: OutfitEntry,
        pieces: List<ClothingPiece>,
    ): Long? =
        suspendRunCatching(
            block = {
                val id = repository.logOutfit(entry, pieces)
                showSnackbar("Outfit logged!")
                id
            },
            onFailure = { exception ->
                showSnackbar(failureMessage("log the outfit", exception))
                null
            },
        )

    suspend fun updateOutfit(
        entry: OutfitEntry,
        pieces: List<ClothingPiece>,
        previousPhotoPath: String?,
    ): Boolean =
        suspendRunCatching(
            block = {
                repository.updateOutfit(entry, pieces)
                if (previousPhotoPath != null && previousPhotoPath != entry.photoPath && previousPhotoPath.isNotEmpty()) {
                    MediaStorage.deleteImage(previousPhotoPath)
                }
                showSnackbar("Outfit updated!")
                true
            },
            onFailure = { exception ->
                showSnackbar(failureMessage("update the outfit", exception))
                false
            },
        )

    suspend fun saveSurvey(
        entryId: Long,
        score: Int,
        verdict: WarmthVerdict,
    ): Boolean =
        suspendRunCatching(
            block = {
                repository.saveSurvey(entryId, score, verdict)
                showSnackbar("Survey saved!")
                true
            },
            onFailure = { exception ->
                showSnackbar(failureMessage("save the survey", exception))
                false
            },
        )

    fun deleteEntry(entry: OutfitEntry) =
        viewModelScope.launch {
            suspendRunCatching(
                block = {
                    repository.deleteEntry(entry)
                    showSnackbar("Entry deleted!")
                },
                onFailure = { exception -> showSnackbar(failureMessage("delete the entry", exception)) },
            )
        }

    fun markOutfitLaundry(
        entryId: Long,
        days: Int,
    ) = viewModelScope.launch {
        suspendRunCatching(
            block = {
                repository.markOutfitLaundry(entryId, days)
                showSnackbar("Marked in laundry for $days day${if (days == 1) "" else "s"}.")
            },
            onFailure = { exception -> showSnackbar(failureMessage("mark it as in the laundry", exception)) },
        )
    }

    fun clearOutfitLaundry(entryId: Long) =
        viewModelScope.launch {
            suspendRunCatching(
                block = {
                    repository.clearOutfitLaundry(entryId)
                    showSnackbar("Taken out of laundry.")
                },
                onFailure = { exception -> showSnackbar(failureMessage("take it out of the laundry", exception)) },
            )
        }

    suspend fun mostRecentUnsurveyedToday(): OutfitEntryWithPieces? =
        withContext(kotlinx.coroutines.Dispatchers.Default) { repository.mostRecentUnsurveyedToday() }

    suspend fun entryById(id: Long): OutfitEntryWithPieces? = repository.getEntry(id)
}
