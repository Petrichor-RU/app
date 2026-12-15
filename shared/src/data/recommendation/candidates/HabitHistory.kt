package nl.petrichor.app.data.recommendation.candidates

import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.scoring.entryTemperature
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.isDefaultPiece

/**
 * Tracks positively worn real garments and their worn temperature ranges so style/habit items
 * (`Caps`, `Hats`, `Belts`, `Ties`) stay omitted at cold start and unlock only when the user
 * has happily worn them near the forecast temperature.
 */
internal class HabitHistory(
    private val pieceTempRanges: Map<Long, ClosedFloatingPointRange<Double>> = emptyMap(),
    private val typeTempRanges: Map<Long, ClosedFloatingPointRange<Double>> = emptyMap(),
) {
    fun isUnlocked(
        piece: ClothingPiece,
        tempC: Double,
    ): Boolean {
        val range =
            if (piece.isDefaultPiece) {
                null
            } else {
                pieceTempRanges[piece.id] ?: typeTempRanges[piece.typeId]
            }
        return range != null && tempC >= range.start - TEMP_WINDOW_C && tempC <= range.endInclusive + TEMP_WINDOW_C
    }

    companion object {
        private const val POSITIVE_MIN_SCORE = 4
        private const val NEGATIVE_MAX_SCORE = 2
        private const val TEMP_WINDOW_C = 8.0

        val EMPTY = HabitHistory()

        fun extract(entries: List<OutfitEntryWithPieces>): HabitHistory {
            if (entries.isEmpty()) return EMPTY
            val pieceTracker = TempHabitTracker()
            val typeTracker = TempHabitTracker()

            for (item in entries) {
                val positive = isPositive(item.entry)
                val negative = isNegative(item.entry)
                val realPieces = item.pieces.filterNot { it.isDefaultPiece }
                if ((!positive && !negative) || realPieces.isEmpty()) continue

                val entryTemp = if (positive) entryTemperature(item.entry) else null
                pieceTracker.recordAll(realPieces.map { it.id }.distinct(), positive, entryTemp)
                typeTracker.recordAll(realPieces.map { it.typeId }.distinct(), positive, entryTemp)
            }

            return HabitHistory(
                pieceTempRanges = pieceTracker.positiveRanges(),
                typeTempRanges = typeTracker.positiveRanges(),
            )
        }

        private fun isPositive(entry: OutfitEntry): Boolean =
            (entry.surveyFeelingScore ?: 0) >= POSITIVE_MIN_SCORE ||
                (entry.surveyFeelingScore == null && entry.surveyWarmthVerdict == WarmthVerdict.PERFECT)

        private fun isNegative(entry: OutfitEntry): Boolean =
            entry.surveyFeelingScore != null && entry.surveyFeelingScore <= NEGATIVE_MAX_SCORE
    }
}

private class TempHabitTracker {
    private val balance = HashMap<Long, Int>()
    private val ranges = HashMap<Long, ClosedFloatingPointRange<Double>>()

    fun recordAll(
        ids: List<Long>,
        positive: Boolean,
        entryTemp: Double?,
    ) {
        val delta = if (positive) 1 else -1
        for (id in ids) {
            balance[id] = (balance[id] ?: 0) + delta
            if (entryTemp != null) {
                val existing = ranges[id]
                ranges[id] =
                    if (existing == null) {
                        entryTemp..entryTemp
                    } else {
                        minOf(existing.start, entryTemp)..maxOf(existing.endInclusive, entryTemp)
                    }
            }
        }
    }

    fun positiveRanges(): Map<Long, ClosedFloatingPointRange<Double>> = ranges.filterKeys { (balance[it] ?: 0) > 0 }
}
