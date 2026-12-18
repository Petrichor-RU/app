package nl.petrichor.app.data.recommendation

import kotlinx.coroutines.yield
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.recommendation.candidates.ConstructedCandidateBuilder
import nl.petrichor.app.data.recommendation.candidates.DefaultWardrobeCatalogue
import nl.petrichor.app.data.recommendation.candidates.GarmentEligibility
import nl.petrichor.app.data.recommendation.candidates.HabitHistory
import nl.petrichor.app.data.recommendation.candidates.LoggedCandidateBuilder
import nl.petrichor.app.data.recommendation.candidates.UpperRole
import nl.petrichor.app.data.recommendation.model.ComfortModel
import nl.petrichor.app.data.recommendation.model.ComfortPrior
import nl.petrichor.app.data.recommendation.model.FittedComfortModel
import nl.petrichor.app.data.recommendation.model.PopulationPrior
import nl.petrichor.app.data.recommendation.scoring.EvaluatedCandidate
import nl.petrichor.app.data.recommendation.scoring.RegionTargets
import nl.petrichor.app.data.recommendation.scoring.Scoring
import nl.petrichor.app.data.recommendation.scoring.SlateSelector
import nl.petrichor.app.data.recommendation.scoring.WarmthTargets
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import kotlin.time.Clock

/** One suggested outfit: either a logged journal entry (possibly with replacements) or a constructed combination. */
data class OutfitCandidate(
    val loggedEntry: OutfitEntryWithPieces?,
    val pieces: List<ClothingPiece>,
    val selfiePath: String?,
)

/** A labelled display group of pieces. */
data class OutfitGroup(
    val zone: CoverageZone,
    val label: String,
    val pieces: List<ClothingPiece>,
)

/** Fixed display order and labels for outfit groups. */
internal val groupDisplayOrder: List<CoverageZone> =
    listOf(
        CoverageZone.HEAD,
        CoverageZone.UPPER,
        CoverageZone.LOWER,
        CoverageZone.FULL_BODY,
        CoverageZone.FEET,
        CoverageZone.ACCESSORIES,
    )

internal fun groupLabel(zone: CoverageZone): String =
    when (zone) {
        CoverageZone.HEAD -> "Headwear"
        CoverageZone.UPPER -> "Upper body"
        CoverageZone.LOWER -> "Lower body"
        CoverageZone.FULL_BODY -> "Full body"
        CoverageZone.FEET -> "Footwear"
        CoverageZone.ACCESSORIES -> "Accessories"
    }

data class RecommendationInput(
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
    val targets: RegionTargets = RegionTargets.forModel(model, idealWarmth),
    val habits: HabitHistory = HabitHistory.EMPTY,
)

/**
 * Region-independent recommendation engine: fits a [FittedComfortModel] on the fly (or falls back
 * directly to [ComfortPrior] at zero surveys) for personalised warmth targets and piece affinity,
 * builds logged and constructed candidates via [LoggedCandidateBuilder] and
 * [ConstructedCandidateBuilder], scores upper and lower regions independently via [Scoring], and
 * delegates deterministic top-3 selection to [SlateSelector].
 */
object RecommendationEngine {
    const val MAX_CANDIDATES = 3
    const val MAX_LOGGED_CANDIDATES = 120
    const val MAX_CONSTRUCTED_CANDIDATES = 120
    private const val SCORING_YIELD_INTERVAL = 16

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

    internal fun generateCandidates(
        context: RecommendationScoringContext,
        augmentWithDefaults: Boolean = true,
    ): List<OutfitCandidate> {
        val logged = LoggedCandidateBuilder.build(context)
        val tempC = context.input.tempC
        val constructedPool =
            if (augmentWithDefaults && tempC != null) {
                DefaultWardrobeCatalogue.augmentConstructedPool(
                    realPool = context.pool,
                    typeById = context.typeById,
                    tempC = tempC,
                    isRainy = context.input.isRainy,
                    idealWarmth = context.idealWarmth,
                )
            } else {
                context.pool
            }
        val constructed = ConstructedCandidateBuilder.build(context, constructedPool)
        return logged + constructed
    }

    internal fun prepareContext(
        input: RecommendationInput,
        prior: ComfortPrior = PopulationPrior.prior,
    ): RecommendationScoringContext {
        val typeById = DefaultWardrobeCatalogue.effectiveTypeMap(input.typeById)
        val model = ComfortModel.fit(input.entries, input.typeById, prior)
        val pool = input.wardrobePieces.filter { !it.archived && it.laundryUntilEpochMs <= input.nowEpochMs }
        val idealWarmth = WarmthTargets.idealWarmth(model, input.tempC, input.isRainy)
        val targets = RegionTargets.forModel(model, idealWarmth)
        val habits = HabitHistory.extract(input.entries)
        return RecommendationScoringContext(
            input = input,
            pool = pool,
            typeById = typeById,
            model = model,
            idealWarmth = idealWarmth,
            targets = targets,
            habits = habits,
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
        val byZone = GarmentEligibility.groupByZone(pieces, typeById)
        val hasFullBody = CoverageZone.FULL_BODY in byZone
        return groupDisplayOrder.mapNotNull { zone ->
            val zonePieces =
                when {
                    hasFullBody && zone == CoverageZone.LOWER -> {
                        emptyList()
                    }

                    hasFullBody && zone == CoverageZone.UPPER -> {
                        byZone[zone].orEmpty().filter { GarmentEligibility.upperRole(it, typeById) != UpperRole.BASE }
                    }

                    else -> {
                        byZone[zone].orEmpty()
                    }
                }
            zonePieces.takeIf { it.isNotEmpty() }?.let { OutfitGroup(zone = zone, label = groupLabel(zone), pieces = it) }
        }
    }
}
