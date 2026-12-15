package nl.petrichor.app.data.recommendation

import nl.petrichor.app.data.recommendation.model.ComfortPrior
import nl.petrichor.app.data.recommendation.model.FeatureExtractor
import nl.petrichor.app.data.recommendation.model.PopulationPrior
import nl.petrichor.app.data.recommendation.model.WarmthEncoding
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Drift-guard and holdout benchmark test for [PopulationPrior].
 *
 * Re-fits the population prior in pure Kotlin directly against production [nl.petrichor.app.data.wardrobe.BuiltInClothingTypes],
 * [WarmthEncoding], and [FeatureExtractor], verifies that holdout metrics strictly beat both the
 * hand-tuned [DefaultComfortPrior] and neutral fallback (and that `lower_std` thermal weight is
 * positive), and verifies that [PopulationPrior.prior] matches the fitted constants within [TOLERANCE].
 */
class PopulationPriorSyncTest {
    private companion object {
        const val TOLERANCE = 1e-5
        const val LOWER_STD_INDEX = 4
        const val TEMP_SQUARED_INDEX = 12
        const val TEMP_HEAD_INDEX = 13
        const val TEMP_ACCESSORIES_INDEX = 14
    }

    @Test
    fun `population prior matches Kotlin fitter and passes holdout gates`() {
        val fit = PopulationPriorFitter.fitFromBundledDataset()
        val fitted = fit.prior
        val committed = PopulationPrior.prior

        assertTrue(
            fitted.thermalWeights[LOWER_STD_INDEX] > 0.0,
            "Expected positive thermal weight for lower_std after FULL_BODY split, got ${fitted.thermalWeights[LOWER_STD_INDEX]}",
        )
        assertTrue(
            fitted.ratingWeights[TEMP_SQUARED_INDEX] < 0.0,
            "Expected negative rating weight for temp_std^2, got ${fitted.ratingWeights[TEMP_SQUARED_INDEX]}",
        )
        assertTrue(
            fitted.ratingWeights[TEMP_HEAD_INDEX] < 0.0,
            "Expected negative rating weight for temp_std * head_std, got ${fitted.ratingWeights[TEMP_HEAD_INDEX]}",
        )
        assertTrue(
            fitted.ratingWeights[TEMP_ACCESSORIES_INDEX] < 0.0,
            "Expected negative rating weight for temp_std * accessories_std, got ${fitted.ratingWeights[TEMP_ACCESSORIES_INDEX]}",
        )

        val pop = fit.populationHoldout
        for ((label, baseline) in listOf("DefaultComfortPrior" to fit.handTunedHoldout, "neutral fallback" to fit.neutralHoldout)) {
            assertTrue(pop.mae < baseline.mae, "MAE (${pop.mae}) did not beat $label (${baseline.mae})")
            assertTrue(pop.logLoss < baseline.logLoss, "LogLoss (${pop.logLoss}) did not beat $label (${baseline.logLoss})")
            assertTrue(pop.brier < baseline.brier, "Brier (${pop.brier}) did not beat $label (${baseline.brier})")
        }
        val oneLayerRate = pop.concordanceRate("one_layer")
        val handTunedOneLayer = fit.handTunedHoldout.concordanceRate("one_layer")
        assertTrue(
            oneLayerRate > fit.neutralHoldout.concordanceRate("one_layer") && oneLayerRate >= handTunedOneLayer,
            "one_layer concordance ($oneLayerRate) did not beat neutral and match/beat hand-tuned ($handTunedOneLayer)",
        )

        val report = PopulationPriorFitter.formatHoldoutReport(fit)

        val mismatches = diffPriors(committed, fitted)
        if (mismatches.isNotEmpty()) {
            val summary = mismatches.joinToString("; ")
            val snippet = PopulationPriorFitter.formatKotlinSnippet(fitted)
            error(
                """
                PopulationPrior.kt is out of sync with PopulationPriorFitter (${mismatches.size} mismatch(es): $summary).
                $report

                Paste into PopulationPrior.kt:
                $snippet
                """.trimIndent(),
            )
        }
    }

    private fun diffPriors(
        committed: ComfortPrior,
        fitted: ComfortPrior,
    ): List<String> {
        val diffs = mutableListOf<String>()

        fun check(
            name: String,
            actual: Double,
            expected: Double,
        ) {
            if (abs(actual - expected) > TOLERANCE) {
                diffs += "$name: committed=$actual vs fitted=$expected"
            }
        }
        val cs = committed.scaler
        val fs = fitted.scaler
        check("tempCMean", cs.tempCMean, fs.tempCMean)
        check("tempCStd", cs.tempCStd, fs.tempCStd)
        check("warmthUpperMean", cs.warmthUpperMean, fs.warmthUpperMean)
        check("warmthUpperStd", cs.warmthUpperStd, fs.warmthUpperStd)
        check("warmthLowerMean", cs.warmthLowerMean, fs.warmthLowerMean)
        check("warmthLowerStd", cs.warmthLowerStd, fs.warmthLowerStd)
        check("warmthHeadMean", cs.warmthHeadMean, fs.warmthHeadMean)
        check("warmthHeadStd", cs.warmthHeadStd, fs.warmthHeadStd)
        check("warmthFeetMean", cs.warmthFeetMean, fs.warmthFeetMean)
        check("warmthFeetStd", cs.warmthFeetStd, fs.warmthFeetStd)
        check("warmthAccessoriesMean", cs.warmthAccessoriesMean, fs.warmthAccessoriesMean)
        check("warmthAccessoriesStd", cs.warmthAccessoriesStd, fs.warmthAccessoriesStd)
        check("layerCountUpperMean", cs.layerCountUpperMean, fs.layerCountUpperMean)
        check("layerCountUpperStd", cs.layerCountUpperStd, fs.layerCountUpperStd)
        check("totalWarmthMean", cs.totalWarmthMean, fs.totalWarmthMean)
        check("totalWarmthStd", cs.totalWarmthStd, fs.totalWarmthStd)
        for (i in fitted.ratingWeights.indices) {
            check("ratingWeights[$i]", committed.ratingWeights[i], fitted.ratingWeights[i])
        }
        for (i in fitted.thermalWeights.indices) {
            check("thermalWeights[$i]", committed.thermalWeights[i], fitted.thermalWeights[i])
        }
        return diffs
    }
}
