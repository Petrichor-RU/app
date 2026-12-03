# Petrichor: Personalised On-the-Fly Suggestion Algorithm Plan

Plan date: 3 December 2026  
Branch: `PET-49-Suggestion-algo-improvement`  
Status: **Implemented and verified (including all Section 5 follow-up fixes & hardening)**

---

## 1. Goal & Motivation

Replace the current 3-mode recommendation infrastructure (`FALLBACK` / `HEURISTIC` / `MODEL`, `multik-kotlin`, Room `ModelState` JSON persistence, and background `RecommendationTrainingCoordinator`) with **one unified, on-the-fly, pure-Kotlin personalised comfort engine** that:

- **Knows the right outfit for the weather from Day 0** by consuming a 10-feature `ComfortPrior` directly — shipping `DefaultComfortPrior` on this branch and dropping straight onto `PET-45`'s offline-fitted `PopulationPrior` (trained on 1,000 synthetic 1–5 comfort & thermal-sensation reviews) with zero translation layer.
- **Personalises deeply to each user from Survey #1** via **hierarchical prior-centred ridge regression** fitted on the fly (equal-weighted, no recency decay):
  - **Personal thermal profile:** learns whether the user runs hot or cold, their personal temperature slope, rain sensitivity, and upper/lower body warmth balance.
  - **Content-based filtering (CBF) type & material priors:** jointly learns per-type and per-material rating and warmth adjustments so **newly added, unseen garments** immediately inherit the user's preferences (e.g. preferring cotton hoodies over wool sweaters, or finding wool warmer/itchier than default).
  - **Per-garment actual warmth & preference:** learns piece-specific feeling and thermal corrections on top of type/material priors (e.g. discovering that a particular cotton jacket behaves like a heavy winter parka).
- **Eliminates ML infrastructure complexity:** no `multik-kotlin` dependency, no `ModelState` database table (removed via a non-destructive Room `v2 -> v3` migration), no JSON schema versioning, no asynchronous training coordinator, and no stale-model races after edits, deletions, or weather backfills.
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
   - Retain the optional `augmentPool` parameter on `CandidateGenerator.generate(...)` so `DefaultWardrobeCatalogue` can inject virtual pieces (`piece.id < 0L`) when a user's wardrobe is empty or partial.
   - Ignore virtual piece IDs (`piece.id < 0L`) when selecting active personal garments, CBF type/material counts, and training rows.
3. **Weather alignment note:**
   - `PET-45`'s `fit_population_prior.py` currently fits on `temperature_c` (in °C), while runtime scoring prefers `feelsLikeC` (also in °C, folding wind chill and humidity into an effective temperature). Because both share the same °C scale, `PopulationPrior` transfers smoothly on Day 0, and personal logs adapt any residual offset from Survey #1. (If desired later, `fit_population_prior.py` can also use `feels_like_c` where available in the synthetic dataset.)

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
   - `5`: `headFeet_std` (`λ_linear = 6.0`)
   - `6`: `layers_std` (`λ_linear = 6.0`)
   - `7`: `temp_std * total_std` (`λ_interaction = 10.0`)
   - `8`: `total_std^2` (`λ_interaction = 10.0`)
   - `9`: `isRainy * upper_std` (`λ_interaction = 10.0`)
2. **Content-Based Filtering (CBF) Type & Material Priors (zero-centred, `λ_content = 10.0`):**
   - **Active clothing type indicators** (up to `MAX_ACTIVE_TYPES = 12` `typeId`s seen across real pieces `piece.id >= 0L` in at least `MIN_CONTENT_OBSERVATIONS = 2` usable surveys): `1.0` if the candidate includes at least one piece of that type, else `0.0`.
   - **Active material indicators** (up to `MAX_ACTIVE_MATERIALS = 7` concrete `Material` values excluding `Material.UNKNOWN`, seen across real pieces in at least `MIN_CONTENT_OBSERVATIONS = 2` usable surveys): `1.0` if the candidate includes at least one piece of that material, else `0.0`.
   - **Consistent top-K selection:** Select active types, materials, and pieces through one shared private helper that ranks by descending observation count before applying `take(limit)` (avoiding ordinal truncation if new `Material` entries are added) and then applies deterministic final ordering.
   - **Effect:** Because CBF indicators are fitted jointly in both `ratingWeights` and `thermalWeights`, they are automatically deconfounded from weather mismatch and let **brand-new garments** inherit the user's learned type/material feeling and warmth corrections on Day 0.
3. **Per-Garment Residuals (zero-centred, `λ_garment = 12.0`):**
   - Up to `MAX_ACTIVE_PIECES = 24` real garment IDs (`piece.id >= 0L`) seen in at least `MIN_PIECE_OBSERVATIONS = 2` usable surveys (`1.0` if present, else `0.0`).
   - **Effect:** Captures piece-specific feeling preference AND piece-specific actual warmth deviation *on top of* the outfit's core warmth and its type/material CBF priors (e.g. a cotton jacket that is actually insulated like a wool coat).
4. **Lean extraction contract:** `FeatureExtractor.extractForModel` returns the feature `DoubleArray` directly (do not allocate unused wrapper objects or unused `unseenPieceIds` lists on every prediction).

Maximum vector dimension is bounded at `d <= 10 + 12 + 7 + 24 = 53` (typically `15–35` for a real wardrobe).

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

### 3.4 Candidate Generation (`CandidateGenerator.kt`)

- **Clean pool:** Exclude `archived` pieces and pieces where `laundryUntilEpochMs > nowEpochMs`.
- **Logged candidates (up to 120):**
  - Keep logged-outfit resolution and score-driven same-zone laundry replacement (top-5 clean replacements evaluated via `Scoring.scoreCandidate`).
  - Skip entries with archived pieces or dirty essential zones (`UPPER` / `LOWER`) that have no clean replacement.
- **Constructed candidates (up to 120):**
  - **No random cold-start mode.** Whenever `tempC != null`, compute `idealWarmth` via `Scoring.modelIdealWarmth(fittedModel, tempC, isRainy)` (zero-crossing scan of `thermalSensation` across `[0.20, 2.60]`, evaluating only the 10 core feature weights) and construct 3-role layered outfits (`BASE` / `MID` / `OUTER`, plus `FULL_BODY` dresses with optional `MID`/`OUTER` layers) from Day 0.
  - **Body-first combination order:** Iterate `bodyOptions` as the **outermost** loop in `combinationsOf` (before `headOptions`, `feetOptions`, and `accessoryOptions`) so cold-day wardrobes (`bodyOptions.size > 30`) never truncate away all headwear/footwear/accessory variants under `MAX_CONSTRUCTED_CANDIDATES = 120`.
  - **Preference-aware zone pruning (`rankByTarget`):** Rank candidates within each zone/role by `abs(warmth - target) - AFFINITY_TIE_SCALE * pieceAffinity(piece)` (with a small `AFFINITY_TIE_SCALE`, e.g. `0.08`, so warmth fit remains primary while favoured pieces/types/materials win ties over unfavoured equal-warmth pieces).
  - Retain the rainy layering threshold (`isRainy && tempC < 22.0`) so jackets are always offered in warm rain.
  - Retain the optional `augmentPool` hook for future `DefaultWardrobeCatalogue` support.
- **Textual `generalSuggestion` boundary:**
  - Attach `RecommendationEngine.bandSuggestion(tempC, isRainy)` **only** when:
    1. `tempC == null` (no forecast available), **or**
    2. The clean wardrobe is empty, **or**
    3. No complete core outfit can be constructed (missing `UPPER` or `LOWER` and no `FULL_BODY`). In this partial-wardrobe case, include the best available partial piece(s) alongside the textual advice rather than rendering an empty screen.
  - Ensure `RecommendationSlotCard` / `CandidatePager` renders rainy `bandSuggestion` text without truncating the rain advice on phone-width screens (avoid fixed `72.dp` height with `maxLines = 2` clipping 70+ character strings; keep copy concise and in British English where appropriate).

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
2. **Database & Safe Migration (`v2 -> v3`):**
   - `shared/src/data/outfit/OutfitModels.kt`: remove `ModelState` entity.
   - `shared/src/data/outfit/OutfitDao.kt`: remove `getModelState`, `observeModelState`, `insertModelState`, `countSurveyed`, and any unused training-only queries (`getTrainingEntries`, `getNewestSurveyEpochMs`). Keep `getWithoutWeatherForDate` aligned with `entryTemperature` (`temperatureC IS NULL AND feelsLikeC IS NULL AND minTempC IS NULL AND maxTempC IS NULL`).
   - `shared/src/data/database/PetrichorDatabase.kt`:
     - Remove `ModelState::class` from `entities` and bump `version = 3`.
     - Define shared `MIGRATION_2_3` (`object : Migration(2, 3)`) executing `DROP TABLE IF EXISTS model_state` so existing wardrobes and outfit journals are preserved.
     - Update the KDoc comment to document version 3 and `MIGRATION_2_3`.
   - `shared/src@android/data/database/PetrichorDatabase.android.kt`, `shared/src@ios/data/database/PetrichorDatabase.ios.kt`, `shared/src@jvm/data/database/PetrichorDatabase.jvm.kt`, `shared/src@wasmJs/data/database/PetrichorDatabase.wasmJs.kt`:
     - Register `.addMigrations(MIGRATION_2_3)` on every `Room.databaseBuilder` (retaining `.fallbackToDestructiveMigration(true)` only for older/unknown versions).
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
   - Add a Room migration test verifying `v2 -> v3` drops `model_state` while preserving existing `clothing`, `clothing_types`, `outfit_entries`, and `outfit_entry_pieces` rows (JVM SQLite test).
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

## 5. Follow-Up Fixes & Hardening (Next Implementation Run)

The core algorithm and removal of `multik-kotlin` / `ModelState` / `RecommendationTrainingCoordinator` are already in place on this branch. The next implementation run should address the following review findings cleanly and in full:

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
6. **Non-destructive Room `v2 -> v3` migration (`PetrichorDatabase.kt` & platform builders):**
   - Implement `MIGRATION_2_3` (`DROP TABLE IF EXISTS model_state`), register `.addMigrations(MIGRATION_2_3)` in all four platform builders (`android`, `ios`, `jvm`, `wasmJs`), update `PetrichorDatabase.kt` KDoc, and add a JVM SQLite migration test verifying existing `clothing`, `clothing_types`, `outfit_entries`, and `outfit_entry_pieces` rows survive the upgrade.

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
   - **Room `v2 -> v3` migration (`shared/test@jvm/data/database/`):** verify `MIGRATION_2_3` drops `model_state` while preserving existing wardrobe and outfit journal rows.

---

## 6. Verification Plan

1. Run shared JVM unit tests covering `data/recommendation`, `data/outfit`, `data/database` (including `MIGRATION_2_3`), and `ui/recommendation`.
2. Run JVM Compose UI tests (`shared/test@jvm/ui/recommendation`).
3. Run `./tools/lint.sh .` (ktlint + detekt) to verify formatting, KDoc consistency, and complexity rules.
4. Build targets (`jvm`, `android`, `wasmJs` as available) to verify clean removal of `multik-kotlin` and Room v3 compilation.
5. Update the plan status header once all Section 5 items pass verification.
