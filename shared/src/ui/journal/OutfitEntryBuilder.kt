package nl.petrichor.app.ui.journal

import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.EntryWeatherSnapshot
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.hasWeather
import nl.petrichor.app.data.outfit.withWeather

/**
 * Builds a new or updated [OutfitEntry] with the latest form fields.
 *
 * Weather: a new entry, or one moved to another day, takes [weatherSnapshot]. An edit that keeps
 * the same day keeps the weather it was saved with — those are the conditions the outfit was
 * actually worn in, and a fresh snapshot for a past day would be empty and drop the entry from
 * training. An entry saved without weather takes [weatherSnapshot] when editing it.
 */
internal fun buildOutfitEntry(
    existing: OutfitEntry?,
    date: LocalDate,
    photoPath: String?,
    notes: String?,
    weatherSnapshot: EntryWeatherSnapshot,
): OutfitEntry {
    val base =
        existing ?: OutfitEntry(
            id = 0,
            wornOnDate = date,
            photoPath = null,
            notes = null,
            temperatureC = null,
            feelsLikeC = null,
            minTempC = null,
            maxTempC = null,
            weatherDescription = null,
            weatherIcon = null,
            isRainy = false,
            surveyFeelingScore = null,
            surveyWarmthVerdict = null,
            surveyedAtEpochMs = null,
        )
    val keepsWeather = existing != null && existing.wornOnDate == date && existing.hasWeather
    val withFields = base.copy(wornOnDate = date, photoPath = photoPath, notes = notes)
    return if (keepsWeather) withFields else withFields.withWeather(weatherSnapshot)
}
