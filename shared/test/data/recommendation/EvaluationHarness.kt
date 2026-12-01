package nl.petrichor.app.data.recommendation

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.CoverageZone
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.TimeSource

internal enum class PersonaKind {
    COLD_SENSITIVE,
    WARM_RUNNING,
    RAIN_AVERSE,
    SPARSE_COLLINEAR,
}

internal data class SliceMetrics(
    val count: Int,
    val mae: Double,
    val rmse: Double,
)

internal data class LatencyBenchmarkReport(
    val dimension: Int,
    val trainP50Ms: Double,
    val trainP95Ms: Double,
    val rankingP50Ms: Double,
    val rankingP95Ms: Double,
    val combinedP95Ms: Double,
)

internal data class EvaluationReport(
    val policyName: String,
    val overall: SliceMetrics,
    val sparseHistory: SliceMetrics,
    val richHistory: SliceMetrics,
    val thermalAccuracy: Double,
    val weatherReversalAccuracy: Double,
    val trainLatencyP50Ms: Double,
    val trainLatencyP95Ms: Double,
    val rankingLatencyP50Ms: Double,
    val rankingLatencyP95Ms: Double,
)

internal enum class EvaluationPolicy {
    ADDITIVE_LINEAR_V1,
    PRIOR_WEIGHTED_RIDGE,
    PRIOR_COLD_START,
}

/**
 * Pure common chronological (prequential) evaluation harness comparing
 * [EvaluationPolicy.ADDITIVE_LINEAR_V1] and [EvaluationPolicy.PRIOR_WEIGHTED_RIDGE] on rating
 * MAE/RMSE, thermal verdict accuracy, weather-reversal accuracy, and on-the-fly latency.
 */
@Suppress("TooManyFunctions") // cohesive prequential evaluation and latency benchmark suite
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
            val current = sorted[t]
            val targetScore = current.entry.surveyFeelingScore!!.toDouble()
            val tempC = entryTemperature(current.entry)!!
            val history = initialHistory + sorted.subList(0, t)

            val (modelRef, trainDuration) = fitPolicyTimed(policy, history, typeById)
            if (history.isNotEmpty()) trainLatenciesMs += durationMs(trainDuration)

            val mark = TimeSource.Monotonic.markNow()
            val pred =
                scoreCandidate(
                    policy = policy,
                    modelRef = modelRef,
                    pieces = current.pieces,
                    tempC = tempC,
                    isRainy = current.entry.isRainy,
                    typeById = typeById,
                )
            rankingLatenciesMs += durationMs(mark.elapsedNow())
            check(pred.score.isFinite()) { "Non-finite prediction in $policy at step $t: ${pred.score}" }

            val err = abs(pred.ratingEstimate - targetScore)
            records += ObservationError(error = err, squaredError = err * err, historyCount = history.size)
            current.entry.surveyWarmthVerdict?.let { actual ->
                thermalTotal++
                if (pred.predictedVerdict == actual) thermalCorrect++
            }
        }

        val reversalAccuracy = measureWeatherReversal(policy, sorted, dataset, typeById)
        val thermalAccuracy = if (thermalTotal == 0) 0.0 else thermalCorrect.toDouble() / thermalTotal
        return EvaluationReport(
            policyName = policy.name,
            overall = aggregate(records),
            sparseHistory = aggregate(records.filter { it.historyCount < SPARSE_HISTORY_CUTOFF }),
            richHistory = aggregate(records.filter { it.historyCount >= SPARSE_HISTORY_CUTOFF }),
            thermalAccuracy = thermalAccuracy,
            weatherReversalAccuracy = reversalAccuracy,
            trainLatencyP50Ms = percentile(trainLatenciesMs, 0.50),
            trainLatencyP95Ms = percentile(trainLatenciesMs, 0.95),
            rankingLatencyP50Ms = percentile(rankingLatenciesMs, 0.50),
            rankingLatencyP95Ms = percentile(rankingLatenciesMs, 0.95),
        )
    }

    /**
     * Benchmarks end-to-end [ComfortModel.fit] (active feature selection, feature extraction, and
     * dual Cholesky solves) plus 120-candidate [ComfortModel.predict] (including
     * [FeatureExtractor.extractForModel]) at maximum feature dimension
     * (`d = FeatureExtractor.MAX_TOTAL_FEATURES = 53`).
     */
    fun benchmarkMaxDimensionLatency(seed: Int = 7): LatencyBenchmarkReport {
        val fixture = buildMaxDimensionFixture(seed)
        val warmupModel = ComfortModel.fit(fixture.entries, fixture.typeById)
        val dimension = warmupModel.dimension
        check(dimension == FeatureExtractor.MAX_TOTAL_FEATURES) {
            "Expected benchmark dimension ${FeatureExtractor.MAX_TOTAL_FEATURES}, got $dimension"
        }

        // Warm up JIT before timing steady-state p50/p95 latency.
        repeat(5) {
            val m = ComfortModel.fit(fixture.entries, fixture.typeById)
            for (pieces in fixture.candidateOutfits) {
                ComfortModel.predict(m, 14.0, isRainy = false, pieces = pieces, typeById = fixture.typeById)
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
            for (pieces in fixture.candidateOutfits) {
                val score = ComfortModel.predict(model, 14.0, isRainy = false, pieces = pieces, typeById = fixture.typeById).combinedScore
                check(score.isFinite())
            }
            rankingMs += durationMs(rankMark.elapsedNow())
            combinedMs += durationMs(totalMark.elapsedNow())
        }

        return LatencyBenchmarkReport(
            dimension = dimension,
            trainP50Ms = percentile(trainMs, 0.50),
            trainP95Ms = percentile(trainMs, 0.95),
            rankingP50Ms = percentile(rankingMs, 0.50),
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
            List(60) { idx ->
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
        return MaxDimensionBenchmarkFixture(allTypes, allTypes.associateBy { it.id }, entries, candidateOutfits)
    }

    private fun fitPolicyTimed(
        policy: EvaluationPolicy,
        history: List<OutfitEntryWithPieces>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): Pair<Any?, Duration> {
        val mark = TimeSource.Monotonic.markNow()
        val fitted: Any? =
            when {
                policy == EvaluationPolicy.PRIOR_COLD_START -> FittedComfortModel.fromPrior(PopulationPrior.prior)
                history.isEmpty() -> null
                policy == EvaluationPolicy.ADDITIVE_LINEAR_V1 -> LegacyAdditiveModel.fit(history, typeById)
                else -> ComfortModel.fit(history, typeById)
            }
        return fitted to mark.elapsedNow()
    }

    @Suppress("LongParameterList") // shared scoring helper across prequential step and reversal probe
    private fun scoreCandidate(
        policy: EvaluationPolicy,
        modelRef: Any?,
        pieces: List<ClothingPiece>,
        tempC: Double,
        isRainy: Boolean,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): StepPrediction =
        when (policy) {
            EvaluationPolicy.ADDITIVE_LINEAR_V1 -> {
                val coeffs = modelRef as? DoubleArray
                val rating =
                    if (coeffs == null) {
                        ComfortModel.predict(FittedComfortModel.fromPrior(), tempC, isRainy, pieces, typeById).predictedRating
                    } else {
                        LegacyAdditiveModel.predict(coeffs, tempC, isRainy, pieces, typeById)
                    }
                val diff = outfitWarmth(pieces, typeById) - DefaultComfortPrior.idealWarmth(tempC, isRainy)
                StepPrediction(score = rating, ratingEstimate = rating, predictedVerdict = sensationToVerdict(diff))
            }

            EvaluationPolicy.PRIOR_WEIGHTED_RIDGE, EvaluationPolicy.PRIOR_COLD_START -> {
                val model = (modelRef as? FittedComfortModel) ?: FittedComfortModel.fromPrior()
                val pred = ComfortModel.predict(model, tempC, isRainy, pieces, typeById)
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
    ): Double {
        if (history.isEmpty()) return 0.0
        val (modelRef, _) = fitPolicyTimed(policy, history, typeById)
        val (winterOutfit, summerOutfit) = dataset.coldPairTest
        val winterAt4 = scoreCandidate(policy, modelRef, winterOutfit, 4.0, false, typeById).score
        val summerAt4 = scoreCandidate(policy, modelRef, summerOutfit, 4.0, false, typeById).score
        val winterAt26 = scoreCandidate(policy, modelRef, winterOutfit, 26.0, false, typeById).score
        val summerAt26 = scoreCandidate(policy, modelRef, summerOutfit, 26.0, false, typeById).score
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
    val types: List<ClothingTypeWithSupertype>,
    val typeById: Map<Long, ClothingTypeWithSupertype>,
    val entries: List<OutfitEntryWithPieces>,
    val candidateOutfits: List<List<ClothingPiece>>,
)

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

/**
 * Legacy 8-feature additive linear regression retained strictly inside test code to measure
 * ablation gains of the hierarchical prior-centred ridge model, using pure-Kotlin [LinearAlgebra].
 */
private object LegacyAdditiveModel {
    private const val LAMBDA = 0.5
    private const val JITTER = 1e-8

    fun fit(
        history: List<OutfitEntryWithPieces>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): DoubleArray? {
        val samples =
            history.mapNotNull { item ->
                val temp = entryTemperature(item.entry) ?: return@mapNotNull null
                val score = item.entry.surveyFeelingScore?.toDouble() ?: return@mapNotNull null
                legacyFeatureVector(temp, item.entry.isRainy, item.pieces, typeById) to score
            }
        if (samples.isEmpty()) return null
        val n = samples.size
        val d = samples.first().first.size
        val normal = DoubleArray(d * d)
        val rhs = DoubleArray(d)
        normal[0] = JITTER
        for (i in 1 until d) {
            normal[i * d + i] = LAMBDA * n
        }
        for ((x, target) in samples) {
            for (i in 0 until d) {
                rhs[i] += x[i] * target
                val offset = i * d
                for (j in 0 until d) {
                    normal[offset + j] += x[i] * x[j]
                }
            }
        }
        return LinearAlgebra.solvePositiveDefinite(normal, rhs, d)
    }

    fun predict(
        coefficients: DoubleArray,
        tempC: Double,
        isRainy: Boolean,
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): Double {
        val features = legacyFeatureVector(tempC, isRainy, pieces, typeById)
        return LinearAlgebra.dot(coefficients, features).coerceIn(1.0, 5.0)
    }

    private fun legacyFeatureVector(
        tempC: Double,
        isRainy: Boolean,
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingTypeWithSupertype>,
    ): DoubleArray =
        doubleArrayOf(
            1.0,
            tempC,
            WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.UPPER),
            WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.LOWER),
            WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.HEAD),
            WarmthEncoding.zoneWarmth(pieces, typeById, CoverageZone.FEET),
            WarmthEncoding.layerCount(pieces, typeById, CoverageZone.UPPER).toDouble(),
            if (isRainy) 1.0 else 0.0,
        )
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
