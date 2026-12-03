package nl.petrichor.app.data.recommendation

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.Material
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

internal enum class PersonaKind {
    COLD_SENSITIVE,
    WARM_RUNNING,
    RAIN_AVERSE,
    SPARSE_COLLINEAR,
}

internal data class SyntheticDataset(
    val wardrobe: List<ClothingPiece>,
    val types: List<ClothingTypeWithSupertype>,
    val entries: List<OutfitEntryWithPieces>,
    val coldPairTest: Pair<List<ClothingPiece>, List<ClothingPiece>>,
)

internal object SyntheticPersonas {
    private val teeType = SurveyHistoryFixtures.teeType
    private val shirtType = SurveyHistoryFixtures.shirtType
    private val sweaterType = SurveyHistoryFixtures.sweaterType
    private val jacketType = SurveyHistoryFixtures.jacketType
    private val jeansType = SurveyHistoryFixtures.jeansType
    private val pantsType = SurveyHistoryFixtures.pantsType
    private val types = listOf(teeType, shirtType, sweaterType, jacketType, jeansType, pantsType)
    private val typeById = types.associateBy { it.id }
    private val baseDate = LocalDate(2026, 3, 1)

    fun generate(
        kind: PersonaKind,
        seed: Int = 42,
    ): SyntheticDataset {
        val rng = Random(seed)
        val linenTee = SurveyHistoryFixtures.piece(1L, teeType.id, Material.LINEN)
        val cottonTee = SurveyHistoryFixtures.piece(2L, teeType.id, Material.COTTON)
        val cottonShirt = SurveyHistoryFixtures.piece(3L, shirtType.id, Material.COTTON)
        val woolSweater = SurveyHistoryFixtures.piece(4L, sweaterType.id, Material.WOOL)
        val woolJacket = SurveyHistoryFixtures.piece(5L, jacketType.id, Material.WOOL)
        val linenPants = SurveyHistoryFixtures.piece(6L, pantsType.id, Material.LINEN)
        val jeans = SurveyHistoryFixtures.piece(7L, jeansType.id, Material.COTTON)
        val woolPants = SurveyHistoryFixtures.piece(8L, pantsType.id, Material.WOOL)
        val wardrobe = listOf(linenTee, cottonTee, cottonShirt, woolSweater, woolJacket, linenPants, jeans, woolPants)

        val outfits = candidateOutfits(kind, linenTee, cottonTee, cottonShirt, woolSweater, woolJacket, linenPants, jeans, woolPants)
        val temps = buildTemperatures(kind, rng)
        val entries =
            temps.mapIndexed { idx, tempC ->
                val chosen = if (kind == PersonaKind.SPARSE_COLLINEAR) outfits[idx] else outfits[rng.nextInt(outfits.size)]
                buildSyntheticEntry(kind, idx, tempC, chosen, rng)
            }
        return SyntheticDataset(
            wardrobe = wardrobe,
            types = types,
            entries = entries,
            coldPairTest = listOf(woolJacket, woolSweater, woolPants) to listOf(linenTee, linenPants),
        )
    }

    @Suppress("LongParameterList") // concise test fixture factory over wardrobe items
    private fun candidateOutfits(
        kind: PersonaKind,
        linenTee: ClothingPiece,
        cottonTee: ClothingPiece,
        cottonShirt: ClothingPiece,
        woolSweater: ClothingPiece,
        woolJacket: ClothingPiece,
        linenPants: ClothingPiece,
        jeans: ClothingPiece,
        woolPants: ClothingPiece,
    ): List<List<ClothingPiece>> =
        if (kind == PersonaKind.SPARSE_COLLINEAR) {
            listOf(
                listOf(cottonTee, jeans),
                listOf(cottonTee, jeans),
                listOf(woolJacket, jeans),
                listOf(woolJacket, jeans),
            )
        } else {
            listOf(
                listOf(linenTee, linenPants),
                listOf(cottonTee, linenPants),
                listOf(cottonShirt, jeans),
                listOf(woolSweater, jeans),
                listOf(woolJacket, jeans),
                listOf(cottonTee, woolSweater, jeans),
                listOf(cottonTee, woolJacket, jeans),
                listOf(woolJacket, woolSweater, woolPants),
            )
        }

    private fun buildTemperatures(
        kind: PersonaKind,
        rng: Random,
    ): List<Double> =
        if (kind == PersonaKind.SPARSE_COLLINEAR) {
            listOf(12.0, 12.0, 6.0, 6.0)
        } else {
            List(40) { idx ->
                val base = 2.0 + (idx % 10) * 2.6 + rng.nextDouble(-1.0, 1.0)
                base.coerceIn(0.0, 28.0)
            }
        }

    private fun buildSyntheticEntry(
        kind: PersonaKind,
        idx: Int,
        tempC: Double,
        chosenPieces: List<ClothingPiece>,
        rng: Random,
    ): OutfitEntryWithPieces {
        val isRainy = kind != PersonaKind.SPARSE_COLLINEAR && (idx % 4 == 1)
        val (score, verdict) = simulateOutcome(kind, chosenPieces, tempC, isRainy, rng)
        val date = baseDate.plus(DatePeriod(days = idx))
        val timestamp = 1_770_000_000_000L + idx * 86_400_000L
        return OutfitEntryWithPieces(
            OutfitEntry(
                id = idx + 1L,
                wornOnDate = date,
                photoPath = null,
                notes = null,
                temperatureC = tempC,
                feelsLikeC = tempC,
                minTempC = tempC - 2.0,
                maxTempC = tempC + 2.0,
                weatherDescription = if (isRainy) "Light rain" else "Clear",
                weatherIcon = if (isRainy) "10d" else "01d",
                isRainy = isRainy,
                surveyFeelingScore = score,
                surveyWarmthVerdict = verdict,
                surveyedAtEpochMs = timestamp,
                createdAtEpochMs = timestamp,
            ),
            chosenPieces,
        )
    }

    private fun simulateOutcome(
        kind: PersonaKind,
        pieces: List<ClothingPiece>,
        tempC: Double,
        isRainy: Boolean,
        rng: Random,
    ): Pair<Int, WarmthVerdict> {
        val warmth = outfitWarmth(pieces, typeById)
        val hasJacket = pieces.any { it.typeId == jacketType.id }
        val shift =
            when (kind) {
                PersonaKind.COLD_SENSITIVE -> 0.35
                PersonaKind.WARM_RUNNING -> -0.35
                PersonaKind.RAIN_AVERSE -> 0.10
                PersonaKind.SPARSE_COLLINEAR -> 0.0
            }
        val ideal = (2.15 - 0.065 * tempC + shift + if (isRainy) 0.25 else 0.0).coerceIn(0.15, 2.8)
        val diff = warmth - ideal
        val rainPenalty = if (kind == PersonaKind.RAIN_AVERSE && isRainy && !hasJacket) 1.5 else 0.0
        val noise = if (kind == PersonaKind.SPARSE_COLLINEAR) 0.0 else rng.nextDouble(-0.15, 0.15)
        val rating = (5.0 - 2.2 * abs(diff) - rainPenalty + noise).coerceIn(1.0, 5.0).roundToInt()
        val verdict =
            when {
                diff < -0.35 -> WarmthVerdict.TOO_COLD
                diff > 0.35 -> WarmthVerdict.TOO_WARM
                else -> WarmthVerdict.PERFECT
            }
        return rating to verdict
    }
}

internal fun coldStartInput(
    tempC: Double,
    wardrobe: List<ClothingPiece> = emptyList(),
    types: List<ClothingTypeWithSupertype> = emptyList(),
    isRainy: Boolean = false,
) = RecommendationInput(
    date = SurveyHistoryFixtures.baseDate,
    today = SurveyHistoryFixtures.baseDate,
    tempC = tempC,
    isRainy = isRainy,
    wardrobePieces = wardrobe,
    typeById = types.associateBy { it.id },
    entries = emptyList(),
    nowEpochMs = 1L,
)
