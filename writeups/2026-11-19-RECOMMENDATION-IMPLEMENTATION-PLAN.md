# Petrichor: Outfit Recommendation Implementation Plan (Option A — Historical Baseline)

Implementation plan derived from [2026-11-17-RECOMMENDATION-RESEARCH.md](2026-11-17-RECOMMENDATION-RESEARCH.md), aligned with [AGENTS.md](../AGENTS.md) and Petrichor's Compose Multiplatform architecture.

Original plan date: 19 November 2026.  
Option A revision: 1 December 2026.  
Status updated: 5 December 2026 — **Superseded by [2026-12-03-SUGGESTION-ALGORITHM-PLAN.md](2026-12-03-SUGGESTION-ALGORITHM-PLAN.md) (implemented and verified on `PET-49-Suggestion-algo-improvement`)**.  
Target platforms: `jvm`, `android` (`minSdk 26`), `iosArm64`, `iosSimulatorArm64`, `wasmJs` (built with Kotlin Toolchain / Amper `0.13.0`). All learning remains local to the user's device.

> **Final `PET-49` branch outcome (5 December 2026):**  
> This document records the Option A simplification baseline (prior-centred ridge regression on 1–5 feeling and `-1 / 0 / +1` thermal targets, `ComfortPrior` / `DefaultComfortPrior`, `SlateSelector`, 3-role upper layering, and `PET-45` drop-in seams). On `PET-49-Suggestion-algo-improvement`, the implementation subsequently evolved beyond the 1 December Option A draft in the following ways — see [2026-12-03-SUGGESTION-ALGORITHM-PLAN.md](2026-12-03-SUGGESTION-ALGORITHM-PLAN.md) for the authoritative up-to-date specification:
> - **Zero external math & zero model persistence:** Replaced `multik-kotlin`, `ModelArtifact`, `ModelState` (dropped via data-preserving Room `v5` `MIGRATION_4_5`), and `RecommendationTrainingCoordinator` with pure-Kotlin Cholesky (`LinearAlgebra.kt`) fitted on the fly per run using equal sample weights (no recency decay).
> - **Hierarchical CBF features & feels-like weather:** Added CBF active type (up to 20) and concrete material (up to 7) indicators alongside per-garment residuals (up to 24; `d <= 61`), preferred feels-like temperatures (`wearingHoursFeelsLikeC` / `entry.feelsLikeC`), and down-weighted footwear warmth (`FOOTWEAR_WARMTH_WEIGHT = 0.20` in `FeatureExtractor`).
> - **`PET-56` category integration & shared repositories:** Ported the engine and UI to database-first `ClothingTypeWithSupertype` and `data.wardrobe.CoverageZone`, aligned `Shorts` warmth to `0.20`, shared single `WardrobeRepository` and `OutfitLogRepository` instances from `App.kt` across tabs, and kept advert temperature bounds out of core wardrobe filtering.
> - **Modular candidate generation & weather-bounded footwear/accessories:** Split `CandidateGenerator.kt` into `CandidateGenerator.kt`, `LoggedCandidateBuilder.kt`, `ConstructedCandidateBuilder.kt`, and `ZoneOptionRules.kt`, selecting footwear by clear rain/temperature boundaries and pairing cold-weather thermal accessories (`Scarves`, `Gloves`).

---

*(The sections below preserve the original 1 December 2026 Option A design for historical reference.)*

---

## 0. How to use this document

- **Why this plan was revised**: An audit of the initial `PET-49` implementation showed that two full `34×34` Bayesian covariance models (Joseph-form Kalman + ordinal probit Assumed-Density Filtering), FNV-1a incremental-vs-replay tracking, and 65-draw Monte Carlo Cholesky Thompson sampling are heavily overengineered for Petrichor's inputs (`tempC`, `isRainy`, static garment warmth, and ~10–150 personal surveys). This plan simplifies `PET-49` to **Prior-Centred Weighted Ridge Regression** with **strongly regularised per-garment adjustments** (~50% less production code, zero covariance matrices, dropping both pre-1.0 `kstats` libraries) so any developer can read and trace the entire algorithm in 5–10 minutes.
- **Branch scope boundary (`PET-49-Suggestion-algo-improvement`)**:
  - Production changes live strictly inside `shared/src/data/recommendation/`, `shared/src/data/outfit/OutfitLogRepository.kt`, `libs.versions.toml`, and `shared/module.yaml`.
  - **No `PET-45` features or assets live on this branch** (no offline dataset constants, no `DefaultWardrobeCatalogue`, no bundled PNGs, no UI card changes). Instead, Section 3 defines a clean extension seam (`ComfortPrior`, negative-ID filtering, and an optional candidate-pool hook) so `PET-45` can adapt cleanly onto this branch afterward with zero `1/n` cliffs and zero 50-step bisection.
  - `PetrichorDatabase` stays at `version = 2`; `Weather`, `Wardrobe`, `Journal`, `RecommendationScreen`, `OutfitDao`, `OutfitModels`, and `App.kt` remain untouched.
- **Language & rules**: Use **British English** across prose, KDoc, comments, and copy (per `AGENTS.md`). Never commit unless explicitly instructed (header ≤ 56 characters, blank line, body lines ≤ 72 characters). Introduce zero new `expect`/`actual` declarations. Keep a single `MaterialSymbolsRenderingScope` in `shared/src/App.kt`.

---

## 1. App architecture & minimal-interference boundary

- **App shell (`shared/src/App.kt`)**:
  - Four-tab `HorizontalPager` (`Wardrobe`, `Journal`, `Suggestions`, `Weather`), opening on **Suggestions** (`initialPage = SUGGESTIONS_TAB = 2`).
  - One app-wide `MaterialSymbolsRenderingScope` in `App.kt`.
  - Shell-owned dependencies bundled in `TabDependencies` and forwarded via `AppTabContent`: `AppBackgroundController` (single `AppWeatherState` shared across the park background, Wardrobe affiliate context, Suggestions, and Weather), `GuideViewModel`, `AffiliateFeed`, and `JournalActionBus`.
  - App startup runs `LaunchedEffect(Unit) { if (!inspection) OutfitLogRepository().ensureModelFresh() }`.
- **Weather & rain semantics (`shared/src/data/weather/WeatherCondition.kt`)**:
  - `WeatherConditions` is the single source of truth mapping OpenWeather `conditionId` (preferred) and `iconCode` prefix onto `WeatherCondition`; `WeatherConditions.isRainy(...)` drives both `DayWeather` and `EntryWeatherSnapshot`.
- **Persistence (`shared/src/data/database/PetrichorDatabase.kt`, `shared/src/data/outfit/`)**:
  - `PetrichorDatabase` stays at **`version = 2`** with 5 entities (`ClothingPiece`, `ClothingType`, `OutfitEntry`, `OutfitEntryPiece`, `ModelState`).
  - The compact `@Serializable RecommendationModelArtifact` JSON payload (~400 bytes–1 KiB) is stored inside the existing `ModelState.coefficientsJson` column, with `ModelState.sampleCount` holding the usable garment-entry count.
- **Laundry & icons**: Pieces and outfits support both marking in laundry (1–2 days) and clearing early (`clearLaundry` / `clearOutfitLaundry`), bumping `laundryVersion`. Reusable icons live in `shared/src/ui/icons/`.
- **Intentionally untouched modules**: `PetrichorDatabase.kt`, `PetrichorConverters.kt`, `OutfitModels.kt`, `OutfitDao.kt`, `EntryWeatherSnapshot.kt`, `WeatherRepository.kt`, `WeatherModels.kt`, `WardrobeRepository.kt`, `ClothingPiece.kt`, `AddClothingDialog.kt`, `ClothingDetailScreen.kt`, `JournalScreen.kt`, `JournalViewModel.kt`, `SurveyDialog.kt`, `RecommendationScreen.kt`, `RecommendationUiState.kt`, and `App.kt`.

---

## 2. How the simplified algorithm works (plain-English walkthrough)

Everything in the recommender reduces to **one closed-form weighted ridge equation** applied to two intuitive targets (1–5 feeling rating and `-1 / 0 / +1` thermal sensation), starting from a clean `ComfortPrior` and fading smoothly into the user's own preferences.

```mermaid
flowchart TD
    IN["Inputs: weather, clean wardrobe, journal entries, ModelState"] --> CTX["1. Prepare context & decode ModelState once"]
    CTX --> IDEAL["2. Compute idealWarmth once (model thermal zero-crossing or heuristic)"]
    IDEAL --> GEN["3. CandidateGenerator (up to 120 logged + 120 constructed, 3-role upper layering)"]
    GEN --> FEAT["4. FeatureExtractor (10 scaled core features + up to 24 per-garment flags)"]
    FEAT --> SCORE["5. Scoring & ComfortModel (55% rating + 45% thermal comfort peak)"]
    SCORE --> SLATE["6. SlateSelector (deduplicate, core-body diversity, gentle Slot 3 novelty)"]
    SLATE --> OUT["Top-3 OutfitCandidates"]

    SURV["Survey save / surveyed edit / delete / app start"] --> COORD["SharedTrainingCoordinator (singleton)"]
    COORD --> TRAIN["ComfortModelTrainer (prior-centred weighted ridge via mk.linalg.solve)"]
    TRAIN --> DB["Persist compact v3 JSON (~400 B - 1 KiB) in ModelState.coefficientsJson"]
    DB -. "decoded once per run" .-> CTX
```

### Step 1 — Features (`WarmthEncoding.kt` + `FeatureExtractor.kt`, schema v3)

1. Each garment starts from its tunable baseline warmth `W_M(material) * W_T(type)` in `WarmthEncoding.kt` (adding `"Shorts" to 0.20`, which was missing and previously defaulted to `0.50` alongside trousers).
2. Using the active `ComfortPrior.scaler`, standardise the 6 continuous quantities as `(value - mean) / std` to build **10 core features**:
   - `0`: `1.0` — personal offset/bias.
   - `1`: `temp_std` — standardised temperature.
   - `2`: `isRainy` — `1.0` if rainy, else `0.0`.
   - `3..6`: `upper_std`, `lower_std`, `headFeet_std`, `layers_std` — zone warmth and upper layer count.
   - `7`: `temp_std * total_std` — **temperature–warmth interaction** (lets cold weather favour warm outfits and hot weather favour light outfits).
   - `8`: `total_std^2` — **quadratic warmth term** (creates a comfort peak so "just right" beats both too cold and too hot).
   - `9`: `isRainy * upper_std` — lets rainy weather adjust preference for heavier upper layers.
3. **Per-garment adjustments (`10..(10 + M - 1)`)**:
   - Append a binary indicator (`1.0` if worn, else `0.0`) for up to `MAX_ACTIVE_PIECES = 24` real garments (`piece.id >= 0L`) observed at least `MIN_PIECE_OBSERVATIONS = 2` times in usable training history (`10 <= d <= 34`).
   - Unseen or once-worn pieces inherit `0.0` personal adjustment and rely purely on their type × material warmth.

### Step 2 — Two transparent linear targets & `ComfortPrior` (`ComfortPrior.kt`)

Both targets share the exact same `d`-dimensional feature vector:
- **Rating target**: `surveyFeelingScore` in `1..5`.
- **Thermal sensation target**: `TOO_COLD -> -1.0`, `PERFECT -> 0.0`, `TOO_WARM -> +1.0`.

Both start from a single `ComfortPrior` data structure:

```kotlin
internal data class ComfortPrior(
    val scaler: FeatureScaler,
    val ratingWeights: DoubleArray,   // 10 core weights predicting 1..5 feeling score
    val thermalWeights: DoubleArray,  // 10 core weights predicting -1 (cold) / 0 (perfect) / +1 (warm)
)
```

On `PET-49`, **`DefaultComfortPrior`** provides an analytical, scale-calibrated baseline aligned with `WarmthEncoding`'s actual warmth range (`0.16..2.60`, fixing the old `3.6 - 0.12 * T` overdressing scale mismatch):
- Reference `scaler`: `tempC (15.0, 10.0)`, `warmthUpper (0.70, 0.50)`, `warmthLower (0.35, 0.20)`, `warmthHeadAndFeet (0.15, 0.15)`, `layerCountUpper (1.5, 0.7)`, `totalWarmth (1.05, 0.55)`.
- Underlying ideal-warmth line: `W_ideal(T, rain) = 1.95 - 0.06 * T + 0.20 * isRainy` (`~1.71` at `4 °C`, `~1.05` at `15 °C`, `~0.39` at `26 °C`).
- `thermalWeights = [0.0, 0.90, -0.30, 0.75, 0.30, 0.0, 0.0, 0.0, 0.0, 0.0]` (exact identity `1.5 * (totalWarmth - W_ideal(T, rain))`).
- `ratingWeights = [4.20, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -0.92, -0.42, 0.30]` (quadratic comfort peak matching `W_ideal(T, rain)` without flat-clipping at `5.0`).
- Both priors agree on the exact same ideal warmth at every temperature — no conflicting slopes and no 50-step bisection root-finder.

### Step 3 — One closed-form training equation (`ComfortModel.kt`)

Given the user's `n` usable surveys (known pieces, temperature present, score present):
1. Compute optional gentle recency weights `w_i = 0.997^ageDays` (`ageDays = (latestDay - wornOnDate).coerceIn(0, 1825)`, half-life ≈ 230 days).
2. Pad the 10 prior weights with `0.0` for active garment columns `10..(d - 1)`.
3. Compute residuals against the prior: `r_i = y_i - dot(x_i, w_prior)`.
4. Solve for the personal adjustment `delta_w` in one `mk.linalg.solve` call (with `1e-8` diagonal jitter fallback):

$$(X^\top W X + \Lambda)\,\Delta w = X^\top W r, \qquad w = w_{\text{prior}} + \Delta w$$

Run this exact ~20-line solve twice: once for `ratingWeights` (all usable entries), and once for `thermalWeights` (usable entries with a non-null `surveyWarmthVerdict`; if none exist, keep `prior.thermalWeights` padded with `0.0`s).

**Diagonal regularisation `Lambda`** (centralised tunable constants in `ComfortModel.kt`):
- `lambda[0] = 1.0` (personal offset): shifts quickly within 1–3 surveys if the user runs warm/cold or rates generously/strictly.
- `lambda[1..6] = 6.0` (linear weather & zone slopes): keeps Day-0 physics steady on small histories and refines smoothly as multi-season data arrives.
- `lambda[7..9] = 10.0` (interactions & quadratic curvature): prevents wild curvature on sparse histories.
- `lambda[10..d-1] = 12.0` (per-garment adjustments): strong shrinkage so one bad day never distorts a piece, while frequently worn items of the same type (e.g. a winter parka vs a light rain jacket both tagged `"Jackets"`) separate cleanly over time.

**Key properties**:
- At `n = 0`: `delta_w = 0`, so `w = w_prior` (zero special cases).
- From `n = 1` to `n = 100+`: personal data smoothly outweighs `Lambda` — **no `1/n` decay hack and no cliff at `n = 10`**.
- Full refit takes `< 0.5 ms` on a background thread, so edits and deletions always refit cleanly from scratch — **zero incremental-vs-replay dual paths and zero FNV-1a fingerprinting**.

### Step 4 — Unified scoring formula (`Scoring.kt` + `ComfortModel.kt`)

For any garment candidate with a decoded model:
- `predictedRating = dot(x, ratingWeights).coerceIn(1.0, 5.0)` -> `normalisedRating = (predictedRating - 1.0) / 4.0` (in `[0, 1]`).
- `thermalSensation = dot(x, thermalWeights)` (`0.0` = perfect, `< 0` = too cold, `> 0` = too warm).
- Smooth thermal comfort peak in `(0, 1]`:
  `thermalComfort = exp(-(thermalSensation^2) / (2 * 0.75^2))` (`1.0` at `0.0`, falling symmetrically to `~0.41` at `±1.0`).
- Combined score (on the `1..5` scale):
  `combinedScore = 1.0 + 4.0 * (0.55 * normalisedRating + 0.45 * thermalComfort)`
  (`ALPHA_THERMAL_WEIGHT = 0.45` is a single tunable constant; both the 1–5 feeling score and the cold/perfect/warm verdict now directly inform ranking).
- **No double-penalisation of logged outfits**: `temperaturePenalty` applies **only** to selfie-only entries (which have no garment features) and to the untrained heuristic fallback (when `decodedModel == null`), **not** to model-scored garment candidates.
- **Operating modes on `PET-49`**: `0` surveys or `tempC == null` -> `FALLBACK`; `1..9` effective surveys -> `HEURISTIC` (already using the smooth prior-centred model once trained, or heuristic fallback before the first train); `>= 10` effective surveys + valid decoded model -> `MODEL`.

### Step 5 — Candidate generation & single-pass `idealWarmth` (`CandidateGenerator.kt`)

- Compute `idealWarmth` **once per recommendation run** (by scanning 25 warmth points in `[0.20, 2.60]` where `model.thermalSensation` crosses `0.0`, or using heuristic verdict interpolation / `DefaultComfortPrior.idealWarmth` when no decoded model exists).
- Keep separate `120` logged + `120` constructed candidate budgets and top-5 score-driven laundry replacement.
- Upgrade constructed upper layering to **3 roles**:
  - `BASE`: `T-Shirts`, `Shirts`, and custom upper types.
  - `MID`: `Sweaters`, `Hoodies`.
  - `OUTER`: `Jackets`.
  - Offer mid/outer when `tempC < 14.0 || (isRainy && tempC < 22.0) || idealWarmth > 1.10`.
  - Offer a 3-layer stack (`base + mid + outer`) when `tempC < 8.0 || idealWarmth > 1.55`.
  - Keep split (`UPPER + LOWER`) and `FULL_BODY` strictly mutually exclusive.

### Step 6 — Deduplication & deterministic top-3 slate (`SlateSelector.kt`)

Replaces the 336-line `ExplorationPolicy.kt` (removing Cholesky factorisation, Thompson sampling, and the discarded 64-draw Monte Carlo propensity loop):
1. Sort descending by score (tie-breaking in favour of logged outfits, higher past survey score, newer wear date, newer creation timestamp).
2. Deduplicate piece-based candidates by sorted piece IDs (`PieceSet`), selfie-only entries by `entryId` (`SelfieOnly`), and text-only suggestions by text (`SuggestionOnly`).
3. **Core-body diversity**: define `coreBodyKey` as the sorted IDs of `UPPER`, `LOWER`, and `FULL_BODY` pieces so changing only a cap or shoes does not take multiple slots.
4. **Slots 1 & 2**: take the top two candidates with distinct core body keys (falling back to next highest if fewer distinct cores exist).
5. **Slot 3 (gentle, deterministic novelty)**: among remaining distinct-core candidates that are thermally safe (`score >= slot1.score - 0.75`, and `thermalComfort >= 0.40` when model-scored), apply a small deterministic novelty bonus (`+0.20`) to outfits containing at least one clean piece not yet logged in the journal; otherwise take the next highest-scoring distinct core outfit.

### Step 7 — Singleton training coordinator (`RecommendationTrainingCoordinator.kt` + `OutfitLogRepository.kt`)

- Add an internal `SharedTrainingCoordinator.instance` lazy singleton in `OutfitLogRepository.kt`, used by `OutfitLogRepository`'s no-arg production constructor (called by `App.kt`, `JournalViewModel.kt`, and `RecommendationScreen.kt`), while keeping the primary injected constructor creating an isolated coordinator for fake-DAO unit tests — fixing the multi-instance mutex/revision bug with zero changes outside `OutfitLogRepository.kt`.
- Coalesces concurrent triggers via `Channel(Channel.CONFLATED)` + `Mutex` + `_dataRevision`, always refits cleanly via `ComfortModelTrainer.train`, and writes a blank `ModelState(coefficientsJson = "", sampleCount = 0)` when the last usable entry is deleted.

---

## 3. `PET-45` integration contract (for zero-friction adaptation later)

This branch intentionally contains **no `PET-45` features or assets**, but every extension seam is designed so adapting `PET-45-Implement-a-default-dataset` afterward is minimal and clean:

1. **`PopulationPrior` -> `ComfortPrior`**:
   - Adapt `tools/default-dataset/fit_population_prior.py` to fit the 10-element `ratingWeights` directly on `comfort_score` (`1..5`) and 10-element `thermalWeights` directly on `{-1.0, 0.0, +1.0}` via closed-form ridge regression (eliminating the ordinal probit Newton loop and 50-step bisection), and construct a `ComfortPrior(scaler, ratingWeights, thermalWeights)` constant.
   - Pass it as the default `prior: ComfortPrior` into `ComfortModelTrainer` and `RecommendationEngine`.
2. **Zero-survey `PRIOR` mode**:
   - In `RecommendationEngine.prepareContext`, switch `surveyedCount == 0 && tempC != null` from `FALLBACK` to `PRIOR` and supply `DecodedModel.fromPrior(populationPrior)`.
   - Because `n = 0 -> 1 -> 10+` uses the exact same prior-centred ridge formula, `PET-45`'s `1/n` decay hack and `n = 10` cliff disappear completely.
3. **Virtual default wardrobe (`DefaultWardrobeCatalogue`)**:
   - `FeatureExtractor.selectActivePieceIds` already ignores negative IDs (`piece.id >= 0L`) on `PET-49`, so virtual pieces (`-1L..-8L`) can never leak into `activePieceIds` or training.
   - `CandidateGenerator` exposes an optional `augmentPool` hook (defaulting to identity on `PET-49`) so `PET-45` simply plugs in `DefaultWardrobeCatalogue.augmentConstructedPool`.
   - `"Shorts" to 0.20`, 3-role upper layering (`BASE` / `MID` / `OUTER`), and core-body diversity (`SlateSelector`) are already in place on `PET-49`.

---

## 4. Concrete implementation plan & file map (for approval)

### Dependencies (`libs.versions.toml` & `shared/module.yaml`)

- **Keep**: `org.jetbrains.kotlinx:multik-kotlin:0.3.1` (now used directly in production for `mk.linalg.solve` and `mk.linalg.dot`).
- **Remove**: `org.oremif:kstats-core:0.5.0` and `org.oremif:kstats-distributions:0.5.0`.

### Phase 1 — Core prior-centred ridge model, artefact & dependency cleanup

- **Delete**:
  - `shared/src/data/recommendation/BayesianRatingModel.kt`
  - `shared/src/data/recommendation/BayesianThermalModel.kt`
  - `shared/src/data/recommendation/BayesianComfortModel.kt`
  - `shared/src/data/recommendation/StatsFacade.kt`
- **Add**:
  - `shared/src/data/recommendation/ComfortPrior.kt` (`ComfortPrior`, `DefaultComfortPrior`)
  - `shared/src/data/recommendation/ComfortModel.kt` (`ComfortPrediction`, `ComfortModel`, `ComfortModelTrainer` with `mk.linalg.solve` + `1e-8` jitter fallback)
- **Update**:
  - `shared/src/data/recommendation/WarmthEncoding.kt` — add `"Shorts" to 0.20`.
  - `shared/src/data/recommendation/FeatureExtractor.kt` — bump `FEATURE_SCHEMA_VERSION = 3`, remove `kstats` usage from `FeatureScaler`, ignore `piece.id < 0L` in `selectActivePieceIds`.
  - `shared/src/data/recommendation/ModelArtifact.kt` — compact v3 `@Serializable RecommendationModelArtifact` (`featureSchemaVersion`, `dataRevision`, `scaler`, `ratingWeights`, `thermalWeights`, `activePieceIds`, `observationCount`) + `DecodedModel.fromPrior(...)`; no covariance matrices or replay fingerprints.
  - `shared/src/data/recommendation/TemperatureDistance.kt` — `priorIdealWarmth` delegates to `DefaultComfortPrior.idealWarmth`.
  - `libs.versions.toml` & `shared/module.yaml` — remove `kstats-core` and `kstats-distributions`.

### Phase 2 — Scoring, candidate generation, `SlateSelector` & singleton coordinator

- **Delete**:
  - `shared/src/data/recommendation/ExplorationPolicy.kt`
- **Add**:
  - `shared/src/data/recommendation/SlateSelector.kt` (deduplication, core-body diversity, gentle Slot 3 novelty)
- **Update**:
  - `shared/src/data/recommendation/Scoring.kt` — use `ComfortModel.predict(...).combinedScore`; apply `temperaturePenalty` only to selfie-only and untrained heuristic candidates; remove unused `modelScore`.
  - `shared/src/data/recommendation/CandidateGenerator.kt` — 3-role `BASE`/`MID`/`OUTER` layering, single-pass `idealWarmth(context)`, optional `augmentPool` seam for `PET-45`.
  - `shared/src/data/recommendation/RecommendationEngine.kt` — wire `SlateSelector` and default `ComfortPrior` hook; remove unused `RankedSlateSlot` propensity metadata.
  - `shared/src/data/recommendation/RecommendationTrainingCoordinator.kt` — default trainer `ComfortModelTrainer::train`.
  - `shared/src/data/outfit/OutfitLogRepository.kt` — share `SharedTrainingCoordinator.instance` from no-arg production constructor while keeping primary constructor isolated for fake-DAO tests.

### Phase 3 — Tests, evaluation harness & verification

- **Delete**:
  - `shared/test/data/recommendation/BayesianComfortModelTest.kt`
  - `shared/test/data/recommendation/ExplorationPolicyTest.kt`
  - `shared/test/data/recommendation/RidgeRatingBaseline.kt`
  - `shared/test/data/recommendation/RidgeRatingModelTest.kt`
- **Add**:
  - `shared/test/data/recommendation/ComfortModelTest.kt` — verifies: `n = 0` equals exact `ComfortPrior`; weather reversal at `4 °C` vs `26 °C`; `k = 1` directional shift on `TOO_COLD`/`TOO_WARM`; smooth `n = 0..40` transition with no cliff; recency weighting favours newer entries; collinear / `n = 1` / extreme-temperature (`-30 °C`, `+50 °C`) finiteness; custom `ComfortPrior` injection (`PET-45` seam); edit/delete refit equivalence.
  - `shared/test/data/recommendation/SlateSelectorTest.kt` — verifies piece-set vs selfie-only deduplication, core-body diversity across Slots 1–3, safe Slot 3 novelty bonus, and determinism.
- **Update**:
  - `shared/test/data/recommendation/GarmentResidualsTest.kt` — verifies per-garment separation after `>= 2` wearings, `0.0` adjustment for unseen/once-worn pieces, cap at `24`, and negative IDs (`< 0L`) ignored.
  - `shared/test/data/recommendation/CandidateGeneratorTest.kt` — adds 3-role layering tests (`base + mid + outer` `< 8 °C`, outer/mid in mild rain `< 22 °C`), `Shorts` warmth, and `augmentPool` seam.
  - `shared/test/data/recommendation/RecommendationEngineTest.kt` — aligns with v3 artefact and combined scoring.
  - `shared/test/data/recommendation/RecommendationTrainingCoordinatorTest.kt` — adds test verifying shared production singleton vs isolated fake-DAO test instances.
  - `shared/test/data/recommendation/MathDependenciesTest.kt` — keeps Multik `mk.linalg.solve` test, removes `kstats` assertions.
  - `shared/test/data/recommendation/EvaluationHarness.kt` — simplifies to compare `HEURISTIC`, `ADDITIVE_LINEAR_V1`, and `PRIOR_WEIGHTED_RIDGE` (Option A) on rating MAE/RMSE, thermal verdict accuracy, weather-reversal accuracy, and `< 16 ms` latency.

---

## 5. Known upstream limitations & verification commands

### Deliberately out-of-scope upstream items (to avoid interfering with existing modules)

1. **`RecommendationScreen.kt`**: still passes `today` (not `selectedDate`) into `RecommendationEngine.recommendOutfits(...)` and runs inside Compose `remember(...)`. (With Option A removing Cholesky/65-draw Thompson sampling, synchronous scoring becomes sub-millisecond, though hoisting `selectedDate` remains a small future UI fix.)
2. **`WeatherRepository.kt`**: still samples `index % 8 == 0` instead of grouping all 3-hour forecast intervals by local calendar date.
3. **`WardrobeRepository.kt`**: editing a garment's material or type does not schedule retraining.

### Verification commands (run after implementing Phases 1–3)

```bash
./kotlin test -m shared -p jvm -p android
./kotlin build -m desktopApp -m androidApp
./kotlin build -m webApp -p wasmJs -v release
./tools/lint.sh .
```

### Out of scope (explicitly)

- `PET-45` offline dataset constants, `DefaultWardrobeCatalogue`, and `"Sample"` UI artwork (adapted cleanly onto this branch afterward via Section 3).
- Server-side training, cloud sync, neural networks, or JVM-only ML frameworks.
- Room SQL migrations (Room stays `version = 2`).
