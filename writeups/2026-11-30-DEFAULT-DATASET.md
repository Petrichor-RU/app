# Petrichor: Default Dataset, Population Prior & Zero-Wardrobe Cold-Start Plan

> Rebase outcome. The app uses the schema v3 ridge comfort model and its
> deterministic slate selector. The offline fitter exports direct rating
> weights and folds the fitted thermal baseline into the thermal weights.
> Training centres the personal ridge fit on this population prior. This
> document records the original Bayesian design and its earlier benchmarks.

Implementation plan for cold-start outfit recommendations across **both** cold-start axes:
1. **Zero-survey comfort cold start**: learning an offline Bayesian population prior from the 1,000 synthetic outfit reviews in `/home/ondermic/default-dataset-attempt/browser_reviews/` (`jsons/` + `merge_kit.zip`) so a user with zero outfit surveys gets sensible, weather-ranked multi-outfit suggestions that adapt within 1–3 genuine ratings.
2. **Zero-wardrobe & partial-wardrobe cold start**: bundling the 8 default garment vector illustrations from `/home/ondermic/Downloads/clothing_SVGs/` so a user who has not added any clothes yet—or has only added pieces for some body zones—still receives complete, visual outfit suggestions that progressively yield to their own garments as they populate their wardrobe.

Written to be executed in alignment with [AGENTS.md](../AGENTS.md), [2026-11-17-RECOMMENDATION-RESEARCH.md](2026-11-17-RECOMMENDATION-RESEARCH.md), and [2026-11-19-RECOMMENDATION-IMPLEMENTATION-PLAN.md](2026-11-19-RECOMMENDATION-IMPLEMENTATION-PLAN.md).

Plan date: 30 November 2026. Target platforms: `jvm`, `android` (`minSdk 26`), `iosArm64`, `iosSimulatorArm64`, `wasmJs` (Kotlin Toolchain / Amper `0.13.0`).

---

## 0. How to use this document

- **Binding rules**: "MUST", "always", and "never" statements are binding. "Should" statements are strong defaults; deviate only with a brief code comment explaining why.
- **Language**: Use **British English** across prose, KDoc, comments, and user-facing copy (per [AGENTS.md](../AGENTS.md)). Upstream Kotlin/library identifiers retain their upstream spelling.
- **Architecture & scope rules ([AGENTS.md](../AGENTS.md))**:
  - Keep the app structure simple and consistent with the existing Compose architecture.
  - Keep **one and only one** `MaterialSymbolsRenderingScope` in production code, defined in `shared/src/App.kt`. Never instantiate additional scopes in feature composables (wrap isolated JVM UI tests in `MaterialSymbolsRenderingScope` inside `shared/test@jvm/` only).
  - Keep all recommender, prior, and default-catalogue logic in `commonMain` (`shared/src/`), with **zero** Room schema migrations and **zero** new `expect`/`actual` declarations.
  - Reuse existing components (`ClothingCard`, `CandidateGroupRow`, `CandidatePager`, `DecodedModel`, `BayesianComfortModel`) and give new cohesive responsibilities their own focused files so every file stays compliant with `detekt.yml`.
  - Never write tests that assert static copy (for example asserting a static header string). Tests MUST verify behavioural semantics, ranking invariants, state transitions, and callbacks.
  - Do not commit anything unless specifically instructed to do so. When instructed to commit, use a header of at most 56 characters, a blank line, and body lines of at most 72 characters.

---

## 1. Confirmed product & modelling decisions (authoritative)

All decisions below were confirmed with the project owner on 2026-11-30:

| # | Area | Confirmed decision |
| --- | --- | --- |
| 1 | **Zero-survey mode (`PRIOR`)** | Introduce explicit `RecommendationMode.PRIOR` and `RecommendationSource.PRIOR` when `effectiveSurveyed == 0` and `tempC != null`. Reserve `RecommendationMode.FALLBACK` / `RecommendationSource.FALLBACK` strictly for missing weather (`tempC == null`) or when no wearable candidate can be formed. Keep `RecommendationEngine.bandSuggestion(tempC)` attached to Slot 1 in `PRIOR` mode so onboarding users see both the weather summary and ranked visual outfit cards. |
| 2 | **Combined thermal + feeling scorer (Gate B)** | Switch `Scoring.evaluateCandidate` from `comfort.rating.mean` (and remove the `surveyedCount >= 1` zeroing gate) to **`comfort.combinedScore`** (`BayesianComfortModel.combineScores`: blending `0.45 * thermal.perfect + 0.55 * normalisedRating - 0.15 * sigmaRisk`) across `PRIOR`, trained `HEURISTIC` (`1..9` surveys), and `MODEL` (`10+` surveys). |
| 3 | **Zero-wardrobe & partial-wardrobe SVG defaults** | Bundle the 8 vector illustrations from `/home/ondermic/Downloads/clothing_SVGs/` (`cap`, `hoodie`, `jacket`, `jeans`, `shirt`, `shorts`, `sweater`, `t-shirt`) as Compose Multiplatform drawable resources. Represent them in memory as virtual `ClothingPiece` templates (`id < 0L`) that **never** enter Room (`clothing`, `outfit_entries`, `model_state`), **never** appear in the Wardrobe tab or journal piece picker, and **progressively step aside role-by-role** as soon as the user adds real garments covering each role. |
| 4 | **Strict personalisation boundary** | Synthetic garment IDs from `merge_kit.zip` are discarded offline (`activePieceIds = emptyList()` in the shipped prior). Only genuine user-logged and user-surveyed outfits count towards `surveyedCount`, `observationCount`, and personal per-garment residuals (`10+`). |

---

## 2. Diagnosis of current cold-start behaviour & target architecture

### 2.1 What happens today on a first request

1. **Zero surveys with clothes added**:
   - `RecommendationEngine.prepareContext` decodes `modelState = null` (`DecodedModel.decode` also rejects `sampleCount == 0`), computes `activeMode(0, false) -> RecommendationMode.FALLBACK`, and routes `CandidateGenerator.generate` to `fallbackConstructed`.
   - `fallbackConstructed` returns **one** `OutfitCandidate` by picking **one uniform random item per present `CoverageZone`**, ignoring temperature, rain, garment type, material, and layering.
   - **Dress-lockout bug**: `hasFullBody = byZone[FULL_BODY]?.isNotEmpty() == true` unconditionally suppresses `UPPER` and `LOWER`, so owning a single summer dress forces `FALLBACK` to recommend that dress even at −15 °C while ignoring 20 shirts, jumpers, and trousers.
   - `Scoring.evaluateCandidate` skips `BayesianComfortModel` and assigns static `fallbackRank = 1.0`, yielding a 1-page `CandidatePager`.
2. **Zero clothes added (empty wardrobe)**:
   - `pool` is `emptyList()`, so `fallbackConstructed` emits one empty-piece candidate carrying only the 72 dp text banner (`bandSuggestion(tempC)`), with no visual garment cards or layering alternatives.
3. **Additional bottlenecks blocking cold-start ranking & adaptation**:
   - **Empty-history `idealWarmth` bug**: `Scoring.idealWarmth` checks `isOutsideSurveyedRange(input)`, which returns `false` when `trainingPoints` is empty, falling through to `DEFAULT_IDEAL_WARMTH = 3.0` (heavy winter insulation) even at 35 °C.
   - **Missing `"Shorts"` warmth constant**: `BuiltInClothingTypes` defines `"Shorts"`, which appears 231 times in the review dataset, yet `"Shorts"` is absent from `WarmthEncoding.typeWarmthByName` and falls back to `LOWER_BODY = 0.50` alongside `"Pants"` (`0.55`) and `"Jeans"` (`0.60`).
   - **Warmth scale mismatch**: Across all 1,000 synthetic walks, `WarmthEncoding` produces `totalWarmth` in `0.16..2.83` (`PERFECT` means: `1.56` at 5–12 °C, `0.99` at 12–18 °C, `0.61` at ≥ 24 °C), whereas hand-tuned `priorIdealWarmth` (`(3.6 - 0.12 * tempC).coerceIn(1.0, 5.0)`) targets `2.58`, `1.80`, and `1.00`, systematically over-dressing every band (held-out Rating MAE `1.64`).
   - **2-layer upper ceiling & non-directional `rating.mean` ranking**: `CandidateGenerator` lumps `Jackets`, `Hoodies`, and `Sweaters` into a single `OUTER_TYPE_NAMES` slot (preventing `"Winter jacket, sweater and long pants"` below 5 °C) and hard-cuts outer layers at `tempC < 14.0` even in mild rain; meanwhile `Scoring` ranks by `comfort.rating.mean` instead of `comfort.combinedScore`, ignoring directional `TOO_COLD`/`TOO_WARM` updates.

### 2.2 Target two-axis cold-start architecture

```mermaid
flowchart LR
    subgraph Offline["Offline Build Tool (Python)"]
        REV["browser_reviews/jsons<br/>+ merge_kit.zip (1,000 walks)"] --> SPLIT["Group Split by comparison_id<br/>(834 groups, 0 pair leakage)"]
        SPLIT --> FIT["Fit Schema v2 Core Prior (d=10)<br/>Day-0 features only, 0 garment IDs"]
    end

    FIT -->|"Compile-time constants"| PRIOR["PopulationPrior.kt<br/>(scaler, ratingMean, thermalMean, tau)"]
    SVGS["clothing_SVGs (8 SVGs)"] -->|"composeResources/drawable"| CAT["DefaultWardrobeCatalogue.kt<br/>(virtual pieces id -1..-8)"]

    PRIOR --> ENG["RecommendationEngine<br/>(PRIOR -> HEURISTIC -> MODEL)"]
    CAT -->|"Role-by-role backfill<br/>only where user owns 0 items"| GEN["CandidateGenerator<br/>(base + mid + outer + lower/full)"]
    WREPO["User Wardrobe (Room)"] -->|"Real pieces replace<br/>virtual roles immediately"| GEN
    OREPO["Genuine User Surveys (Room)"] -->|"Kalman + Ordinal ADF<br/>from PopulationPrior"| TRAIN["BayesianModelTrainer"]
    TRAIN --> ENG
    ENG --> GEN
    GEN --> SCORE["Scoring (comfort.combinedScore)<br/>+ ExplorationPolicy (diverse top-3)"]
    SCORE --> UI["CandidatePager -> ClothingCard<br/>(SVG painter for defaults, no laundry icon)"]
```

---

## 3. Offline population prior design (`tools/default-dataset/`)

### 3.1 Dataset hygiene & strict Day-0 feature mapping

Create a reproducible, standard-library Python script `tools/default-dataset/fit_population_prior.py` (taking `--merge-kit` and `--reviews-dir` CLI paths so nothing hardcodes machine-local paths inside `shared/`):

1. **Unwrap & validate all 1,000 reviews**:
   - Load `source.json` and `source.csv` from `merge_kit.zip` plus `*.json` from `browser_reviews/jsons/`.
   - Handle batch `0101-0110.json`'s extra outer wrapper `{"0101-0110": { "batch_id": ..., "reviews": [...] }}` cleanly before running the exact field, range (`1..5`), and verdict (`too_cold`, `perfect`, `too_warm`) checks from `merge_reviews.py`. Verify all 1,000 `sample_id`s (`1..1000`) are present.
2. **Enforce the Day-0 feature boundary**:
   - Extract **only** signals Petrichor possesses on a real user's first day:
     - Forecast: `tempC = weather.temperature_c`, `isRainy = weather.is_rainy`.
     - Garments: map each item's `(clothing_type, supertype, app_material)` through the exact `WarmthEncoding` equations (with `"Shorts" = 0.20`) to produce `RawOutfitSignals(tempC, isRainy, warmthUpper, warmthLower, warmthHeadAndFeet, layerCountUpper)` and the 10 Schema v2 core features (`FeatureExtractor.buildCoreFeatures`).
   - **Never read** synthetic `filename`/`category` IDs, oracle `warmth_score` (`1..5`), `temp_min_c`/`temp_max_c`, `water_resistance`, `wind`, `humidity`, `walk_minutes`, `thermal_sensitivity`, `climate_region`, or `got_wet` into model features.
3. **Leak-free group splitting (`comparison_id`)**:
   - In `source.csv`, 332 walks belong to **166 matched counterfactual pairs** (`comparison_id` non-null: 117 `one_layer` pairs and 49 `precipitation` pairs) sharing identical city, temperature, persona, and core outfit.
   - Assign `group_key = f"comp_{comparison_id}"` when `comparison_id` is non-null, else `f"single_{sample_id}"` (**834 independent groups**).
   - Perform a deterministic (`seed = 42`) **Stratified Group Split** into **70% train (~584 groups / ~697 walks)**, **15% validation (~125 groups / ~152 walks)**, and **15% untouched test (~125 groups / ~151 walks)**, stratified jointly by `(comparison_kind_bucket, thermal_sensitivity, temp_band)`. Assert `set(train_cids).isdisjoint(val_cids)` and `set(train_cids).isdisjoint(test_cids)`.

### 3.2 Hierarchical (Empirical Bayes) prior parameters

1. **Population mean & standardisation (`d = 10` core features)**:
   - Fit `PopulationPrior.scaler: FeatureScaler` (`mean` and `std` of `tempC`, `warmthUpper`, `warmthLower`, `warmthHeadAndFeet`, `layerCountUpper`, `totalWarmth`) on the training split.
   - Fit `ratingMean` ($m_{r,\text{pop}} \in \mathbb{R}^{10}$) on training residuals $r_i = \text{comfort\_score}_i - \hat{y}_{\text{prior}}(x_i)$ using the diagonal Gaussian prior precision from `BayesianRatingModel`.
   - Fit `thermalMean` ($m_{t,\text{pop}} \in \mathbb{R}^{10}$) and tune `thermalThreshold` ($\tau > 0$) on training `thermal_sensation` labels via multi-pass ordinal probit Assumed-Density Filtering / Laplace MAP (selecting $\tau$ and prior regularisation on the 15% validation split by ordinal log loss + Brier score, keeping the 15% test split untouched for final reporting).
2. **Personal prior covariance ($\Sigma_{\text{personal}}$ vs $P_{\text{pop}}$)**:
   - **Never ship the collapsed $N \approx 700$ posterior covariance $P_{\text{pop}}$** as a new user's starting covariance: $P_{\text{pop}}[0,0] \approx 0.001$ would shrink the Kalman gain to $\approx 0.0015$ and block personalisation.
   - Instead, treat individual wearers hierarchically as $\theta_u \sim \mathcal{N}(\mu_{\text{pop}}, \Sigma_{\text{personal}})$, retaining wide personal intercept variance (`OFFSET_PRIOR_VARIANCE = 2.0` for rating, `0.8` for thermal—cross-checked on validation personas across `runs_cold`, `average`, `runs_hot`) and moderate slope/interaction variances (`BayesianRatingModel.defaultPriorVariances`, `BayesianThermalModel.defaultPriorVariances`).
3. **Anchored `FeatureScaler` across `n = 0..10+`**:
   - In `BayesianModelTrainer.replayFromPrior`, use `PopulationPrior.scaler` rather than refitting `FeatureScaler.fit(rawList)` on 1–3 single-week personal observations (where `tempCStd` collapses to `1.0 °C` and would distort standardised `mu_pop` weights by 10×). This guarantees smooth, jump-free continuity from `n = 0` (`PRIOR`) → `n = 1..9` (`HEURISTIC`) → `n >= 10` (`MODEL`).

### 3.3 Expected adaptation speed for `runs_cold` and `runs_hot` wearers

With `Scoring.evaluateCandidate` ranking via `comfort.combinedScore`, directional `TOO_COLD` / `TOO_WARM` verdicts shift the `P(PERFECT)` peak ($\mu(x) = 0$) immediately from survey #1 (shown below for repeated `TOO_COLD` verdicts on population-ideal outfits; `runs_hot` with `TOO_WARM` is symmetric with opposite sign):

| Genuine User Surveys (`k`) | Rating Offset Absorbed | Thermal Intercept $m_{t,0}$ | Shift in Optimal `totalWarmth` | Equivalent Weather Shift & Practical Ranking Change |
| --- | --- | --- | --- | --- |
| **0 (`PRIOR`)** | 0% | `0.00` | `0.00` | Population baseline outfit for `(tempC, isRainy)` |
| **1** | **75.8%** | `-0.71` | **`+0.24`** | **≈ 3.4 °C colder** — swaps light tee (`0.18`) for heavier shirt or wool trousers |
| **2** | **86.2%** | `-1.06` | **`+0.35`** | **≈ 5.1 °C colder** — adds a cotton hoodie/sweater (`~0.45`) or swaps shorts for jeans |
| **3** | **90.4%** | `-1.29` | **`+0.43`** | **≈ 6.1 °C colder** — promotes layered base + mid/outer stack to Slot 1 |
| **5** | **94.0%** | `-1.56` | **`+0.52`** | **≈ 7.4 °C colder** — sustained extra insulation across forecast bands |
| **10 (`MODEL`)** | **96.9%** | `-1.91` | **`+0.64`** | **≈ 9.1 °C colder** + personal slope/interaction & per-garment (`10+`) residuals |

---

## 4. Default wardrobe vector catalogue & progressive wardrobe adaptation

### 4.1 Bundling the 8 garment SVGs (`shared/composeResources/drawable/`)

`shared/module.yaml` already enables `$compose.components.resources` under package `nl.petrichor.app.resources`. Copy and normalise the 8 Inkscape SVGs from `/home/ondermic/Downloads/clothing_SVGs/` via a small helper script `tools/default-dataset/prepare_default_svgs.py`:

- Normalize root dimensions from physical `width="50mm" height="50mm"` to `width="50" height="50"` while preserving `viewBox="0 0 50 50"` and exact path geometry/colours. *(Contingency: if Android's Compose `SvgElement` parser exhibits any rendering difference with Inkscape inline `style="..."` attributes during Android verification, `prepare_default_svgs.py` can flatten the `<g transform="...">` matrices and emit standard Android/CMP `<vector>` `.xml` drawables, matching `shared/composeResources/drawable/compose-multiplatform.xml`, with zero call-site change to `Res.drawable.*`.)*
- Use valid Kotlin `snake_case` resource filenames (hyphens such as `t-shirt.svg` are invalid in generated `Res.drawable` identifiers):

| Source file | Bundled resource | Virtual ID | Built-in `ClothingType` | Functional role | Default `Material` | `WarmthEncoding` piece warmth |
| --- | --- | --- | --- | --- | --- | --- |
| `t-shirt.svg` | `Res.drawable.default_t_shirt` | `-1L` | `"T-Shirts"` (`UPPER_BODY`) | `UPPER_BASE` | `COTTON` | `0.18` |
| `shirt.svg` | `Res.drawable.default_shirt` | `-2L` | `"Shirts"` (`UPPER_BODY`) | `UPPER_BASE` | `COTTON` | `0.24` |
| `sweater.svg` | `Res.drawable.default_sweater` | `-3L` | `"Sweaters"` (`UPPER_BODY`) | `UPPER_MID` | `WOOL` | `0.75` |
| `hoodie.svg` | `Res.drawable.default_hoodie` | `-4L` | `"Hoodies"` (`UPPER_BODY`) | `UPPER_MID` | `COTTON` | `0.51` |
| `jacket.svg` | `Res.drawable.default_jacket` | `-5L` | `"Jackets"` (`UPPER_BODY`) | `UPPER_OUTER` | `WOOL` | `1.00` |
| `jeans.svg` | `Res.drawable.default_jeans` | `-6L` | `"Jeans"` (`LOWER_BODY`) | `LOWER` | `COTTON` | `0.36` |
| `shorts.svg` | `Res.drawable.default_shorts` | `-7L` | `"Shorts"` (`LOWER_BODY`) | `LOWER` | `COTTON` | `0.12` |
| `cap.svg` | `Res.drawable.default_cap` | `-8L` | `"Caps"` (`HEADWEAR`) | `HEAD` | `COTTON` | `0.18` |

With 3-role upper stacking (`base + optional mid + optional outer`), these 8 virtual garments span `totalWarmth` from **`0.30`** (`T-Shirt + Shorts` at 30 °C) up to **`2.35`** (`Shirt + Sweater + Jacket + Jeans` below 0 °C), matching every band in `RecommendationEngine.bandSuggestion`.

### 4.2 Virtual `ClothingPiece` contract & zero-DB isolation

Define `DefaultWardrobeCatalogue` in `shared/src/data/recommendation/DefaultWardrobeCatalogue.kt`:

- **Sentinel ID & URI convention**:
  - Every virtual piece has `id < 0L` (`-1L..-8L`), exposed via `val ClothingPiece.isDefaultPiece: Boolean get() = id < 0L`, and `imagePath = "default:<key>"` (for example `"default:t_shirt"`).
  - Virtual pieces are **never inserted into `ClothingDao`**, so `WardrobeScreen`, `AddOutfitDialog`, `PiecePickerOverlay`, `OutfitDao`, and `FeatureExtractor.selectActivePieceIds` remain 100% personal-garment-only without adding filter clutter across unrelated screens.
- **Resilient type resolution before Room seeds `BuiltInClothingTypes`**:
  - On the very first frame of app startup (or in unit tests that pass partial `clothingTypes` fixtures), `input.clothingTypes` may be empty or omit some built-in types.
  - `DefaultWardrobeCatalogue.effectiveTypeMap(clothingTypes: List<ClothingType>): Map<Long, ClothingType>` maps each existing `ClothingType` by ID and allocates stable negative fallback `ClothingType.id`s (`-101L..-108L`) for any built-in type not yet present in `clothingTypes`.
  - `RecommendationEngine.groupsFor` falls back to `DefaultWardrobeCatalogue.fallbackTypeById[piece.typeId]` when `typeById[piece.typeId]` is absent, ensuring `CandidatePager` groups virtual pieces into `"Headwear"`, `"Upper body"`, and `"Lower body"` with zero signature changes to `RecommendationContent` or `RecommendationUiState`.

### 4.3 Role-by-role progressive adaptation as the user adds clothes

When `input.tempC != null`, `DefaultWardrobeCatalogue.augmentConstructedPool(realPool, typeById, tempC, isRainy, idealWarmth)` builds the pool used **exclusively by `CandidateGenerator.constructedCandidates`** (logged journal entries in `loggedCandidates` continue to resolve laundry replacements strictly against `realPool` so a real logged outfit never silently mutates into a virtual SVG piece):

1. **Partition `realPool` by functional role**:
   - `hasRealFullBody`: user owns ≥ 1 clean `FULL_BODY` piece (`Dresses`).
   - `hasRealUpperBase`: user owns ≥ 1 clean `UPPER_BODY` base piece (`T-Shirts`, `Shirts`, or custom upper types outside `Sweaters`/`Hoodies`/`Jackets`).
   - `hasRealUpperMid`: user owns ≥ 1 clean `Sweaters` or `Hoodies` piece.
   - `hasRealUpperOuter`: user owns ≥ 1 clean `Jackets` piece.
   - `hasRealLower`: user owns ≥ 1 clean `LOWER_BODY` piece (`Jeans`, `Pants`, `Shorts`, or custom lower types).
2. **Role-by-role backfill rules (real pieces always win in their role)**:
   - **Completely empty clean wardrobe (`realPool.isEmpty()`)**: return all 8 default virtual pieces (`UPPER_BASE`, `UPPER_MID`, `UPPER_OUTER`, `LOWER`, and `HEAD`).
   - **Missing body foundation**:
     - If `!hasRealUpperBase && !hasRealFullBody` (for example the user has only added `Jeans` or a `Jacket` so far): backfill `[Default T-Shirt, Default Shirt]`.
     - If `!hasRealLower && !hasRealFullBody` (for example the user has only added a `T-Shirt` or `Sweater` so far): backfill `[Default Jeans, Default Shorts]`.
   - **Missing weather-critical upper insulation when needed**:
     - Let `needsMidOrOuter = tempC < 14.0 || (isRainy && tempC < 22.0) || idealWarmth > 1.10`.
     - Let `needsHeavyStack = tempC < 8.0 || idealWarmth > 1.55`.
     - If `needsMidOrOuter && !hasRealUpperMid && !hasRealUpperOuter`: backfill `[Default Sweater, Default Hoodie, Default Jacket]` so a user who has only added a summer T-shirt + jeans still gets sensible layered guidance on a 3 °C or rainy day alongside their own T-shirt and jeans.
     - If `needsHeavyStack && hasRealUpperMid != hasRealUpperOuter`: backfill the missing half (`[Default Jacket]` if they only have a sweater, or `[Default Sweater, Default Hoodie]` if they only have a jacket) so `< 8 °C` winter suggestions can still form a 3-layer stack around their real pieces.
   - **Headwear (`Default Cap`)**: backfilled **only** when `realPool.isEmpty()`, so once a user begins curating their own wardrobe, optional headwear is never injected unless they own a cap.
3. **Real-piece tie-break preference**:
   - When two candidates achieve nearly identical `comfort.combinedScore` (within `REAL_PIECE_TIE_MARGIN = 0.05` comfort points) or tie in `ExplorationPolicy`, rank the candidate with **fewer virtual default pieces** (`candidate.pieces.count { it.isDefaultPiece }`) higher so the user's own garments take centre stage immediately.

---

## 5. Implementation phases

### Phase 1 — Offline prior fitting tool & `PopulationPrior.kt`

**Files to create / modify**:
- `tools/default-dataset/fit_population_prior.py` (new offline script)
- `shared/src/data/recommendation/WarmthEncoding.kt` (add `"Shorts" to 0.20`)
- `shared/src/data/recommendation/PopulationPrior.kt` (new internal object)

**Steps**:
1. Add `"Shorts" to 0.20` to `WarmthEncoding.typeWarmthByName`.
2. Implement `tools/default-dataset/fit_population_prior.py`:
   - Parse `merge_kit.zip` (`source.json`, `source.csv`) and `browser_reviews/jsons/*.json` (unwrapping `0101-0110.json`).
   - Run the deterministic `comparison_id` Stratified Group Split (`70/15/15`), assert zero `comparison_id` overlap across splits, fit `FeatureScaler`, `ratingMean` ($d = 10$), and `thermalMean` ($d = 10$) + `thermalThreshold` on the training split, select regularisation / $\tau$ on validation, and print held-out test metrics (MAE, RMSE, ordinal log loss, Brier score, `one_layer` and `precipitation` pair concordance) plus formatted Kotlin constants.
3. Create `PopulationPrior.kt` in `shared/src/data/recommendation/`:
   - Store `scaler: FeatureScaler`, `ratingMean: DoubleArray` (size 10), `thermalMean: DoubleArray` (size 10), and `thermalThreshold: Double`.
   - Expose `val defaultDecodedModel: DecodedModel` (`dataRevision = 0L`, `activePieceIds = emptyList()`, `observationCount = 0`, diagonal covariances from `BayesianRatingModel.defaultPriorVariances(10)` and `BayesianThermalModel.defaultPriorVariances(10)`).
   - Expose `fun idealWarmth(tempC: Double, isRainy: Boolean, model: DecodedModel = defaultDecodedModel): Double` solving for the `totalWarmth` that centres the prior/model latent thermal sensation at `0.0` (clamped to `[0.20, 2.80]`), shifting smoothly as the user's personal thermal intercept `model.thermalPosterior.mean[0]` updates.

### Phase 2 — Default SVG resources & `DefaultWardrobeCatalogue.kt`

**Files to create**:
- `tools/default-dataset/prepare_default_svgs.py` (new asset normalisation script)
- `shared/composeResources/drawable/default_cap.svg`, `default_hoodie.svg`, `default_jacket.svg`, `default_jeans.svg`, `default_shirt.svg`, `default_shorts.svg`, `default_sweater.svg`, `default_t_shirt.svg`
- `shared/src/data/recommendation/DefaultWardrobeCatalogue.kt` (new pure-domain catalogue & role backfill helper)

**Steps**:
1. Run `prepare_default_svgs.py` against `/home/ondermic/Downloads/clothing_SVGs/` to write the 8 normalised `default_*.svg` files into `shared/composeResources/drawable/`.
2. Implement `DefaultWardrobeCatalogue.kt` (pure Kotlin, zero Compose UI imports so common unit tests exercise it directly):
   - Define the 8 virtual `ClothingPiece` definitions (`id = -1L..-8L`, `imagePath = "default:<slug>"`), `val ClothingPiece.isDefaultPiece: Boolean`, `effectiveTypeMap(clothingTypes)`, `fallbackTypeById`, and `augmentConstructedPool(...)` implementing Section 4.3.

### Phase 3 — Recommender, candidate construction & `combinedScore` wiring

**Files to modify**:
- `shared/src/data/recommendation/RecommendationEngine.kt`
- `shared/src/data/recommendation/BayesianComfortModel.kt`
- `shared/src/data/recommendation/CandidateGenerator.kt`
- `shared/src/data/recommendation/Scoring.kt`
- `shared/src/data/recommendation/ExplorationPolicy.kt`
- `shared/src/data/recommendation/TemperatureDistance.kt`

**Steps**:
1. **Modes (`RecommendationEngine.kt` & `ExplorationPolicy.kt`)**:
   - Add `PRIOR` to `RecommendationMode` and `RecommendationSource`, and `POLICY_PRIOR = "POPULATION_PRIOR_V1"` to `ExplorationPolicy`.
   - Update `RecommendationEngine.activeMode(surveyedCount: Int, hasTrainedModel: Boolean): RecommendationMode`:
     - `surveyedCount >= MODEL_MIN_SURVEYED && hasTrainedModel -> RecommendationMode.MODEL`
     - `surveyedCount >= 1 -> RecommendationMode.HEURISTIC`
     - `else -> RecommendationMode.PRIOR`
   - Keep `prepareContext` returning `RecommendationMode.FALLBACK` when `input.tempC == null`. When `input.tempC != null` and `decodedModel == null`, pass `PopulationPrior.defaultDecodedModel` in `RecommendationScoringContext` while keeping `effectiveSurveyed = 0`.
   - Update `RecommendationEngine.groupsFor` to check `typeById[piece.typeId] ?: DefaultWardrobeCatalogue.fallbackTypeById[piece.typeId]`.
2. **Prior-anchored training (`BayesianComfortModel.kt`)**:
   - Update `BayesianModelTrainer.replayFromPrior` to standardise with `PopulationPrior.scaler` and initialise `rating` and `thermal` posterior means from `PopulationPrior.ratingMean` and `PopulationPrior.thermalMean` (padded with `0.0` for active personal piece slots `10..(10 + M - 1)`), keeping `defaultPriorVariances(dimension)` as the starting covariance.
   - Ensure `FeatureExtractor.selectActivePieceIds` ignores any negative `piece.id < 0L` defensively (though virtual pieces never enter `OutfitEntryWithPieces`).
3. **3-layer construction, role backfill & core diversity (`CandidateGenerator.kt` & `ExplorationPolicy.kt`)**:
   - Route `CandidateGenerator.generate` to `fallbackConstructed` **only** when `context.mode == RecommendationMode.FALLBACK` (`input.tempC == null`).
   - In `constructedCandidates`:
     - Compute `ideal = Scoring.idealWarmth(context)` using `context.decodedModel`.
     - Build `augmentedPool = DefaultWardrobeCatalogue.augmentConstructedPool(context.pool, context.typeById, tempC, input.isRainy, ideal)`.
     - Split upper layers into three clean roles matching `outfit_review_pipeline.py`: `BASE` (`T-Shirts`, `Shirts`, custom upper), `MID` (`Sweaters`, `Hoodies`), and `OUTER` (`Jackets`). Allow `base` alone, `base + mid`, `base + outer`, `mid` alone (if no base), and—when `tempC < 8.0 || ideal > 1.55`—`base + mid + outer`! Offer `mid`/`outer` whenever `tempC < 14.0 || (input.isRainy && tempC < 22.0) || ideal > 1.10`.
     - In `combinationsOf`, when `options.feet.isNotEmpty()`, include `options.feet` on every constructed outfit rather than prepending barefoot `emptyList()`.
     - When `context.mode == RecommendationMode.PRIOR` (or in `HEURISTIC` outside the surveyed temperature range), attach `RecommendationEngine.bandSuggestion(tempC)` to Slot 1 after ranking (or on constructed candidates when appropriate) so the weather summary card remains visible at onboarding.
   - In `ExplorationPolicy.selectSlate`:
     - Prefer distinct core body combinations (`UPPER` + `LOWER` + `FULL_BODY` sorted IDs) when filling Slots 1–3 before backfilling with headwear/accessory variants of an already-selected body core.
4. **Combined thermal + rating scoring (`Scoring.kt` & `TemperatureDistance.kt`)**:
   - In `Scoring.evaluateCandidate`: enable `useTrainedModel` whenever `model != null && tempC != null && !isSelfieOnly && context.mode != RecommendationMode.FALLBACK` (which now includes `PRIOR`, trained `HEURISTIC`, and `MODEL`), and set `rawScore = comfort.combinedScore`!
   - Apply a tiny tie-break nudge `- VIRTUAL_PIECE_PENALTY * virtualPieceCount` (for example `0.02` per virtual piece) so that when a real piece and a backfilled virtual piece have near-identical comfort scores, the user's real garment wins cleanly.
   - Update `priorIdealWarmth(tempC, isRainy)` and `Scoring.idealWarmth` (when `trainingPoints` is empty or `isOutsideSurveyedRange` is true) to delegate to `PopulationPrior.idealWarmth(tempC, isRainy, model)` instead of returning `DEFAULT_IDEAL_WARMTH = 3.0` or the uncalibrated `3.6 - 0.12 * tempC` curve.

### Phase 4 — UI vector card rendering (`shared/src/ui/`)

**Files to create / modify**:
- `shared/src/ui/wardrobe/DefaultClothingIcons.kt` (new focused mapper composable)
- `shared/src/ui/wardrobe/ClothingCard.kt`
- `shared/src/ui/recommendation/CandidateGroupRow.kt`

**Steps**:
1. Create `DefaultClothingIcons.kt` in `shared/src/ui/wardrobe/`:
   - Map `"default:t_shirt"` → `Res.drawable.default_t_shirt`, `"default:shirt"` → `Res.drawable.default_shirt`, `"default:sweater"` → `Res.drawable.default_sweater`, `"default:hoodie"` → `Res.drawable.default_hoodie`, `"default:jacket"` → `Res.drawable.default_jacket`, `"default:jeans"` → `Res.drawable.default_jeans`, `"default:shorts"` → `Res.drawable.default_shorts`, `"default:cap"` → `Res.drawable.default_cap`.
   - Expose `@Composable fun rememberDefaultClothingPainter(imagePath: String): Painter?` calling `painterResource(drawable)`.
2. Update `ClothingCard.kt`:
   - Check `val defaultPainter = rememberDefaultClothingPainter(clothing.imagePath)` before `loadImagePainter(clothing.imagePath)`.
   - When `defaultPainter != null`, render `Image` with `ContentScale.Fit` and `Modifier.fillMaxSize().padding(18.dp)` over a subtle `MaterialTheme.colorScheme.surfaceContainerLow` card background so the entire garment illustration sits cleanly above `NameOverlay`, plus a compact top-start pill badge (styled identically to `SponsoredBadge` in `SponsoredClothingCard.kt`, using `tertiaryContainer` / `onTertiaryContainer`) indicating a sample/default piece not yet in the user's wardrobe.
3. Update `CandidateGroupRow.kt`:
   - In `GroupCard`, pass `onLaundryClick = if (piece.isDefaultPiece) null else onMarkLaundry` so virtual SVG pieces never display a laundry button or open `PieceLaundryDialog`, while real user pieces retain their exact laundry badge and callback.

### Phase 5 — Evaluation suite, unit tests, JVM UI tests & multi-target verification

**Files to create / modify**:
- `shared/test/data/recommendation/PopulationPriorColdStartTest.kt` (new)
- `shared/test/data/recommendation/DefaultWardrobeAdaptationTest.kt` (new)
- `shared/test/data/recommendation/EvaluationHarness.kt` (extend with `PRIOR_COLD_START` & identical-wardrobe benchmark)
- `shared/test/data/recommendation/RecommendationEngineTest.kt` & `WarmthEncodingTest.kt` (update Day-0 mode test from `FALLBACK` with forecast to `PRIOR`, keep `tempC = null -> FALLBACK` test)
- `shared/test@jvm/ui/recommendation/RecommendationContentTest.kt` (add virtual SVG card vs real card laundry-badge semantics test)

**Phase 5 review.** JVM passed 304 of 309 tests and Android passed 229 of 234. Both targets reported the same five failures. The offline evaluation reproduced the shipped prior and passed its held-out comparisons. The few-shot and mixed-card laundry checks passed, as did lint and the desktop, Android and WebAssembly release builds. Phases 6–8 are planned follow-up work.

### Phase 6 — Correct weather-dependent ranking before the first survey

The dry, empty-wardrobe winner at 4 °C was a cap, T-shirt, jacket and jeans. It lacked the expected mid-layer. At 28 °C the first outfit still included jeans, although a shorts outfit reached Slot 2. In rain, the 4 °C winner was lighter than the 15 °C winner across all three benchmark wardrobes.

| Wardrobe | Slot 1 warmth at 4 °C, rain | 15 °C, rain | 28 °C, rain |
| --- | ---: | ---: | ---: |
| Empty, using the default catalogue | 0.60 | 1.54 | 0.36 |
| 24 personal garments | 1.00 | 1.16 | 0.18 |
| Same wardrobe plus a summer dress | 1.00 | 1.22 | 0.72 |

1. Reproduce the dry and rainy cases through `RecommendationEngine.recommendSlate`. For the winner and the expected alternative, trace the body pieces through role selection, the constructed-candidate limit, scoring and slate selection. Establish whether the expected outfit reached scoring in each case.
2. Where an outfit drops out before scoring, correct the pruning or enumeration in `CandidateGenerator`. Where it reaches scoring, compare its rating mean, probability of a perfect thermal verdict, uncertainty penalty and virtual-piece penalty with the winner’s. Check for ties at the score floor and inspect how `ExplorationPolicy` resolves them. Use the evidence to correct the responsible step across wardrobes and forecasts while retaining combined comfort scoring.
3. **Acceptance.** On an empty wardrobe, Slot 1 includes a base, sweater or hoodie, jacket and jeans at 4 °C dry, and a light top and shorts at 28 °C dry. For each wardrobe in the table, Slot 1 warmth strictly decreases from 4 to 15 to 28 °C in both dry and rainy conditions. Run `DefaultWardrobeAdaptationTest` and `PopulationPriorColdStartTest` in full, including their checks for three distinct body combinations, personal garments replacing defaults and adaptation after the first survey.

### Phase 7 — Recover personalised rating accuracy

| Failing benchmark | Phase 5 rating MAE | Existing acceptance criterion |
| --- | --- | --- |
| `BayesianComfortModelTest`, cold-sensitive persona | Bayesian 0.5711, ridge 0.4981 | Bayesian MAE ≤ ridge MAE + 0.05, and below heuristic MAE |
| `GarmentResidualsTest`, unseen combinations of familiar garments | Bayesian 0.6876, heuristic 0.5773 | Bayesian MAE strictly below heuristic MAE |

1. Reproduce the seed-42 chronological persona benchmark and the separate 32-training-entry, six-outfit holdout in `EvaluationHarness`. Trace the predicted **rating mean** used for MAE. Compare the harness with production inference at zero surveys and after replaying the same genuine survey history. Keep each prediction independent of the observation being scored.
2. Break down the rating error by survey count and outfit. Compare predictions from the fixed population prior, the updated core coefficients and the personal garment residuals to locate where the error grows. Check that training and prediction use the same scaler and rating baseline. Correct the first demonstrated discrepancy. If model parameters need calibration, select them on training and validation data and reserve held-out observations for evaluation.
3. **Acceptance.** Both benchmarks meet their existing limits using full-precision values. Run both test classes in full so that later assertions also execute, including thermal calibration, weather reversal and latency. Recheck the phase 6 slates and the few-shot tests whenever shared model code changes.

### Phase 8 — Verify the fixes together

1. Run the full shared JVM and Android suites against the same revision. All five phase 5 failures must pass on both targets with the existing fixtures and thresholds. Confirm the JVM mixed-card laundry callback still passes.
2. Repeat the offline evaluation in §6 with the original group split. Record rating MAE, thermal Brier score, ordinal log loss and one-layer pair concordance against both baselines. If the population prior changed, verify that the fitter reproduces the shipped coefficients.
3. Run the desktop, Android and WebAssembly release build commands and the lint gate in §6. Record the test totals, the updated warmth and MAE measurements from phases 6 and 7, and all gate results for review.

#### Phase 8 verification results

Verified revision `7b2df6a`. All five Phase 5 failures passed on both targets with the existing fixtures and thresholds. The JVM mixed-card test also passed. It clicked the real garment’s laundry action, verified the callback and checked that the virtual garment had no laundry action.

| Gate | Result |
| --- | --- |
| `./kotlin test -m shared -p jvm -p android` | JVM 309/309 passed, Android 234/234 passed. No skips or failures. |
| `./kotlin build -m desktopApp -m androidApp` | Desktop JVM compilation and Android debug APK build passed. |
| `./kotlin build -m webApp -p wasmJs -v release` | WebAssembly release build passed. |
| `./tools/lint.sh .` | ktlint and detekt passed. |

The build output included an unused-expression warning in `DefaultWardrobeCatalogue.kt` and a WebAssembly KLIB loader warning for `ktor-client-js-wasm-js`. Both build commands exited successfully.

The offline fitter used the original seed-42 split of 700 training, 150 validation and 150 test walks (584, 125 and 125 groups respectively). The group and comparison-ID overlap checks passed. The fitted scaler, rating and thermal means, and thermal threshold matched all shipped constants.

| Held-out method | Rating MAE | Thermal Brier score | Ordinal log loss | One-layer pair concordance |
| --- | ---: | ---: | ---: | ---: |
| Population prior | 0.7735 | 0.4218 | 0.6803 | 8/10 (80%) |
| Hand-tuned prior | 1.5243 | 0.9504 | 2.4533 | 4/10 (40%) |
| Legacy fallback (neutral proxy) | 1.0400 | 0.6667 | 1.0986 | 0/10 (0%) |

The following Slot 1 `totalWarmth` values came from the existing JVM weather-reversal fixture. All six rows decreased strictly. The empty-wardrobe dry picks passed the layer and jeans checks at 4 °C and the light top and shorts check at 28 °C. Both suites also passed the body-combination diversity, wardrobe adaptation and first-survey checks.

| Wardrobe | Forecast | 4 °C | 15 °C | 28 °C |
| --- | --- | ---: | ---: | ---: |
| Empty, using the default catalogue | Dry | 2.050 | 0.600 | 0.300 |
| Empty, using the default catalogue | Rain | 2.110 | 1.540 | 0.360 |
| 24 personal garments | Dry | 1.675 | 0.760 | 0.200 |
| 24 personal garments | Rain | 1.750 | 1.160 | 0.200 |
| Same wardrobe plus a summer dress | Dry | 1.675 | 0.760 | 0.200 |
| Same wardrobe plus a summer dress | Rain | 1.750 | 1.220 | 0.720 |

The existing JVM benchmarks produced the following rating MAEs. The assertions used full precision. The cold-sensitive Bayesian MAE was within 0.05 of ridge and below the heuristic, and the unseen-combinations Bayesian MAE was below the heuristic. Both platforms also passed the benchmarks’ thermal calibration, weather reversal and latency assertions.

| Phase 7 benchmark | Bayesian | Ridge | Heuristic |
| --- | ---: | ---: | ---: |
| Cold-sensitive persona | 0.545058 | 0.498077 | 1.044481 |
| Warm-running persona | 0.554332 | 0.532785 | 1.021434 |
| Rain-averse persona | 0.731033 | 0.698324 | 1.010494 |
| Six unseen combinations of familiar garments | 0.554443 | — | 0.577292 |

---

## 6. Evaluation & test verification plan

All tests MUST follow [AGENTS.md](../AGENTS.md) (no static-text assertions; fakes for DAOs; `MaterialSymbolsRenderingScope` wrapper in JVM UI tests only):

1. **Leak-free offline split & counterfactual benchmark (`fit_population_prior.py` + `PopulationPriorColdStartTest.kt`)**:
   - Assert zero overlap of `comparison_id` between train, validation, and test splits.
   - Verify on held-out test walks that `PopulationPrior` beats both legacy `FALLBACK` and the uncalibrated hand-coded prior (`3.6 - 0.12 * tempC`) on Rating MAE, Thermal Brier score, ordinal log loss, and `one_layer` counterfactual pair concordance.
2. **Head-to-head cold-start benchmark on identical wardrobes & forecasts (`EvaluationHarness.kt`)**:
   - Evaluate legacy `FALLBACK` (`fallbackConstructed`) vs `PopulationPrior` (`RecommendationMode.PRIOR`) across deterministic wardrobes (both with and without `Dresses`, using personal IDs `1L..25L`) across `−5, 4, 12, 18, 26, 32 °C` × dry/rainy:
     - Assert **zero dress-lockout** at `< 10 °C` when trousers and outerwear exist alongside a summer dress.
     - Assert **100% weather-reversal monotonicity**: on the exact same wardrobe (and on the 0-garment default catalogue!), Slot 1 `totalWarmth` strictly decreases from `4 °C` → `15 °C` → `28 °C`, returning 3 distinct core outfits instead of 1 random outfit.
3. **Zero-wardrobe → partial-wardrobe → full-wardrobe adaptation (`DefaultWardrobeAdaptationTest.kt`)**:
   - **Empty wardrobe (`wardrobePieces = emptyList()`, `clothingTypes = emptyList()`, `tempC = 4.0` and `28.0`)**: returns 3 wearable `PRIOR` candidates composed of virtual pieces (`id < 0L`), selecting `Jacket + Sweater/Hoodie + Jeans` at `4 °C` and `T-Shirt/Shirt + Shorts` at `28 °C`, while `OutfitDao` and `ClothingDao` remain empty.
   - **Adding first top (`realTee`, `id = 1L`)**: `Default T-Shirt` and `Default Shirt` disappear from Upper Base; suggestions immediately combine `realTee` (`id = 1L`) with virtual `Default Jeans`/`Default Shorts` (`id < 0L`).
   - **Adding bottoms & outerwear (`realJeans`, `realJacket`)**: virtual defaults step aside completely (`candidates.flatMap { it.pieces }.none { it.isDefaultPiece }`).
   - **Laundry isolation**: marking a piece in a logged journal entry as dirty still skips or replaces using **real** clean pieces only (`loggedEntry` never absorbs `id < 0L` pieces).
4. **Few-shot personalisation (`k = 0, 1, 2, 3, 5, 10` surveys in `PopulationPriorColdStartTest.kt`)**:
   - Simulate `runs_cold` (`TOO_COLD`) and `runs_hot` (`TOO_WARM`) wearers starting from `PopulationPrior`:
     - Verify Slot 1 recommended `totalWarmth` shifts upward for `runs_cold` and downward for `runs_hot` **already at `k = 1`** and monotonically further at `k = 2, 3, 5`.
     - Ablate `comfort.combinedScore` vs `comfort.rating.mean` on a single `(score = 2, verdict = TOO_COLD)` observation to prove `combinedScore` is what unlocks `k = 1` directional adaptation.
     - Assert `modelState == null` at `k = 0`, `decoded.observationCount == k` for `k >= 1`, and `decoded.activePieceIds` never contains negative or synthetic IDs.
5. **JVM Compose UI semantics (`RecommendationContentTest.kt`)**:
   - Render `RecommendationContent` with a mixed candidate containing one virtual default piece (`id = -1L`, `imagePath = "default:t_shirt"`) and one real piece (`id = 1L`, `name = "My Jeans"`): assert both cards render without error, the real piece exposes its `"Mark My Jeans in laundry"` action semantics, and the virtual piece omits the laundry action (`onAllNodesWithContentDescription("Mark T-Shirt in laundry")` is empty).
6. **Build & lint gates**:
   ```bash
   ./kotlin test -m shared -p jvm -p android
   ./kotlin build -m desktopApp -m androidApp
   ./kotlin build -m webApp -p wasmJs -v release
   ./tools/lint.sh .
   ```

---

## 7. What synthetic reviews demonstrate vs what requires real-user validation

- **Demonstrated offline by the 1,000 synthetic reviews**:
  - Fixing cold-start bugs (`fallbackConstructed` single random pick, `hasFullBody` dress lockout, missing `"Shorts"` weight, `3.0` zero-survey `idealWarmth`, and the `WarmthEncoding` vs `priorIdealWarmth` scale mismatch).
  - Leak-free generalisation across `comparison_id` groups, directional consistency on `one_layer` and `precipitation` counterfactual pairs, smooth transition from virtual SVG garments to real user garments, mathematical `k = 1..5` adaptation mechanics, and `< 16 ms` ranking latency across all 5 KMP targets.
- **Requires validation with real users**:
  - **Outdoor-walk vs indoor-commute bias**: every synthetic review in `browser_reviews` roleplayed a 30–60 minute outdoor walk without an umbrella (`outfit_review_pipeline.py`); real users commuting into heated or air-conditioned buildings may prefer slightly lighter or less rain-armoured defaults.
  - **Within-type garment spread & missing material tags**: `"Jackets"` spans ultralight shells to winter parkas under a single built-in type, and real users frequently leave `Material.UNKNOWN` until personal wearings (`MIN_PIECE_OBSERVATIONS = 2`) separate individual items.
  - **Style & formality coherence**: zone rules guarantee structural wearability (`UPPER` + `LOWER` vs `FULL_BODY`), whereas colour/formality harmony on real wardrobes requires user selection feedback.
  - **Empirical noise calibration**: real within-user rating noise ($R$), selective survey reporting, and seasonal acclimatisation determine final tuning of $\Sigma_{\text{personal}}$, $\tau$, and `ALPHA_THERMAL_WEIGHT`.
