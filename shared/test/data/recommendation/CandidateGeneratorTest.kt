package nl.petrichor.app.data.recommendation

import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import nl.petrichor.app.data.outfit.ModelState
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingSupertype
import nl.petrichor.app.data.wardrobe.ClothingType
import nl.petrichor.app.data.wardrobe.Material
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CandidateGeneratorTest {
    private val today = LocalDate(2026, 6, 10)
    private val now = 1_800_000_000_000L

    private val teeType = ClothingType(id = 10, name = "T-Shirts", supertype = ClothingSupertype.UPPER_BODY)
    private val sweaterType = ClothingType(id = 14, name = "Sweaters", supertype = ClothingSupertype.UPPER_BODY)
    private val jacketType = ClothingType(id = 11, name = "Jackets", supertype = ClothingSupertype.UPPER_BODY)
    private val jeansType = ClothingType(id = 12, name = "Jeans", supertype = ClothingSupertype.LOWER_BODY)
    private val shortsType = ClothingType(id = 15, name = "Shorts", supertype = ClothingSupertype.LOWER_BODY)
    private val dressType = ClothingType(id = 13, name = "Dresses", supertype = ClothingSupertype.FULL_BODY)
    private val types = listOf(teeType, sweaterType, jacketType, jeansType, shortsType, dressType)
    private val typeById = types.associateBy { it.id }

    private fun piece(
        id: Long,
        typeId: Long,
        material: Material = Material.COTTON,
        laundryUntil: Long = 0,
    ) = ClothingPiece(
        id = id,
        name = "p$id",
        typeId = typeId,
        material = material,
        notes = null,
        imagePath = "",
        thumbnailPath = "",
        laundryUntilEpochMs = laundryUntil,
    )

    private fun entry(
        id: Long,
        verdict: WarmthVerdict? = WarmthVerdict.PERFECT,
        tempC: Double? = 10.0,
        score: Int? = 5,
        photoPath: String? = null,
        date: LocalDate = today,
    ) = OutfitEntry(
        id = id,
        wornOnDate = date,
        photoPath = photoPath,
        notes = null,
        temperatureC = tempC,
        feelsLikeC = null,
        minTempC = null,
        maxTempC = null,
        weatherDescription = null,
        weatherIcon = null,
        isRainy = false,
        surveyFeelingScore = score,
        surveyWarmthVerdict = verdict,
        surveyedAtEpochMs = if (verdict != null) now else null,
        createdAtEpochMs = now,
    )

    @Suppress("LongParameterList") // test input builder with sensible defaults
    private fun input(
        pieces: List<ClothingPiece>,
        entries: List<OutfitEntryWithPieces> = emptyList(),
        surveyedCount: Int = 1,
        modelState: ModelState? = null,
        tempC: Double? = 10.0,
        isRainy: Boolean = false,
        date: LocalDate = today,
    ) = RecommendationInput(
        date = date,
        today = today,
        tempC = tempC,
        isRainy = isRainy,
        wardrobePieces = pieces,
        clothingTypes = types,
        entries = entries,
        surveyedCount = surveyedCount,
        modelState = modelState,
        nowEpochMs = now,
        random = Random(42),
    )

    @Test
    fun `constructs 3-role upper stacks below 8C and omits outer layers at 18C dry`() {
        val tee = piece(1, teeType.id, Material.COTTON)
        val sweater = piece(5, sweaterType.id, Material.WOOL)
        val jacket = piece(2, jacketType.id, Material.WOOL)
        val jeans = piece(3, jeansType.id, Material.COTTON)
        val dress = piece(4, dressType.id, Material.COTTON)
        val wardrobe = listOf(tee, sweater, jacket, jeans, dress)

        val freezingContext =
            RecommendationScoringContext(
                input = input(pieces = wardrobe, tempC = 5.0),
                pool = wardrobe,
                typeById = typeById,
                mode = RecommendationMode.HEURISTIC,
                decodedModel = null,
                idealWarmth = DefaultComfortPrior.idealWarmth(5.0, isRainy = false),
            )
        val coldCandidates = CandidateGenerator.generate(freezingContext)
        // Base + mid + outer + lower stack is generated below 8C.
        assertTrue(coldCandidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(1L, 5L, 2L, 3L) })
        // Base + outer + lower and dress + jacket are also generated.
        assertTrue(coldCandidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(1L, 2L, 3L) })
        assertTrue(coldCandidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(4L, 2L) })
        // Full-body never mixes with upper base or lower.
        assertFalse(coldCandidates.any { it.pieces.any { p -> p.id == 4L } && it.pieces.any { p -> p.id == 1L || p.id == 3L } })

        val warmContext =
            RecommendationScoringContext(
                input = input(pieces = wardrobe, tempC = 18.0, isRainy = false),
                pool = wardrobe,
                typeById = typeById,
                mode = RecommendationMode.HEURISTIC,
                decodedModel = null,
                idealWarmth = DefaultComfortPrior.idealWarmth(18.0, isRainy = false),
            )
        val warmCandidates = CandidateGenerator.generate(warmContext)
        assertFalse(warmCandidates.any { candidate -> candidate.pieces.any { it.id == 2L || it.id == 5L } })
    }

    @Test
    fun `offers mid and outer layers in mild rain below 22C`() {
        val tee = piece(1, teeType.id, Material.COTTON)
        val sweater = piece(2, sweaterType.id, Material.COTTON)
        val jacket = piece(3, jacketType.id, Material.POLYESTER)
        val jeans = piece(4, jeansType.id, Material.COTTON)
        val wardrobe = listOf(tee, sweater, jacket, jeans)

        val rainyMildContext =
            RecommendationScoringContext(
                input = input(pieces = wardrobe, tempC = 19.0, isRainy = true),
                pool = wardrobe,
                typeById = typeById,
                mode = RecommendationMode.HEURISTIC,
                decodedModel = null,
                idealWarmth = DefaultComfortPrior.idealWarmth(19.0, isRainy = true),
            )
        val candidates = CandidateGenerator.generate(rainyMildContext)
        assertTrue(candidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(1L, 3L, 4L) })
        assertTrue(candidates.any { it.pieces.map { p -> p.id }.toSet() == setOf(1L, 2L, 4L) })
    }

    @Test
    fun `shorts use lower warmth weight than trousers`() {
        val cottonShorts = piece(1, shortsType.id, Material.COTTON)
        val cottonJeans = piece(2, jeansType.id, Material.COTTON)
        assertEquals(0.12, WarmthEncoding.warmth(cottonShorts, shortsType), 1e-9)
        assertTrue(WarmthEncoding.warmth(cottonShorts, shortsType) < WarmthEncoding.warmth(cottonJeans, jeansType))
    }

    @Test
    fun `augmentPool hook injects extra candidates into constructed pool without affecting logged entries`() {
        val virtualTee = piece(-1L, teeType.id, Material.COTTON)
        val virtualShorts = piece(-2L, shortsType.id, Material.COTTON)
        val emptyContext =
            RecommendationScoringContext(
                input = input(pieces = emptyList(), tempC = 24.0),
                pool = emptyList(),
                typeById = typeById,
                mode = RecommendationMode.HEURISTIC,
                decodedModel = null,
                idealWarmth = DefaultComfortPrior.idealWarmth(24.0, isRainy = false),
            )

        assertTrue(CandidateGenerator.generate(emptyContext).isEmpty())

        val augmented =
            CandidateGenerator.generate(emptyContext) { _, existingTypes ->
                listOf(virtualTee, virtualShorts) to existingTypes
            }
        assertTrue(augmented.any { it.pieces.map { p -> p.id }.toSet() == setOf(-1L, -2L) })
    }

    @Test
    fun `more than sixty logged entries do not crowd out constructed outfits`() {
        val tee = piece(1, teeType.id, Material.LINEN)
        val jacket = piece(2, jacketType.id, Material.WOOL)
        val jeans = piece(3, jeansType.id, Material.COTTON)
        // 65 logged heavy entries at 2C, whereas target day is 24C (so constructed [tee, jeans] should win).
        val manyLogged =
            (1L..65L).map { id ->
                OutfitEntryWithPieces(entry(id, tempC = 2.0, score = 5), listOf(jacket, jeans))
            }

        val ranked =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(tee, jacket, jeans), entries = manyLogged, surveyedCount = 5, tempC = 24.0),
            )

        assertTrue(ranked.isNotEmpty())
        assertEquals(null, ranked.first().loggedEntry)
        assertEquals(
            setOf(1L, 3L),
            ranked
                .first()
                .pieces
                .map { it.id }
                .toSet(),
        )
    }

    @Test
    fun `identical piece sets across journal entries deduplicate while distinct selfie-only entries stay distinct`() {
        val tee = piece(1, teeType.id)
        val jeans = piece(2, jeansType.id)
        val dup1 = OutfitEntryWithPieces(entry(1, tempC = 15.0, score = 5), listOf(tee, jeans))
        val dup2 = OutfitEntryWithPieces(entry(2, tempC = 15.0, score = 4), listOf(tee, jeans))
        val selfie1 = OutfitEntryWithPieces(entry(3, tempC = 15.0, score = 5, photoPath = "s1.jpg"), emptyList())
        val selfie2 = OutfitEntryWithPieces(entry(4, tempC = 15.0, score = 5, photoPath = "s2.jpg"), emptyList())

        val ranked =
            RecommendationEngine.recommendOutfits(
                input(pieces = listOf(tee, jeans), entries = listOf(dup2, dup1, selfie1, selfie2), surveyedCount = 3, tempC = 15.0),
            )

        val pieceCandidates = ranked.filter { it.pieces.isNotEmpty() }
        assertEquals(1, pieceCandidates.size)
        val survivingId =
            pieceCandidates
                .single()
                .loggedEntry
                ?.entry
                ?.id
        assertEquals(1L, survivingId)
        val selfieIds = ranked.filter { it.pieces.isEmpty() }.mapNotNull { it.loggedEntry?.entry?.id }.toSet()
        assertEquals(setOf(3L, 4L), selfieIds)
    }

    @Test
    fun `score-driven laundry replacement picks the replacement maximising predicted score`() {
        // Model penalises warmthUpper_std so linen tee (warmth 0.06) beats wool tee (warmth 0.30).
        val dirtyCottonTee = piece(1, teeType.id, Material.COTTON, laundryUntil = now + 10_000)
        val woolTee = piece(2, teeType.id, Material.WOOL)
        val linenTee = piece(3, teeType.id, Material.LINEN)
        val jeans = piece(4, jeansType.id, Material.COTTON)
        val logged = OutfitEntryWithPieces(entry(1, tempC = 15.0, score = 5), listOf(dirtyCottonTee, jeans))
        val scaler = FeatureScaler(15.0, 5.0, 0.2, 0.1, 0.36, 0.2, 0.0, 1.0, 1.0, 0.5, 0.56, 0.2)
        val ratingWeights =
            DoubleArray(FeatureExtractor.CORE_FEATURE_COUNT) { idx ->
                when (idx) {
                    0 -> 3.0
                    3 -> -1.0
                    else -> 0.0
                }
            }.toList()
        val thermalWeights = List(FeatureExtractor.CORE_FEATURE_COUNT) { 0.0 }
        val artifact =
            RecommendationModelArtifact(
                scaler = scaler,
                ratingWeights = ratingWeights,
                thermalWeights = thermalWeights,
            )
        val modelState =
            ModelState(
                coefficientsJson = Json.encodeToString(artifact),
                trainedAtEpochMs = now,
                sampleCount = 12,
            )

        val ranked =
            RecommendationEngine.recommendOutfits(
                input(
                    pieces = listOf(dirtyCottonTee, woolTee, linenTee, jeans),
                    entries = listOf(logged),
                    surveyedCount = 12,
                    modelState = modelState,
                    tempC = 15.0,
                ),
            )

        val loggedCandidate = ranked.first { it.loggedEntry?.entry?.id == 1L }
        assertTrue(loggedCandidate.pieces.any { it.id == 3L })
        assertFalse(loggedCandidate.pieces.any { it.id == 2L })
    }

    @Test
    fun `laundry replacement reserves all clean garments regardless of piece order`() {
        val dirtyShirt = piece(1, teeType.id, Material.COTTON, laundryUntil = now + 10_000)
        val cleanJumper = piece(2, sweaterType.id, Material.WOOL)
        val cleanShirt = piece(3, teeType.id, Material.LINEN)
        val jeans = piece(4, jeansType.id, Material.COTTON)
        val wardrobe = listOf(dirtyShirt, cleanJumper, cleanShirt, jeans)

        // With dirtyShirt first, an unreserved resolver could pick cleanJumper as the replacement
        // and collapse the outfit to [cleanJumper, jeans]. Both orderings must keep cleanJumper
        // and replace dirtyShirt with cleanShirt.
        val orderings =
            listOf(
                listOf(dirtyShirt, cleanJumper, jeans),
                listOf(cleanJumper, dirtyShirt, jeans),
            )

        for ((index, orderedPieces) in orderings.withIndex()) {
            val logged = OutfitEntryWithPieces(entry(index + 1L, tempC = 12.0, score = 5), orderedPieces)
            val context =
                RecommendationEngine.prepareContext(
                    input(
                        pieces = wardrobe,
                        entries = listOf(logged),
                        surveyedCount = 3,
                        tempC = 12.0,
                    ),
                )
            val generated = CandidateGenerator.generate(context)
            val loggedCandidate = generated.first { it.loggedEntry?.entry?.id == index + 1L }
            assertEquals(setOf(cleanShirt.id, cleanJumper.id, jeans.id), loggedCandidate.pieces.map { it.id }.toSet())
        }
    }
}
