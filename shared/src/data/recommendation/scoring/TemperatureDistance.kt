package nl.petrichor.app.data.recommendation.scoring

import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.wardrobe.isDefaultPiece
import kotlin.math.abs

/** Target temperatures within this margin of a logged selfie entry are not penalised. */
private const val TEMP_MARGIN_C = 5.0

/** Penalty per degree beyond the margin for selfie-only logged candidates worn at a different temperature. */
private const val PENALTY_PER_DEGREE_C = 0.25

/** Explicit guard: true only when the journal entry links to at least one real wardrobe garment. */
internal val OutfitEntryWithPieces.hasKnownPieces: Boolean
    get() = pieces.any { !it.isDefaultPiece }

/**
 * Entry temperature: feels-like reading when available, falling back to air temperature, then
 * `(min + max) / 2.0`, then a single `minTempC` or `maxTempC` bound when only a partial forecast
 * snapshot exists.
 */
internal fun entryTemperature(entry: OutfitEntry): Double? =
    when {
        entry.feelsLikeC != null -> entry.feelsLikeC
        entry.temperatureC != null -> entry.temperatureC
        entry.minTempC != null && entry.maxTempC != null -> (entry.minTempC + entry.maxTempC) / 2.0
        entry.minTempC != null -> entry.minTempC
        entry.maxTempC != null -> entry.maxTempC
        else -> null
    }

/**
 * Penalty for a logged candidate whose entry was worn at a temperature far from the target
 * day; grows linearly beyond [TEMP_MARGIN_C]. Zero for constructed candidates.
 */
internal fun temperaturePenalty(
    candidate: OutfitCandidate,
    targetTempC: Double?,
): Double {
    val entryTemp = candidate.loggedEntry?.entry?.let { entryTemperature(it) }
    val distance = if (entryTemp != null && targetTempC != null) abs(entryTemp - targetTempC) else 0.0
    return if (distance > TEMP_MARGIN_C) PENALTY_PER_DEGREE_C * (distance - TEMP_MARGIN_C) else 0.0
}
