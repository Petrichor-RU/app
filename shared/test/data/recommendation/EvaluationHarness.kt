package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.recommendation.model.ComfortModel
import nl.petrichor.app.data.recommendation.model.ComfortPrior
import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.model.FittedComfortModel
import nl.petrichor.app.data.recommendation.scoring.Scoring
import nl.petrichor.app.data.recommendation.scoring.WarmthTargets
import nl.petrichor.app.data.recommendation.scoring.entryTemperature
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.TimeSource

internal data class SliceMetrics(
    val count: Int,
    val mae: Double,
    val rmse: Double,
)

internal data class LatencyBenchmarkReport(
    val dimension: Int,
    val trainP95Ms: Double,
    val rankingP95Ms: Double,
    val combinedP95Ms: Double,
)

internal data class EvaluationReport(
    val overall: SliceMetrics,
    val sparseHistory: SliceMetrics,
    val richHistory: SliceMetrics,
    val thermalAccuracy: Double,
    val weatherReversalAccuracy: Double,
    val trainLatencyP95Ms: Double,
    val rankingLatencyP95Ms: Double,
)

internal enum class EvaluationPolicy {
    ADDITIVE_LINEAR_V1,
    PRIOR_WEIGHTED_RIDGE,
    PRIOR_COLD_START,
}

/**
 * Pure common chronological (prequential) evaluation harness comparing
 * [EvaluationPolicy.ADDITIVE_LINEAR_V1], [EvaluationPolicy.PRIOR_WEIGHTED_RIDGE] (with an
 * explicit [ComfortPrior]), and [EvaluationPolicy.PRIOR_COLD_START] on rating MAE/RMSE, thermal
 * verdict accuracy, weather-reversal accuracy, and on-the-fly latency.
 */
internal object EvaluationHarness {
    private const val SPARSE_HISTORY_CUTOFF = 10
    private const val LATENCY_CANDIDATE_COUNT = 120
    private const val BENCHMARK_RUNS = 25
    private const val VERDICT_THRESHOLD = 0.45

    private val entryOrder =
        compareBy<OutfitEntryWithPieces>(
            { it.entry.wornOnDate },
            { it.entry.surveyedAtEpochMs ?: Long.MAX_VALUE },
            { it.entry.createdAtEpochMs },
            { it.entry.id },
        )

    fun evaluate(
        dataset: SyntheticDataset,
        policy: EvaluationPolicy,
        initialHistory: List<OutfitEntryWithPieces> = emptyList(),
        prior: ComfortPrior = DefaultComfortPrior.prior,
    ): EvaluationReport {
        val sorted =
            dataset.entries
                .filter { it.entry.surveyFeelingScore != null && entryTemperature(it.entry) != null }
                .sortedWith(entryOrder)
        val typeById = dataset.types.associateBy { it.id }
        val records = mutableListOf<ObservationError>()
        var thermalTotal = 0
        var thermalCorrect = 0
        val trainLatenciesMs = mutableListOf<Double>()
        val rankingLatenciesMs = mutableListOf<Double>()

        for (t in sorted.indices) {
            (val entry, val pieces) = sorted[t]
            val targetScore = entry.surveyFeelingScore!!.toDouble()
            val tempC = entryTemperature(entry)!!
            val history = initialHistory + sorted.subList(0, t)

            val [modelRef, trainDuration] = fitPolicyTimed(policy, history, typeById, prior)
            if (history.isNotEmpty()) trainLatenciesMs += durationMs(trainDuration)

            val mark = TimeSource.Monotonic.markNow()
            val pred =
                scoreCandidate(
                    policy = policy,
                    modelRef = modelRef,
                    pieces = pieces,
                    tempC = tempC,
                    isRainy = entry.isRainy,
                    typeById = typeById,
                    prior = prior,
                )
            rankingLatenciesMs += durationMs(mark.elapsedNow())
            check(pred.score.isFinite()) { "Non-finite prediction in $policy at step $t: ${pred.score}" }

            val err = abs(pred.ratingEstimate - targetScore)
            records += ObservationError(error = err, squaredError = err * err, historyCount = history.size)
            entry.surveyWarmthVerdict?.let { actual ->
                thermalTotal++
                if (pred.predictedVerdict == actual) thermalCorrect++
            }
        }

        val reversalAccuracy = measureWeatherReversal(policy, sorted, dataset, typeById, prior)
        val thermalAccuracy = if (thermalTotal == 0) 0.0 else thermalCorrect.toDouble() / thermalTotal
        return EvaluationReport(
            overall = aggregate(records),
            sparseHistory = aggregate(records.filter { it.historyCount < SPARSE_HISTORY_CUTOFF }),
            richHistory = aggregate(records.filter { it.historyCount >= SPARSE_HISTORY_CUTOFF }),
            thermalAccuracy = thermalAccuracy,
            weatherReversalAccuracy = reversalAccuracy,
            trainLatencyP95Ms = percentile(trainLatenciesMs, 0.95),
            rankingLatencyP95Ms = percentile(rankingLatenciesMs, 0.95),
        )
    }

    /**
     * Benchmarks end-to-end [ComfortModel.fit] (active feature selection, feature extraction, and
     * dual Cholesky solves) plus 120-candidate scoring at maximum feature dimension
     * (`d = FeatureExtractor.MAX_TOTAL_FEATURES`).
     */
    fun benchmarkMaxDimensionLatency(seed: Int = 7): LatencyBenchmarkReport {
        val fixture = buildMaxDimensionFixture(seed)
        val warmupModel = ComfortModel.fit(fixture.entries, fixture.typeById)
        val dimension = warmupModel.dimension
        check(dimension == FeatureExtractor.MAX_TOTAL_FEATURES) {
            "Expected benchmark dimension ${FeatureExtractor.MAX_TOTAL_FEATURES}, got $dimension"
        }

        // Warm up JIT before timing steady-state p50/p95 latency.
        val benchInput = SurveyHistoryFixtures.input(pieces = emptyList(), tempC = 14.0, isRainy = false, typeById = fixture.typeById)
        val benchCandidates = fixture.candidateOutfits.map { pieces -> OutfitCandidate(null, pieces, null) }
        repeat(5) {
            val m = ComfortModel.fit(fixture.entries, fixture.typeById)
            val ctx =
                RecommendationScoringContext(
                    input = benchInput,
                    pool = emptyList(),
                    typeById = fixture.typeById,
                    model = m,
                    idealWarmth = WarmthTargets.idealWarmth(m, 14.0, isRainy = false),
                )
            for (candidate in benchCandidates) {
                Scoring.evaluateCandidate(ctx, candidate)
            }
        }

        val trainMs = mutableListOf<Double>()
        val rankingMs = mutableListOf<Double>()
        val combinedMs = mutableListOf<Double>()
        repeat(BENCHMARK_RUNS) {
            val totalMark = TimeSource.Monotonic.markNow()
            val trainMark = TimeSource.Monotonic.markNow()
            val model = ComfortModel.fit(fixture.entries, fixture.typeById)
            trainMs += durationMs(trainMark.elapsedNow())

            val rankMark = TimeSource.Monotonic.markNow()
            val ctx =
                RecommendationScoringContext(
                    input = benchInput,
                    pool = emptyList(),
                    typeById = fixture.typeById,
                    model = model,
                    idealWarmth = WarmthTargets.idealWarmth(model, 14.0, isRainy = false),
                )
            for (candidate in benchCandidates) {
                val score = Scoring.evaluateCandidate(ctx, candidate).score
                check(score.isFinite())
            }
            rankingMs += durationMs(rankMark.elapsedNow())
            combinedMs += durationMs(totalMark.elapsedNow())
        }

        return LatencyBenchmarkReport(
            dimension = dimension,
            trainP95Ms = percentile(trainMs, 0.95),
            rankingP95Ms = percentile(rankingMs, 0.95),
            combinedP95Ms = percentile(combinedMs, 0.95),
        )
    }

    private fun buildMaxDimensionFixture(seed: Int): MaxDimensionBenchmarkFixture {
        val rng = Random(seed)
        val concreteMaterials = Material.entries.filter { it != Material.UNKNOWN }
        val customTypes =
            (1L..FeatureExtractor.MAX_ACTIVE_TYPES.toLong()).map { id ->
                TestClothingTypes.entry("T-Shirts").copy(id = id, name = "BenchType$id")
            }
        val lowerType = TestClothingTypes.entry("Jeans").copy(id = 100L)
        val allTypes = customTypes + lowerType
        val jeans = SurveyHistoryFixtures.piece(100L, lowerType.id, Material.UNKNOWN)
        val upperPieces =
            (1L..FeatureExtractor.MAX_ACTIVE_PIECES.toLong()).map { id ->
                SurveyHistoryFixtures.piece(
                    id = id,
                    typeId = customTypes[((id - 1) % customTypes.size).toInt()].id,
                    material = concreteMaterials[((id - 1) % concreteMaterials.size).toInt()],
                )
            }
        val verdicts = WarmthVerdict.entries
        val entries =
            List(FeatureExtractor.MAX_ACTIVE_PIECES * 2 + 12) { idx ->
                SurveyHistoryFixtures.surveyedEntry(
                    id = idx + 1L,
                    dayOffset = idx,
                    tempC = rng.nextDouble(2.0, 26.0),
                    pieces = listOf(upperPieces[idx % upperPieces.size], jeans),
                    score = rng.nextInt(1, 6),
                    verdict = verdicts[rng.nextInt(verdicts.size)],
                    isRainy = idx % 3 == 0,
                )
            }
        val candidateOutfits = List(LATENCY_CANDIDATE_COUNT) { idx -> listOf(upperPieces[idx % upperPieces.size], jeans) }
        return MaxDimensionBenchmarkFixture(allTypes.associateBy { it.id }, entries, candidateOutfits)
    }

    private fun fitPolicyTimed(
        policy: EvaluationPolicy,
        history: List<OutfitEntryWithPieces>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        prior: ComfortPrior,
    ): Pair<Any?, Duration> {
        val mark = TimeSource.Monotonic.markNow()
        val fitted: Any? =
            when {
                policy == EvaluationPolicy.PRIOR_COLD_START -> FittedComfortModel.fromPrior(prior)
                history.isEmpty() -> null
                policy == EvaluationPolicy.ADDITIVE_LINEAR_V1 -> LegacyAdditiveModel.fit(history, typeById)
                else -> ComfortModel.fit(history, typeById, prior)
            }
        return fitted to mark.elapsedNow()
    }

    private fun scoreCandidate(
        policy: EvaluationPolicy,
        modelRef: Any?,
        pieces: List<ClothingPiece>,
        tempC: Double,
        isRainy: Boolean,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        prior: ComfortPrior,
    ): StepPrediction =
        when (policy) {
            EvaluationPolicy.ADDITIVE_LINEAR_V1 -> {
                val coeffs = modelRef as? DoubleArray
                val rating =
                    if (coeffs == null) {
                        FittedComfortModel.fromPrior(prior).predictForTest(tempC, isRainy, pieces, typeById).predictedRating
                    } else {
                        LegacyAdditiveModel.predict(coeffs, tempC, isRainy, pieces, typeById)
                    }
                val diff = outfitWarmth(pieces, typeById) - DefaultComfortPrior.idealWarmth(tempC, isRainy)
                StepPrediction(score = rating, ratingEstimate = rating, predictedVerdict = sensationToVerdict(diff))
            }

            EvaluationPolicy.PRIOR_WEIGHTED_RIDGE, EvaluationPolicy.PRIOR_COLD_START -> {
                val model = (modelRef as? FittedComfortModel) ?: FittedComfortModel.fromPrior(prior)
                val pred = model.predictForTest(tempC, isRainy, pieces, typeById)
                StepPrediction(
                    score = pred.combinedScore,
                    ratingEstimate = pred.predictedRating,
                    predictedVerdict = sensationToVerdict(pred.thermalSensation),
                )
            }
        }

    private fun sensationToVerdict(sensation: Double): WarmthVerdict =
        when {
            sensation < -VERDICT_THRESHOLD -> WarmthVerdict.TOO_COLD
            sensation > VERDICT_THRESHOLD -> WarmthVerdict.TOO_WARM
            else -> WarmthVerdict.PERFECT
        }

    private fun measureWeatherReversal(
        policy: EvaluationPolicy,
        history: List<OutfitEntryWithPieces>,
        dataset: SyntheticDataset,
        typeById: Map<Long, ClothingTypeWithSupertype>,
        prior: ComfortPrior,
    ): Double {
        if (history.isEmpty()) return 0.0
        val [modelRef, _] = fitPolicyTimed(policy, history, typeById, prior)
        val [winterOutfit, summerOutfit] = dataset.coldPairTest
        val winterAt4 = scoreCandidate(policy, modelRef, winterOutfit, 4.0, false, typeById, prior).score
        val summerAt4 = scoreCandidate(policy, modelRef, summerOutfit, 4.0, false, typeById, prior).score
        val winterAt26 = scoreCandidate(policy, modelRef, winterOutfit, 26.0, false, typeById, prior).score
        val summerAt26 = scoreCandidate(policy, modelRef, summerOutfit, 26.0, false, typeById, prior).score
        val coldCorrect = if (winterAt4 > summerAt4) 1.0 else 0.0
        val warmCorrect = if (summerAt26 > winterAt26) 1.0 else 0.0
        return (coldCorrect + warmCorrect) / 2.0
    }

    private fun aggregate(items: List<ObservationError>): SliceMetrics {
        if (items.isEmpty()) return SliceMetrics(count = 0, mae = 0.0, rmse = 0.0)
        val mae = items.sumOf { it.error } / items.size
        val rmse = sqrt(items.sumOf { it.squaredError } / items.size)
        return SliceMetrics(count = items.size, mae = mae, rmse = rmse)
    }

    private fun percentile(
        values: List<Double>,
        quantile: Double,
    ): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val index = ((sorted.size - 1) * quantile).roundToInt().coerceIn(0, sorted.lastIndex)
        return sorted[index]
    }

    private fun durationMs(duration: Duration): Double = duration.inWholeNanoseconds / 1_000_000.0
}

private data class StepPrediction(
    val score: Double,
    val ratingEstimate: Double,
    val predictedVerdict: WarmthVerdict,
)

private data class ObservationError(
    val error: Double,
    val squaredError: Double,
    val historyCount: Int,
)

private data class MaxDimensionBenchmarkFixture(
    val typeById: Map<Long, ClothingTypeWithSupertype>,
    val entries: List<OutfitEntryWithPieces>,
    val candidateOutfits: List<List<ClothingPiece>>,
)
