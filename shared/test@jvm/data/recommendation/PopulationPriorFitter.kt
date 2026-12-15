package nl.petrichor.app.data.recommendation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nl.petrichor.app.data.recommendation.model.ComfortPrior
import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.model.FeatureScaler
import nl.petrichor.app.data.recommendation.model.LinearAlgebra
import nl.petrichor.app.data.recommendation.model.PopulationPrior
import nl.petrichor.app.data.recommendation.model.RawOutfitSignals
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import nl.petrichor.app.data.wardrobe.BuiltInClothingTypes
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

@Serializable
internal data class CompactGarmentRecord(
    val type: String,
    val material: String,
    val warmthLevel: Int? = null,
    // Present in the compact JSON dataset; required because deserialisation uses ignoreUnknownKeys = false.
    @Suppress("unused")
    val waterResistance: String? = null,
)

@Serializable
internal data class CompactWalkRecord(
    val sampleId: Int,
    val comparisonId: String? = null,
    val comparisonKind: String = "single",
    val thermalSensitivity: String = "average",
    val tempC: Double,
    val isRainy: Boolean,
    val comfortScore: Int,
    val thermalSensation: String,
    val outfit: List<CompactGarmentRecord>,
)

internal data class FittedWalkSample(
    val sampleId: Int,
    val groupKey: String,
    val comparisonId: String?,
    val comparisonKind: String,
    val thermalSensitivity: String,
    val raw: RawOutfitSignals,
    val comfortScore: Int,
    val thermalSensation: String,
)

internal data class HoldoutEvaluation(
    val mae: Double,
    val rmse: Double,
    val logLoss: Double,
    val brier: Double,
    val accuracy: Double,
    val concordanceByKind: Map<String, Pair<Int, Int>>,
) {
    fun concordanceRate(kind: String): Double {
        val [hits, total] = concordanceByKind[kind] ?: return Double.NaN
        return if (total > 0) hits.toDouble() / total else Double.NaN
    }
}

internal data class PopulationPriorFitResult(
    val prior: ComfortPrior,
    val bestTau: Double,
    val bestThermalReg: Double,
    val bestRatingReg: Double,
    val trainSize: Int,
    val valSize: Int,
    val testSize: Int,
    val populationHoldout: HoldoutEvaluation,
    val handTunedHoldout: HoldoutEvaluation,
    val neutralHoldout: HoldoutEvaluation,
)

private class ThermalGridSelection(
    val tau: Double,
    val reg: Double,
    val weights: DoubleArray,
)

/**
 * Offline Kotlin JVM fitter for [PopulationPrior].
 *
 * Reads the stripped compact walk dataset from JVM test resources and extracts all features
 * through production [BuiltInClothingTypes], [WarmthEncoding], [FeatureExtractor], and
 * [LinearAlgebra], guaranteeing zero drift between offline fitting and on-device inference.
 */
@Suppress("TooManyFunctions") // cohesive dataset-split, grid-search, and holdout-evaluation pipeline
internal object PopulationPriorFitter {
    const val DATASET_RESOURCE = "/recommendation/population_prior_walks.json"
    const val SPLIT_SEED = 42
    private const val MIN_STD = 1e-3

    private val json = Json { ignoreUnknownKeys = false }

    private val builtInCatalogByName: Map<String, ClothingTypeWithSupertype> by lazy {
        TestClothingTypes.entries.associateBy { it.name }
    }

    private val builtInTypeById: Map<Long, ClothingTypeWithSupertype> by lazy {
        builtInCatalogByName.values.associateBy { it.id }
    }

    fun fitFromBundledDataset(): PopulationPriorFitResult {
        val stream =
            requireNotNull(PopulationPriorFitter::class.java.getResourceAsStream(DATASET_RESOURCE)) {
                "Bundled dataset resource not found at $DATASET_RESOURCE"
            }
        val records = stream.bufferedReader(Charsets.UTF_8).use { json.decodeFromString<List<CompactWalkRecord>>(it.readText()) }
        return fit(records)
    }

    fun fit(records: List<CompactWalkRecord>): PopulationPriorFitResult {
        val samples = records.map(::toSample)
        val [train, validation, test] = stratifiedGroupSplit(samples, seed = SPLIT_SEED)
        val scaler = fitScaler(train)
        val trainX = train.map { FeatureExtractor.buildCoreFeatures(it.raw, scaler) }

        val thermal = selectBestThermal(trainX, train, validation, scaler)
        val [bestRatingReg, bestRatingWeights] = selectBestRating(trainX, train, validation, scaler)
        val foldedThermal = OrdinalProbitMath.foldThermalBaseline(scaler, thermal.weights, thermal.tau)
        val prior = ComfortPrior(scaler, bestRatingWeights, foldedThermal)

        val populationHoldout = evaluatePopulationHoldout(test, scaler, bestRatingWeights, thermal)
        val handTunedHoldout = evaluateHandTunedHoldout(test)
        val neutralHoldout =
            evaluateHoldout(test) {
                Triple(3.0, doubleArrayOf(1.0 / 3.0, 1.0 / 3.0, 1.0 / 3.0), 1.0 / 3.0)
            }

        return PopulationPriorFitResult(
            prior = prior,
            bestTau = thermal.tau,
            bestThermalReg = thermal.reg,
            bestRatingReg = bestRatingReg,
            trainSize = train.size,
            valSize = validation.size,
            testSize = test.size,
            populationHoldout = populationHoldout,
            handTunedHoldout = handTunedHoldout,
            neutralHoldout = neutralHoldout,
        )
    }

    fun formatKotlinSnippet(prior: ComfortPrior): String {
        val s = prior.scaler
        val ratingLines = prior.ratingWeights.joinToString(",\n        ") { formatFloat(it) }
        val thermalLines = prior.thermalWeights.joinToString(",\n        ") { formatFloat(it) }
        return listOf(
            "// Generated by PopulationPriorFitter.kt",
            "private val scaler: FeatureScaler =",
            "    FeatureScaler(",
            "        tempCMean = ${formatFloat(s.tempCMean)},",
            "        tempCStd = ${formatFloat(s.tempCStd)},",
            "        warmthUpperMean = ${formatFloat(s.warmthUpperMean)},",
            "        warmthUpperStd = ${formatFloat(s.warmthUpperStd)},",
            "        warmthLowerMean = ${formatFloat(s.warmthLowerMean)},",
            "        warmthLowerStd = ${formatFloat(s.warmthLowerStd)},",
            "        warmthHeadMean = ${formatFloat(s.warmthHeadMean)},",
            "        warmthHeadStd = ${formatFloat(s.warmthHeadStd)},",
            "        warmthFeetMean = ${formatFloat(s.warmthFeetMean)},",
            "        warmthFeetStd = ${formatFloat(s.warmthFeetStd)},",
            "        warmthAccessoriesMean = ${formatFloat(s.warmthAccessoriesMean)},",
            "        warmthAccessoriesStd = ${formatFloat(s.warmthAccessoriesStd)},",
            "        layerCountUpperMean = ${formatFloat(s.layerCountUpperMean)},",
            "        layerCountUpperStd = ${formatFloat(s.layerCountUpperStd)},",
            "        totalWarmthMean = ${formatFloat(s.totalWarmthMean)},",
            "        totalWarmthStd = ${formatFloat(s.totalWarmthStd)},",
            "    )",
            "",
            "private val ratingWeights: DoubleArray =",
            "    doubleArrayOf(",
            "        $ratingLines,",
            "    )",
            "",
            "private val thermalWeights: DoubleArray =",
            "    doubleArrayOf(",
            "        $thermalLines,",
            "    )",
        ).joinToString("\n")
    }

    /** Formats a human-readable holdout benchmark table comparing fitted, hand-tuned, and neutral priors. */
    fun formatHoldoutReport(fit: PopulationPriorFitResult): String {
        val lines = mutableListOf<String>()
        lines +=
            "Split: train=${fit.trainSize}, val=${fit.valSize}, test=${fit.testSize} | " +
            "tau=${String.format(Locale.US, "%.2f", fit.bestTau)}, " +
            "thermalReg=${fit.bestThermalReg}, ratingReg=${fit.bestRatingReg}"
        val rows =
            listOf(
                "PopulationPrior" to fit.populationHoldout,
                "DefaultComfortPrior" to fit.handTunedHoldout,
                "Neutral fallback" to fit.neutralHoldout,
            )
        for ([label, eval] in rows) {
            lines +=
                String.format(
                    Locale.US,
                    "%-20s MAE=%.4f  RMSE=%.4f  LogLoss=%.4f  Brier=%.4f  Acc=%.1f%%",
                    label,
                    eval.mae,
                    eval.rmse,
                    eval.logLoss,
                    eval.brier,
                    eval.accuracy * 100.0,
                )
        }
        val kinds =
            fit.populationHoldout.concordanceByKind.keys
                .sorted()
        if (kinds.isNotEmpty()) {
            lines += "Counterfactual concordance (PopulationPrior | DefaultComfortPrior | Neutral):"
            for (kind in kinds) {
                val summary =
                    rows.joinToString(" | ") { [_, eval] ->
                        val [hits, total] = eval.concordanceByKind[kind] ?: (0 to 0)
                        val pct = if (total > 0) String.format(Locale.US, "%.1f%%", hits * 100.0 / total) else "n/a"
                        "$hits/$total ($pct)"
                    }
                lines += String.format(Locale.US, "  %-16s %s", kind, summary)
            }
        }
        return lines.joinToString("\n")
    }

    private fun formatFloat(value: Double): String = String.format(Locale.US, "%.6f", value)

    private fun selectBestThermal(
        trainX: List<DoubleArray>,
        train: List<FittedWalkSample>,
        validation: List<FittedWalkSample>,
        scaler: FeatureScaler,
    ): ThermalGridSelection {
        val tauGrid = List(20) { i -> (45 + 5 * i) / 100.0 }
        val regGrid = listOf(0.25, 0.5, 1.0, 2.0, 4.0, 8.0)
        var bestScore = Double.POSITIVE_INFINITY
        var best = ThermalGridSelection(tauGrid.first(), regGrid.first(), DoubleArray(FeatureExtractor.CORE_FEATURE_COUNT))
        for (tau in tauGrid) {
            for (reg in regGrid) {
                val weights = OrdinalProbitMath.fitThermalMap(trainX, train, tau, reg)
                val [logLoss, brier] = evaluateThermalVal(validation, scaler, weights, tau)
                val score = logLoss + 0.5 * brier
                if (score < bestScore) {
                    bestScore = score
                    best = ThermalGridSelection(tau, reg, weights)
                }
            }
        }
        return best
    }

    private fun selectBestRating(
        trainX: List<DoubleArray>,
        train: List<FittedWalkSample>,
        validation: List<FittedWalkSample>,
        scaler: FeatureScaler,
    ): Pair<Double, DoubleArray> {
        val regGrid = listOf(0.25, 0.5, 1.0, 2.0, 4.0, 8.0, 16.0)
        var bestRmse = Double.POSITIVE_INFINITY
        var bestReg = regGrid.first()
        var bestWeights = DoubleArray(FeatureExtractor.CORE_FEATURE_COUNT)
        for (reg in regGrid) {
            val weights = OrdinalProbitMath.fitRatingMap(trainX, train, reg)
            val rmse = evaluateRatingRmse(validation, scaler, weights)
            if (rmse < bestRmse) {
                bestRmse = rmse
                bestReg = reg
                bestWeights = weights
            }
        }
        return bestReg to bestWeights
    }

    private fun evaluatePopulationHoldout(
        test: List<FittedWalkSample>,
        scaler: FeatureScaler,
        ratingWeights: DoubleArray,
        thermal: ThermalGridSelection,
    ): HoldoutEvaluation =
        evaluateHoldout(test) { raw ->
            val x = FeatureExtractor.buildCoreFeatures(raw, scaler)
            val rating = LinearAlgebra.dot(x, ratingWeights).coerceIn(1.0, 5.0)
            val mu = OrdinalProbitMath.thermalPriorSensation(raw) + LinearAlgebra.dot(x, thermal.weights)
            val sensation = mu * OrdinalProbitMath.COMFORT_VERDICT_BOUNDARY / thermal.tau
            val ratio = sensation / OrdinalProbitMath.COMFORT_THERMAL_SIGMA
            val comfort = exp(-0.5 * ratio * ratio)
            Triple(rating, OrdinalProbitMath.thermalProbabilities(mu, thermal.tau), comfort)
        }

    private fun evaluateHandTunedHoldout(test: List<FittedWalkSample>): HoldoutEvaluation {
        val defaultPrior = DefaultComfortPrior.prior
        return evaluateHoldout(test) { raw ->
            val x = FeatureExtractor.buildCoreFeatures(raw, defaultPrior.scaler)
            val rating = LinearAlgebra.dot(x, defaultPrior.ratingWeights).coerceIn(1.0, 5.0)
            val sensation = LinearAlgebra.dot(x, defaultPrior.thermalWeights)
            val ratio = sensation / OrdinalProbitMath.COMFORT_THERMAL_SIGMA
            val comfort = exp(-0.5 * ratio * ratio)
            Triple(rating, OrdinalProbitMath.thermalProbabilities(sensation, OrdinalProbitMath.COMFORT_VERDICT_BOUNDARY), comfort)
        }
    }

    private fun toSample(record: CompactWalkRecord): FittedWalkSample {
        val pieces =
            record.outfit.mapIndexed { idx, item ->
                val type =
                    requireNotNull(builtInCatalogByName[item.type]) {
                        "Unknown clothing type '${item.type}' in sample ${record.sampleId}"
                    }
                val material = Material.entries.firstOrNull { it.name == item.material } ?: Material.UNKNOWN
                ClothingPiece(
                    id = (record.sampleId * 100L) + idx,
                    name = item.type,
                    typeId = type.id,
                    material = material,
                    notes = null,
                    imagePath = "",
                    thumbnailPath = "",
                    warmthLevel = item.warmthLevel,
                )
            }
        val raw = FeatureExtractor.extractRaw(record.tempC, record.isRainy, pieces, builtInTypeById)
        val cid = record.comparisonId?.trim()?.takeIf { it.isNotEmpty() }
        val groupKey = if (cid != null) "comp_$cid" else "single_${record.sampleId}"
        return FittedWalkSample(
            sampleId = record.sampleId,
            groupKey = groupKey,
            comparisonId = cid,
            comparisonKind = record.comparisonKind.trim().ifEmpty { "single" },
            thermalSensitivity = record.thermalSensitivity.trim().ifEmpty { "average" },
            raw = raw,
            comfortScore = record.comfortScore,
            thermalSensation = record.thermalSensation,
        )
    }

    private fun tempBand(tempC: Double): String =
        when {
            tempC < 5.0 -> "cold"
            tempC < 15.0 -> "cool"
            tempC < 24.0 -> "mild"
            else -> "warm"
        }

    private fun stratifiedGroupSplit(
        samples: List<FittedWalkSample>,
        seed: Int = SPLIT_SEED,
    ): Triple<List<FittedWalkSample>, List<FittedWalkSample>, List<FittedWalkSample>> {
        val groups = samples.groupBy { it.groupKey }
        val strata = LinkedHashMap<Triple<String, String, String>, MutableList<String>>()
        for (gkey in groups.keys.sorted()) {
            val rep = groups.getValue(gkey).first()
            val stratum = Triple(rep.comparisonKind, rep.thermalSensitivity, tempBand(rep.raw.tempC))
            strata.getOrPut(stratum) { mutableListOf() }.add(gkey)
        }

        val rng = Random(seed)
        val trainKeys = HashSet<String>()
        val valKeys = HashSet<String>()
        val testKeys = HashSet<String>()
        var valDeficit = 0.0
        var testDeficit = 0.0

        val sortedStrata =
            strata.keys.sortedWith(
                compareBy<Triple<String, String, String>> { it.first }
                    .thenBy { it.second }
                    .thenBy { it.third },
            )
        for (stratum in sortedStrata) {
            val keys = strata.getValue(stratum).toMutableList()
            keys.shuffle(rng)
            val n = keys.size
            val exactVal = 0.15 * n + valDeficit
            val nVal = exactVal.roundToInt().coerceIn(0, n)
            valDeficit = exactVal - nVal

            val remaining = n - nVal
            val exactTest = 0.15 * n + testDeficit
            val nTest = exactTest.roundToInt().coerceIn(0, remaining)
            testDeficit = exactTest - nTest

            valKeys.addAll(keys.subList(0, nVal))
            testKeys.addAll(keys.subList(nVal, nVal + nTest))
            trainKeys.addAll(keys.subList(nVal + nTest, n))
        }

        return Triple(
            samples.filter { it.groupKey in trainKeys },
            samples.filter { it.groupKey in valKeys },
            samples.filter { it.groupKey in testKeys },
        )
    }

    private fun meanAndStd(values: List<Double>): Pair<Double, Double> =
        when {
            values.isEmpty() -> {
                0.0 to 1.0
            }

            values.size == 1 -> {
                values.first() to 1.0
            }

            else -> {
                val mean = values.sum() / values.size
                val variance = values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)
                val std = sqrt(variance)
                mean to (if (std.isFinite() && std >= MIN_STD) std else 1.0)
            }
        }

    private fun fitScaler(samples: List<FittedWalkSample>): FeatureScaler {
        val [tM, tS] = meanAndStd(samples.map { it.raw.tempC })
        val [uM, uS] = meanAndStd(samples.map { it.raw.warmthUpper })
        val [lM, lS] = meanAndStd(samples.map { it.raw.warmthLower })
        val [hM, hS] = meanAndStd(samples.map { it.raw.warmthHead })
        val [fM, fS] = meanAndStd(samples.map { it.raw.warmthFeet })
        val [aM, aS] = meanAndStd(samples.map { it.raw.warmthAccessories })
        val [lyM, lyS] = meanAndStd(samples.map { it.raw.layerCountUpper })
        val [totM, totS] = meanAndStd(samples.map { it.raw.totalWarmth })
        return FeatureScaler(
            tempCMean = tM,
            tempCStd = tS,
            warmthUpperMean = uM,
            warmthUpperStd = uS,
            warmthLowerMean = lM,
            warmthLowerStd = lS,
            warmthHeadMean = hM,
            warmthHeadStd = hS,
            warmthFeetMean = fM,
            warmthFeetStd = fS,
            warmthAccessoriesMean = aM,
            warmthAccessoriesStd = aS,
            layerCountUpperMean = lyM,
            layerCountUpperStd = lyS,
            totalWarmthMean = totM,
            totalWarmthStd = totS,
        )
    }

    private fun evaluateThermalVal(
        samples: List<FittedWalkSample>,
        scaler: FeatureScaler,
        thermalWeights: DoubleArray,
        tau: Double,
    ): Pair<Double, Double> {
        var logLoss = 0.0
        var brier = 0.0
        for (s in samples) {
            val x = FeatureExtractor.buildCoreFeatures(s.raw, scaler)
            val mu = OrdinalProbitMath.thermalPriorSensation(s.raw) + LinearAlgebra.dot(x, thermalWeights)
            val probs = OrdinalProbitMath.thermalProbabilities(mu, tau)
            val actual = OrdinalProbitMath.verdictIndex(s.thermalSensation)
            logLoss -= ln(max(probs[actual], 1e-15))
            for (i in 0..2) {
                val target = if (i == actual) 1.0 else 0.0
                brier += (probs[i] - target) * (probs[i] - target)
            }
        }
        return (logLoss / samples.size) to (brier / samples.size)
    }

    private fun evaluateRatingRmse(
        samples: List<FittedWalkSample>,
        scaler: FeatureScaler,
        ratingWeights: DoubleArray,
    ): Double {
        var sqErr = 0.0
        for (s in samples) {
            val x = FeatureExtractor.buildCoreFeatures(s.raw, scaler)
            val pred = LinearAlgebra.dot(x, ratingWeights).coerceIn(1.0, 5.0)
            val err = pred - s.comfortScore.toDouble()
            sqErr += err * err
        }
        return sqrt(sqErr / samples.size)
    }

    private fun evaluateHoldout(
        samples: List<FittedWalkSample>,
        predict: (RawOutfitSignals) -> Triple<Double, DoubleArray, Double>,
    ): HoldoutEvaluation {
        var absErr = 0.0
        var sqErr = 0.0
        var logLoss = 0.0
        var brier = 0.0
        var correct = 0
        val scores = HashMap<Int, Double>(samples.size)
        for (s in samples) {
            val [rating, probs, comfort] = predict(s.raw)
            val actual = OrdinalProbitMath.verdictIndex(s.thermalSensation)
            val err = rating - s.comfortScore.toDouble()
            absErr += abs(err)
            sqErr += err * err
            logLoss -= ln(max(probs[actual], 1e-15))
            for (i in 0..2) {
                val target = if (i == actual) 1.0 else 0.0
                brier += (probs[i] - target) * (probs[i] - target)
            }
            if (probs.indices.maxBy { probs[it] } == actual) correct++
            scores[s.sampleId] = 0.45 * comfort + 0.55 * (rating - 1.0) / 4.0
        }

        val kinds = samples.mapNotNull { it.comparisonKind.takeIf { k -> k != "single" } }.distinct().sorted()
        val concordance = kinds.associateWith { kind -> evaluateCounterfactualKind(samples, scores, kind) }
        val n = samples.size.toDouble()
        return HoldoutEvaluation(
            mae = absErr / n,
            rmse = sqrt(sqErr / n),
            logLoss = logLoss / n,
            brier = brier / n,
            accuracy = correct / n,
            concordanceByKind = concordance,
        )
    }

    private fun evaluateCounterfactualKind(
        samples: List<FittedWalkSample>,
        scores: Map<Int, Double>,
        kind: String,
    ): Pair<Int, Int> {
        val byCid = samples.filter { it.comparisonId != null && it.comparisonKind == kind }.groupBy { it.comparisonId }
        val distinctPairs = byCid.values.filter { pair -> pair.size == 2 && pair[0].comfortScore != pair[1].comfortScore }
        val hits =
            distinctPairs.count { [a, b] ->
                val ratingDiff = a.comfortScore - b.comfortScore
                val scoreDiff = scores.getValue(a.sampleId) - scores.getValue(b.sampleId)
                (ratingDiff > 0 && scoreDiff > 0.0) || (ratingDiff < 0 && scoreDiff < 0.0)
            }
        return hits to distinctPairs.size
    }
}
