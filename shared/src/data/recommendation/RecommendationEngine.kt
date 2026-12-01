package nl.petrichor.app.data.recommendation

import kotlinx.coroutines.yield
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import kotlin.time.Clock

/** One suggested outfit: either a logged journal entry (possibly with replacements) or a constructed combination. */
data class OutfitCandidate(
    val loggedEntry: OutfitEntryWithPieces?,
    val pieces: List<ClothingPiece>,
    val selfiePath: String?,
    val generalSuggestion: String?,
)

/** A labelled display group of pieces. */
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
    val typeById: Map<Long, ClothingTypeWithSupertype>,
    val entries: List<OutfitEntryWithPieces>,
    val nowEpochMs: Long = Clock.System.now().toEpochMilliseconds(),
)

internal data class RecommendationScoringContext(
    val input: RecommendationInput,
    val pool: List<ClothingPiece>,
    val typeById: Map<Long, ClothingTypeWithSupertype>,
    val model: FittedComfortModel,
    val idealWarmth: Double,
)

/**
 * Zone-based recommendation engine: fits a [FittedComfortModel] on the fly (or falls back directly
 * to the [ComfortPrior] at zero surveys), computes target warmth once per run, builds candidates
 * via [CandidateGenerator], scores them via [Scoring], and delegates deterministic top-3 selection
 * to [SlateSelector].
 */
object RecommendationEngine {
    const val MAX_CANDIDATES = 3
    const val MAX_LOGGED_CANDIDATES = 120
    const val MAX_CONSTRUCTED_CANDIDATES = 120
    private const val SCORING_YIELD_INTERVAL = 16
    private const val COLD_BAND_MAX_C = 5.0
    private const val COOL_BAND_MAX_C = 12.0
    private const val MILD_BAND_MAX_C = 18.0
    private const val WARM_BAND_MAX_C = 24.0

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
     * Suspending entry point for background ranking: prepares context and generates candidates
     * (including laundry-replacement scoring) synchronously, then yields every
     * [SCORING_YIELD_INTERVAL] candidates during candidate scoring so single-threaded runtimes
     * such as `wasmJs` can service UI frames between scoring batches.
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
        if (tempC == null) return CandidateGenerator.generate(context)
        return CandidateGenerator.generate(context) { pool, types ->
            DefaultWardrobeCatalogue.augmentConstructedPool(pool, types, tempC, context.input.isRainy, context.idealWarmth) to types
        }
    }

    internal fun prepareContext(
        input: RecommendationInput,
        prior: ComfortPrior = PopulationPrior.prior,
    ): RecommendationScoringContext {
        val typeById = DefaultWardrobeCatalogue.effectiveTypeMap(input.typeById)
        val model = ComfortModel.fit(input.entries, input.typeById, prior)
        val pool = input.wardrobePieces.filter { !it.archived && it.laundryUntilEpochMs <= input.nowEpochMs }
        val idealWarmth = Scoring.idealWarmth(model, input.tempC, input.isRainy)
        return RecommendationScoringContext(
            input = input,
            pool = pool,
            typeById = typeById,
            model = model,
            idealWarmth = idealWarmth,
        )
    }

    /**
     * Display groups for a candidate's pieces in fixed order; a full-body piece suppresses the
     * Lower group and base Upper layers while preserving mid and outer layers; empty groups are
     * omitted.
     */
    fun groupsFor(
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): List<OutfitGroup> {
        val byZone =
            pieces.groupBy { piece ->
                val type = typeById[piece.typeId] ?: DefaultWardrobeCatalogue.fallbackTypeById[piece.typeId]
                type?.supertype?.groupZone ?: CoverageZone.ACCESSORIES
            }
        val hasFullBody = CoverageZone.FULL_BODY in byZone
        return groupDisplayOrder.mapNotNull { zone ->
            val zonePieces =
                when {
                    hasFullBody && zone == CoverageZone.LOWER -> {
                        emptyList()
                    }

                    hasFullBody && zone == CoverageZone.UPPER -> {
                        byZone[zone].orEmpty().filter { upperRole(it, typeById) != UpperRole.BASE }
                    }

                    else -> {
                        byZone[zone].orEmpty()
                    }
                }
            zonePieces.takeIf { it.isNotEmpty() }?.let { OutfitGroup(zone = zone, label = groupLabel(zone), pieces = it) }
        }
    }

    /**
     * Textual temperature band used when no forecast is available, the clean wardrobe is empty,
     * or no complete core outfit can be constructed.
     */
    fun bandSuggestion(
        tempC: Double?,
        isRainy: Boolean = false,
    ): String {
        if (tempC == null) return "No forecast available — check the Weather tab"
        val base =
            when {
                tempC < COLD_BAND_MAX_C -> "Winter jacket, sweater and long trousers"
                tempC < COOL_BAND_MAX_C -> "Sweater and long trousers"
                tempC < MILD_BAND_MAX_C -> "Long-sleeved shirt or light sweater"
                tempC < WARM_BAND_MAX_C -> "T-shirt or shirt"
                else -> "T-shirt, shorts if you like"
            }
        return if (isRainy) "$base — bring a waterproof jacket or umbrella" else base
    }
}
