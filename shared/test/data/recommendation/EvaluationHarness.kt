package nl.petrichor.app.data.recommendation

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.outfit.WarmthVerdict
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingSupertype
import nl.petrichor.app.data.wardrobe.ClothingType
import nl.petrichor.app.data.wardrobe.Material
import org.jetbrains.kotlinx.multik.api.linalg.dot
import org.jetbrains.kotlinx.multik.api.linalg.solve
import org.jetbrains.kotlinx.multik.api.mk
import org.jetbrains.kotlinx.multik.api.ndarray
import org.jetbrains.kotlinx.multik.api.zeros
import org.jetbrains.kotlinx.multik.ndarray.data.get
import org.jetbrains.kotlinx.multik.ndarray.data.set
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
    HEURISTIC,
    ADDITIVE_LINEAR_V1,
    PRIOR_WEIGHTED_RIDGE,
    PRIOR_COLD_START,
}

/**
 * Pure common chronological (prequential) evaluation harness comparing [EvaluationPolicy.HEURISTIC],
 * [EvaluationPolicy.ADDITIVE_LINEAR_V1], and [EvaluationPolicy.PRIOR_WEIGHTED_RIDGE] (Option A)
 * on rating MAE/RMSE, thermal verdict accuracy, weather-reversal accuracy, and `< 16 ms` latency.
 */
@Suppress("TooManyFunctions") // cohesive prequential evaluation and latency benchmark suite
internal object EvaluationHarness {
    private const val LATENCY_CANDIDATE_COUNT = 120
    private const val BENCHMARK_TRAIN_RUNS = 20
    private const val BENCHMARK_RANK_RUNS = 20
    private const val VERDICT_THRESHOLD = 0.45

    private val entryOrder =
        compareBy<OutfitEntryWithPieces>(
            { it.entry.wornOnDate },
            { it.entry.surveyedAtEpochMs ?: Long.MAX_VALUE },
            { it.entry.createdAtEpochMs },
            { it.entry.id },
        )

    /** Compare the legacy generator and population-prior slate on identical inputs. */
    fun compareColdStart(input: RecommendationInput): ColdStartComparison {
        require(input.tempC != null && input.entries.isEmpty() && input.surveyedCount == 0 && input.modelState == null)
        val seededInput = input.copy(random = Random(42))
        val fallbackContext =
            RecommendationEngine.prepareContext(seededInput).copy(
                mode = RecommendationMode.FALLBACK,
                decodedModel = null,
            )
        return ColdStartComparison(
            fallback = CandidateGenerator.generate(fallbackContext),
            prior = RecommendationEngine.recommendOutfits(seededInput),
        )
    }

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

            val (modelRef, trainDuration) = fitPolicyTimed(policy, history, dataset.types, typeById)
            if (history.isNotEmpty()) trainLatenciesMs += durationMs(trainDuration)

            val mark = TimeSource.Monotonic.markNow()
            val pred =
                scoreCandidate(
                    policy = policy,
                    modelRef = modelRef,
                    dataset = dataset,
                    history = history,
                    pieces = current.pieces,
                    tempC = tempC,
                    isRainy = current.entry.isRainy,
                    date = current.entry.wornOnDate,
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
            sparseHistory = aggregate(records.filter { it.historyCount < RecommendationEngine.MODEL_MIN_SURVEYED }),
            richHistory = aggregate(records.filter { it.historyCount >= RecommendationEngine.MODEL_MIN_SURVEYED }),
            thermalAccuracy = thermalAccuracy,
            weatherReversalAccuracy = reversalAccuracy,
            trainLatencyP50Ms = percentile(trainLatenciesMs, 0.50),
            trainLatencyP95Ms = percentile(trainLatenciesMs, 0.95),
            rankingLatencyP50Ms = percentile(rankingLatenciesMs, 0.50),
            rankingLatencyP95Ms = percentile(rankingLatenciesMs, 0.95),
        )
    }

    /**
     * Benchmarks full prior-centred ridge training and 120-candidate scoring at maximum feature
     * dimension (`d = FeatureExtractor.MAX_TOTAL_FEATURES = 34`).
     */
    fun benchmarkMaxDimensionLatency(seed: Int = 7): LatencyBenchmarkReport {
        val rng = Random(seed)
        val dimension = FeatureExtractor.MAX_TOTAL_FEATURES
        val sampleCount = 60
        val featureRows = List(sampleCount) { DoubleArray(dimension) { idx -> if (idx == 0) 1.0 else rng.nextDouble(-1.5, 1.5) } }
        val ratingTargets = DoubleArray(sampleCount) { rng.nextDouble(1.0, 5.0) }
        val thermalTargets = DoubleArray(sampleCount) { listOf(-1.0, 0.0, 1.0)[rng.nextInt(3)] }
        val weights = DoubleArray(sampleCount) { 1.0 }
        val priorRating = DoubleArray(dimension).also { DefaultComfortPrior.prior.ratingWeights.copyInto(it) }
        val priorThermal = DoubleArray(dimension).also { DefaultComfortPrior.prior.thermalWeights.copyInto(it) }
        val lambda = ComfortModelTrainer.regularisationVector(dimension)

        var lastRating = priorRating
        var lastThermal = priorThermal
        // Warm up JIT before timing steady-state p50/p95 latency.
        repeat(2) {
            ComfortModelTrainer.solvePriorCentredRidge(featureRows, ratingTargets, weights, priorRating, lambda)
        }
        val trainMs = mutableListOf<Double>()
        repeat(BENCHMARK_TRAIN_RUNS) {
            val mark = TimeSource.Monotonic.markNow()
            lastRating = ComfortModelTrainer.solvePriorCentredRidge(featureRows, ratingTargets, weights, priorRating, lambda)
            lastThermal = ComfortModelTrainer.solvePriorCentredRidge(featureRows, thermalTargets, weights, priorThermal, lambda)
            trainMs += durationMs(mark.elapsedNow())
        }

        val model =
            DecodedModel(
                dataRevision = 1L,
                scaler = DefaultComfortPrior.scaler,
                ratingWeights = lastRating,
                thermalWeights = lastThermal,
                activePieceIds = (1L..FeatureExtractor.MAX_ACTIVE_PIECES.toLong()).toList(),
                observationCount = sampleCount,
            )
        val candidates = List(LATENCY_CANDIDATE_COUNT) { idx -> featureRows[idx % featureRows.size] }
        val rankingMs = mutableListOf<Double>()
        repeat(BENCHMARK_RANK_RUNS) {
            val mark = TimeSource.Monotonic.markNow()
            for (features in candidates) {
                val pred = ComfortModel.predict(model, features)
                check(pred.combinedScore.isFinite())
            }
            rankingMs += durationMs(mark.elapsedNow())
        }

        return LatencyBenchmarkReport(
            dimension = dimension,
            trainP50Ms = percentile(trainMs, 0.50),
            trainP95Ms = percentile(trainMs, 0.95),
            rankingP50Ms = percentile(rankingMs, 0.50),
            rankingP95Ms = percentile(rankingMs, 0.95),
        )
    }

    private fun fitPolicyTimed(
        policy: EvaluationPolicy,
        history: List<OutfitEntryWithPieces>,
        clothingTypes: List<ClothingType>,
        typeById: Map<Long, ClothingType>,
    ): Pair<Any?, Duration> {
        val mark = TimeSource.Monotonic.markNow()
        val fitted: Any? =
            when {
                policy == EvaluationPolicy.PRIOR_COLD_START -> {
                    PopulationPrior.defaultDecodedModel
                }

                history.isEmpty() -> {
                    null
                }

                policy == EvaluationPolicy.HEURISTIC -> {
                    null
                }

                policy == EvaluationPolicy.ADDITIVE_LINEAR_V1 -> {
                    LegacyAdditiveModel.fit(history, typeById)
                }

                else -> {
                    val snapshot =
                        TrainingSnapshot(
                            entries = history,
                            clothingTypes = clothingTypes,
                            dataRevision = history.size.toLong(),
                            trainedAtEpochMs = history.lastOrNull()?.entry?.surveyedAtEpochMs ?: 0L,
                        )
                    DecodedModel.decode(ComfortModelTrainer.train(snapshot))
                }
            }
        return fitted to mark.elapsedNow()
    }

    @Suppress("LongParameterList") // shared scoring helper across prequential step and reversal probe
    private fun scoreCandidate(
        policy: EvaluationPolicy,
        modelRef: Any?,
        dataset: SyntheticDataset,
        history: List<OutfitEntryWithPieces>,
        pieces: List<ClothingPiece>,
        tempC: Double,
        isRainy: Boolean,
        date: LocalDate,
        typeById: Map<Long, ClothingType>,
    ): StepPrediction =
        when (policy) {
            EvaluationPolicy.HEURISTIC -> {
                val input = heuristicInput(dataset, history, tempC, isRainy, date)
                val ideal = Scoring.idealWarmth(input, typeById)
                val candidate = OutfitCandidate(null, pieces, null, null, RecommendationSource.HEURISTIC)
                val score = Scoring.heuristicScore(candidate, ideal, typeById)
                val diff = outfitWarmth(pieces, typeById) - ideal
                StepPrediction(score = score, ratingEstimate = score, predictedVerdict = sensationToVerdict(diff))
            }

            EvaluationPolicy.ADDITIVE_LINEAR_V1 -> {
                val coeffs = modelRef as? DoubleArray
                val rating =
                    if (coeffs == null) {
                        ComfortModel.predict(DecodedModel.fromPrior(), tempC, isRainy, pieces, typeById).predictedRating
                    } else {
                        LegacyAdditiveModel.predict(coeffs, tempC, isRainy, pieces, typeById)
                    }
                val diff = outfitWarmth(pieces, typeById) - DefaultComfortPrior.idealWarmth(tempC, isRainy)
                StepPrediction(score = rating, ratingEstimate = rating, predictedVerdict = sensationToVerdict(diff))
            }

            EvaluationPolicy.PRIOR_WEIGHTED_RIDGE, EvaluationPolicy.PRIOR_COLD_START -> {
                val model = (modelRef as? DecodedModel) ?: DecodedModel.fromPrior()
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

    private fun heuristicInput(
        dataset: SyntheticDataset,
        history: List<OutfitEntryWithPieces>,
        tempC: Double,
        isRainy: Boolean,
        date: LocalDate,
    ) = RecommendationInput(
        date = date,
        today = date,
        tempC = tempC,
        isRainy = isRainy,
        wardrobePieces = dataset.wardrobe,
        clothingTypes = dataset.types,
        entries = history,
        surveyedCount = history.size,
        modelState = null,
    )

    private fun measureWeatherReversal(
        policy: EvaluationPolicy,
        history: List<OutfitEntryWithPieces>,
        dataset: SyntheticDataset,
        typeById: Map<Long, ClothingType>,
    ): Double {
        if (history.isEmpty()) return 0.0
        val (modelRef, _) = fitPolicyTimed(policy, history, dataset.types, typeById)
        val (winterOutfit, summerOutfit) = dataset.coldPairTest
        val probeDate = history.last().entry.wornOnDate
        val winterAt4 = scoreCandidate(policy, modelRef, dataset, history, winterOutfit, 4.0, false, probeDate, typeById).score
        val summerAt4 = scoreCandidate(policy, modelRef, dataset, history, summerOutfit, 4.0, false, probeDate, typeById).score
        val winterAt26 = scoreCandidate(policy, modelRef, dataset, history, winterOutfit, 26.0, false, probeDate, typeById).score
        val summerAt26 = scoreCandidate(policy, modelRef, dataset, history, summerOutfit, 26.0, false, probeDate, typeById).score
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

internal data class SyntheticDataset(
    val wardrobe: List<ClothingPiece>,
    val types: List<ClothingType>,
    val entries: List<OutfitEntryWithPieces>,
    val coldPairTest: Pair<List<ClothingPiece>, List<ClothingPiece>>,
)

internal object SyntheticPersonas {
    private val teeType = ClothingType(id = 10, name = "T-Shirts", supertype = ClothingSupertype.UPPER_BODY)
    private val shirtType = ClothingType(id = 11, name = "Shirts", supertype = ClothingSupertype.UPPER_BODY)
    private val sweaterType = ClothingType(id = 12, name = "Sweaters", supertype = ClothingSupertype.UPPER_BODY)
    private val jacketType = ClothingType(id = 13, name = "Jackets", supertype = ClothingSupertype.UPPER_BODY)
    private val jeansType = ClothingType(id = 14, name = "Jeans", supertype = ClothingSupertype.LOWER_BODY)
    private val pantsType = ClothingType(id = 15, name = "Pants", supertype = ClothingSupertype.LOWER_BODY)
    private val types = listOf(teeType, shirtType, sweaterType, jacketType, jeansType, pantsType)
    private val typeById = types.associateBy { it.id }
    private val baseDate = LocalDate(2026, 3, 1)

    fun generate(
        kind: PersonaKind,
        seed: Int = 42,
    ): SyntheticDataset {
        val rng = Random(seed)
        val linenTee = piece(1L, teeType.id, Material.LINEN)
        val cottonTee = piece(2L, teeType.id, Material.COTTON)
        val cottonShirt = piece(3L, shirtType.id, Material.COTTON)
        val woolSweater = piece(4L, sweaterType.id, Material.WOOL)
        val woolJacket = piece(5L, jacketType.id, Material.WOOL)
        val linenPants = piece(6L, pantsType.id, Material.LINEN)
        val jeans = piece(7L, jeansType.id, Material.COTTON)
        val woolPants = piece(8L, pantsType.id, Material.WOOL)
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

    private fun piece(
        id: Long,
        typeId: Long,
        material: Material,
    ) = ClothingPiece(
        id = id,
        name = "p$id",
        typeId = typeId,
        material = material,
        notes = null,
        imagePath = "",
        thumbnailPath = "",
    )
}

/**
 * Legacy 8-feature additive linear regression retained strictly inside test code to measure
 * ablation gains of the prior-centred weighted ridge model.
 */
private object LegacyAdditiveModel {
    private const val LAMBDA = 0.5
    private const val JITTER = 1e-8

    fun fit(
        history: List<OutfitEntryWithPieces>,
        typeById: Map<Long, ClothingType>,
    ): DoubleArray? {
        val samples =
            history.mapNotNull { item ->
                val temp = entryTemperature(item.entry) ?: return@mapNotNull null
                val score = item.entry.surveyFeelingScore?.toDouble() ?: return@mapNotNull null
                WarmthEncoding.featureVector(temp, item.entry.isRainy, item.pieces, typeById) to score
            }
        if (samples.isEmpty()) return null
        val n = samples.size
        val d = samples.first().first.size
        val xMatrix = mk.zeros<Double>(n, d)
        val yVec = DoubleArray(n)
        samples.forEachIndexed { row, (features, target) ->
            yVec[row] = target
            for (col in 0 until d) {
                xMatrix[row, col] = features[col]
            }
        }
        val xt = xMatrix.transpose()
        val normal = mk.linalg.dot(xt, xMatrix)
        normal[0, 0] = normal[0, 0] + JITTER
        for (i in 1 until d) {
            normal[i, i] = normal[i, i] + LAMBDA * n
        }
        val rhs = mk.linalg.dot(xt, mk.ndarray(yVec))
        val solved = mk.linalg.solve(normal, rhs)
        return DoubleArray(d) { i -> solved[i] }
    }

    fun predict(
        coefficients: DoubleArray,
        tempC: Double,
        isRainy: Boolean,
        pieces: List<ClothingPiece>,
        typeById: Map<Long, ClothingType>,
    ): Double {
        val features = WarmthEncoding.featureVector(tempC, isRainy, pieces, typeById)
        val raw = features.indices.sumOf { i -> coefficients[i] * features[i] }
        return raw.coerceIn(1.0, 5.0)
    }
}

internal data class ColdStartComparison(
    val fallback: List<OutfitCandidate>,
    val prior: List<OutfitCandidate>,
)

internal fun coldStartInput(
    tempC: Double,
    wardrobe: List<ClothingPiece> = emptyList(),
    types: List<ClothingType> = emptyList(),
    isRainy: Boolean = false,
) = RecommendationInput(
    date = SurveyHistoryFixtures.baseDate,
    today = SurveyHistoryFixtures.baseDate,
    tempC = tempC,
    isRainy = isRainy,
    wardrobePieces = wardrobe,
    clothingTypes = types,
    entries = emptyList(),
    surveyedCount = 0,
    modelState = null,
    nowEpochMs = 1L,
    random = Random(42),
)
