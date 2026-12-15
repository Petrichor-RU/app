# Petrichor: Personalised On-the-Fly Suggestion Algorithm Plan

Plan date: 3 December 2026  
Last updated: 5 December 2026 (completed `PET-56` rebase, Room `v5`, candidate generator modularisation, and weather-bounded footwear with reduced thermal weight)  
Branch: `PET-49-Suggestion-algo-improvement`  
Status: **Implemented and verified on `PET-49-Suggestion-algo-improvement`** (Sections 1–6 completed; `PET-45` default-dataset alignment remains intentionally deferred to `PET-45`)

---

## 0. Branch Status Summary (What Was Done in `PET-49`)

All planned changes for `PET-49-Suggestion-algo-improvement` are implemented and verified:

1. **Unified on-the-fly pure-Kotlin comfort engine:** Removed `multik-kotlin`, `LinearRegression.kt`, `ModelArtifact.kt`, `RecommendationTrainingCoordinator.kt`, and the Room `ModelState` table; replaced them with pure-Kotlin Cholesky (`LinearAlgebra.kt`) prior-centred ridge regression (`ComfortModel.kt`) fitted on the fly per run using equal sample weights (no recency decay) and `ComfortPrior` / `DefaultComfortPrior` (`ComfortPrior.kt`).
2. **Hierarchical features & weather signals:** Implemented 10 scaled core features (anchored to `ComfortPrior.scaler`) plus up to `20` CBF clothing type indicators, `7` concrete material indicators, and `24` per-garment residuals (`d <= 61`) in `FeatureExtractor.kt`. Preferred feels-like temperature across `DayWeather.kt`, `TemperatureDistance.kt`, and `EntryWeatherSnapshot.kt`.
3. **Database-first `PET-56` alignment & Room `v5`:** Rebased onto `PET-56-Improve-clothing-categories`, migrating the recommendation engine, controller, UI, and tests to `ClothingTypeWithSupertype` and `nl.petrichor.app.data.wardrobe.CoverageZone`. Added data-preserving `MIGRATION_4_5` (`PetrichorMigrations.kt`, registered across `android`, `ios`, `jvm`, `wasmJs`) dropping `model_state` and aligning `Shorts` warmth to `0.20` (verified in `PetrichorDatabaseMigrationTest.kt`). Shared single `WardrobeRepository` and `OutfitLogRepository` instances from `App.kt` across `WardrobeScreen`, `RecommendationScreen`, and `JournalScreen`.
4. **Modular candidate generation, footwear boundaries & accessories:** Split `CandidateGenerator.kt` into four focused files (`CandidateGenerator.kt`, `LoggedCandidateBuilder.kt`, `ConstructedCandidateBuilder.kt`, `ZoneOptionRules.kt`). Kept affiliate offer-temperature bounds out of core body zones (`UPPER`, `LOWER`, `FULL_BODY`) so narrow wardrobes never yield zero outfits; selected footwear via clear weather boundaries (rain-gated wet footwear, temperature-bounded standard footwear preferring boots `< 10 °C` and lighter shoes `>= 10 °C`); reduced footwear's thermal impact in `FeatureExtractor` (`FOOTWEAR_WARMTH_WEIGHT = 0.20`); paired cold-weather thermal accessories (`Scarves`, `Gloves`) and included warm accessories in `warmthHeadAndFeet`.
5. **Deterministic top-3 slate & UI updates:** Implemented `SlateSelector.kt` (core-body diversity + thermally safe Slot 3 novelty for real garments `id >= 0L`), unified `Scoring.kt` (scoring suggestion-bearing partial fallbacks via `fallbackRank`), updated `RecommendationController.kt` (suspending ranking off the UI thread with no `ModelState`/`surveyedCount` flows), and fixed suggestion wrapping in `RecommendationSlotCard.kt` / `CandidatePager.kt`.

---

## 1. Goal & Motivation

Replace the current 3-mode recommendation infrastructure (`FALLBACK` / `HEURISTIC` / `MODEL`, `multik-kotlin`, Room `ModelState` JSON persistence, and background `RecommendationTrainingCoordinator`) with **one unified, on-the-fly, pure-Kotlin personalised comfort engine** that:

- **Knows the right outfit for the weather from Day 0** by consuming a 10-feature `ComfortPrior` directly — shipping `DefaultComfortPrior` on this branch and dropping straight onto `PET-45`'s offline-fitted `PopulationPrior` (trained on 1,000 synthetic 1–5 comfort & thermal-sensation reviews) with zero translation layer.
- **Personalises deeply to each user from Survey #1** via **hierarchical prior-centred ridge regression** fitted on the fly (equal-weighted, no recency decay):
  - **Personal thermal profile:** learns whether the user runs hot or cold, their personal temperature slope, rain sensitivity, and upper/lower body warmth balance.
  - **Content-based filtering (CBF) type & material priors:** jointly learns per-type and per-material rating and warmth adjustments so **newly added, unseen garments** immediately inherit the user's preferences (e.g. preferring cotton hoodies over wool sweaters, or finding wool warmer/itchier than default).
  - **Per-garment actual warmth & preference:** learns piece-specific feeling and thermal corrections on top of type/material priors (e.g. discovering that a particular cotton jacket behaves like a heavy winter parka).
- **Eliminates ML infrastructure complexity:** no `multik-kotlin` dependency, no `ModelState` database table (initially removed in Room schema v3 on `dev`; upgraded to a data-preserving **Room schema v5** via explicit `MIGRATION_4_5` once rebased onto `PET-56`, see Section 6.3), no JSON schema versioning, no asynchronous training coordinator, and no stale-model races after edits, deletions, or weather backfills.
- **Runs cleanly across all KMP targets** (`jvm`, `android`, `ios`, `wasmJs`) in pure Kotlin in `< 1 ms` per fit.

---

## 2. Seamless Integration With `PET-45` (External Synthetic Reviews)

On `PET-45-Implement-a-default-dataset`, `tools/default-dataset/fit_population_prior.py` ingests 1,000 synthetic outdoor-walk reviews (each with weather, `WarmthEncoding` signals, `1–5` `comfort_score`, and `too_cold / perfect / too_warm` `thermal_sensation`) and exports `PopulationPrior.kt`:

- A fixed `FeatureScaler` (means and standard deviations for the 6 continuous core inputs).
- A 10-element `ratingWeights` vector (`1..5` feeling target).
- A 10-element `thermalWeights` vector (`-1 / 0 / +1` thermal sensation target).

### Exact Drop-In Compatibility

1. **`ComfortPrior` stays byte-for-byte compatible with `PET-45`'s `PopulationPrior.kt`:**
   - The first 10 features (`0..9`) and `FeatureScaler` schema remain identical to `PET-45`.
   - Extra personal features — CBF clothing type indicators, CBF material indicators, and per-garment indicators — are appended after index `9` and **zero-padded in `w_prior`**.
   - On Day 0 (0 usable surveys), `FittedComfortModel.fromPrior(prior)` scores every candidate directly from the 10-feature prior. Once `PET-45` merges, swapping `DefaultComfortPrior.prior` for `PopulationPrior.prior` requires changing a single default parameter.
2. **Default wardrobe compatibility hooks preserved:**
   - Retain the optional `augmentPool` parameter on `CandidateGenerator.generate(...)` so `DefaultWardrobeCatalogue` can inject virtual pieces (`piece.id < 0L`) when a user's wardrobe is empty or partial (updated to `Map<Long, ClothingTypeWithSupertype>` on rebase onto `PET-56`).
   - Ignore virtual piece IDs (`piece.id < 0L`) when selecting active personal garments, CBF type/material counts, and training rows.
3. **Weather & category alignment notes (for `PET-45` follow-up):**
   - `PET-45`'s `fit_population_prior.py` currently fits on `temperature_c` (in °C), while runtime scoring prefers `feelsLikeC` (also in °C, folding wind chill and humidity into an effective temperature). Because both share the same °C scale, `PopulationPrior` transfers smoothly on Day 0, and personal logs adapt any residual offset from Survey #1. (If desired later, `fit_population_prior.py` can also use `feels_like_c` where available in the synthetic dataset.)
   - Once `PET-49` rebases onto `PET-56`, `PET-45` will also port `DefaultWardrobeCatalogue` / `DefaultGarmentTemplates` to `ClothingTypeWithSupertype` and sync `fit_population_prior.py` with `BuiltInClothingTypes` and warm-accessory extremities warmth (see Section 6.5).

---

## 3. Algorithm Overview

```mermaid
flowchart TD
    IN["Inputs: DayWeather (feels-like °C + isRainy), clean wardrobe, journal entries, ComfortPrior"] --> FIT["1. On-the-fly Hierarchical Ridge Fit (pure-Kotlin Cholesky, equal-weighted; 0 surveys -> prior directly)"]
    FIT --> IDEAL["2. Target warmth via thermalSensation zero-crossing scan"]
    IDEAL --> GEN["3. CandidateGenerator (logged w/ laundry swap + preference-aware 3-role layered constructed outfits)"]
    GEN --> SCORE["4. Unified Scoring (ComfortModel.predict combinedScore; selfie-only history; no-weather fallback)"]
    SCORE --> SLATE["5. SlateSelector (deduplicate, core-body diversity, thermally-safe Slot 3 novelty)"]
    SLATE --> OUT["Top-3 OutfitCandidates"]
```

### 3.1 Weather Signals (`DayWeather.kt`, `TemperatureDistance.kt`, `EntryWeatherSnapshot.kt`)

- **Target temperature (`DayWeather.tempC`):** Prefer **feels-like temperature** (`wearingHoursFeelsLikeC`) averaged over wearing hours (`08:00–20:00`), including current `WeatherSnapshot.feelsLike` when `date == today`.
  - Fallback chain: `wearingHoursFeelsLikeC` → `wearingHoursTempC` (mean air temperature) → `(minTemperature + maxTemperature) / 2.0` → single bound → `null`.
  - Because OpenWeather's feels-like temperature already incorporates wind chill and humidity, no separate wind or humidity tuning weights are required.
- **Rain signal (`isRainy`):** Keep the existing wearing-hours precipitation rule (raining now or any `08:00–20:00` slot with `precipitationChance >= 0.5`, excluding snow).
- **Journal entry temperature (`entryTemperature`):** Prefer `entry.feelsLikeC`, falling back to `entry.temperatureC`, then `(entry.minTempC + entry.maxTempC) / 2.0`, then a single bound (`minTempC` or `maxTempC`) — matching `DayWeather.tempC`.
- **Snapshot guard alignment:** Keep `EntryWeatherSnapshot.hasTemperature`, `OutfitEntry.hasWeather`, and `OutfitDao.getWithoutWeatherForDate` consistent with `entryTemperature` (all four temperature fields: `temperatureC`, `feelsLikeC`, `minTempC`, `maxTempC`).
- **Avoid wasted averages in `DayWeather.dayWeatherFor`:** Only average `wearingSlots` temperatures/feels-like values when `wearingSlots.isNotEmpty()`.

### 3.2 Hierarchical Feature Vector (`FeatureExtractor.kt`)

Every outfit observation or candidate is mapped to a bounded feature vector `x` anchored to `prior.scaler` (never refitted on sparse personal histories, preventing variance collapse during early weeks):

1. **Core Weather & Warmth Features (`0..9`, centred on `prior.ratingWeights` / `prior.thermalWeights`):**
   - `0`: `1.0` (personal intercept; `λ_intercept = 1.0`)
   - `1`: `temp_std` (`λ_linear = 6.0`)
   - `2`: `isRainy` (`1.0` / `0.0`) (`λ_linear = 6.0`)
   - `3`: `upper_std` (`λ_linear = 6.0`)
   - `4`: `lower_std` (`λ_linear = 6.0`)
   - `5`: `headFeet_std` (`λ_linear = 6.0`; aggregates `HEAD + 0.20 * FEET + warm ACCESSORIES`, down-weighting footwear via `FOOTWEAR_WARMTH_WEIGHT = 0.20` because shoes have a minor effect on overall body thermal comfort)
   - `6`: `layers_std` (`λ_linear = 6.0`)
   - `7`: `temp_std * total_std` (`λ_interaction = 10.0`)
   - `8`: `total_std^2` (`λ_interaction = 10.0`)
   - `9`: `isRainy * upper_std` (`λ_interaction = 10.0`)
2. **Content-Based Filtering (CBF) Type & Material Priors (zero-centred, `λ_content = 10.0`):**
   - **Active clothing type indicators** (up to `MAX_ACTIVE_TYPES = 20` `typeId`s seen across real pieces `piece.id >= 0L` in at least `MIN_CONTENT_OBSERVATIONS = 2` usable surveys): `1.0` if the candidate includes at least one piece of that type, else `0.0`.
   - **Active material indicators** (up to `MAX_ACTIVE_MATERIALS = 7` concrete `Material` values excluding `Material.UNKNOWN`, seen across real pieces in at least `MIN_CONTENT_OBSERVATIONS = 2` usable surveys): `1.0` if the candidate includes at least one piece of that material, else `0.0`.
   - **Consistent top-K selection:** Select active types, materials, and pieces through one shared private helper that ranks by descending observation count before applying `take(limit)` (avoiding ordinal truncation if new `Material` entries are added) and then applies deterministic final ordering.
   - **Effect:** Because CBF indicators are fitted jointly in both `ratingWeights` and `thermalWeights`, they are automatically deconfounded from weather mismatch and let **brand-new garments** inherit the user's learned type/material feeling and warmth corrections on Day 0.
3. **Per-Garment Residuals (zero-centred, `λ_garment = 12.0`):**
   - Up to `MAX_ACTIVE_PIECES = 24` real garment IDs (`piece.id >= 0L`) seen in at least `MIN_PIECE_OBSERVATIONS = 2` usable surveys (`1.0` if present, else `0.0`).
   - **Effect:** Captures piece-specific feeling preference AND piece-specific actual warmth deviation *on top of* the outfit's core warmth and its type/material CBF priors (e.g. a cotton jacket that is actually insulated like a wool coat).
4. **Lean extraction contract:** `FeatureExtractor.extractForModel` returns the feature `DoubleArray` directly (do not allocate unused wrapper objects or unused `unseenPieceIds` lists on every prediction).

Maximum vector dimension is bounded at `d <= 10 + 20 + 7 + 24 = 61` (typically `15–35` for a real wardrobe).

### 3.3 Pure-Kotlin On-the-Fly Prior-Centred Ridge Fit (`LinearAlgebra.kt` & `ComfortModel.kt`)

- **Usable training rows:** Journal entries with `hasKnownPieces` (at least one real piece `piece.id >= 0L`), non-null `entryTemperature(entry)`, and non-null `surveyFeelingScore`.
- **Equal weighting (no recency decay):** Every usable survey has weight `1.0`, so last winter's `PERFECT` coat logs keep full strength when winter returns.
- **Closed-form prior-centred ridge solve:**
  ```text
  (X^T X + Lambda) delta_w = X^T (y - X w_prior)
  w = w_prior + delta_w
  ```
  - Solved independently for:
    1. `ratingWeights` against `surveyFeelingScore` (`1.0..5.0`) over all usable entries.
    2. `thermalWeights` against `surveyWarmthVerdict` (`TOO_COLD -> -1.0`, `PERFECT -> 0.0`, `TOO_WARM -> +1.0`) over usable entries that have a verdict (retaining `thermalPrior` if none exist).
  - When there are `0` usable entries, skip solving and return `FittedComfortModel.fromPrior(prior)` directly.
- **Pure-Kotlin Cholesky solver (`LinearAlgebra.kt`):**
  - Because `A = X^T X + Λ` is symmetric positive-definite (`λ_i >= 1.0`), solve `A Δw = b` via ~30 lines of pure-Kotlin Cholesky factorisation (`L L^T = A`) plus forward/backward substitution, with a tiny diagonal jitter fallback (`1e-8`) and finite-value guard (falling back to `w_prior` on any non-finite entry).
  - Zero external math dependencies (`multik-kotlin` removed entirely); runs in `< 1 ms` on JVM/Android/iOS/WasmJS for `d <= 53`.
- **Prediction (`ComfortModel.predict`):**
  ```text
  predictedRating  = clamp(dot(x, ratingWeights), 1.0, 5.0)
  normalisedRating = (predictedRating - 1.0) / 4.0
  thermalSensation = dot(x, thermalWeights)
  thermalComfort   = exp(-(thermalSensation^2) / (2 * THERMAL_SIGMA^2))   // THERMAL_SIGMA = 0.75
  blendedUnit      = (1 - ALPHA_THERMAL_WEIGHT) * normalisedRating + ALPHA_THERMAL_WEIGHT * thermalComfort
  combinedScore    = clamp(1.0 + 4.0 * blendedUnit, 1.0, 5.0)             // ALPHA_THERMAL_WEIGHT = 0.45
  ```
- **Per-piece & CBF affinity helper (`FittedComfortModel.pieceAffinity`):**
  - Exposes each garment's learned rating affinity (`typeRatingWeight + materialRatingWeight + pieceRatingWeight`) for tie-breaking during candidate pruning so favourite garments of equal warmth are never discarded before full scoring.

### 3.4 Modular Candidate Generation (`CandidateGenerator.kt`, `LoggedCandidateBuilder.kt`, `ConstructedCandidateBuilder.kt`, `ZoneOptionRules.kt`)

Candidate generation is split into four focused files:
- **`CandidateGenerator.kt`:** Entry point coordinating logged and constructed pools (`generate(context, augmentPool)`) plus `outfitWarmth`.
- **`LoggedCandidateBuilder.kt` (up to 120):** Resolves logged journal entries against the clean pool, skipping laundry-marked entries, archived pieces, or dirty essential zones (`UPPER` / `LOWER`) with no clean replacement, and choosing top-5 score-driven same-zone replacements via `Scoring.scoreCandidate`.
- **`ConstructedCandidateBuilder.kt` (up to 120):**
  - **No random cold-start mode.** Whenever `tempC != null`, computes `idealWarmth` via `Scoring.modelIdealWarmth(fittedModel, tempC, isRainy)` (zero-crossing scan of `thermalSensation` across `[0.20, 2.60]`, evaluating only the 10 core feature weights) and constructs 3-role layered outfits (`BASE` / `MID` / `OUTER`, plus `FULL_BODY` dresses with optional `MID`/`OUTER` layers) from Day 0.
  - **Body-first combination order:** Iterates `bodyOptions` as the **outermost** loop in `combinationsOf` (before `headOptions`, `feetOptions`, and `accessoryOptions`) so cold-day wardrobes (`bodyOptions.size > 30`) never truncate away headwear/footwear/accessory variants under `MAX_CONSTRUCTED_CANDIDATES = 120`.
  - Retains the rainy layering threshold (`isRainy && tempC < 22.0`) so jackets/coats are always offered in warm rain, and retains the optional `augmentPool` hook for future `DefaultWardrobeCatalogue` support.
- **`ZoneOptionRules.kt`:**
  - **Preference-aware zone pruning (`rankByTarget`):** Ranks warmth-driven zones by `abs(warmth - target) - AFFINITY_TIE_SCALE * pieceAffinity(piece)` (`AFFINITY_TIE_SCALE = 0.08`, plus a small rainy outer tie-bonus) so warmth fit remains primary while favoured pieces/types/materials win ties.
  - **Weather-bounded footwear selection (`selectFootwear`):** Uses clear weather boundaries rather than warmth-share matching: excludes wet-only footwear (`Rain Boots`) on dry days and includes it (regardless of dry `maxOfferTempC`) when rainy; filters standard footwear by `minOfferTempC` / `maxOfferTempC`, preferring warmer footwear below `10 °C` (`Boots` over `Sneakers`) and lighter footwear at `>= 10 °C` (`Sneakers` over `Boots`), tie-broken by `pieceAffinity`.
  - **Accessory bundling (`buildAccessoryBundles`):** Pairs up to 2 distinct cold-weather thermal accessory types (`Scarves`, `Gloves`) ahead of non-thermal accessories when cold, and gates warm-weather non-thermal accessories (`Sunglasses`) on `!isRainy && tempC >= minOfferTempC`.
- **Clean pool & textual `generalSuggestion` boundary:**
  - Clean pool excludes `archived` pieces and pieces where `laundryUntilEpochMs > nowEpochMs`.
  - Attach `RecommendationEngine.bandSuggestion(tempC, isRainy)` **only** when:
    1. `tempC == null` (no forecast available), **or**
    2. The clean wardrobe is empty, **or**
    3. No complete core outfit can be constructed (missing `UPPER` or `LOWER` and no `FULL_BODY`). In this partial-wardrobe case, include the best available partial piece(s) alongside the textual advice rather than rendering an empty screen.
  - `RecommendationSlotCard` / `CandidatePager` uses `heightIn(min = 72.dp)` and `maxLines = 4` so rainy `bandSuggestion` copy wraps cleanly on phone-width screens.

### 3.5 Unified Scoring & Top-3 Slate Selection (`Scoring.kt` & `SlateSelector.kt`)

- **Unified scoring (`Scoring.kt`):**
  - `tempC != null`, complete garment candidate (`candidate.pieces.isNotEmpty() && candidate.generalSuggestion == null`) → `ComfortModel.predict(fittedModel, tempC, isRainy, pieces, typeById).combinedScore`.
  - `tempC != null`, selfie-only logged candidate (empty pieces) → past `surveyFeelingScore` (default `3.0`) minus linear `temperaturePenalty` beyond `TEMP_MARGIN_C = 5.0 °C`.
  - `tempC == null` or suggestion-bearing fallback candidate (`candidate.generalSuggestion != null`, including partial-wardrobe fallbacks) → `fallbackRank`, so logged outfits rank above textual/partial fallbacks rather than scoring an incomplete piece set (e.g. cap-only) as if it were a full outfit.
- **Deterministic top-3 selection (`SlateSelector.kt`):**
  1. Sort descending by `score`, tie-breaking in favour of logged outfits, higher past `surveyFeelingScore`, newer `wornOnDate`, and newer `createdAtEpochMs`.
  2. Deduplicate by sorted piece IDs (distinguishing suggestion-bearing partial fallbacks from logged piece sets so partial-wardrobe advice is not silently dropped when a logged entry shares the same single piece), or entry ID for selfie-only, or text for suggestion-only.
  3. Enforce core-body diversity (`UPPER`, `LOWER`, `FULL_BODY` piece IDs) across Slots 1–3.
  4. Apply Slot 3 novelty bonus (`SLOT3_NOVELTY_BONUS = 0.20`) when `tempC != null`, within `SLOT3_MAX_SCORE_GAP = 0.75` of Slot 1, and `thermalComfort >= SLOT3_MIN_THERMAL_COMFORT (0.40)` for candidates introducing at least one **real** (`piece.id >= 0L`) clean garment not yet logged in the journal (virtual `id < 0L` pieces must never receive the novelty bonus).

---

## 4. Code, Database & Dependency Changes

### Files to Remove

- `shared/src/data/recommendation/ModelArtifact.kt`
- `shared/src/data/recommendation/RecommendationTrainingCoordinator.kt`
- Obsolete persistence/dependency tests:
  - `shared/test/data/recommendation/MathDependenciesTest.kt`
  - `shared/test/data/recommendation/RecommendationTrainingCoordinatorTest.kt`

### Files to Add

- `shared/src/data/recommendation/LinearAlgebra.kt` — pure-Kotlin primitive `dot` product and symmetric positive-definite Cholesky solver (`solvePositiveDefinite`) with diagonal jitter fallback.
- `shared/test/data/recommendation/LinearAlgebraTest.kt` — unit tests for Cholesky accuracy, ridge normal systems, ill-conditioned jitter fallback, and non-finite input safety.

### Files to Update

1. **Dependencies (`libs.versions.toml`, `shared/module.yaml`):**
   - Remove `multik` version entry and `$libs.multik.kotlin` dependency.
2. **Database (`v3`):**
   - `shared/src/data/outfit/OutfitModels.kt`: remove `ModelState` entity.
   - `shared/src/data/outfit/OutfitDao.kt`: remove `getModelState`, `observeModelState`, `insertModelState`, `countSurveyed`, and any unused training-only queries (`getTrainingEntries`, `getNewestSurveyEpochMs`). Keep `getWithoutWeatherForDate` aligned with `entryTemperature` (`temperatureC IS NULL AND feelsLikeC IS NULL AND minTempC IS NULL AND maxTempC IS NULL`).
   - `shared/src/data/database/PetrichorDatabase.kt`:
     - Remove `ModelState::class` from `entities` and bump `version = 3` (relying on `.fallbackToDestructiveMigration(true)` in platform builders since the app has not shipped to users yet).
     - Update the KDoc comment to document version 3 and the destructive fallback.
   - `shared/src/data/outfit/OutfitLogRepository.kt`: remove `SharedTrainingCoordinator`, `trainingCoordinator`, `outfitAppScope`, `modelState`, `surveyedCount`, `ensureModelFresh()`, and `notifyDataChanged()` calls.
   - `shared/src/App.kt`: remove the `OutfitLogRepository().ensureModelFresh()` startup call.
3. **Weather & Snapshot Alignment:**
   - `shared/src/data/recommendation/DayWeather.kt`: compute `wearingHoursFeelsLikeC` (using `HourlySlot.feelsLikeC` and current `WeatherSnapshot.feelsLike`) only when `wearingSlots.isNotEmpty()`, preferring it in `DayWeather.tempC` with fallback to `wearingHoursTempC` and min/max midpoint. Fix the `@param minTemperature/maxTemperature` KDoc tag.
   - `shared/src/data/recommendation/TemperatureDistance.kt`: prefer `entry.feelsLikeC` in `entryTemperature(entry)` (falling back to `temperatureC`, then `(minTempC + maxTempC) / 2.0`, then a single `minTempC` / `maxTempC` bound). Remove unused `isOutsideSurveyedRange`, `trainingPoints`, and `priorIdealWarmth`.
   - `shared/src/data/outfit/EntryWeatherSnapshot.kt`: include `feelsLikeC != null` and `maxTempC != null` in `hasTemperature` and `hasWeather` so snapshot guards match `entryTemperature`.
4. **Recommendation Engine (`shared/src/data/recommendation/`):**
   - `ComfortPrior.kt`: keep `ComfortPrior` and `DefaultComfortPrior` byte-for-byte compatible with `PET-45`'s `PopulationPrior.kt`, and update the KDoc warmth-range note (`0.04..2.60` / linen tee + shorts `0.10`).
   - `WarmthEncoding.kt`: remove legacy 8-feature `featureVector(...)` (and its stale KDoc) from production code; move it into test-only `LegacyAdditiveModel` inside `EvaluationHarness.kt`.
   - `FeatureExtractor.kt`:
     - Remove `@Serializable` from `FeatureScaler` if no longer serialised (or keep lightweight plain data class).
     - Keep `CORE_FEATURE_COUNT = 10` core features untouched.
     - Add CBF active clothing type selection (`MAX_ACTIVE_TYPES = 12`, `MIN_CONTENT_OBSERVATIONS = 2`) and active concrete `Material` selection (excluding `Material.UNKNOWN`, `MIN_CONTENT_OBSERVATIONS = 2`) alongside `selectActivePieceIds` (`MAX_ACTIVE_PIECES = 24`, `MIN_PIECE_OBSERVATIONS = 2`), ignoring virtual pieces (`id < 0L`) and sharing one private top-observed helper so all three rank by descending observation count before `take(limit)`.
     - Update `buildFeatures` and `extractForModel` to populate core + type + material + piece slots, returning `DoubleArray` directly from `extractForModel` (no unused `ExtractedModelFeatures` wrapper or `unseenPieceIds` allocations).
     - Simplify `check(abs(tempStd).isFinite())` to `check(tempStd.isFinite())`.
   - `ComfortModel.kt`:
     - Replace `DecodedModel` with an in-memory `FittedComfortModel` (with `FittedComfortModel.fromPrior(prior)` and `pieceAffinity(piece)`).
     - Replace `mk.linalg.dot` / `mk.linalg.solve` with `LinearAlgebra.dot` / `LinearAlgebra.solvePositiveDefinite`.
     - Replace `ComfortModelTrainer.train(TrainingSnapshot): ModelState?` with `ComfortModel.fit(entries, clothingTypes, prior): FittedComfortModel` using equal sample weights (`1.0`, no recency decay) and hierarchical regularisation (`LAMBDA_INTERCEPT = 1.0`, `LAMBDA_LINEAR = 6.0`, `LAMBDA_INTERACTION = 10.0`, `LAMBDA_CONTENT = 10.0`, `LAMBDA_GARMENT = 12.0`).
   - `RecommendationEngine.kt`:
     - Remove `RecommendationMode`, `RecommendationSource`, `surveyedCount`, `modelState`, and unused `RecommendationScoringContext.prior`.
     - Fit `FittedComfortModel` once per run in `prepareContext(input, prior)` (returning `fromPrior(prior)` at 0 usable surveys).
     - Update `bandSuggestion(tempC, isRainy)` to mention rain gear when rainy, and use British English (`labelled` in KDoc, `trousers` if updating copy).
   - `CandidateGenerator.kt`:
     - Remove `fallbackConstructed` random picker and `RecommendationMode` branches.
     - Always construct warmth-matched candidates when `tempC != null`; iterate `bodyOptions` as the outermost loop in `combinationsOf` so headwear/footwear/accessories survive the 120-candidate cap on cold days, and use preference-aware tie-breaking (`fittedModel.pieceAffinity`) inside `rankByTarget`.
     - Attach `generalSuggestion` only when `tempC == null`, clean pool is empty, or no complete core outfit can be formed (retaining best partial pieces when partially populated).
     - Keep the `augmentPool` hook for future `DefaultWardrobeCatalogue` support.
   - `Scoring.kt`:
     - Remove heuristic/fallback mode splits and verdict-interpolation code (`idealFromVerdicts`, `coldWarmMidpoint`, `interpolate`, `heuristicScore`).
     - Score complete garment candidates (`candidate.pieces.isNotEmpty() && candidate.generalSuggestion == null`) via `ComfortModel.predict(context.model, ...)` whenever `tempC != null`, selfie-only entries via `selfieHistoryScore - temperaturePenalty`, and missing-weather or suggestion-bearing fallback candidates via `fallbackRank`.
     - Compute `idealWarmth` via `modelIdealWarmth(context.model, tempC, isRainy)` whenever `tempC != null`, dotting only the 10 core feature weights.
   - `SlateSelector.kt`:
     - Replace `context.mode == RecommendationMode.FALLBACK` guard with `context.input.tempC == null`; keep `withinScoreGap` and `thermalComfort >= SLOT3_MIN_THERMAL_COMFORT` safety checks for Slot 3 novelty, restrict `hasNovelPiece` to real garments (`piece.id >= 0L`), and ensure suggestion-bearing partial fallbacks are not collapsed into logged piece sets by `dedupKey`.
5. **Recommendation UI (`shared/src/ui/recommendation/`):**
   - `RecommendationController.kt`: remove `modelState` and `surveyedCount` flows from `RecommendationSources` and `EngineData`, and fix the `@param timeZone and [clock]` KDoc tag.
   - `RecommendationSlotCard.kt` & `CandidatePager.kt`: ensure rainy `bandSuggestion` text wraps cleanly without truncating the rain advice (replace fixed `72.dp` height / `maxLines = 2` clipping with a min-height and sufficient line wrapping).
6. **Tests (`shared/test/`):**
   - Update `FakeOutfitDao.kt` and `OutfitLogRepositoryTest.kt` to remove `ModelState`, `countSurveyed`, and training-coordinator assertions, and keep `FakeOutfitDao.getWithoutWeatherForDate` aligned with `OutfitDao`.
   - Update `DayWeatherTest.kt` for feels-like temperature preference and fallback order.
   - Update `ComfortModelTest.kt`, `GarmentResidualsTest.kt`, `CandidateGeneratorTest.kt`, `RecommendationEngineTest.kt`, `SlateSelectorTest.kt`, `RecommendationControllerTest.kt`, `RecommendationContentTest.kt`, `WarmthEncodingTest.kt`, and `EvaluationHarness.kt` (removing Multik from `LegacyAdditiveModel` as well) to cover:
     - Day-0 (0 surveys) prior scoring and monotonic warming/cooling across temperatures.
     - Drop-in compatibility with a custom 10-feature `ComfortPrior` (verifying `PET-45` `PopulationPrior` seam) plus `ComfortPrior` input validation.
     - Personal thermal profile adaptation (cold-sensitive, warm-running, rain-averse, and sparse-collinear personas) with equal weighting across seasons, verdict-less survey entries, and `feelsLikeC` divergence from `temperatureC`.
     - CBF generalisation: learning type/material preferences and warmth corrections that transfer to **newly added, never-worn garments** on Day 0.
     - Per-garment actual warmth & preference adaptation (e.g. an unusually warm cotton jacket) without leaking virtual `id < 0L` pieces (both virtual-only and mixed real + virtual entries, and excluding virtual pieces from Slot 3 novelty).
     - Cold-day (`< 8 °C`) candidate generation preserving headwear/footwear/accessories under the 120-candidate cap, and preference-aware tie-breaking in `CandidateGenerator` (favourite T-shirt wins among equal-warmth T-shirts).
     - Textual `generalSuggestion` appearing only when weather is missing, wardrobe is empty/all-laundry, or an essential zone is missing — plus `RecommendationContentTest` covering partial-wardrobe rendering (suggestion + partial pieces together).
     - `SlateSelector` edge cases: `tempC == null` disabling Slot 3 novelty, `SLOT3_MAX_SCORE_GAP` rejection, and multi-key tie-breaking order.
     - On-the-fly latency benchmark in `EvaluationHarness` measuring end-to-end `ComfortModel.fit` + `FeatureExtractor` + 120-candidate scoring at max dimension (`d = 53`), with a non-flaky CI regression threshold (e.g. `< 50 ms`) in unit tests rather than a tight `< 5 ms` wall-clock assertion.
     - Strictly follow `AGENTS.md` test guidance: no assertions on static UI/copy text (test band-boundary and rain-extension behaviour instead of exact English sentences), no unrelated/stray assertions, and consolidate shared `ClothingType` / `piece` / `entry` builders into `SurveyHistoryFixtures`.

---

## 5. Follow-Up Fixes & Hardening (Completed)

All review findings listed below were implemented and verified on this branch:

### 5.1 Correctness & Behavioural Fixes

1. **`CandidateGenerator.kt` (`combinationsOf`):** Put `bodyOptions` as the outermost loop ahead of `headOptions`, `feetOptions`, and `accessoryOptions` so cold-day wardrobes (`< 8 °C`) never truncate away headwear/footwear/accessories under `MAX_CONSTRUCTED_CANDIDATES = 120`.
2. **`SlateSelector.kt` (`hasNovelPiece`):** Restrict novelty checks to real wardrobe pieces (`it.id >= 0L && it.id !in loggedPieceIds`) so virtual `PET-45` pieces (`id < 0L`) never receive Slot 3 novelty bonuses.
3. **Partial-wardrobe fallback handling (`Scoring.kt` & `SlateSelector.kt`):**
   - Score candidates carrying `generalSuggestion != null` via `fallbackRank` (instead of running `ComfortModel.predict` on an incomplete piece set).
   - Ensure `SlateSelector.dedupKey` does not collapse a suggestion-bearing partial fallback into a logged single-piece entry with the same piece IDs.
4. **Rainy suggestion UI display (`RecommendationSlotCard.kt`, `CandidatePager.kt`, `RecommendationEngine.kt`):**
   - Ensure `RecommendationSlotCard` does not clip rainy `bandSuggestion` text at `72.dp` / `maxLines = 2` (use `heightIn(min = 72.dp)` and allow wrapping, e.g. `maxLines = 3`, or tighten the rainy copy; prefer British English `"trousers"` if updating copy).
5. **Temperature-presence consistency (`EntryWeatherSnapshot.kt`, `OutfitDao.kt`, `TemperatureDistance.kt`):**
   - Make `entryTemperature` fall back to single `minTempC` / `maxTempC` bounds (matching `DayWeather.tempC`), and include `maxTempC != null` in `hasTemperature`, `hasWeather`, and `OutfitDao.getWithoutWeatherForDate` (plus `FakeOutfitDao`).

### 5.2 Dead Code, Reuse & KDoc Cleanup

1. **`FeatureExtractor.kt`:**
   - Remove `ExtractedModelFeatures` (avoiding unused `raw`/`unseenPieceIds` per-prediction allocations and `DoubleArray` inside a `data class`); return `DoubleArray` directly from `extractForModel`.
   - Extract a shared private observation-selection helper used by `selectActiveTypeIds`, `selectActiveMaterials`, and `selectActivePieceIds` so all three rank by descending observation count before `take(limit)` (fixing `selectActiveMaterials`'s ordinal-first truncation).
   - Simplify `check(abs(tempStd).isFinite())` to `check(tempStd.isFinite())` and drop the unused `kotlin.math.abs` import.
2. **Unused DAO / repository / context members:**
   - Remove unused `OutfitDao.countSurveyed()`, `OutfitLogRepository.surveyedCount`, and `FakeOutfitDao.countSurveyed()`.
   - Remove unused `RecommendationScoringContext.prior` in `RecommendationEngine.kt`.
3. **Legacy 8-feature vector (`WarmthEncoding.kt` & `EvaluationHarness.kt`):**
   - Move `WarmthEncoding.featureVector(...)` into test-only `LegacyAdditiveModel` in `EvaluationHarness.kt` (removing dead legacy code and its stale KDoc from production `WarmthEncoding.kt`) and update `WarmthEncodingTest.kt`.
4. **Minor runtime & KDoc tidy-ups:**
   - `Scoring.kt`: in `modelIdealWarmth`, dot only the 10 core feature weights against the core feature array rather than copying into and dotting a full `model.dimension` buffer.
   - `DayWeather.kt`: avoid computing unused `temperatures.average()` / `feelsLikes.average()` when `wearingSlots.isEmpty()`, and split the malformed `@param minTemperature/maxTemperature` KDoc tag into two `@param` tags.
   - `ComfortPrior.kt`: update the KDoc warmth-range note (`0.04..2.60` / linen tee + shorts `0.10`, rather than `0.16..2.60`).
   - `RecommendationEngine.kt`: fix American spelling `"labeled"` → `"labelled"` in `OutfitGroup` KDoc.
   - `RecommendationController.kt`: split the `@param timeZone and [clock]` KDoc tag cleanly.

### 5.3 Test Suite Hardening & Missing Coverage

1. **Remove stray/non-compliant assertions (`AGENTS.md`):**
   - Remove the stray `WarmthEncoding.warmth` and `LocalDate.plus` assertions (and unused imports) from `ComfortModelTest.kt`'s `model idealWarmth` test.
   - Refactor `RecommendationEngineTest.kt`'s `bandSuggestion` test to assert band-boundary transitions and rain-advice extension behaviour rather than hardcoding static English strings; avoid static group-label text checks where dynamic zone assertions suffice.
   - Relax fragile `< 5.0 ms` wall-clock assertions in `GarmentResidualsTest.kt` and `RecommendationEngineTest.kt` to a CI-safe regression guard (e.g. `< 50.0 ms`), and update `EvaluationHarness.benchmarkMaxDimensionLatency` to include `FeatureExtractor` / `ComfortModel.fit` rather than only pre-built `DoubleArray` vectors.
2. **Consolidate shared test fixtures:**
   - Reuse `SurveyHistoryFixtures` for common `ClothingType` definitions, `piece(...)`, and `entry(...)` builders across `CandidateGeneratorTest.kt`, `GarmentResidualsTest.kt`, `RecommendationEngineTest.kt`, `SlateSelectorTest.kt`, and `EvaluationHarness.kt`.
3. **Add missing edge-case tests:**
   - **Cold-day headwear preservation (`CandidateGeneratorTest.kt`):** verify headwear survives the 120-candidate cap at `< 8 °C` with a multi-layer wardrobe (`bodyOptions.size > 30`).
   - **Verdict-less surveyed entries (`ComfortModelTest.kt`):** entries with `surveyFeelingScore != null` and `surveyWarmthVerdict == null` update `ratingWeights` while keeping `thermalWeights == thermalPrior`.
   - **Feels-like divergence in training (`ComfortModelTest.kt`):** entries where `feelsLikeC` diverges sharply from `temperatureC` train at `feelsLikeC`.
   - **`ComfortPrior` validation (`ComfortModelTest.kt`):** invalid scaler (`std <= 0`, `NaN`), wrong weight length, and non-finite weights throw `IllegalArgumentException`.
   - **Mixed real + virtual pieces (`GarmentResidualsTest.kt` & `SlateSelectorTest.kt`):** an entry containing both a real piece (`id >= 0L`) and a virtual piece (`id < 0L`) trains only on the real piece; virtual pieces do not trigger `SlateSelector`'s Slot 3 novelty bonus.
   - **`SlateSelector` edge cases (`SlateSelectorTest.kt`):** `tempC == null` disables Slot 3 novelty, `SLOT3_MAX_SCORE_GAP` rejects overly weak novel candidates, and multi-key tie-breaking (`logged > constructed`, `surveyFeelingScore`, `wornOnDate`, `createdAtEpochMs`) holds deterministically.
   - **All synthetic personas (`RecommendationEngineTest.kt`):** exercise `WARM_RUNNING`, `RAIN_AVERSE`, and `SPARSE_COLLINEAR` through `EvaluationHarness.evaluate` (removing dead unused enum branch).
   - **Partial-wardrobe UI rendering (`RecommendationContentTest.kt`):** verify a candidate with both `generalSuggestion` and partial `pieces` displays both the suggestion and the piece card cleanly.

---

## 6. Rebase & Alignment With `PET-56-Improve-clothing-categories` (Completed)

`PET-49-Suggestion-algo-improvement` has been rebased onto `PET-56-Improve-clothing-categories` (database-first clothing categories, 25 built-in types, Room data preservation with explicit migrations, and shared repositories in `App.kt`), and all three review recommendations (#1, #2, #11) have been implemented alongside candidate-generator modularisation and reduced footwear thermal weighting. Section 6.5 records the remaining items intentionally deferred to `PET-45-Implement-a-default-dataset`.

### 6.1 Architectural Delta (`PET-49` vs `PET-56`)

| Area | Current `PET-49` (based on `dev`) | `PET-56-Improve-clothing-categories` | Target after rebasing `PET-49` onto `PET-56` |
| --- | --- | --- | --- |
| Supertypes & zones | `ClothingSupertype` enum; `CoverageZone` in `data/recommendation/WarmthEncoding.kt`; `zonesFor` / `groupZoneFor` | `ClothingSupertype` is a fixed seeded Room `@Entity` (`id` 1..6) with `coveredZones: Set<CoverageZone>` and derived `groupZone`; `CoverageZone` moved to `data/wardrobe/CoverageZone.kt` | Use `nl.petrichor.app.data.wardrobe.CoverageZone` and `type.supertype.coveredZones` / `type.supertype.groupZone` everywhere; remove enum/helper duplicates |
| Clothing types & warmth | `ClothingType` holds `(id, name, supertype)`; warmth lives in `WarmthEncoding.typeWarmthByName` / `supertypeFallbackWarmth` | `ClothingType` carries `supertypeId`, `searchTerm`, `warmth`, `minOfferTempC`, `maxOfferTempC`, `suitableWhenWet`, `recommendedCount`; joined rows are `ClothingTypeWithSupertype` via `WardrobeRepository.getClothingTypeCatalog()` | Thread `typeById: Map<Long, ClothingTypeWithSupertype>` through engine, model, feature extractor, candidate generator, slate selector, controller, and UI; read `type.warmth` from DB rows |
| Built-in catalogue | 12 built-in types | 25 built-in types (adds `Longsleeves`, `Vests`, `Blazers`, `Coats`, `Skirts`, `Leggings`, `Joggers`, `Boots`, `Rain Boots`, `Beanies`, `Hats`, `Belts`, `Scarves`, `Gloves`, `Sunglasses`; note spelling `"Scarves"`) | Extend `upperRole` to all 9 `UPPER_BODY` types plus property-based fallback for custom DB types; raise `MAX_ACTIVE_TYPES` from `12` to `20` |
| Database schema | `v3`, drops `ModelState`, uses `fallbackToDestructiveMigration(true)` | `v4`, keeps `ModelState`, adds `ClothingSupertype` & `search_term` via `MIGRATION_2_3` + `MIGRATION_3_4`, **removes** `fallbackToDestructiveMigration` across all 4 platforms | **`v5`**, drops `ModelState` via explicit data-preserving **`MIGRATION_4_5`** registered in all 4 platform builders (`android`, `ios`, `jvm`, `wasmJs`) + `Migration45Test.kt` |
| Repository sharing | Each screen instantiates its own `WardrobeRepository()` / `OutfitLogRepository()` | `App.kt` creates one `wardrobeRepository` for `AffiliateFeed` + `WardrobeScreen`, but `RecommendationController` and `JournalViewModel` still create separate instances | Pass `App.kt`'s single `wardrobeRepository` (and one shared `outfitLogRepository`) to `WardrobeScreen`, `RecommendationScreen`, and `JournalScreen` (Recommendation #11) |
| Detekt rules | `SuspendFunSwallowedCancellation: false` | `SuspendFunSwallowedCancellation: true` | Keep `true`; verify all `PET-49` suspend functions pass `./tools/lint.sh .` |

### 6.2 Addressing `PET-56` Review Recommendations (#1, #2, #11)

#### Recommendation #1: Zero outfit recommendations due to hard temperature cut-offs (`PET-49`)
- **Problem on `PET-56`:** `PET-56`'s `CandidateGenerator.topKOptions` hard-filters the user's own wardrobe using the affiliate advert bounds (`minOfferTempC` / `maxOfferTempC`), which can empty `UPPER` or `LOWER` and yield **zero** outfits (e.g. `T-Shirts` blocked below 18 °C even as base layers; `Shorts`/`Skirts`/`Leggings`/`Joggers` leaving `LOWER` empty; `Hoodies`/`Sweaters`/`Jackets`/`Vests`/`Blazers` offered up to 18.9 °C yet leaving top-only wardrobes empty at 19 °C+).
- **Plan for `PET-49`:**
  1. **Decouple shopping advert bounds from wardrobe outfit filtering:** Do **not** port `PET-56`'s `minOfferTempC` / `maxOfferTempC` hard filter into `PET-49`'s `CandidateGenerator.buildLayerOptions` for core body zones (`UPPER`, `LOWER`, `FULL_BODY`) or footwear/headwear. Leave `minOfferTempC` and `maxOfferTempC` on `ClothingType` for `AffiliateModels.kt` / `ShoppingContext` (plus optional-zone accessory gating under Recommendation #2 below).
  2. **Preserve `PET-49`'s warmth- and layer-driven selection:**
     - `T-Shirts`, `Shirts`, and `Longsleeves` (`UpperRole.BASE`) remain available at every temperature (including winter base layers under sweaters/coats and single-piece fallback when the user owns no warm layers).
     - All `LOWER` types (`Jeans`, `Pants`, `Shorts`, `Skirts`, `Leggings`, `Joggers`) remain eligible at all temperatures and are ranked by `WarmthEncoding` + `ComfortModel.predict`, so users with narrow wardrobes always receive a valid outfit while warmer/cooler bottoms win naturally when available.
     - `MID` (`Sweaters`, `Hoodies`, `Vests`, `Blazers`) and `OUTER` (`Jackets`, `Coats`) remain governed by `PET-49`'s layering policy (`offerLayered` below `14 °C`, `< 22 °C` when rainy, or `idealWarmth > 1.10`), with the existing fallbacks when `basesPool.isEmpty()` or `basesPool.isEmpty() && midsPool.isEmpty()` so users who only own hoodies/sweaters/jackets still receive outfits at 19 °C+.
  3. **Warmth calibration note (`Shorts`):** `PET-56` currently seeds `Shorts` with `warmth = 0.50` (nearly equal to `Pants` at `0.55`), whereas `PET-49` and `PET-45` use `0.20`. Confirm whether `PET-56`'s small fixes lower `Shorts.warmth` back to `0.20`; if not, align `Shorts.warmth` consistently across `BuiltInClothingTypes`, `MIGRATION_2_3`, and `PET-45`'s `fit_population_prior.py` so `ComfortModel` clearly distinguishes shorts from trousers on hot vs cool days.

#### Recommendation #2: Warm accessories (`Scarves`, `Gloves`) never recommended & `Rain Boots` on dry days (`PET-49` + `PET-45`)
- **Problem on `PET-56` (and current `PET-49`):**
  - `ACCESSORIES` has `coveredZones = emptySet()` and `ZONE_SHARE[ACCESSORIES] = 0.0`, while `CandidateGenerator` ranks accessories by `abs(warmth - 0.0)` with `TOP_K_ACCESSORIES = 1`. Thus zero-warmth `Belts` / `Ties` (`warmth = 0.0`) always beat `Scarves` (`0.20`) and `Gloves` (`0.30`) even at 0 °C, scarves and gloves can never be recommended together, and `FeatureExtractor.extractRaw` ignores accessory warmth completely.
  - `Rain Boots` (`warmth = 0.90`, `suitableWhenWet = true`) is warmer than regular `Boots` (`0.80`), and `CandidateGenerator` never checks `suitableWhenWet`, so `Rain Boots` can beat regular boots/trainers on cold **dry** days.
- **Plan for `PET-49`:**
  1. **Gate wet-only footwear on `input.isRainy` (`CandidateGenerator.kt`):**
     - Partition `CoverageZone.FEET` pieces by `type.suitableWhenWet`.
     - When `!isRainy`: exclude wet-only footwear (`type.suitableWhenWet == true`, i.e. `Rain Boots`) from constructed candidates so rain boots are never suggested on dry days (because `FEET` is optional in `combinationsOf`, excluding them never causes an empty recommendation slate even if rain boots are the user's only footwear).
     - When `isRainy`: prefer `suitableWhenWet` footwear (rank wet-suitable footwear ahead of standard footwear and allow `TOP_K_FEET = 2` on rainy days so both wet-suitable footwear and the best standard footwear can compete under `ComfortModel`), and give a mild tie-break preference to `suitableWhenWet` `OUTER` layers (`Jackets`, `Coats`) during rainy candidate pruning.
  2. **Cold-weather selection & multi-accessory bundles (`CandidateGenerator.kt` & `WarmthEncoding.kt`):**
     - Split `CoverageZone.ACCESSORIES` into **thermal accessories** (`type.warmth > 0.0`, e.g. `Scarves`, `Gloves`) and **non-thermal accessories** (`type.warmth == 0.0`, e.g. `Belts`, `Ties`, `Sunglasses`).
     - **Eligibility:**
       - Thermal accessories are eligible only when cold enough: `tempC < (type.maxOfferTempC ?: DEFAULT_WARM_ACCESSORY_MAX_TEMP_C)` (using `DEFAULT_WARM_ACCESSORY_MAX_TEMP_C = 15.0`, matching `Scarves` at `< 15.0 °C` and `Gloves` at `< 10.0 °C`).
       - Warm-weather non-thermal accessories that specify `minOfferTempC` (e.g. `Sunglasses` at `>= 18.0 °C`) are eligible only when `!isRainy && tempC >= type.minOfferTempC`. Unconstrained non-thermal accessories (`Belts`, `Ties`) remain eligible at any temperature.
     - **Ranking & pairing (up to `MAX_ACCESSORIES_PER_OUTFIT = 2`):**
       - Group eligible thermal accessories by `typeId` and pick the best piece per type by **higher warmth + `pieceAffinity`** (e.g. ranking against a cold-weather target `maxOf(0.25, ideal * 0.20)` rather than `0.0`), so `Belts`/`Ties` never beat `Scarves`/`Gloves` in cold weather and duplicate scarves/gloves are never stacked.
       - Take up to 2 distinct thermal accessory types (e.g. best scarf and best gloves) and generate compact accessory bundles: `emptyList()`, each single thermal accessory (`[scarf]`, `[gloves]`), and their pair (`[scarf, gloves]`) when 2 distinct thermal types are eligible — plus at most 1 top non-thermal accessory option (ranked by `pieceAffinity`) when no thermal accessories apply (or as an alternative bundle), keeping total `accessoryOptions.size <= 4` so `combinationsOf` stays well within `MAX_CONSTRUCTED_CANDIDATES = 120`.
  3. **Warmth contribution in `FeatureExtractor.kt` & `DefaultComfortPrior.kt` (zero schema change for `PET-45`):**
     - Add a reusable helper `WarmthEncoding.accessoryWarmth(pieces, typeById)` summing `warmth(piece, type)` over pieces with `type.supertype.groupZone == CoverageZone.ACCESSORIES && type.warmth > 0.0`.
     - Fold `accessoryWarmth` into `RawOutfitSignals.warmthHeadAndFeet` (extremities & accessories warmth: `HEAD + FEET + warm ACCESSORIES`) inside `FeatureExtractor.extractRaw`. This preserves the exact 10-feature `ComfortPrior` / `PET-45` `PopulationPrior` vector layout (`CORE_FEATURE_COUNT = 10`) without changing a single index.
     - In `DefaultComfortPrior`, give `defaultThermalWeights[5]` (`headFeet_std`) a small positive weight (e.g. `0.15`, matching `PET-45` `PopulationPrior`'s `+0.136551`) so on cold days at Day 0, adding a beanie, boots, scarf, and/or gloves measurably improves `thermalComfort` and `combinedScore` when body warmth alone is slightly under target. Because `Scoring.modelIdealWarmth` holds `warmthHeadAndFeet` at `scaler.warmthHeadAndFeetMean` (`headFeet_std == 0.0`), the ideal-warmth zero-crossing scan stays analytically identical.
     - Update `PET-45`'s `tools/default-dataset/fit_population_prior.py` later to include warm accessories in `warmth_head_and_feet` when refitting `PopulationPrior` (see Section 6.5).

#### Recommendation #11: Single shared `WardrobeRepository` across all tabs (`PET-49`)
- **Problem on `PET-56`:** `App.kt` creates `val wardrobeRepository = remember { WardrobeRepository() }` for `AffiliateFeed` and `WardrobeScreen`, but `RecommendationScreen` → `RecommendationController` → `RecommendationSources.fromRepositories()` and `JournalScreen` → `JournalViewModel` each instantiate separate `WardrobeRepository()` objects. Because `WardrobeRepository.laundryVersion` (and `OutfitLogRepository.laundryVersion`) are instance-scoped `MutableStateFlow`s, marking or clearing laundry in one tab does not notify the other tabs, and the built-in type seed runs redundantly.
- **Plan for `PET-49`:**
  1. Share one `wardrobeRepository` (and one `outfitLogRepository` alongside it, for consistent outfit-level `laundryVersion` updates between Journal and Suggestions) in `App.kt` and include both in `TabDependencies`.
  2. Update `AppTabContent` to pass `dependencies.wardrobeRepository` (and `dependencies.outfitLogRepository`) to `RecommendationScreen`, `WardrobeScreen`, and `JournalScreen`.
  3. Update `RecommendationScreen` to accept `wardrobeRepository: WardrobeRepository` and `outfitLogRepository: OutfitLogRepository` (defaulted for preview/test ergonomics) and construct `viewModel { RecommendationController(RecommendationSources.fromRepositories(wardrobe = wardrobeRepository, outfits = outfitLogRepository)) }`.
  4. Update `RecommendationSources.fromRepositories(wardrobe: WardrobeRepository = WardrobeRepository(), outfits: OutfitLogRepository = OutfitLogRepository())` so production callers share the shell instances while default invocations still work.
  5. Update `JournalScreen` to accept `wardrobeRepository: WardrobeRepository` and `outfitLogRepository: OutfitLogRepository` and forward them to `viewModel { JournalViewModel(repository = outfitLogRepository, wardrobeRepository = wardrobeRepository) }`.

### 6.3 Database Migration (`v4 → v5`, Data-Preserving)

Because `PET-56` ships `v3` (`MIGRATION_2_3`) and `v4` (`MIGRATION_3_4`) and removes `fallbackToDestructiveMigration` across all platforms, removing `ModelState` on `PET-49` must preserve user data:

1. **`shared/src/data/database/PetrichorDatabase.kt`:**
   - Keep `ClothingSupertype::class` in `@Database(entities = [...])`, remove `ModelState::class`, and bump **`version = 5`**.
   - Update KDoc to document version 5 (`MIGRATION_4_5` removes the unused `model_state` table while preserving all wardrobe and journal data).
2. **`shared/src/data/database/PetrichorMigrations.kt`:**
   - Add `MIGRATION_4_5` (`Migration(4, 5)`):
     ```kotlin
     val MIGRATION_4_5 =
         object : Migration(4, 5) {
             override suspend fun migrate(connection: SQLiteConnection) {
                 connection.execSql("DROP TABLE IF EXISTS `model_state`")
             }
         }
     ```
3. **Platform database builders (`android`, `ios`, `jvm`, `wasmJs`):**
   - Update `PetrichorDatabase.android.kt`, `PetrichorDatabase.ios.kt`, `PetrichorDatabase.jvm.kt`, and `PetrichorDatabase.wasmJs.kt` to register `.addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)` — keeping data preservation enabled (never re-add `fallbackToDestructiveMigration`).
4. **Migration test:**
   - Add `shared/test@jvm/data/database/Migration45Test.kt` (matching `Migration23Test.kt` and `Migration34Test.kt` conventions) verifying that upgrading a populated `v4` database (with rows in `clothing_supertypes`, `clothing_types`, `clothing`, `outfit_entries`, `outfit_entry_pieces`, and `model_state`) to `v5` drops `model_state` and preserves all wardrobe and journal rows intact.

### 6.4 File-by-File Rebase & Conflict Resolution Map

#### Overlapping files (14 files touched by both `PET-49` and `PET-56`)

| File | Conflict cause | Resolution when rebasing `PET-49` onto `PET-56` |
| --- | --- | --- |
| `shared/src/App.kt` | `PET-56` adds `wardrobeRepository` & streaming `affiliateFeed.fetch(...).collect`; `PET-49` removes `ensureModelFresh()` | Keep `PET-56`'s `wardrobeRepository` and streaming pre-warm; drop `ensureModelFresh()`; add shared `outfitLogRepository` and forward both repositories to `RecommendationScreen` and `JournalScreen` (#11) |
| `shared/src/data/database/PetrichorDatabase.kt` | `PET-56` has `ClothingSupertype` + `ModelState` at `v4`; `PET-49` drops `ModelState` at `v3` | Keep `ClothingSupertype`, remove `ModelState`, bump to `version = 5` with `MIGRATION_4_5` |
| `shared/src/data/outfit/OutfitLogRepository.kt` | `PET-56` edited `retrain()`; `PET-49` deleted `retrain()` & training coordinator | Take `PET-49`'s version (`retrain()` is gone) |
| `shared/src/data/recommendation/WarmthEncoding.kt` | `PET-56` switched to DB-driven `ClothingTypeWithSupertype` + `data.wardrobe.CoverageZone`; `PET-49` added `UpperRole` + removed `featureVector` | Keep `PET-56`'s DB-driven `WarmthEncoding` (`type.warmth`, `type.supertype.coveredZones`), drop legacy `featureVector`, add `accessoryWarmth(...)`, and port `upperRole` to `ClothingTypeWithSupertype` (see `upperRole` rule below) |
| `shared/src/data/recommendation/CandidateGenerator.kt` | `PET-56` switched to `ClothingTypeWithSupertype` + added `minOfferTempC`/`maxOfferTempC` filter; `PET-49` rewrote candidate generation | Keep `PET-49`'s architecture ported to `Map<Long, ClothingTypeWithSupertype>`; do **not** adopt `PET-56`'s hard temperature filter (#1); add wet-only footwear gating and thermal/paired accessory selection (#2) |
| `shared/src/data/recommendation/RecommendationEngine.kt` | `PET-56` changed `RecommendationInput` to `typeById: Map<Long, ClothingTypeWithSupertype>`; `PET-49` unified engine | Keep `PET-49`'s unified engine and switch `RecommendationInput`, `RecommendationScoringContext`, and `groupsFor` to `typeById: Map<Long, ClothingTypeWithSupertype>` (`type.supertype.groupZone`) |
| `shared/src/data/recommendation/Scoring.kt` | `PET-56` changed `typeById` type; `PET-49` unified scoring | Take `PET-49`'s version (`context.typeById` automatically becomes `Map<Long, ClothingTypeWithSupertype>`) |
| `shared/src/data/recommendation/TemperatureDistance.kt` | `PET-56` updated deleted functions; `PET-49` simplified to `entryTemperature` (feels-like) + `temperaturePenalty` | Take `PET-49`'s version cleanly |
| `shared/src/ui/recommendation/CandidatePager.kt` | `PET-56` changed `clothingTypes` → `typeById: Map<Long, ClothingTypeWithSupertype>`; `PET-49` updated suggestion wrapping | Combine both: `typeById: Map<Long, ClothingTypeWithSupertype>` plus `PET-49`'s wrapping fix |
| `shared/src/ui/recommendation/RecommendationController.kt` | `PET-56` switched to `typeCatalog: Flow<ClothingTypeCatalog>` + `typeById`; `PET-49` removed `surveyedCount`/`modelState` + made `recommend` suspending | Combine both (`typeCatalog` + `typeById`, no `surveyedCount`/`modelState`, suspending `recommend`), and parameterise `fromRepositories(wardrobe, outfits)` (#11) |
| `shared/test/data/recommendation/RecommendationEngineTest.kt` | Both modified engine tests | Keep `PET-49`'s test suite ported to `typeById: Map<Long, ClothingTypeWithSupertype>` + `TestClothingTypes` |
| `shared/test/data/recommendation/WarmthEncodingTest.kt` | `PET-56` tests DB-driven types; `PET-49` removed `featureVector` test | Keep `PET-56`'s `TestClothingTypes` / `BuiltInClothingTypes` assertions, omit removed `featureVector` test, add `upperRole` (all 9 upper types + custom fallback) and `accessoryWarmth` tests |
| `shared/test/ui/recommendation/RecommendationControllerTest.kt` | `PET-56` switched to `typeCatalog`; `PET-49` removed `surveyedCount`/`modelState` | Combine both (`typeCatalog`, no `surveyedCount`/`modelState`) |
| `shared/test@jvm/ui/recommendation/RecommendationContentTest.kt` | `PET-56` switched to `typeById`; `PET-49` added partial-wardrobe test | Combine both (`typeById` backed by `TestClothingTypes` + `PET-49`'s partial-wardrobe test) |

#### Additional files needing adaptation (no git conflict, but required for compilation & recommendations)

- **Upper-body role classification (`WarmthEncoding.kt`):**
  - Update `upperRole(piece, typeById: Map<Long, ClothingTypeWithSupertype>)` for `PET-56`'s 9 `UPPER_BODY` built-in types **and** future database-inserted types:
    - `OUTER`: `name in setOf("Jackets", "Coats")` or `type.suitableWhenWet || type.warmth >= 0.95`.
    - `MID`: `name in setOf("Sweaters", "Hoodies", "Vests", "Blazers")` or `type.warmth >= 0.60`.
    - `BASE`: `T-Shirts`, `Shirts`, `Longsleeves`, and lighter custom types (`warmth < 0.60`).
- **Recommendation core (`PET-49`-only files):**
  - `FeatureExtractor.kt`: switch `typeById` to `Map<Long, ClothingTypeWithSupertype>`; import `nl.petrichor.app.data.wardrobe.CoverageZone`; fold `WarmthEncoding.accessoryWarmth(pieces, typeById)` into `warmthHeadAndFeet` (#2); raise `MAX_ACTIVE_TYPES` from `12` to `20` (`d <= 61`, still `< 1 ms`) to accommodate the 25-type catalogue.
  - `ComfortPrior.kt`: set `defaultThermalWeights[5]` (`headFeet_std`) to `0.15` (#2) and check KDoc warmth-range note against final `Shorts.warmth`.
  - `ComfortModel.kt`: change `fit(entries, typeById: Map<Long, ClothingTypeWithSupertype>, prior)` and `predict(..., typeById: Map<Long, ClothingTypeWithSupertype>)`.
  - `SlateSelector.kt`: switch `typeById` to `Map<Long, ClothingTypeWithSupertype>`, import `data.wardrobe.CoverageZone`, and use `typeById[piece.typeId]?.supertype?.groupZone ?: CoverageZone.ACCESSORIES`.
- **Database migrations & platform builders:**
  - `PetrichorMigrations.kt` (add `MIGRATION_4_5`), `PetrichorDatabase.{android,ios,jvm,wasmJs}.kt` (register `MIGRATION_4_5`), and new `shared/test@jvm/data/database/Migration45Test.kt`.
- **Tab wiring (#11):**
  - `RecommendationScreen.kt`, `JournalScreen.kt`, `JournalViewModel.kt` (accept shell-shared `wardrobeRepository` & `outfitLogRepository` from `App.kt`).
- **Tests (`PET-49`-only test files):**
  - `SurveyHistoryFixtures.kt`: replace `ClothingType(id, name, supertype)` builders with `ClothingTypeWithSupertype` fixtures built on `PET-56`'s `TestClothingTypes` (updating `"Scarfs"` → `"Scarves"` and exposing `typeById: Map<Long, ClothingTypeWithSupertype>` plus helpers for `Boots`, `Rain Boots`, `Gloves`, `Belts`, `Sunglasses`, `Coats`, `Beanies`, `Skirts`, `Leggings`, `Joggers`, `Vests`, `Blazers`, `Longsleeves`).
  - Port `CandidateGeneratorTest.kt`, `ComfortModelTest.kt`, `GarmentResidualsTest.kt`, `SlateSelectorTest.kt`, and `EvaluationHarness.kt` to `typeById: Map<Long, ClothingTypeWithSupertype>`.

### 6.5 Recommended Rebase Workflow & Deferred `PET-45` Alignment

#### Rebase sequence for `PET-49-Suggestion-algo-improvement`
1. Wait for (or assume) `PET-56-Improve-clothing-categories` to settle its remaining small fixes and merge or finalise its base commit.
2. Rebase `PET-49-Suggestion-algo-improvement` onto `PET-56-Improve-clothing-categories` (squashing/cleaning `PET-49` commits first if desired to avoid replaying conflict resolutions across multiple historical commits — `git diff dev..HEAD` is a clean single logical feature set).
3. Resolve the 14 overlapping files per Section 6.4, add `MIGRATION_4_5` + platform builder registrations (Section 6.3), port the `PET-49`-only files to `ClothingTypeWithSupertype`, and apply Recommendations #1, #2, and #11 (Section 6.2).
4. Add the new regression tests in Section 6.6 and run the full Section 7 verification plan.

#### What belongs later in `PET-45-Implement-a-default-dataset` (once rebased on `PET-49` + `PET-56`)
1. **`DefaultWardrobeCatalogue.kt` & `DefaultGarmentTemplates.kt`:**
   - Port `effectiveTypeMap`, `fallbackTypeById`, and `augmentConstructedPool` from `ClothingType` / `ClothingSupertype` enum to `ClothingTypeWithSupertype` backed by `BuiltInClothingTypes.supertypes` / `BuiltInClothingTypes.types` (matching `CandidateGenerator.generate`'s updated `augmentPool` hook).
   - Ensure `isWeatherEligibleSample` only filters virtual default pieces (never real wardrobe pieces) and always leaves at least one eligible virtual base/lower piece so empty wardrobes never yield zero candidates (#1).
   - Optionally add default virtual templates for cold/rainy staples introduced by `PET-56` (e.g. `Beanies`, `Boots`, `Coats`) if artwork is provided.
2. **`tools/default-dataset/fit_population_prior.py` & `PopulationPrior.kt`:**
   - Sync `TYPE_WARMTH_BY_NAME` in `fit_population_prior.py` with `BuiltInClothingTypes.types` (adding all 13 new `PET-56` built-in types and reconciling `Shorts.warmth` between `0.20` and `0.50`).
   - Update `fit_population_prior.py`'s `warmth_head_and_feet` calculation to include warm accessories (`Scarves`, `Gloves`), matching `FeatureExtractor.extractRaw` (#2).
   - Re-run `fit_population_prior.py` and update `PopulationPrior.kt` — the 10-feature `ComfortPrior` schema stays unchanged, so it remains a single-line drop-in replacement for `DefaultComfortPrior.prior`.
3. **UI artwork compatibility:**
   - Verify `DefaultClothingArtwork`, `DefaultClothingIcons`, and `ClothingCard` remain cleanly aligned with `PET-56`'s `PhotoPlaceholderIcon` and `ProductPlaceholderIcon` changes.

### 6.6 Post-Rebase Tests to Add (Compliant With `AGENTS.md`)

1. **Recommendation #1 regression tests (`CandidateGeneratorTest.kt` & `RecommendationEngineTest.kt`):**
   - T-shirt-only upper wardrobe at `5 °C` and `12 °C` still produces complete outfits (and T-shirts remain eligible as base layers under sweaters/jackets/coats below `18 °C`).
   - Leggings-only or joggers-only lower wardrobe at `22 °C`, and shorts-only lower wardrobe at `20 °C`, still produce complete outfits.
   - Hoodie/sweater/jacket-only upper wardrobe at `21 °C` still produces complete outfits rather than zero candidates.
2. **Recommendation #2 regression tests (`CandidateGeneratorTest.kt`, `WarmthEncodingTest.kt`, `RecommendationEngineTest.kt`):**
   - Cold dry day (`2 °C`, `isRainy = false`): `Rain Boots` are excluded while regular `Boots` or `Sneakers` are selected; when `isRainy = true`, `Rain Boots` are eligible and prioritised.
   - Cold day (`4 °C`): `Scarves` and `Gloves` beat zero-warmth `Belts` / `Ties`, both a scarf and gloves can appear together in the same outfit, and adding them increases `warmthHeadAndFeet` and cold-day `combinedScore`.
   - Warm day (`26 °C`, dry): `Scarves` and `Gloves` are omitted, while `Sunglasses` remain eligible; on a cold or rainy day, `Sunglasses` are omitted.
   - `upperRole` classifies all 9 `PET-56` `UPPER_BODY` built-in types (`T-Shirts`, `Shirts`, `Longsleeves` → `BASE`; `Sweaters`, `Hoodies`, `Vests`, `Blazers` → `MID`; `Jackets`, `Coats` → `OUTER`) plus custom DB types via property fallback.
3. **Recommendation #11 test (`RecommendationControllerTest.kt`):**
   - Verify `RecommendationSources.fromRepositories(wardrobe = sharedWardrobe, outfits = sharedOutfits)` observes `laundryVersion` increments triggered on the shared repository instance.
4. **Database migration test (`shared/test@jvm/data/database/Migration45Test.kt`):**
   - Verify `MIGRATION_4_5` drops `model_state` from a seeded `v4` schema while preserving `clothing_supertypes`, `clothing_types`, `clothing`, `outfit_entries`, and `outfit_entry_pieces`.

---

## 7. Completed Verification & Branch Notes

### Verified on `PET-49-Suggestion-algo-improvement` (5 December 2026)

1. **Recommendation & database unit tests:** All 88 tests across `shared/test/data/recommendation/` (`CandidateGeneratorTest`, `ComfortModelTest`, `DayWeatherTest`, `GarmentResidualsTest`, `LinearAlgebraTest`, `RecommendationEngineTest`, `SlateSelectorTest`, `WarmthEncodingTest`) and `shared/test@jvm/data/database/` (`Migration23Test`, `Migration34Test`, `PetrichorDatabaseMigrationTest`) pass, including new tests for weather-bounded footwear (`Boots` vs `Sneakers` vs `Rain Boots`), small footwear thermal contribution (`FOOTWEAR_WARMTH_WEIGHT = 0.20`), narrow-wardrobe survival (#1), cold-weather accessory pairing (#2), and `v2 → v5` data-preserving migration (`MIGRATION_4_5` dropping `model_state` and aligning `Shorts` warmth to `0.20`).
2. **Controller & outfit tests:** `RecommendationControllerTest` (including shared repository `laundryVersion` propagation for #11), `OutfitLogRepositoryTest`, and `WeatherBackfillTest` pass.
3. **Static analysis:** `./tools/lint.sh .` (`ktlint` + `detekt`, including `SuspendFunSwallowedCancellation: true`) passes with zero warnings or errors.

### Known Out-of-Scope / Follow-Up Items

- **`PET-45` alignment (Section 6.5):** `DefaultWardrobeCatalogue`, `DefaultGarmentTemplates`, and `tools/default-dataset/fit_population_prior.py` / `PopulationPrior.kt` (syncing 25 built-in types, `Shorts` warmth `0.20`, warm accessories, and `FOOTWEAR_WARMTH_WEIGHT = 0.20` in `warmth_head_and_feet`) belong on `PET-45-Implement-a-default-dataset`.
