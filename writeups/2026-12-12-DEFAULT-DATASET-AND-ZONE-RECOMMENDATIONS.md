# Default Dataset, Population Prior, Zone Recommendations & Suggestions UI Reference

Date: 12 December 2026  
Scope: Consolidated architecture, schema, modelling, dataset tooling, and UI reference for the features implemented across `PET-45`, `PET-49`, and the subsequent code-review cleanup (Room schema `v6`).  
Supersedes the 7 individual planning writeups from 30 November – 12 December 2026.

---

## 1. High-Level Architecture

Petrichor's outfit recommendation system preserves the on-the-fly prior-centred ridge `ComfortModel` (`PET-49`) and layers three capabilities around it:

1. **Population comfort prior (`PopulationPrior`)**: 36 pre-computed Kotlin constants (12 `FeatureScaler` fields + 12 `ratingWeights` + 12 `thermalWeights`) fitted offline in pure Kotlin (`PopulationPriorFitter.kt`) from a 2,560-walk v4 synthetic dataset (`population_prior_walks.json`) and guarded against feature drift by `PopulationPriorSyncTest`.
2. **In-memory virtual sample garments (`DefaultGarmentTemplates`, `DefaultWardrobeCatalogue`, `DefaultClothingIcon`)**: 15 negative-ID sample garments (`-1L..-15L`) that backfill missing body and cold-weather roles during constructed candidate generation when `tempC != null`, retiring automatically as the user adds real pieces. Sample garments (`piece.isDefaultPiece`, i.e. `id < 0L`) never enter Room storage, the Wardrobe tab, outfit logs, laundry replacements, Slot 3 novelty bonuses, or personal model training.
3. **Region-independent recommendation engine**:
   - **Personalisation (`ComfortModel` + `HabitHistory`)**: `ComfortModel.fit(...)` supplies the personalised target warmth (`Scoring.idealWarmth`) split into independent `RegionTargets(upper, lower)`, plus a small capped within-region `pieceAffinity` tie-breaker. `HabitHistory` tracks positively worn style/habit items (`Caps`, `Hats`, `Belts`, `Ties`) within a `±8 °C` window.
   - **Eligibility & assembly (`GarmentEligibility`, `ConstructedCandidateBuilder`, `LoggedCandidateBuilder`)**: `GarmentEligibility` is the single source of truth for `UpperRole`, temperature/rain bounds, and cold-headwear classification across real pieces, sample backfill, and laundry replacement. `ConstructedCandidateBuilder` picks valid upper stacks, lowers, and full-body stacks independently, and selects footwear, headwear, and accessories strictly on their own weather and habit rules.
   - **Region-independent scoring (`Scoring` + `SlateSelector`)**: Upper and lower regions are each scored on `(-∞, 0.0]` (`0.0` = ideal, mismatch `< 0.0`) so neither region can generate a surplus to mask bad warmth in the other, and footwear/headwear/accessories never compensate for torso warmth. `SlateSelector` enforces top-3 core-body diversity and Slot 3 novelty.

```mermaid
flowchart TD
    In["RecommendationInput"] --> Prep["RecommendationEngine.prepareContext"]
    Prep --> CMFit["ComfortModel.fit (targets & piece affinity)"]
    Prep --> Hab["HabitHistory.extract (±8 °C habit items)"]
    Prep --> Tgt["RegionTargets.forModel (upper & lower targets)"]

    Prep --> Build["ConstructedCandidateBuilder (per-region selection via GarmentEligibility)"]
    Prep --> Log["LoggedCandidateBuilder (role & weather-aware laundry replacement)"]

    Build & Log --> Eval["Scoring.evaluateCandidate"]

    subgraph Regions ["Region-Independent Score (each <= 0.0)"]
        SU["scoreUpper (warmth, layering, rain, bounds)"]
        SL["scoreLower (warmth, cool rain, bounds)"]
        Aff["cappedAffinity (within-region tie-break)"]
        SU & SL & Aff --> Final["finalScore (1–5 scale)"]
    end

    Eval --> Regions
    Regions --> Slate["SlateSelector (top-3 core-body diversity + Slot 3 novelty)"]
```

---

## 2. Database Schema (Room v6) & Per-Piece Thermal Warmth

### 2.1 Room Schema v6 (`MIGRATION_5_6`)
- `PetrichorDatabase` is at **version 6** with data preservation enabled (no destructive fallback).
- All four platform builders (`android`, `ios`, `jvm`, `wasmJs`) and full-chain migration tests register the shared `PETRICHOR_MIGRATIONS` array (`MIGRATION_2_3` through `MIGRATION_5_6`) defined in `PetrichorMigrations.kt`.
- `MIGRATION_5_6` adds an optional per-piece warmth column to `clothing`:
  ```sql
  ALTER TABLE `clothing` ADD COLUMN `warmth_level` INTEGER
  ```
- `ClothingPiece` carries `@ColumnInfo(name = "warmth_level") val warmthLevel: Int? = null` alongside `val isDefaultPiece: Boolean get() = id < 0L`.
- `WarmthLevel` defines the type-relative `1..5` scale (`1 — Very light`, `2 — Light`, `3 — Medium`, `4 — Warm`, `5 — Very warm`) and `WarmthLevel.options` for UI pickers.
- In `AddClothingDialog`, the `"Warmth for this type (optional):"` picker is hidden (and its value cleared) for non-thermal types (`selectedType.warmth <= 0.0`). In `ClothingDetailScreen`, the `"Warmth"` detail row is shown only when `warmthLevel != null`.

### 2.2 Built-In Clothing Types (`BuiltInClothingTypes`)
- `BuiltInClothingTypes` exposes named `val` constants for all 27 built-in types (preserving exact seed order `1..27`), public temperature constants (`OUTER_LAYER_MAX_TEMP_C = 19.0`, `COLD_LAYER_MAX_TEMP_C = 12.0`), and `ClothingType.withSupertype(supertype, id)` / `BuiltInClothingTypes.withSupertype(type, id)` helpers.
- `ClothingSupertype` is a fixed built-in set of 6 rows (`id = 1..6`: `UPPER_BODY`, `LOWER_BODY`, `FULL_BODY`, `FOOTWEAR`, `HEADWEAR`, `ACCESSORIES`); users can add new `ClothingType` rows, never supertypes.

### 2.3 Type-Relative Warmth Encoding (`WarmthEncoding`)
- `WarmthEncoding.warmth(piece, type)`:
  - Returns `0.0` if `type == null` or `type.warmth <= 0.0` (e.g. `Belts`, `Ties`, `Sunglasses`).
  - When `piece.warmthLevel == null`: falls back to `materialWarmth * type.warmth`.
  - When `piece.warmthLevel != null` (coerced to `1..5`):
    $$\text{warmth}(\text{piece}, \text{type}) = \text{type.warmth} \times f(\text{warmthLevel}) \times \text{materialNudge}$$
    where $f(1..5) = [0.40, 0.55, 0.70, 0.85, 1.00]$ and $\text{materialNudge} = 1.0 + 0.16 \times (\text{materialWarmth} - 0.50)$ (`±8%` around neutral `0.50`: `WOOL 1.08×`, `LEATHER 1.048×`, `COTTON 1.016×`, `POLYESTER/MIX/UNKNOWN 1.00×`, `SILK 0.984×`, `LINEN 0.952×`).
  - This guarantees every jacket stays strictly warmer than every T-shirt, and every pair of jeans stays strictly warmer than every pair of shorts, while custom database types work automatically without migrations.
- **Multi-zone (`FULL_BODY`) 50/50 split**: `WarmthEncoding.zoneWarmth(...)` divides a piece's warmth by `type.supertype.coveredZones.size`, splitting `Dresses` equally across `UPPER` and `LOWER` so full-body pieces are never double-counted.

---

## 3. 15-Garment Default Catalogue & Role-Coverage Backfill

### 3.1 `DefaultClothingIcon` & Zero-Edit Drawable Drop-In
- `DefaultClothingIcon` (in `shared/src/data/wardrobe/`) is a closed 15-entry enum owning `slug` and `imagePath` (`"default:<slug>"`).
- The UI layer (`ClothingPieceArtwork.kt`) maps `DefaultClothingIcon` to Compose Multiplatform's generated `Res.allDrawableResources["default_<slug>"]`, applies the `surfaceContainerLow` container background, and renders `PhotoPlaceholderIcon` if a pending PNG is not yet bundled — never passing `"default:*"` paths to user photo storage.
- **Bundled PNGs (8)**: `default_t_shirt.png`, `default_shirt.png`, `default_sweater.png`, `default_hoodie.png`, `default_jacket.png`, `default_jeans.png`, `default_shorts.png`, `default_cap.png`.
- **Pending PNGs (7 — drop into `shared/composeResources/drawable/` with zero Kotlin edits)**:
  `default_coat.png`, `default_longsleeve.png`, `default_vest.png`, `default_trousers.png`, `default_beanie.png`, `default_scarf.png`, `default_gloves.png`.
- Once all 7 PNGs are added, remove `pendingDefaultIcons` from `DefaultWardrobeAdaptationTest` to enforce 100% drawable coverage.

### 3.2 `DefaultGarmentTemplates` (15 Virtual Templates)

| ID | Fallback Type ID | Display Name | `DefaultClothingIcon` | `BuiltInClothingTypes` | Role | Material | `warmthLevel` |
| --: | --: | --- | --- | --- | --- | --- | --: |
| `-1` | `-101` | `T-Shirt` | `T_SHIRT` | `T_SHIRTS` | `UPPER_BASE` | `COTTON` | `2` |
| `-2` | `-102` | `Shirt` | `SHIRT` | `SHIRTS` | `UPPER_BASE` | `COTTON` | `3` |
| `-10` | `-110` | `Longsleeve` | `LONGSLEEVE` | `LONGSLEEVES` | `UPPER_BASE` | `COTTON` | `3` |
| `-3` | `-103` | `Sweater` | `SWEATER` | `SWEATERS` | `UPPER_MID` | `WOOL` | `4` |
| `-4` | `-104` | `Hoodie` | `HOODIE` | `HOODIES` | `UPPER_MID` | `COTTON` | `3` |
| `-11` | `-111` | `Vest` | `VEST` | `VESTS` | `UPPER_MID` | `POLYESTER` | `3` |
| `-5` | `-105` | `Light Jacket` | `JACKET` | `JACKETS` | `UPPER_OUTER` | `POLYESTER` | `2` |
| `-9` | `-109` | `Coat` | `COAT` | `COATS` | `UPPER_OUTER` | `WOOL` | `5` |
| `-6` | `-106` | `Jeans` | `JEANS` | `JEANS` | `LOWER` | `COTTON` | `3` |
| `-12` | `-112` | `Trousers` | `TROUSERS` | `PANTS` | `LOWER` | `COTTON` | `2` |
| `-7` | `-107` | `Shorts` | `SHORTS` | `SHORTS` | `LOWER` | `COTTON` | `2` |
| `-8` | `-108` | `Cap` | `CAP` | `CAPS` | `HEAD` | `COTTON` | `2` |
| `-13` | `-113` | `Beanie` | `BEANIE` | `BEANIES` | `HEAD` | `WOOL` | `4` |
| `-14` | `-114` | `Scarf` | `SCARF` | `SCARVES` | `ACCESSORY` | `WOOL` | `3` |
| `-15` | `-115` | `Gloves` | `GLOVES` | `GLOVES` | `ACCESSORY` | `WOOL` | `4` |

### 3.3 Sample Weather Eligibility & Partial-Wardrobe Backfill (`DefaultWardrobeCatalogue`)
- Eligibility is derived directly from `spec.builtInType`:
  - `T-Shirt`, `Shirt`, `Longsleeve` (`UPPER_BASE`): exempt from `minOfferTempC` so they remain year-round base layers.
  - `Jeans`, `Trousers`: always eligible. `Shorts`: `>= 24.0 °C` (dry and rainy).
  - `Sweater`, `Hoodie`, `Vest`: `< 19.0 °C` (`OUTER_LAYER_MAX_TEMP_C`).
  - `Light Jacket`: `< 19.0 °C` dry, `< 22.0 °C` rainy (`GarmentEligibility.RAINY_OUTER_MAX_TEMP_C`).
  - `Coat`: `< 12.0 °C` (`COLD_LAYER_MAX_TEMP_C`, dry and rainy).
  - `Cap`: `>= 12.0 °C` (empty wardrobes only). `Beanie`: `< 12.0 °C`. `Scarf`: `< 15.0 °C`. `Gloves`: `< 10.0 °C`.
- Backfill rules (when `tempC != null`):
  - **Empty clean wardrobe**: injects all weather-eligible samples.
  - **Partial wardrobe**: fills missing `UPPER_BASE`, `LOWER`, and weather-needed `UPPER_MID` / `UPPER_OUTER` roles (counting `FULL_BODY` pieces as both upper-base and lower coverage), backfills `Beanie` below `12 °C` unless the user owns cold-eligible headwear (`GarmentEligibility.isColdHeadwear`, so a summer `Cap` does not suppress `Beanie`), and independently backfills `Scarf` (`< 15 °C`) and `Gloves` (`< 10 °C`) by type.
  - **Full role coverage**: returns the personal pool unchanged (zero sample pieces injected).
  - **Missing forecast (`tempC == null`)**: skips sample augmentation entirely.

---

## 4. 12-Feature Comfort Model, Population Prior & v4 Synthetic Dataset

### 4.1 12-Feature Core Vector (`FeatureExtractor`)
`FeatureExtractor.CORE_FEATURE_COUNT = 12` (`MAX_TOTAL_FEATURES = 63` with up to 20 active types, 7 active materials, and 24 active pieces):

| Index | Core feature | Notes |
| ---: | --- | --- |
| `0` | `1.0` | Intercept |
| `1` | `temp_std` | Standardised feels-like temperature (`°C`) |
| `2` | `isRainy` | `1.0` / `0.0` |
| `3` | `upper_std` | Standardised upper-body warmth (`UPPER` + 50% `FULL_BODY`) |
| `4` | `lower_std` | Standardised lower-body warmth (`LOWER` + 50% `FULL_BODY`) |
| `5` | `headFeet_std` | `HEAD + 0.20 * FEET + warm ACCESSORIES` (`Scarves`, `Gloves`) |
| `6` | `layers_std` | Standardised upper-body layer count |
| `7` | `temp_std * total_std` | Temperature × `(upper + lower)` warmth interaction |
| `8` | `total_std^2` | Quadratic total-warmth curvature |
| `9` | `isRainy * upper_std` | Rain × upper-warmth interaction |
| `10` | `temp_std^2` | Quadratic temperature comfort curve |
| `11` | `temp_std * headFeet_std` | Temperature × extremity-warmth interaction |

**Why both `temp_std^2` and `temp_std * headFeet_std` are required**: Adding `temp_std * headFeet_std` without `temp_std^2` fails due to omitted-variable bias (the interaction gets hijacked as a surrogate for `-temp_std^2` with the wrong positive sign). Including both completes the quadratic comfort surface, gives negative sign-guarded weights on both (`ratingWeights[10] < 0`, `ratingWeights[11] < 0`), and enables smooth, flicker-free cold-weather extremity inclusion (`Beanie`/`Scarf`/`Gloves`) without torso saturation.

### 4.2 v4 Synthetic Review Pipeline & Kotlin Fitter Workflow
- The synthetic dataset pipeline lives in `tools/default-dataset/review-pipeline/` (`app_taxonomy.py`, `wardrobe_catalogue.py`, `generate_walks.py`, `validate_batch.py`, `export_compact_dataset.py`, `run_batches.sh`, `test_pipeline.py`).
- v4 generates **2,560 walks** (256 batches of 10, seed 42) across 4 balanced temperature bands (`-10..5`, `5..14`, `14..22`, `22..35 °C`, ~31% rainy), all 27 built-in types plus a 480-walk `default_wardrobe` slice covering all 15 sample garments, decoupled upper layer counts (`corr(warmth_upper, layer_count_upper) = 0.8245` vs v3's `0.948`), warm-rebalanced lowers, type-relative `warmthLevel` (`1..5`), explicit `waterResistance`, and **8 balanced counterfactual pair kinds**: `one_layer`, `layer_tradeoff`, `extremities`, `lower_warmth`, `precipitation`, `warmth_level`, `material`, and `water_resistance`.
- `export_compact_dataset.py` strips LLM prose and writes `shared/testResources@jvm/recommendation/population_prior_walks.json`.
- `PopulationPriorFitter.kt` (JVM test-only) fits the prior directly through production `BuiltInClothingTypes`, `WarmthEncoding`, `FeatureExtractor`, and `LinearAlgebra` (leak-free 70/15/15 `stratifiedGroupSplit` by `comparisonId`, seed 42).
- `PopulationPriorSyncTest` enforces zero drift (`<= 1e-5`) between `PopulationPrior.kt` and the fitter, asserts holdout gates beat both `DefaultComfortPrior` and neutral fallback, and guards `thermalWeights[lower_std] > 0`, `ratingWeights[temp_std^2] < 0`, and `ratingWeights[temp_std * headFeet_std] < 0`.

### 4.3 v4 Holdout Benchmark (384 Test Walks, Seed 42)
Selected hyperparameters: `tau = 0.70`, `thermalReg = 8.0`, `ratingReg = 0.25` (`train = 1,792`, `val = 384`, `test = 384`):

| Zero-survey metric on 384 held-out walks | Neutral fallback | `DefaultComfortPrior` (hand-tuned) | `PopulationPrior` (v4) |
| --- | ---: | ---: | ---: |
| Mean absolute rating error (1–5 scale, lower is better) | 0.8958 | 1.3969 | **0.6606** |
| Root mean squared rating error (lower is better) | 1.1296 | 1.6938 | **0.8049** |
| Ordinal thermal log loss (lower is better) | 1.0986 | 0.8014 | **0.5430** |
| Ordinal thermal Brier score (lower is better) | 0.6667 | 0.4733 | **0.3272** |
| Correct thermal verdicts | 35.4% | 62.5% | **78.4%** |
| Counterfactual concordance — `extremities` | 0/7 (0.0%) | 6/7 (85.7%) | **6/7 (85.7%)** |
| Counterfactual concordance — `layer_tradeoff` | 0/9 (0.0%) | 6/9 (66.7%) | **9/9 (100.0%)** |
| Counterfactual concordance — `lower_warmth` | 0/12 (0.0%) | 8/12 (66.7%) | **10/12 (83.3%)** |
| Counterfactual concordance — `material` | 0/8 (0.0%) | 3/8 (37.5%) | **4/8 (50.0%)** |
| Counterfactual concordance — `one_layer` | 0/9 (0.0%) | 8/9 (88.9%) | **8/9 (88.9%)** |
| Counterfactual concordance — `precipitation` | 0/10 (0.0%) | 7/10 (70.0%) | **9/10 (90.0%)** |
| Counterfactual concordance — `warmth_level` | 0/12 (0.0%) | 10/12 (83.3%) | **11/12 (91.7%)** |
| Counterfactual concordance — `water_resistance`\* | 0/9 (0.0%) | 3/9 (33.3%) | **4/9 (44.4%)** |

\* `water_resistance` pairs are preserved in `population_prior_walks.json` for a future Track B PR adding an optional `WaterResistance` attribute to `ClothingPiece` and `FeatureExtractor` without requiring new LLM reviews.

*(Historical progression: v1 150-walk MAE `0.8542` / 70.7% thermal acc → v2 330-walk MAE `0.8647` / 74.2% → v3 360-walk MAE `0.8389` / 76.1% → v4 384-walk MAE `0.6606` / 78.4%.)*

---

## 5. Region-Independent Recommendation Rules

Design rules across `shared/src/data/recommendation/`:

- **Zero cross-region compensation (`Scoring`)**:
  - `RegionTargets.forModel(model, idealWarmth)` splits `Scoring.idealWarmth(...)` into independent `upper` and `lower` targets (`lower` capped at `1.25 * warmthLowerMean`, clamped to `[0.10, 0.55]`).
  - `scoreUpper(...)` and `scoreLower(...)` each return a value in `(-∞, 0.0]` (`0.0` = ideal, mismatch `< 0.0`). Because neither region can produce a positive surplus, warm trousers, boots, or a beanie can never rescue an under-dressed upper layer (nor can a warm coat rescue shorts in winter).
  - Whole-outfit body penalty combines `upper + lower + 0.25 * min(upper, lower)` mapped onto the 1–5 scale (`5.0 + 2.0 * bodyPenalty + cappedAffinity`), with `cappedAffinity` strictly bounded to `[-0.12, +0.12]` so preference breaks ties within equally suitable options without overriding thermal mismatch.
- **Unified eligibility & layering (`GarmentEligibility`)**:
  - Single source of truth for `typeOf`, `groupZoneOf`, `groupByZone`, `UpperRole` (`BASE`, `CLOSED_MID`, `OPEN_MID`, `OUTER`), `isColdHeadwear`, `needsMidOrOuterLayer`, `needsHeavyUpperStack`, and `tempBoundViolationC` / `isWithinTempBounds` across `ConstructedCandidateBuilder`, `DefaultWardrobeCatalogue`, and `LoggedCandidateBuilder`.
  - Wet-weather override stretches only rain-appropriate mid/outer layers with `maxOfferTempC >= OUTER_LAYER_MAX_TEMP_C` (or unbounded wet-suitable outers) up to `RAINY_OUTER_MAX_TEMP_C = 22.0 °C`, keeping winter `Coats` capped at `12.0 °C`.
- **Per-region selection (`ConstructedCandidateBuilder`)**:
  - **Upper**: never emits bare `OPEN_MID` (`Vests`, `Blazers`) or `OUTER` (`Jackets`, `Coats`), nor `OPEN_MID + OUTER`, when a `BASE` or `CLOSED_MID` (`Sweaters`, `Hoodies`) exists; prefers wet-suitable outers in rain; ranks stacks strictly on `scoreUpper + cappedAffinity`.
  - **Lower**: enforces `minOfferTempC` / `maxOfferTempC` with graceful least-violation fallback for narrow wardrobes; ranks strictly on `scoreLower + cappedAffinity`.
  - **Full body**: treated as a coupled `(base-upper + lower)` unit, supporting 2-layer and cold 3-layer upper stacks and scored on both its upper and lower halves separately.
  - **Footwear**: excludes wet-only shoes (`Rain Boots`) on dry days, prioritises wet-only shoes in rain, separates cold (`< 10 °C`) vs mild (`>= 10 °C`) tiers, omits footwear when no owned shoe is eligible, and never forces barefoot when an eligible shoe exists.
  - **Headwear & accessories**: cold items (`Beanies`, `Scarves`, `Gloves`) are included deterministically below `maxOfferTempC - 2.0 °C` (monotonically non-increasing with zero flicker); warm-dry `Sunglasses` are included when warm and dry; habit items (`Caps`, `Hats`, `Belts`, `Ties`) stay omitted at cold start and unlock via `HabitHistory` only when positively worn within `±8 °C`.
- **Logged entries (`LoggedCandidateBuilder`)**: skips entries in laundry, with archived pieces, or blank (`pieces.isEmpty() && photoPath == null`), and substitutes dirty pieces with the highest-scoring clean same-zone/role weather-eligible replacement.

---

## 6. Suggestions Tab UI Architecture

Textual outfit advice (`RecommendationSlotCard`, `generalSuggestion`, `bandSuggestion`) has been removed; suggestions are communicated visually through framed garment cards.

### 6.1 Component Structure (`shared/src/ui/recommendation/`)
- **`RecommendationScreen.kt`**: Owns the root `LazyColumn` (opens scrolled below `RecommendationCalendar` at item 1, with `CalendarHeaderPullController` revealing the calendar top bar on deliberate pull-down), `LocationNote`, and `CandidatePager`. Uses `SUGGESTION_MAX_WIDTH = 560.dp` so narrow phone viewports (`360 dp`) and wide desktop windows stay balanced.
- **`OutfitOptionSelector.kt`**: Renders clickable equal-width `"Option 1"` … `"Option N"` tabs (`selectableGroup` / `selectable`, `>= 48 dp` touch targets, `Role.Tab`, `testTag("outfit_option_$index")`, journal icon when `loggedEntry != null`) directly above the carousel whenever `candidates.size > 1`.
- **`CandidatePager.kt`**:
  - Empty states render `BoxMessage` with `testTag("empty_candidates_no_forecast")` (when `!hasForecast`) or `testTag("empty_candidates_no_suggestions")` (when `hasForecast`).
  - Uses an edge-to-edge `HorizontalPager` with `contentPadding = 24.dp` (`16.dp` for single candidate), `pageSpacing = 12.dp`, `verticalAlignment = Alignment.Top`, and `beyondViewportPageCount = (candidates.size - 1).coerceAtLeast(0)`.
  - Measures each card's natural inner `Column` height keyed on `(candidates, maxWidth, typeById, density.fontScale)` and applies `uniformMinHeight` to the outer `Card` so swiping between selfie and non-selfie cards never jumps vertically.
  - Hoists `laundryTarget` and the shared `LaundryDurationDialog` (`ui/LaundryDurationDialog.kt`), resetting page and dialog state when `selectedDate` changes.
- **`CandidateCard.kt`**: Translucent `Card` (`surface.copy(alpha = 0.88f)`) showing the optional journal date header, responsive `SelfieBanner` (`190.dp` crop banner when paired with pieces; width-capped `4:3` photo when selfie-only, falling back to `PhotoPlaceholderIcon`), and `CandidateGroupRow`s.
- **`CandidateGroupRow.kt` & `SidePiecePreview.kt`**:
  - Purely tap-driven with **no nested `HorizontalPager`** and no horizontal drag consumers, so swiping horizontally anywhere across a card switches outfits.
  - Single-piece zones show a centred `140.dp` `ClothingCard` (`onClick = null`, non-clickable).
  - Multi-piece zones show `"${group.label} · ${index + 1} / ${pieces.size}"`, a direction-aware `AnimatedContent` centre card (tap wraps `(index + 1) % size`), and non-wrapping `58.dp` dimmed `SidePiecePreview` flanks (`StepDirection.PREVIOUS` / `NEXT`).
- **Shared UI primitives**: `ClothingPieceArtwork.kt` (handles default artwork + `surfaceContainerLow` background), `CardCornerBadge.kt` (shared `"Sample"` and `"Sponsored"` corner badge), and `LaundryDurationDialog.kt` (shared across Suggestions, Wardrobe detail, and Journal detail).
- **Single `MaterialSymbolsRenderingScope`**: Kept exclusively in `shared/src/App.kt` (and wrapped in JVM UI tests).
