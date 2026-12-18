# Plan: Piece-Aware Warmth in the Recommendation Engine

## Problem Summary

`ComfortModel.fit` (`shared/src/data/recommendation/ComfortModel.kt`) already fits hierarchical thermal residuals (`thermalWeights`) for clothing types, materials, and individual pieces. However, production scoring discards those weights:

- `Scoring.modelIdealWarmth` (`shared/src/data/recommendation/Scoring.kt`) slices only the first 12 core weights (`CORE_FEATURE_COUNT`) to compute a single outfit-wide `idealWarmth`.
- `Scoring.scoreUpper` and `Scoring.scoreLower` compare static `WarmthEncoding.zoneWarmth` sums against heuristic upper/lower targets.
- `ComfortModel.predict` is only called in tests, never in production.
- `FeatureExtractor.buildFeatures` (`shared/src/data/recommendation/FeatureExtractor.kt`) encodes type and material indicators as binary `0/1` presence rather than counts, which blurs attribution across layered outfits.

As a result, the engine cannot learn that a specific garment runs noticeably warmer or cooler than its static `WarmthEncoding` estimate—even though the regression already fits that signal.

---

## Goal

Preserve the engine's **region-independent scoring** (so a warm coat can never mask shorts in cold weather) while making **every stage of recommendation piece-aware**: candidate pruning, laundry replacement, and upper/lower region scoring should all use each garment's regression-calibrated effective warmth.

---

## Proposed Changes

### 0. Reorganise `shared/src/data/recommendation/` into Subpackages
Split the 17 files in `shared/src/data/recommendation/` into cohesive subpackages mirroring the pipeline stages (keeping `internal` visibility within the module):
- **`recommendation/`** (public API & orchestration): `RecommendationEngine.kt`, `DayWeather.kt`
- **`recommendation/model/`** (regression, priors, features & warmth): `ComfortModel.kt`, `ComfortPrior.kt`, `PopulationPrior.kt`, `FeatureExtractor.kt`, `LinearAlgebra.kt`, `WarmthEncoding.kt`
- **`recommendation/candidates/`** (eligibility, habits, default backfill & builders): `GarmentEligibility.kt`, `HabitHistory.kt`, `DefaultGarmentTemplates.kt`, `DefaultWardrobeCatalogue.kt`, `LoggedCandidateBuilder.kt`, `ConstructedCandidateBuilder.kt`
- **`recommendation/scoring/`** (region scoring, temperature distance & slate selection): `Scoring.kt`, `SlateSelector.kt`, `TemperatureDistance.kt`

Update imports in `shared/src` (including `ui/recommendation/`), `shared/test/data/recommendation/`, and `shared/test@jvm/data/recommendation/`.

### 1. Refine Core Zone Features & Piece Attribution in `FeatureExtractor.kt`
- **Split `headFeet_std` into separate zone features** (removing the hardcoded `FOOTWEAR_WARMTH_WEIGHT = 0.20`):
  - Replace `warmthHeadAndFeet` in `RawOutfitSignals` and `FeatureScaler` with three separate signals: `warmthHead`, `warmthFeet`, and `warmthAccessories`.
  - Update the core linear features from `upper_std`, `lower_std`, `headFeet_std`, `layers_std` to `upper_std`, `lower_std`, `head_std`, `feet_std`, `accessories_std`, `layers_std` (`LINEAR_FEATURE_END_INDEX`: `6 → 8`, `CORE_FEATURE_COUNT`: `12 → 14` with `temp_std * head_std`, or `15` if `temp_std * accessories_std` is also included—to be verified against holdout metrics in `PopulationPriorSyncTest.kt`).
  - Do **not** add pairwise zone or clothing-type combinations, keeping dimensionality compact for small personal histories.
  - Update `Scoring.modelIdealWarmth` to pass `warmthHeadMean`, `warmthFeetMean`, and `warmthAccessoriesMean`.
- **Refit `PopulationPrior.kt` on the dataset:**
  - Update `PopulationPriorFitter.kt`, `PopulationPriorSyncTest.kt`, and `DefaultComfortPrior.kt` for the expanded `FeatureScaler` and core weight vector length.
  - Run `PopulationPriorSyncTest` to regenerate `PopulationPrior.kt` from `shared/testResources@jvm/recommendation/population_prior_walks.json` and confirm all holdout gates still pass.
- **Fix type & material indicator attribution:**
  - Change type and material indicator population in `FeatureExtractor.buildFeatures` from binary `full[it] = 1.0` to **piece counts** (`full[it] += 1.0`), so layered outfits attribute thermal residual across each piece instead of collapsing to `1.0`.
  - Per-piece indicators remain `1.0` per piece (distinct piece IDs per outfit).
  - Raise `MAX_ACTIVE_PIECES` from `24` to `64` so realistic wardrobes track individual pieces without silently dropping garments outside the top 24, while keeping the Cholesky solve fast (`d <= 105`).

### 2. Expose Learned Effective Warmth on `FittedComfortModel` (`ComfortModel.kt`)
- Add `pieceThermalResidual(piece: ClothingPiece): Double` (mirroring `pieceAffinity`), summing `thermalWeights[type] + thermalWeights[material] + thermalWeights[piece]` for active slots (zero for unseen/virtual pieces).
- Add `effectiveWarmth(piece: ClothingPiece, type: ClothingTypeWithSupertype?): Double`:
  - Returns `0.0` if `type == null || type.warmth <= 0.0` (non-thermal items like sunglasses or belts never gain synthetic warmth).
  - Starts from the static prior `base = WarmthEncoding.warmth(piece, type)`.
  - Converts `pieceThermalResidual(piece)` from thermal-sensation units (`-1..+1`) to warmth units by dividing by the model's zone warmth sensitivity:
    - For `UPPER` (and `FULL_BODY`): `max(MIN_WARMTH_SLOPE, thermalWeights[UPPER_INDEX] / scaler.warmthUpperStd)`.
    - For `LOWER`: `max(MIN_WARMTH_SLOPE, thermalWeights[LOWER_INDEX] / scaler.warmthLowerStd)`.
    - Fallback to the upper slope (or `PopulationPrior` slope) for extremities/accessories.
  - Clamps the adjusted warmth to a relative range around `type.warmth`: `[0.35 * type.warmth, 1.85 * type.warmth]` (with a small positive floor such as `0.05`) so noisy surveys cannot invert a garment's thermal class while scaling naturally across light and heavy types.
- Keep the existing `35%` lower-body heuristic in `RegionTargets.forModel` unchanged for now.
- Keep zero-observation behaviour identical to today: at zero surveys `activeTypeIds`, `activeMaterials`, and `activePieceIds` are empty, so `effectiveWarmth` equals `WarmthEncoding.warmth` exactly.

### 3. Wire Effective Warmth into `WarmthEncoding.kt` & `Scoring.kt`
- Overload or extend `WarmthEncoding.zoneWarmth` to accept an optional `FittedComfortModel? = null` (or a `(ClothingPiece, ClothingTypeWithSupertype?) -> Double` warmth provider) so:
  - Feature extraction during `ComfortModel.fit` continues to use **static** `WarmthEncoding.warmth` (avoiding circular feedback into training features).
  - `Scoring.scoreUpper` and `Scoring.scoreLower` compute zone warmth using `context.model.effectiveWarmth(piece, type)`.
  - Full-body garments still split their effective warmth 50/50 across upper and lower halves.

### 4. Wire Effective Warmth into Pruning & Laundry Replacement
- Update `GarmentEligibility.targetRankKey` (`GarmentEligibility.kt`) to rank pieces by `abs(model.effectiveWarmth(piece, type) - targetWarmth)` instead of static `WarmthEncoding.warmth`.
  - Automatically updates base/mid/outer/lower/full-body pruning in `ConstructedCandidateBuilder.kt`.
- Update `LoggedCandidateBuilder.bestScoredReplacement` (`LoggedCandidateBuilder.kt`) to match the dirty piece's `context.model.effectiveWarmth(piece, pieceType)` when picking top-K clean replacements.
- Update `ConstructedCandidateBuilder.selectFootwear` to use `effectiveWarmth` when ordering warm vs light footwear.

### 5. Tune Regularisation Balance in `ComfortModel.kt`
- Re-evaluate `LAMBDA_CONTENT` (currently `10.0`) and `LAMBDA_GARMENT` (currently `12.0`) against `LAMBDA_INTERCEPT` (`1.0`) and `LAMBDA_LINEAR` (`6.0`):
  - Because garment/content lambdas are currently much larger than the intercept/linear lambdas, piece-specific anomalies are heavily absorbed into the user's global `idealWarmth` instead of the piece residual.
  - Benchmark lower values (e.g. `LAMBDA_CONTENT = 6.0`, `LAMBDA_GARMENT = 6.0`–`8.0`) using `EvaluationHarness.kt` to ensure faster per-piece adaptation without regressing cold-start or noisy-persona accuracy.

### 6. Remove Unused `ComfortModel.predict` from Production Code
- `ComfortModel.predict`, `ComfortPrediction`, and `thermalComfortFromSensation` are not called anywhere in `shared/src`—only in `shared/test/data/recommendation/`.
- Remove them (and any constants only used by them, such as `ALPHA_THERMAL_WEIGHT` and `THERMAL_SIGMA`) from `ComfortModel.kt` and `FeatureExtractor.extractForModel` if unused.
- Either move a minimal `predict` helper into `shared/test/data/recommendation/` for the regression-level tests (`EvaluationHarness`, `ComfortModelTest`, `PopulationPriorColdStartTest`) or update those assertions to exercise `FittedComfortModel.effectiveWarmth`, `Scoring`, and `RecommendationEngine` directly.

---

## Verification Plan

1. **Unit tests in `GarmentResidualsTest.kt`:**
   - Assert `model.effectiveWarmth(warmParka, jacketType) > model.effectiveWarmth(lightShell, jacketType)` for two same-type, same-material jackets with divergent thermal verdicts.
   - Assert CBF transfer: a brand-new unseen garment of a type/material logged as `TOO_WARM` inherits a higher `effectiveWarmth` than one logged as `TOO_COLD`.
   - Assert non-thermal accessories remain `0.0` and extreme verdicts stay within physical clamping bounds.
   - Assert count-based encoding: two cotton layers produce `2.0` in the cotton material slot instead of `1.0`.
2. **End-to-end engine tests in `RecommendationEngineTest.kt`:**
   - Given two identical-spec jackets where Jacket A is repeatedly logged `TOO_WARM` at 10 °C and Jacket B `TOO_COLD` at 10 °C, verify `RecommendationEngine.recommendOutfits(...)` recommends Jacket A at colder temperatures (e.g. 2 °C) and Jacket B at milder temperatures (e.g. 14 °C).
   - Verify unrelated outfits (e.g. a sweater + jeans) do not have their target warmth distorted when only one jacket is anomalous.
   - Verify region independence still holds (e.g. a very warm parka never causes shorts to be recommended in winter).
3. **Regression & persona benchmarks:**
   - Run the full recommendation test suite (`ComfortModelTest`, `GarmentResidualsTest`, `RecommendationEngineTest`, `PopulationPriorColdStartTest`, `PopulationPriorSyncTest`, `CandidateGeneratorTest`, `SlateSelectorTest`) and compare `EvaluationHarness.kt` metrics before and after.

---

## Confirmed Decisions

1. **Clamping bounds for `effectiveWarmth`:** Relative range around `type.warmth` (`[0.35 * type.warmth, 1.85 * type.warmth]`, floored at `0.05`).
2. **Upper/lower target split (`RegionTargets.forModel`):** Keep the current `35%` lower heuristic for now.
3. **`ComfortModel.predict()`:** Remove from production `shared/src` (move a small helper to `shared/test` only where regression-only tests still need it).
4. **Core zone features:** Split `headFeet_std` into separate `head_std`, `feet_std`, and `accessories_std` features and refit `PopulationPrior.kt` via `PopulationPriorFitter.kt`; do not add pairwise zone/type combinations.
5. **Package structure & piece cap:** Reorganise `shared/src/data/recommendation/` into `model/`, `candidates/`, and `scoring/` subpackages (keeping `RecommendationEngine.kt` and `DayWeather.kt` at the root), and raise `MAX_ACTIVE_PIECES` from `24` to `64`.
