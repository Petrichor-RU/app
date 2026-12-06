# Default Dataset, Per-Piece Warmth, and Review Pipeline Improvement Plan

Date: 5 December 2026  
Branch target: `PET-45-Implement-a-default-dataset` (Room schema `v5 → v6`)  
Status: **Design agreed — ready for implementation**

---

## 1. Goals and Agreed Decisions

This plan captures the full design settled across our review of the Suggestions tab, default dataset logic, `PopulationPrior` fitting, per-piece thermal modelling, and synthetic review generation:

1. **Remove clothing text suggestions from the Suggestions tab**: Recommendations are communicated through garment pictures (user photos + default illustrations with their existing `"Sample"` badge and name overlay). Remove `OutfitCandidate.generalSuggestion`, `RecommendationEngine.bandSuggestion`, `SlateSelector.withPriorSummary`, and `RecommendationSlotCard`. Show a plain `BoxMessage` (`"No forecast available — check the Weather tab"`) only when no forecast is available and there are no logged outfits.
2. **Fix `FULL_BODY` warmth double-counting**: In `WarmthEncoding.zoneWarmth`, divide a multi-zone piece's warmth equally across its covered zones (`warmth / coveredZones.size`). This fixes the root cause of the negative `lower_std` weight in `PopulationPrior` (where `Dresses` counted `0.90 * mat` onto *both* `UPPER` and `LOWER`, doubling to `1.80 * mat`).
3. **Add optional per-piece thermal warmth (`warmthLevel: Int?` in `1..5`)**: A clothing type + material pair does not uniquely determine insulation (e.g. a thin polyester windbreaker vs an insulated polyester winter parka, or a thin cotton dress shirt vs a heavy cotton flannel overshirt). Storing an optional `1..5` warmth level (`Very light` … `Very warm`) on `ClothingPiece` improves both personalised ratings and weather-specific default garments, while falling back cleanly to `type.warmth * materialWarmth` when unset.
4. **Move `PopulationPrior` fitting into Kotlin (JVM tooling & drift-guard test)**: Keep the 32 pre-computed constants in `PopulationPrior.kt` (zero runtime cost and zero app bundle bloat across Android, iOS, Desktop, and WasmJS), while moving the fitter into Kotlin so it directly calls production `BuiltInClothingTypes`, `WarmthEncoding`, `FeatureExtractor`, and `LinearAlgebra` — eliminating Python/Kotlin duplication and guarding against drift via a self-contained JVM sync test.
5. **Refine default garment templates and layering thresholds**: Raise `MID_OR_OUTER_MAX_TEMP_C` and sample `Shorts` minimum dry temperature to `18.0 °C`, and leverage `warmthLevel` on `DefaultGarmentTemplates` (including targeted warmth variants such as `Light Jacket` `2/5` Polyester vs `Winter Jacket` `5/5` Wool reusing the jacket PNG until dedicated artwork such as `Coat` is added).
6. **Upgrade and version-control the synthetic review pipeline (Two-Phase Rollout)**:
   - **Phase 1 (Immediate, zero LLM cost)**: Land all app changes, Kotlin fitter, drift-guard test, and upgraded review pipeline under `tools/default-dataset/review-pipeline/`, bootstrapping the compact dataset from the existing 1,000 walks (v5 type remap + each item's `warmth_score` mapped to `warmthLevel`).
   - **Phase 2 (Fresh v2 dataset run)**: Run the upgraded pipeline to generate **2,000+ walks** stratified across 4 balanced temperature bands (`-10..5 °C`, `5..14 °C`, `14..22 °C`, `22..35 °C`, ~30% rainy), all 27 built-in types, explicit `app_material` + `warmth_level` prompts, and 4 counterfactual pair types (`one_layer`, `precipitation`, `warmth_level`, `material`), then export the updated compact dataset and re-fit `PopulationPrior.kt`.

---

## 2. Phase 1 — App, Prior Fitter, and Review Pipeline Code

### 2.1 Remove Text Suggestions from Suggestions Tab & Engine

- **`shared/src/data/recommendation/RecommendationEngine.kt`**
  - Remove `generalSuggestion: String?` from `OutfitCandidate`.
  - Remove `RecommendationEngine.bandSuggestion(...)` and the unused `COLD_BAND_MAX_C` / `COOL_BAND_MAX_C` / `MILD_BAND_MAX_C` / `WARM_BAND_MAX_C` constants.
- **`shared/src/data/recommendation/SlateSelector.kt`**
  - Remove `withPriorSummary(...)`.
  - Simplify `CandidateDedupKey` by removing `PartialSuggestion` and `SuggestionOnly`.
- **`shared/src/data/recommendation/ConstructedCandidateBuilder.kt`**
  - Remove `suggestionCandidate(...)` and `bestPartialPieces(...)`.
  - Return `emptyList()` when `tempC == null`, `pool.isEmpty()`, or no complete core outfit can be constructed (in production, `DefaultWardrobeCatalogue` always backfills missing roles whenever `tempC != null`, so complete visual outfits are always constructed).
- **`shared/src/data/recommendation/Scoring.kt`**
  - Remove `generalSuggestion` checks in `evaluateCandidate(...)` and `fallbackRank(...)`; update KDoc.
- **`shared/src/ui/recommendation/RecommendationSlotCard.kt`**
  - Delete file.
- **`shared/src/ui/recommendation/CandidatePager.kt` & `RecommendationScreen.kt`**
  - Remove `RecommendationSlotCard` rendering from `CandidatePage`.
  - Keep `DefaultPieceBadge` (`"Sample"`) and `NameOverlay` on `ClothingCard` untouched.
  - Pass `hasForecast: Boolean` (`dayWeather.tempC != null`) to `CandidatePager`. When `candidates.isEmpty()`:
    - `!hasForecast` → `BoxMessage("No forecast available — check the Weather tab")`
    - `hasForecast` → `BoxMessage("No suggestions yet — add pieces in the Wardrobe tab or log an outfit.")`

---

### 2.2 Per-Piece Thermal Warmth (`warmthLevel: Int?`) & `FULL_BODY` Fix

#### Database & Model (`v5 → v6`)
- **`shared/src/data/wardrobe/WarmthLevel.kt`** (new small domain helper / enum or constants):
  - Labels for levels `1..5`:
    - `1` — `Very light`
    - `2` — `Light`
    - `3` — `Medium`
    - `4` — `Warm`
    - `5` — `Very warm`
  - Validation helper (`warmthLevel in 1..5`).
- **`shared/src/data/wardrobe/ClothingPiece.kt`**
  - Add nullable column: `@ColumnInfo(name = "warmth_level") val warmthLevel: Int? = null`.
- **`shared/src/data/database/PetrichorDatabase.kt` & `PetrichorMigrations.kt`**
  - Bump database version `5 → 6`.
  - Add `MIGRATION_5_6`:
    ```sql
    ALTER TABLE `clothing` ADD COLUMN `warmth_level` INTEGER
    ```
  - Register `MIGRATION_5_6` in all four platform builders:
    - `shared/src@android/data/database/PetrichorDatabase.android.kt`
    - `shared/src@ios/data/database/PetrichorDatabase.ios.kt`
    - `shared/src@jvm/data/database/PetrichorDatabase.jvm.kt`
    - `shared/src@wasmJs/data/database/PetrichorDatabase.wasmJs.kt`
  - Add a migration test in `shared/test@jvm/data/database/` verifying `v5 → v6` preserves existing pieces with `warmth_level = NULL` and allows inserting/reading explicit `1..5` values. Update `Migration23Test`, `Migration34Test`, and `PetrichorDatabaseMigrationTest` to include `MIGRATION_5_6`.

#### Warmth Encoding Formula (`shared/src/data/recommendation/WarmthEncoding.kt`)
1. **Per-piece warmth (`WarmthEncoding.warmth(piece, type)`)**:
   - If `type == null`, return `0.0`.
   - Non-thermal types (`type.warmth <= 0.0`, e.g. `Ties`, `Belts`, `Sunglasses`) always return `0.0` even if rated.
   - If `piece.warmthLevel == null`: fallback to `(materialWarmth[piece.material] ?: 0.5) * type.warmth` (preserving exact existing behaviour for unrated items).
   - If `piece.warmthLevel != null` (coerced to `1..5`): use a **zone-calibrated 1–5 lookup table** modulated by a **gentle material nudge (`±8%` around neutral `0.50`)**:
     - Zone base curves (matching the existing numeric scale so rated and unrated pieces interoperate seamlessly):
       - `UPPER_BODY`, `FULL_BODY`: `[0.15, 0.35, 0.55, 0.80, 1.05]`
       - `LOWER_BODY`: `[0.10, 0.23, 0.36, 0.52, 0.65]`
       - `HEADWEAR`, `FOOTWEAR`: `[0.15, 0.32, 0.50, 0.70, 0.90]`
       - `ACCESSORIES` (where `type.warmth > 0.0`): `[0.05, 0.12, 0.20, 0.28, 0.35]`
     - Material nudge: `1.0 + 0.16 * (materialWarmth - 0.50)` (`WOOL 1.00 → 1.08×`, `LEATHER 0.80 → 1.048×`, `COTTON 0.60 → 1.016×`, `POLYESTER/MIX/UNKNOWN 0.50 → 1.00×`, `SILK 0.40 → 0.984×`, `LINEN 0.20 → 0.952×`).
     - Examples:
       - `5/5` Polyester winter parka: `1.05 * 1.00 = 1.05` (no longer crushed to `0.50`!).
       - `2/5` Polyester windbreaker: `0.35 * 1.00 = 0.35`.
       - `3/5` Cotton jeans: `0.36 * 1.016 = 0.366` (aligns cleanly with unrated cotton jeans `0.36`).
       - `1/5` Cotton shorts: `0.10 * 1.016 = 0.102` (aligns with unrated cotton shorts `0.12`).
       - `4/5` Wool sweater: `0.80 * 1.08 = 0.864`.
2. **Multi-zone (`FULL_BODY`) split (`WarmthEncoding.zoneWarmth(...)`)**:
   - Divide a piece's warmth across its covered zones: `warmth(piece, type) / type.supertype.coveredZones.size`.
   - Single-zone pieces (`size == 1`) are unchanged; `FULL_BODY` pieces (`Dresses`, `size == 2`) split warmth 50/50 across `UPPER` and `LOWER` (e.g. a `1/5` linen sundress contributes `~0.07` upper + `~0.07` lower = `~0.14` total instead of `0.18 + 0.18`, and an unrated cotton dress contributes `0.27` upper + `0.27` lower = `0.54` total instead of `1.08`).
3. **Personal & cold-start rating integration**:
   - Because `FeatureExtractor.extractRaw` and `ComfortModel.fit` / `predict` flow through `WarmthEncoding`, setting `warmthLevel` automatically feeds `warmthUpper`, `warmthLower`, `warmthHeadAndFeet`, `totalWarmth`, `temp_std * total_std`, `total_std^2`, and `isRainy * upper_std` — improving both Day-0 prior predictions and personalised ridge regression without increasing feature dimensionality.
   - `UpperRole` resolution (`upperRole` in `WarmthEncoding.kt`): keep `OUTER_TYPE_NAMES` / `MID_TYPE_NAMES` / `suitableWhenWet` first, and for custom types check effective piece warmth so a `5/5` custom outerwear piece is properly classed as `OUTER`.

#### Wardrobe UI
- **`shared/src/ui/wardrobe/AddClothingDialog.kt`**
  - Add an optional `"Warmth (optional):"` dropdown directly below the existing `"Material (optional):"` dropdown, following the identical row + `DropdownMenu` pattern:
    - First item: `"Auto (from type & material)"` → sets `warmthLevel = null`.
    - Items `1..5`: `"1 — Very light"`, `"2 — Light"`, `"3 — Medium"`, `"4 — Warm"`, `"5 — Very warm"`.
  - Pre-populate from `clothing?.warmthLevel` in edit mode; persist onto the saved `ClothingPiece`.
- **`shared/src/ui/wardrobe/ClothingDetailScreen.kt`**
  - In `ClothingDetails`, when `clothing.warmthLevel != null`, show a `DetailRow` (`label = "Warmth"`, `value = warmthLevelLabel(level)`, icon = `MaterialSymbols.DEVICE_THERMOSTAT` or `MaterialSymbols.THERMOSTAT`, ensuring the single `MaterialSymbolsRenderingScope` in `App.kt` covers it).

---

### 2.3 Refine Default Sample Garments & Layering Thresholds

- **`shared/src/data/recommendation/DefaultGarmentTemplates.kt`**
  - Add `warmthLevel: Int` to `DefaultPieceSpec` and populate `ClothingPiece.warmthLevel` in `instantiate(...)`.
  - Use explicit per-piece warmth levels and targeted weather-specific variants reusing the existing 8 bundled PNGs (differentiated clearly by their card name overlay) until dedicated artwork is added:

| ID | Display Name | PNG (`imageKey`) | Type | Role | Material | `warmthLevel` | Effective Warmth |
| --: | --- | --- | --- | --- | --- | --: | --: |
| `-1` | `T-Shirt` | `default:t_shirt` | `T-Shirts` | `UPPER_BASE` | `COTTON` | `1` (Very light) | `0.15` |
| `-2` | `Shirt` | `default:shirt` | `Shirts` | `UPPER_BASE` | `COTTON` | `2` (Light) | `0.36` |
| `-3` | `Sweater` | `default:sweater` | `Sweaters` | `UPPER_MID` | `WOOL` | `4` (Warm) | `0.86` |
| `-4` | `Hoodie` | `default:hoodie` | `Hoodies` | `UPPER_MID` | `COTTON` | `3` (Medium) | `0.56` |
| `-5` | `Light Jacket` | `default:jacket` | `Jackets` | `UPPER_OUTER` | `POLYESTER` | `2` (Light) | `0.35` |
| `-9` | `Winter Jacket` | `default:jacket` | `Jackets` | `UPPER_OUTER` | `WOOL` | `5` (Very warm) | `1.13` |
| `-6` | `Jeans` | `default:jeans` | `Jeans` | `LOWER` | `COTTON` | `3` (Medium) | `0.37` |
| `-7` | `Shorts` | `default:shorts` | `Shorts` | `LOWER` | `COTTON` | `1` (Very light) | `0.10` |
| `-8` | `Cap` | `default:cap` | `Caps` | `HEAD` | `COTTON` | `1` (Very light) | `0.15` |

  - Note on `Light Jacket` vs `Winter Jacket`:
    - `Light Jacket` (`POLYESTER`, `2/5`) handles mild rain (`14–21.9 °C` rainy) and cool transitional days (`12–18 °C`) without over-bundling.
    - `Winter Jacket` (`WOOL`, `5/5`) handles freezing/cold weather (`< 10 °C`, withheld above `12 °C` dry / `14 °C` rainy so it never clutters mild-weather slots).
    - Because both belong to `UPPER_OUTER` and `ConstructedCandidateBuilder` picks at most one outer layer per stack, they never appear together in the same outfit.
- **`shared/src/data/recommendation/DefaultWardrobeCatalogue.kt`**
  - Raise `MID_OR_OUTER_MAX_TEMP_C` from `14.0` to `18.0` so light mid/outer layers (Hoodie, Light Jacket, Sweater) are eligible in cool `14–17.9 °C` dry weather (for both sample and personal wardrobes).
  - Add `SHORTS_MIN_DRY_TEMP_C = 18.0` (raising sample `Shorts` minimum dry temperature from `14.0 °C` to `18.0 °C`, while keeping rainy threshold at `22.0 °C`).
  - Gate `Winter Jacket` (`warmthLevel >= 5`) to cold/cool weather (`tempC < 12.0 || (isRainy && tempC < 14.0)`).

---

### 2.4 Kotlin JVM `PopulationPrior` Fitter, Compact Dataset, and Drift-Guard Test

- **Compact stripped dataset resource** (committed in repo under JVM test resources, verified against Amper's JVM test resource path, e.g. `shared/testResources@jvm/recommendation/population_prior_walks.json`):
  - JSON array of walk records containing only structured training/evaluation fields (no LLM prose or personas):
    ```json
    {
      "sampleId": 1,
      "comparisonId": null,
      "comparisonKind": "single",
      "thermalSensitivity": "average",
      "tempC": 19.0,
      "isRainy": false,
      "comfortScore": 4,
      "thermalSensation": "perfect",
      "outfit": [
        { "type": "Shirts", "material": "UNKNOWN", "warmthLevel": 1 },
        { "type": "Sweaters", "material": "COTTON", "warmthLevel": 2 },
        { "type": "Coats", "material": "MIX", "warmthLevel": 3 }
      ]
    }
    ```
  - **Phase 1 bootstrap**: Exported from `/home/ondermic/default-dataset-attempt/browser_reviews` (`merge_kit.zip` + `jsons/`) using the new exporter script, applying the v5 built-in type remap (`wool_winter_beanie → Beanies`, `waterproof_rain_hat`/`earflap_walking_cap → Hats`, `wool_overcoat`/`trench_coat`/`insulated_ski_parka`/`arctic_expedition_parka → Coats`) and preserving every garment's `warmth_score` (`1..5`) as `warmthLevel`.
- **Kotlin JVM fitter (`shared/test@jvm/data/recommendation/PopulationPriorFitter.kt`)**:
  - Uses `kotlinx.serialization.json` to load `population_prior_walks.json`.
  - Instantiates `ClothingPiece` objects with `typeId` (resolved directly from `BuiltInClothingTypes`), `material` (`Material`), and `warmthLevel` (`Int?`), and extracts raw/core features via production **`FeatureExtractor.extractRaw`** and **`FeatureExtractor.buildCoreFeatures`** — guaranteed zero drift from runtime!
  - Implements deterministic stratified group split by `comparisonId` (70/15/15, seed 42), `FeatureScaler` fitting (ddof = 1), Newton-Raphson MAP ordinal probit thermal fit (using `LinearAlgebra` / small dense solver), ridge rating fit, validation grid search over `(tau, thermalReg)` and `ratingReg`, holdout metrics (MAE, RMSE, ordinal LogLoss, Brier score, accuracy, counterfactual concordance for all present comparison kinds), and formatted Kotlin code output for `PopulationPrior.kt`.
- **Drift-guard & benchmark test (`shared/test@jvm/data/recommendation/PopulationPriorSyncTest.kt`)**:
  - Runs `PopulationPriorFitter.fitFromBundledDataset()`.
  - Asserts holdout metrics strictly beat both `DefaultComfortPrior` (hand-tuned baseline) and neutral fallback, and asserts `thermalWeights[lower_std] > 0.0`.
  - Asserts `PopulationPrior.prior` matches the freshly fitted `FeatureScaler`, `ratingWeights`, and `thermalWeights` within `1e-5` tolerance; on mismatch, prints the exact formatted Kotlin snippet to paste into `PopulationPrior.kt`.
- **`shared/src/data/recommendation/PopulationPrior.kt`**
  - Update the 32 fitted constants to match the Kotlin fitter's output under the new `FULL_BODY` split + `warmthLevel` + v5 feature scale.
- **Retire `tools/default-dataset/fit_population_prior.py`**
  - Remove `tools/default-dataset/fit_population_prior.py` and its `__pycache__` once `PopulationPriorSyncTest` passes.

---

### 2.5 Upgraded Review Pipeline Under `tools/default-dataset/review-pipeline/`

Bring the cleaned-up synthetic review pipeline into this repository under `tools/default-dataset/review-pipeline/` so it stays version-controlled alongside `BuiltInClothingTypes.kt` and `Material.kt`:

```text
tools/default-dataset/review-pipeline/
  README.md                  # End-to-end instructions for Phase 2 generation, validation & export
  app_taxonomy.py            # All 27 BuiltInClothingTypes + 6 supertypes + 8 Material values + warmthLevel 1..5 labels
  wardrobe_catalogue.py      # Expanded ~140+ garment text catalogue covering all 27 types, varied materials & warmth_level 1..5
  generate_walks.py          # Stratified walk generator + counterfactual pairs + batch prompt & merge_kit builder
  validate_batch.py          # Strict JSON schema & batch_id / sample_id validator
  export_compact_dataset.py  # Exports validated reviews -> shared/testResources@jvm/recommendation/population_prior_walks.json
  run_batches.sh             # Batch runner helper (parallel execution with skip-if-valid resume)
```

Key improvements over the legacy scripts in `/home/ondermic/default-dataset-attempt/`:

1. **Full 27-type v5 taxonomy & expanded catalogue (`wardrobe_catalogue.py`)**:
   - Covers all 27 built-in types from `BuiltInClothingTypes.kt`:
     - `UPPER_BODY`: `T-Shirts`, `Shirts`, `Longsleeves`, `Vests`, `Blazers`, `Sweaters`, `Hoodies`, `Jackets`, `Coats`
     - `LOWER_BODY`: `Shorts`, `Skirts`, `Leggings`, `Pants`, `Jeans`, `Joggers`
     - `FULL_BODY`: `Dresses`
     - `FOOTWEAR`: `Sneakers`, `Boots`, `Rain Boots`
     - `HEADWEAR`: `Caps`, `Hats`, `Beanies`
     - `ACCESSORIES`: `Belts`, `Ties`, `Scarves`, `Gloves`, `Sunglasses`
   - Includes deliberate **within-(type, material) warmth variation** so the prior and review model learn how `warmth_level` compensates for `type + material` alone:
     - e.g. `Shirts + COTTON`: ultralight voile (`1/5`), standard oxford (`2/5`), heavy brushed flannel overshirt (`3/5`)
     - e.g. `Jackets + POLYESTER`: ultralight packable windshell (`1/5`), waterproof rain shell (`2/5`), fleece-lined softshell (`3/5`), synthetic down puffer (`4/5`), insulated arctic parka (`5/5`)
     - e.g. `Dresses + COTTON`: breezy sundress (`1/5`), shirt dress (`2/5`), heavy sweatshirt dress (`4/5`)
     - e.g. `Jeans + COTTON`: thin summer denim (`2/5`), everyday midweight jeans (`3/5`), fleece-lined winter jeans (`4/5`)
     - e.g. `Sneakers`, `Boots`, `Rain Boots`, `Beanies`, `Scarves`, `Gloves` with realistic warmth levels (`1..5`) and materials (`COTTON`, `WOOL`, `POLYESTER`, `LEATHER`, `LINEN`, `SILK`, `MIX`, `UNKNOWN`).
2. **Material- and warmth-aware prompt generation (`generate_walks.py`)**:
   - Each garment entry in the review prompt explicitly includes:
     - `clothing_type` and `supertype` (matching `BuiltInClothingTypes.kt`)
     - `app_material` (exact `Material` enum value) alongside fabric construction details (gsm, weave, lining, wind/water resistance, breathability)
     - `warmth_level` (`1/5 Very light` … `5/5 Very warm`) with a clear explanation that `warmth_level` reflects actual insulation/thickness even when `clothing_type + app_material` looks lighter or heavier on paper
   - Prompt instructs the reviewer to evaluate material properties (e.g. cotton chilling when wet, wool retaining warmth when damp, linen breathability, leather wind-blocking, polyester moisture/water resistance) together with `warmth_level` and layering.
3. **App-aligned outfit combiner (`generate_walks.py`)**:
   - Mirrors `ConstructedCandidateBuilder` and `ZoneOptionRules`:
     - Supports 1-, 2-, and 3-layer upper stacks (`BASE`, `MID`, `OUTER`) in cold weather.
     - Samples `Rain Boots` when rainy and `Boots` vs `Sneakers` around `10 °C`.
     - Samples `Beanies` in cold weather, `Caps`/`Hats` in mild/warm weather, `Scarves`/`Gloves` below `15 °C`/`10 °C`, `Sunglasses` when dry and warm, `Ties` with collared shirts, and `Belts` with trousers.
     - Keeps intentional over-/under-dressing offsets (`-12 °C`, `0 °C`, `+12 °C`) so the dataset captures crisp decision boundaries for `too_cold`, `perfect`, and `too_warm`.
4. **Balanced temperature stratification & 4 counterfactual pair types (`2,000+` target walks)**:
   - Replaces raw city-skewed sampling (which gave 44.5% `>= 24 °C` and `-34 °C` outliers) with **4 equal temperature bands (~25% each)**:
     - Cold: `-10..5 °C`
     - Cool: `5..14 °C`
     - Mild: `14..22 °C`
     - Warm: `22..35 °C`
   - Overall precipitation rate ~30% (spread across all 4 bands, including sleet/cold rain and warm rain).
   - Generates **4 counterfactual pair kinds** sharing a `comparison_id` (kept leak-free by `stratified_group_split`):
     1. `one_layer`: adding or removing a mid/outer layer under identical weather & persona.
     2. `precipitation`: identical outfit & persona in dry vs rainy weather.
     3. `warmth_level`: swapping one garment for another of the **same `clothing_type` and `app_material`** but a different `warmth_level` (e.g. `2/5` polyester rain jacket vs `5/5` polyester parka).
     4. `material`: swapping one garment for another of the **same `clothing_type`** and similar role but a different `app_material` (e.g. linen shirt vs wool overshirt, cotton jeans vs wool trousers).

---

## 3. Phase 2 — Fresh v2 Synthetic Dataset Run (2,000+ Walks)

Once Phase 1 is merged and verified:

1. Run `tools/default-dataset/review-pipeline/generate_walks.py --count 2200 --seed 42` to generate ~220 batch prompt files (10 walks per batch) and `source.json`.
2. Execute the batch review runner (`run_batches.sh` / LLM API) and validate every batch with `validate_batch.py` (100% schema pass, zero missing `sample_id`s).
3. Run `export_compact_dataset.py` to overwrite `shared/testResources@jvm/recommendation/population_prior_walks.json` with the new 2,000+ v2 walks.
4. Run `PopulationPriorSyncTest` (or `PopulationPriorFitter` main), paste the newly printed 32 constants into `PopulationPrior.kt`, and re-run `PopulationPriorSyncTest` + `PopulationPriorColdStartTest` + `DefaultWardrobeAdaptationTest`.
5. Record the v2 holdout metrics (including concordance on all 4 counterfactual pair types: `one_layer`, `precipitation`, `warmth_level`, `material`) in `writeups/2026-11-30-DEFAULT-DATASET.md`.

---

## 4. Recommended Default Garment Images to Add Next (Future Artwork Pass)

Keeping the current 8 bundled PNGs (`T-Shirt`, `Shirt`, `Sweater`, `Hoodie`, `Jacket`, `Jeans`, `Shorts`, `Cap`) for Phase 1, the following illustrations give the highest visual completeness for cold-start and partial-wardrobe recommendations:

| Priority | Garment (`BuiltInClothingTypes` type) | Zone / Role | Suggested `warmthLevel` & Material | Why it matters |
| --- | --- | --- | --- | --- |
| **1 (High)** | **Sneakers** (`Sneakers`) | `FOOTWEAR` | `2` (Light), `COTTON` | Default outfits currently have no footwear at all, even though `ZoneOptionRules` supports footwear selection. |
| **2 (High)** | **Coat** (`Coats`) | `UPPER_OUTER` (`< 12 °C`) | `5` (Very warm), `WOOL` | Replaces the temporary shared jacket PNG on `Winter Jacket`, visually separating mild rain jackets from winter coats. |
| **3 (High)** | **Boots** / **Rain Boots** (`Boots`, `Rain Boots`) | `FOOTWEAR` (cold/wet) | `4` (Warm), `LEATHER` / `POLYESTER` | Gives clear cold-weather (`< 10 °C`) and rainy-day footwear cues instead of leaving wet/winter outfits shoeless. |
| **4 (Medium)** | **Beanie** (`Beanies`) | `HEADWEAR` (`< 12 °C`) | `4` (Warm), `WOOL` | Currently `Cap` is the only sample headwear, which feels odd in winter (`0–8 °C`). |
| **5 (Medium)** | **Scarf** (`Scarves`) & **Gloves** (`Gloves`) | `ACCESSORIES` (`<= 15 °C` / `<= 10 °C`) | `3`–`4`, `WOOL` | Completes winter cold-start outfits using `ZoneOptionRules`' existing paired accessory bundles. |
| **6 (Nice-to-have)** | **Longsleeve** (`Longsleeves`) & **Dress** (`Dresses`) | `UPPER_BASE` / `FULL_BODY` | `2` `COTTON` / `1` `LINEN` | Adds transitional-weather base variety (`12–18 °C`) and full-body outfit variety in warm weather. |

---

## 5. Verification Checklist (When Implementing)

- **Unit & Integration Tests (`./kotlin test`)**:
  - `PopulationPriorSyncTest`: passes holdout gates (`MAE`, `LogLoss`, `Brier`, counterfactual concordance, positive `lower_std`) and confirms `PopulationPrior.kt` matches the Kotlin fitter within `1e-5`.
  - `WarmthEncodingTest`: covers `FULL_BODY` 50/50 zone split, `warmthLevel = null` backwards-compatible fallback, `warmthLevel in 1..5` zone-calibrated warmth with ±8% material nudge, and `0.0` invariant on non-thermal accessories.
  - `Migration56Test` + `Migration23Test` + `Migration34Test` + `PetrichorDatabaseMigrationTest`: verify `v5 → v6` adds `warmth_level` cleanly without data loss.
  - `DefaultWardrobeAdaptationTest` & `PopulationPriorColdStartTest`: verify `18 °C` layering/shorts thresholds, `Light Jacket` vs `Winter Jacket` cold/mild separation, and absence of text suggestions.
  - `RecommendationEngineTest`, `CandidateGeneratorTest`, `SlateSelectorTest`: updated for removal of `generalSuggestion` / `bandSuggestion`.
- **JVM Compose UI Tests**:
  - `RecommendationContentTest`: verifies no `RecommendationSlotCard` text advice appears on cold start, default sample cards still render with `"Sample"` badge and name, and plain `BoxMessage` appears when `tempC == null` with no logged outfits.
  - `AddClothingDialog` / `ClothingDetailScreenTest`: verifies optional `"Warmth (optional)"` selection/editing and `"Warmth"` detail row display when set.
- **Lint (`./tools/lint.sh`)**: ktlint + detekt clean, single `MaterialSymbolsRenderingScope` preserved in `App.kt`.
- **Pipeline verification**: run Python syntax/unit check on `tools/default-dataset/review-pipeline/` (`generate_walks.py --dry-run` / small sample test + `validate_batch.py` + `export_compact_dataset.py`).
