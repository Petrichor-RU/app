package nl.petrichor.app.data.recommendation

import kotlinx.coroutines.yield
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.ModelState
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingType
import kotlin.random.Random
import kotlin.time.Clock

/** Scoring mode derived from the amount of usable survey data. */
enum class RecommendationMode {
    MODEL,
    HEURISTIC,
    PRIOR,
    FALLBACK,
}

/** Where a candidate came from; mirrors the active [RecommendationMode]. */
enum class RecommendationSource {
    MODEL,
    HEURISTIC,
    PRIOR,
    FALLBACK,
}

/** One suggested outfit: either a logged journal entry (possibly with replacements) or a constructed combination. */
data class OutfitCandidate(
    val loggedEntry: OutfitEntryWithPieces?,
    val pieces: List<ClothingPiece>,
    val selfiePath: String?,
    val generalSuggestion: String?,
    val source: RecommendationSource,
)

/** A labeled display group of pieces. */
data class OutfitGroup(
    val zone: CoverageZone,
    val label: String,
    val pieces: List<ClothingPiece>,
)

data class RecommendationInput(
    val date: LocalDate,
    val today: LocalDate,
    val tempC: Double?,
    val isRainy: Boolean,
    val wardrobePieces: List<ClothingPiece>,
    val clothingTypes: List<ClothingType>,
    val entries: List<OutfitEntryWithPieces>,
    val surveyedCount: Int,
    val modelState: ModelState?,
    val nowEpochMs: Long = Clock.System.now().toEpochMilliseconds(),
    val random: Random = Random.Default,
)

internal data class RecommendationScoringContext(
    val input: RecommendationInput,
    val pool: List<ClothingPiece>,
    val typeById: Map<Long, ClothingType>,
    val mode: RecommendationMode,
    val decodedModel: DecodedModel?,
    val idealWarmth: Double,
    val prior: ComfortPrior = PopulationPrior.prior,
)

/**
 * Zone-based recommendation engine: prepares context and ideal warmth once per run, builds
 * candidates via [CandidateGenerator], scores them via [Scoring], and delegates deterministic
 * top-3 selection to [SlateSelector].
 */
object RecommendationEngine {
    const val MAX_CANDIDATES = 3
    const val MAX_LOGGED_CANDIDATES = 120
    const val MAX_CONSTRUCTED_CANDIDATES = 120
    const val MODEL_MIN_SURVEYED = 10
    private const val SCORING_YIELD_INTERVAL = 16

    /** Model mode needs ten usable surveys and a valid model; one to nine uses heuristic mode, and zero uses the prior. */
    fun activeMode(
        surveyedCount: Int,
        hasTrainedModel: Boolean,
    ): RecommendationMode =
        when {
            surveyedCount >= MODEL_MIN_SURVEYED && hasTrainedModel -> RecommendationMode.MODEL
            surveyedCount >= 1 -> RecommendationMode.HEURISTIC
            else -> RecommendationMode.PRIOR
        }

    fun recommendOutfits(input: RecommendationInput): List<OutfitCandidate> = recommendOutfits(input, PopulationPrior.prior)

    internal fun recommendOutfits(
        input: RecommendationInput,
        prior: ComfortPrior,
    ): List<OutfitCandidate> {
        val context = prepareContext(input, prior)
        val candidates = generateCandidates(context)
        val evaluated = candidates.map { candidate -> Scoring.evaluateCandidate(context, candidate) }
        return SlateSelector.select(context, evaluated)
    }

    /**
     * Suspending entry point for background ranking: yields every [SCORING_YIELD_INTERVAL]
     * candidates so single-threaded runtimes such as `wasmJs` never stall UI frames.
     */
    suspend fun recommendOutfitsSuspending(input: RecommendationInput): List<OutfitCandidate> =
        recommendOutfitsSuspending(input, PopulationPrior.prior)

    internal suspend fun recommendOutfitsSuspending(
        input: RecommendationInput,
        prior: ComfortPrior,
    ): List<OutfitCandidate> {
        val context = prepareContext(input, prior)
        val candidates = generateCandidates(context)
        val evaluated = ArrayList<EvaluatedCandidate>(candidates.size)
        candidates.forEachIndexed { index, candidate ->
            if (index > 0 && index % SCORING_YIELD_INTERVAL == 0) yield()
            evaluated += Scoring.evaluateCandidate(context, candidate)
        }
        return SlateSelector.select(context, evaluated)
    }

    private fun generateCandidates(context: RecommendationScoringContext): List<OutfitCandidate> {
        val tempC = context.input.tempC
        if (tempC == null || context.mode == RecommendationMode.FALLBACK) return CandidateGenerator.generate(context)
        return CandidateGenerator.generate(context) { pool, types ->
            DefaultWardrobeCatalogue.augmentConstructedPool(pool, types, tempC, context.input.isRainy, context.idealWarmth) to types
        }
    }

    internal fun prepareContext(
        input: RecommendationInput,
        prior: ComfortPrior = PopulationPrior.prior,
    ): RecommendationScoringContext {
        val typeById = DefaultWardrobeCatalogue.effectiveTypeMap(input.clothingTypes)
        val decodedModel = DecodedModel.decode(input.modelState)
        val effectiveSurveyed =
            if (decodedModel != null) {
                minOf(input.surveyedCount, input.modelState?.sampleCount ?: input.surveyedCount)
            } else {
                input.surveyedCount
            }
        val mode =
            if (input.tempC == null) {
                RecommendationMode.FALLBACK
            } else {
                activeMode(effectiveSurveyed, decodedModel != null)
            }
        val pool = input.wardrobePieces.filter { !it.archived && it.laundryUntilEpochMs <= input.nowEpochMs }
        val scoringModel = if (mode == RecommendationMode.PRIOR) DecodedModel.fromPrior(prior) else decodedModel
        val idealWarmth = Scoring.idealWarmth(input, typeById, scoringModel, prior)
        return RecommendationScoringContext(
            input = input,
            pool = pool,
            typeById = typeById,
            mode = mode,
            decodedModel = scoringModel,
            idealWarmth = idealWarmth,
            prior = prior,
        )
    }

    /**
     * Display groups for a candidate's pieces in fixed order; a full-body piece suppresses the
     * Upper/Lower groups; empty groups are omitted.
     */
    fun groupsFor(
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingType>,
    ): List<OutfitGroup> {
        val byZone =
            pieces.groupBy { piece ->
                val type = typeById[piece.typeId] ?: DefaultWardrobeCatalogue.fallbackTypeById[piece.typeId]
                groupZoneFor(type?.supertype ?: return@groupBy CoverageZone.ACCESSORIES)
            }
        val hasFullBody = CoverageZone.FULL_BODY in byZone
        return groupDisplayOrder
            .filter { zone -> byZone[zone]?.isNotEmpty() == true }
            .filter { zone -> !(hasFullBody && (zone == CoverageZone.UPPER || zone == CoverageZone.LOWER)) }
            .map { zone -> OutfitGroup(zone = zone, label = groupLabel(zone), pieces = byZone[zone].orEmpty()) }
    }

    /** Textual temperature band for fallback mode. */
    fun bandSuggestion(tempC: Double?): String =
        when {
            tempC == null -> "No forecast available — check the Weather tab"
            tempC < 5 -> "Winter jacket, sweater and long pants"
            tempC < 12 -> "Sweater and long pants"
            tempC < 18 -> "Long-sleeved shirt or light sweater"
            tempC < 24 -> "T-shirt or shirt"
            else -> "T-shirt, shorts if you like"
        }
}
