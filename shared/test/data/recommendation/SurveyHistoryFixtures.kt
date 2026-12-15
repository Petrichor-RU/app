package nl.petrichor.app.data.recommendation

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.TestClothingTypes

/** Shared wardrobe and journal fixtures for recommendation algorithm tests. */
internal object SurveyHistoryFixtures {
    const val DEFAULT_NOW_EPOCH_MS = 1_800_000_000_000L
    val baseDate = LocalDate(2026, 9, 1)

    val teeType = TestClothingTypes.entry("T-Shirts").copy(id = 1L)
    val shirtType = TestClothingTypes.entry("Shirts").copy(id = 2L)
    val sweaterType = TestClothingTypes.entry("Sweaters").copy(id = 3L)
    val jacketType = TestClothingTypes.entry("Jackets").copy(id = 4L)
    val jeansType = TestClothingTypes.entry("Jeans").copy(id = 5L)
    val shortsType = TestClothingTypes.entry("Shorts").copy(id = 6L)
    val hoodieType = TestClothingTypes.entry("Hoodies").copy(id = 7L)
    val pantsType = TestClothingTypes.entry("Pants").copy(id = 8L)
    val dressType = TestClothingTypes.entry("Dresses").copy(id = 9L)
    val capType = TestClothingTypes.entry("Caps").copy(id = 10L)
    val sneakerType = TestClothingTypes.entry("Sneakers").copy(id = 11L)
    val scarfType = TestClothingTypes.entry("Scarves").copy(id = 12L)
    val longsleeveType = TestClothingTypes.entry("Longsleeves").copy(id = 13L)
    val vestType = TestClothingTypes.entry("Vests").copy(id = 14L)
    val blazerType = TestClothingTypes.entry("Blazers").copy(id = 15L)
    val coatType = TestClothingTypes.entry("Coats").copy(id = 16L)
    val skirtType = TestClothingTypes.entry("Skirts").copy(id = 17L)
    val leggingsType = TestClothingTypes.entry("Leggings").copy(id = 18L)
    val joggersType = TestClothingTypes.entry("Joggers").copy(id = 19L)
    val bootsType = TestClothingTypes.entry("Boots").copy(id = 20L)
    val rainBootsType = TestClothingTypes.entry("Rain Boots").copy(id = 21L)
    val beanieType = TestClothingTypes.entry("Beanies").copy(id = 22L)
    val hatType = TestClothingTypes.entry("Hats").copy(id = 23L)
    val beltType = TestClothingTypes.entry("Belts").copy(id = 24L)
    val tieType = TestClothingTypes.entry("Ties").copy(id = 25L)
    val glovesType = TestClothingTypes.entry("Gloves").copy(id = 27L)
    val sunglassesType = TestClothingTypes.entry("Sunglasses").copy(id = 28L)

    val types = listOf(teeType, shirtType, sweaterType, jacketType, jeansType, shortsType)

    val allTypes =
        listOf(
            teeType,
            shirtType,
            sweaterType,
            jacketType,
            jeansType,
            shortsType,
            hoodieType,
            pantsType,
            dressType,
            capType,
            sneakerType,
            scarfType,
            longsleeveType,
            vestType,
            blazerType,
            coatType,
            skirtType,
            leggingsType,
            joggersType,
            bootsType,
            rainBootsType,
            beanieType,
            hatType,
            beltType,
            tieType,
            glovesType,
            sunglassesType,
        )

    val allTypeById: Map<Long, ClothingTypeWithSupertype> = allTypes.associateBy { it.id }

    @Suppress("LongParameterList") // test fixture builder with named defaults
    fun piece(
        id: Long,
        typeId: Long,
        material: Material = Material.COTTON,
        name: String = "p$id",
        laundryUntil: Long = 0L,
        archived: Boolean = false,
        warmthLevel: Int? = null,
    ) = ClothingPiece(
        id = id,
        name = name,
        typeId = typeId,
        material = material,
        notes = null,
        imagePath = "",
        thumbnailPath = "",
        archived = archived,
        laundryUntilEpochMs = laundryUntil,
        warmthLevel = warmthLevel,
    )

    @Suppress("LongParameterList") // shared recommendation input builder with named defaults
    fun input(
        pieces: List<ClothingPiece>,
        tempC: Double?,
        isRainy: Boolean = false,
        typeById: Map<Long, ClothingTypeWithSupertype> = allTypeById,
        entries: List<OutfitEntryWithPieces> = emptyList(),
        nowEpochMs: Long = DEFAULT_NOW_EPOCH_MS,
    ) = RecommendationInput(
        tempC = tempC,
        isRainy = isRainy,
        wardrobePieces = pieces,
        typeById = typeById,
        entries = entries,
        nowEpochMs = nowEpochMs,
    )

    @Suppress("LongParameterList") // shared recommendation convenience wrapper with named defaults
    fun recommend(
        pieces: List<ClothingPiece>,
        tempC: Double,
        isRainy: Boolean = false,
        typeById: Map<Long, ClothingTypeWithSupertype> = allTypeById,
        entries: List<OutfitEntryWithPieces> = emptyList(),
    ): List<OutfitCandidate> =
        RecommendationEngine.recommendOutfits(
            input(pieces = pieces, tempC = tempC, isRainy = isRainy, typeById = typeById, entries = entries),
        )

    @Suppress("LongParameterList") // test fixture builder with named defaults
    fun entry(
        id: Long,
        wornOnDate: LocalDate = baseDate,
        tempC: Double? = 15.0,
        feelsLikeC: Double? = tempC,
        minTempC: Double? = null,
        maxTempC: Double? = null,
        isRainy: Boolean = false,
        score: Int? = null,
        verdict: WarmthVerdict? = null,
        surveyedAtEpochMs: Long? = if (score != null || verdict != null) DEFAULT_NOW_EPOCH_MS else null,
        laundryUntil: Long = 0L,
        photoPath: String? = null,
        createdAtEpochMs: Long = DEFAULT_NOW_EPOCH_MS,
    ) = OutfitEntry(
        id = id,
        wornOnDate = wornOnDate,
        photoPath = photoPath,
        notes = null,
        temperatureC = tempC,
        feelsLikeC = feelsLikeC,
        minTempC = minTempC,
        maxTempC = maxTempC,
        weatherDescription = if (isRainy) "Rain" else null,
        weatherIcon = if (isRainy) "10d" else null,
        isRainy = isRainy,
        surveyFeelingScore = score,
        surveyWarmthVerdict = verdict,
        surveyedAtEpochMs = surveyedAtEpochMs,
        laundryUntilEpochMs = laundryUntil,
        createdAtEpochMs = createdAtEpochMs,
    )

    fun surveyedEntry(
        id: Long,
        dayOffset: Int,
        tempC: Double,
        pieces: List<ClothingPiece>,
        score: Int,
        verdict: WarmthVerdict?,
        isRainy: Boolean = false,
        feelsLikeC: Double? = tempC,
    ): OutfitEntryWithPieces {
        val ts = 1_790_000_000_000L + dayOffset * 86_400_000L
        return OutfitEntryWithPieces(
            entry =
                entry(
                    id = id,
                    wornOnDate = baseDate.plus(DatePeriod(days = dayOffset)),
                    tempC = tempC,
                    feelsLikeC = feelsLikeC,
                    minTempC = tempC - 2.0,
                    maxTempC = tempC + 2.0,
                    isRainy = isRainy,
                    score = score,
                    verdict = verdict,
                    surveyedAtEpochMs = ts,
                    createdAtEpochMs = ts,
                ),
            pieces = pieces,
        )
    }

    fun standardWardrobe(): List<ClothingPiece> =
        listOf(
            piece(1L, teeType.id, Material.LINEN),
            piece(2L, shirtType.id, Material.COTTON),
            piece(3L, sweaterType.id, Material.WOOL),
            piece(4L, jacketType.id, Material.WOOL),
            piece(5L, jeansType.id, Material.COTTON),
            piece(6L, shortsType.id, Material.LINEN),
        )

    fun buildRichHistory(wardrobe: List<ClothingPiece>): List<OutfitEntryWithPieces> {
        val tee = wardrobe[0]
        val shirt = wardrobe[1]
        val sweater = wardrobe[2]
        val jacket = wardrobe[3]
        val jeans = wardrobe[4]
        val shorts = wardrobe[5]
        return listOf(
            surveyedEntry(1L, 0, 26.0, listOf(tee, shorts), 5, WarmthVerdict.PERFECT),
            surveyedEntry(2L, 1, 24.0, listOf(tee, shorts), 5, WarmthVerdict.PERFECT),
            surveyedEntry(3L, 2, 18.0, listOf(shirt, jeans), 5, WarmthVerdict.PERFECT),
            surveyedEntry(4L, 3, 17.0, listOf(shirt, jeans), 4, WarmthVerdict.PERFECT),
            surveyedEntry(5L, 4, 12.0, listOf(sweater, jeans), 5, WarmthVerdict.PERFECT),
            surveyedEntry(6L, 5, 11.0, listOf(sweater, jeans), 5, WarmthVerdict.PERFECT),
            surveyedEntry(7L, 6, 6.0, listOf(jacket, sweater, jeans), 5, WarmthVerdict.PERFECT),
            surveyedEntry(8L, 7, 5.0, listOf(jacket, sweater, jeans), 5, WarmthVerdict.PERFECT),
            surveyedEntry(9L, 8, 5.0, listOf(tee, shorts), 1, WarmthVerdict.TOO_COLD),
            surveyedEntry(10L, 9, 4.0, listOf(tee, shorts), 1, WarmthVerdict.TOO_COLD),
            surveyedEntry(11L, 10, 26.0, listOf(jacket, sweater, jeans), 1, WarmthVerdict.TOO_WARM),
            surveyedEntry(12L, 11, 25.0, listOf(jacket, sweater, jeans), 1, WarmthVerdict.TOO_WARM),
        )
    }
}

/** Total warmth of a piece set (upper + lower zones) for recommendation test assertions. */
internal fun outfitWarmth(
    pieces: List<ClothingPiece>,
    typeById: Map<Long, ClothingTypeWithSupertype>,
): Double =
    WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.UPPER) +
        WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.LOWER)
