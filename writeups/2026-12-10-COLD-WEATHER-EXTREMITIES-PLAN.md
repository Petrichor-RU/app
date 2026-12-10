# Cold-Weather Extremity Recommendations Improvement Plan

Date: 10 December 2026  
Status: **Design agreed — ready for implementation**  
Database migration: **None required** (on-the-fly comfort model; `clothing_types` offer bounds remain untouched)

---

## 1. Problem, Root Cause, and Agreed Decisions

### Problem

On dry cold days, default cold-start recommendations currently omit winter extremities (`Gloves`, `Scarf`, `Beanie`) at `2 °C`, `0 °C`, and `-2 °C`, only adding a `Scarf` at `-4 °C` and `Gloves` around `-5 °C` to `-6 °C` (while oddly flickering `Gloves` into Slot 3 at `+6 °C`).

### Root Cause & Empirical Findings

In `shared/src/data/recommendation/FeatureExtractor.kt`, `headFeet_std` (feature 5: `HEAD + 0.20 * FEET + warm ACCESSORIES`) has no temperature interaction term (unlike `temp_std * total_std`, which uses `UPPER + LOWER` only). Because `shared/testResources@jvm/recommendation/population_prior_walks.json` strongly rewards extremities below `10 °C` and penalises them above `10 °C`, the linear-only `headFeet_std` rating weight cancels out to `-0.073` in `PopulationPrior.kt`. Once `Coat + Sweater/Hoodie + Jeans` reaches `thermalSensation ≈ 0` down to `-2 °C` dry, the model strips off headwear and accessories and only brings them back as overflow warmth once torso layers saturate.

Fitting candidate feature sets directly against `population_prior_walks.json` revealed an additional omitted-variable effect: **adding `temp_std * headFeet_std` without `temp_std^2` does not work**. Because the existing 10-feature vector omits `temp_std^2`, the rating model cannot capture the inverted-U comfort curve across temperature extremes (lower average comfort in both freezing cold and hot weather). Without `temp_std^2`, `temp_std * headFeet_std` gets hijacked as a surrogate for `-temp_std^2` with the **wrong sign** (`+0.063`), which slightly worsens holdout metrics, still drops accessories at `-2 °C` to `+2 °C` dry, and adds a `Cap` at `+24–28 °C`.

Including **`temp_std^2`** alongside **`temp_std * headFeet_std`** (12 core features) completes the quadratic comfort surface and flips the behaviour cleanly:

| Core feature set | Core dim | Holdout MAE | Holdout RMSE | Holdout LogLoss | Holdout Brier | Dry empty-wardrobe Slot 1 (`-10 °C` to `+28 °C`) |
| --- | --: | --: | --: | --: | --: | --- |
| Current baseline | 10 | 0.8389 | 1.0037 | 0.5819 | 0.3382 | Omits extremities at `-2 °C` to `+2 °C`; flickers `Gloves` in Slot 3 at `+6 °C` |
| `+ temp_std * headFeet_std` only | 11 | 0.8405 | 1.0058 | 0.5854 | 0.3407 | Wrong interaction sign (`+0.063`); still omits extremities at `-2 °C` to `+2 °C`; adds `Cap` at `+24–28 °C` |
| **`+ temp_std^2`, `+ temp_std * headFeet_std`** | **12** | **0.6878** | **0.8448** | **0.5787** | **0.3366** | `Beanie + Gloves + Scarf` from `-10 °C` to `+6 °C`; tapers at `+7 °C` (`Beanie`); bare Slot 1 from `+8 °C`; completely bare across all 3 slots from `+12 °C+` |
| `+ temp_std^2`, `+ temp_std * headFeet_std`, `+ headFeet_std^2` | 13 | 0.6865 | 0.8433 | 0.5818 | 0.3381 | Drops `Gloves` & `Scarf` in Slot 1 at `+2 °C`; pulls `Beanie`/`Cap`/`Scarf` into `+10–14 °C` because `headFeet_std^2` is centred at the dataset mean (`0.36`) |

### Agreed Decisions

1. **12-feature core vector (`+ temp_std^2`, `+ temp_std * headFeet_std`, omitting `headFeet_std^2`)**: Keep indices `0..9` unchanged and append `10 = temp_std^2` and `11 = temp_std * headFeet_std` in `FeatureExtractor.kt`.
2. **Purely data-driven transition (keep offer cutoffs untouched)**: Leave `BuiltInClothingTypes` temperature bounds (`Gloves < 10 °C`, `Beanies < 12 °C`, `Scarves < 15 °C`) and `ZoneOptionRules.kt` unchanged — zero database migration and existing cutoff tests stay intact.
3. **Re-fit `PopulationPrior.kt` from `population_prior_walks.json` and preserve the analytical test baseline**:
   - Re-fit `PopulationPrior.kt` directly from the bundled dataset via `PopulationPriorFitter` / `PopulationPriorSyncTest`.
   - Pad the test-only hand-tuned baseline `DefaultComfortPrior.kt` with `0.0, 0.0` at indices `10` and `11` so historical holdout comparisons and `idealWarmth` agreement remain apples-to-apples.
   - Add negative sign-guard assertions for `ratingWeights[temp_std^2]` and `ratingWeights[temp_std * headFeet_std]` in `PopulationPriorSyncTest.kt`.
4. **Three-layer regression coverage**: Cover empty-wardrobe cold/mild/monotonicity sweeps (`-10 °C` to `+28 °C`, dry and rainy), populated-wardrobe cold starts with real `Beanie`/`Scarf`/`Gloves`, and direct `ComfortModel.predict` counterfactual scoring checks.

---

## 2. Detailed Implementation Plan

### 2.1 Expand Core Features and Keep Model Plumbing Aligned

- **`shared/src/data/recommendation/FeatureExtractor.kt`**
  - Update `CORE_FEATURE_COUNT` from `10` to `12` (`MAX_TOTAL_FEATURES` automatically increases from `61` to `63`).
  - Append `tempStd * tempStd` (index `10`) and `tempStd * headFeetStd` (index `11`) in `buildCoreFeatures(raw, scaler)`:
    - `0..6`: `1.0`, `temp_std`, `isRainy`, `upper_std`, `lower_std`, `headFeet_std`, `layers_std` *(unchanged)*
    - `7..9`: `temp_std * total_std`, `total_std^2`, `isRainy * upper_std` *(unchanged)*
    - `10`: `temp_std^2`
    - `11`: `temp_std * headFeet_std`
  - Update KDoc comments on `ActiveFeatureIndex`, `FeatureExtractor`, and `selectActivePieceIds` (`12` core features, `d <= 63`).

- **`shared/src/data/recommendation/ComfortModel.kt`**
  - Verify `regularisationVector(featureIndex)`: indices `7 until FeatureExtractor.CORE_FEATURE_COUNT` (`7..11`) already map to `LAMBDA_INTERACTION = 10.0`, so both `temp_std^2` and `temp_std * headFeet_std` automatically receive interaction regularisation without changing `LINEAR_FEATURE_END_INDEX = 6`.

- **`shared/src/data/recommendation/ComfortPrior.kt` & `shared/src/data/recommendation/Scoring.kt`**
  - Update KDoc references from `10` core features to `12` core features.
  - Runtime checks in `ComfortPrior` and `Scoring.modelIdealWarmth` already use `FeatureExtractor.CORE_FEATURE_COUNT`. In `modelIdealWarmth`, `warmthHeadAndFeet` is held at `scaler.warmthHeadAndFeetMean` (`headFeet_std = 0.0`, so `temp_std * headFeet_std = 0.0`) whilst `temp_std^2` evaluates cleanly through `FeatureExtractor.buildCoreFeatures`, staying strictly monotonic across `-30 °C` to `+45 °C`.

---

### 2.2 Update Offline Fitter, Re-Fit `PopulationPrior`, and Strengthen Sync Guards

- **`shared/test@jvm/data/recommendation/OrdinalProbitMath.kt`**
  - Extend `thermalPriorVariances` from 10 to 12 entries by appending `0.06, 0.06` (matching existing interaction/quadratic terms at indices `7..9`).
  - Extend `ratingPriorVariances` from 10 to 12 entries by appending `0.4, 0.4` (matching indices `7..9`).
  - Confirm `PopulationPriorFitter.kt` requires no hardcoded-length changes (it already sizes arrays via `FeatureExtractor.CORE_FEATURE_COUNT`).

- **`shared/src/data/recommendation/PopulationPrior.kt`**
  - Run `PopulationPriorSyncTest` to re-fit the 12-element `ratingWeights` and `thermalWeights` from `shared/testResources@jvm/recommendation/population_prior_walks.json` and paste the generated snippet into `PopulationPrior.kt`.
  - Expected holdout metrics against the 360-walk test split: `MAE ≈ 0.6878`, `RMSE ≈ 0.8448`, `LogLoss ≈ 0.5787`, `Brier ≈ 0.3366`, `Acc ≈ 76.1%`, `one_layer = 12/14 (85.7%)`, `precipitation = 8/10 (80.0%)`, `material = 7/9 (77.8%)`, `warmth_level = 4/7 (57.1%)`.

- **`shared/test@jvm/data/recommendation/PopulationPriorSyncTest.kt`**
  - Add index constants `TEMP_SQUARED_INDEX = 10` and `TEMP_HEAD_FEET_INDEX = 11`.
  - Assert `fitted.ratingWeights[TEMP_SQUARED_INDEX] < 0.0` and `fitted.ratingWeights[TEMP_HEAD_FEET_INDEX] < 0.0` alongside the existing `fitted.thermalWeights[LOWER_STD_INDEX] > 0.0` check and holdout gates, ensuring a future refit cannot silently invert the extremity interaction.

---

### 2.3 Update Fixed-Length Test Priors and Test KDocs

- **`shared/test/data/recommendation/DefaultComfortPrior.kt`**
  - Append `0.0, 0.0` to `defaultRatingWeights` and `defaultThermalWeights` (indices `10` and `11`), preserving the analytical test baseline's exact holdout scores (`MAE = 1.3626`, `LogLoss = 0.8687`, `Brier = 0.5050`, `one_layer = 78.6%`) and `idealWarmth` agreement.

- **`shared/test/data/recommendation/ComfortModelTest.kt`**
  - Update ``custom 10-feature ComfortPrior drops in cleanly at zero surveys and with history`` to `12-feature` and append `0.0, 0.0` to both custom weight arrays.

- **`shared/test/data/recommendation/EvaluationHarness.kt`**
  - Update the KDoc comment on `benchmarkMaxDimensionLatency` from `d = FeatureExtractor.MAX_TOTAL_FEATURES = 61` to `63`.

---

### 2.4 Add Cold-Weather Extremity Regression Tests

- **`shared/test/data/recommendation/DefaultWardrobeAdaptationTest.kt`**
  - Add an empty-wardrobe cold-start sweep test covering `-10 °C` to `+28 °C` (dry and rainy):
    - **Cold inclusion**: Dry freezing and near-freezing days (`-10, -4, -2, 0, 2, 4 °C`) and cold rainy days (`-4, 0, 2, 4 °C`) recommend winter extremity protection (`Beanie`, `Gloves`, `Scarf`) in Slot 1 without requiring torso saturation.
    - **Mild/warm exclusion**: Mild and warm days (`12, 14, 16, 20, 24, 28 °C` dry; `14, 20 °C` rainy) omit winter extremities (`Beanies`, `Scarves`, `Gloves`) across all 3 slots.
    - **Monotonicity / no flicker**: Across the dry sweep (`-10 °C` to `+28 °C` in `2 °C` steps), Slot 1 extremity warmth (`warmthHeadAndFeet`) is monotonically non-increasing, and `Gloves` never flickers back on at a warmer temperature after dropping off (verified both for Slot 1 and across all 3 slots).

- **`shared/test/data/recommendation/PopulationPriorColdStartTest.kt`**
  - **Populated-wardrobe cold-start test**: Using a realistic wardrobe with real `Coat`, `Jacket`, `Sweater`, `Hoodie`, `Shirt`, `T-Shirt`, `Jeans`, `Shorts`, `Beanie`, `Scarf`, and `Gloves`, assert that freezing/near-freezing dry days (`-2, 0, 2, 4 °C`) include extremity protection in Slot 1 whilst mild/warm dry days (`14, 20, 26 °C`) omit winter accessories.
  - **Direct `ComfortModel.predict` counterfactual test**: Holding a warm torso fixed (`Coat + Sweater + Jeans`), assert that adding winter extremity pieces (`Beanie`, `Scarf`, `Gloves`) strictly increases `combinedScore` and `predictedRating` on cold dry days (`0 °C`, `2 °C`) and strictly decreases `combinedScore` on mild/warm dry days (`16 °C`, `22 °C`).

---

## 3. Files Touched (Summary)

| Area | File | Planned Change |
| --- | --- | --- |
| Recommendation model | `shared/src/data/recommendation/FeatureExtractor.kt` | `CORE_FEATURE_COUNT = 12`, append `temp_std^2` and `temp_std * headFeet_std`, update KDoc (`d <= 63`) |
| Recommendation model | `shared/src/data/recommendation/ComfortPrior.kt` | Update KDoc for 12 core features |
| Recommendation model | `shared/src/data/recommendation/Scoring.kt` | Update KDoc for 12 core features |
| Recommendation model | `shared/src/data/recommendation/PopulationPrior.kt` | Re-fit 12-element `ratingWeights` and `thermalWeights` from `population_prior_walks.json` |
| Offline fitter (JVM) | `shared/test@jvm/data/recommendation/OrdinalProbitMath.kt` | Extend `thermalPriorVariances` (`+0.06, +0.06`) and `ratingPriorVariances` (`+0.4, +0.4`) to length 12 |
| Offline fitter (JVM) | `shared/test@jvm/data/recommendation/PopulationPriorSyncTest.kt` | Add negative sign-guard assertions for `ratingWeights[10]` (`temp_std^2`) and `ratingWeights[11]` (`temp_std * headFeet_std`) |
| Tests | `shared/test/data/recommendation/DefaultComfortPrior.kt` | Pad `defaultRatingWeights` and `defaultThermalWeights` with `0.0, 0.0` |
| Tests | `shared/test/data/recommendation/ComfortModelTest.kt` | Update custom `ComfortPrior` test to 12 features |
| Tests | `shared/test/data/recommendation/EvaluationHarness.kt` | Update KDoc max-dimension comment (`61 → 63`) |
| Tests | `shared/test/data/recommendation/DefaultWardrobeAdaptationTest.kt` | Add empty-wardrobe cold/mild/monotonicity regression sweep (`-10 °C` to `+28 °C`, dry and rainy) |
| Tests | `shared/test/data/recommendation/PopulationPriorColdStartTest.kt` | Add populated-wardrobe cold-start test and direct `ComfortModel.predict` extremity counterfactual test |

---

## 4. Verification and Test Plan

1. **Sync and holdout verification**: Run `./kotlin test -m shared -p jvm` (including `PopulationPriorSyncTest`) to re-fit `PopulationPrior.kt`, confirm zero drift within `1e-5`, confirm MAE/LogLoss/Brier/concordance stay strong and beat `DefaultComfortPrior` and neutral fallback, and verify the new negative sign guards pass.
2. **Full JVM shared test suite**: Verify `./kotlin test -m shared -p jvm` passes completely — including the new regression tests in `DefaultWardrobeAdaptationTest` and `PopulationPriorColdStartTest`, plus `ComfortModelTest`, `CandidateGeneratorTest`, `RecommendationEngineTest`, `SlateSelectorTest`, and `GarmentResidualsTest` (verifying `d = 63` combined fit + 120-candidate ranking stays well under the `50 ms` CI p95 threshold).
3. **Lint and static analysis**: Run `tools/lint.sh . check` and verify ktlint and detekt report zero violations.
4. **No commit**: Leave all changes uncommitted in the working tree as requested.
