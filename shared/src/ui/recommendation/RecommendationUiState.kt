package nl.petrichor.app.ui.recommendation

import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.weather.WeatherSnapshot

/**
 * Plain UI state for [RecommendationContent], bundled so tests can drive the screen directly.
 * [candidates] are the suggestions for [selectedDate]; [isCurrentLocation] marks [locationName]
 * as the device's current location.
 */
internal class RecommendationUiState(
    val locationName: String,
    val isCurrentLocation: Boolean = false,
    val weather: WeatherSnapshot?,
    val today: LocalDate,
    val candidates: List<OutfitCandidate>,
    val typeById: Map<Long, ClothingTypeWithSupertype>,
    val laundryVersion: Int,
    val selectedDate: LocalDate = today,
)
