# PET-45: Default Dataset and First Outfit Recommendations

Branch: `PET-45-Implement-a-default-dataset` (rebased onto `PET-49-Suggestion-algo-improvement` at `90be16e` and `PET-56-Improve-clothing-categories`, Room schema `v5`)  
Last updated: 5 December 2026  
Status: **Implemented and verified on `PET-45-Implement-a-default-dataset`** (offline re-fit of `PopulationPrior.kt` with updated `fit_population_prior.py` remains the only external-data follow-up)

---

## 1. Decision and Architecture

Keep PET-49’s hierarchical recommendation algorithm intact. PET-45 adds two independent capabilities on top of it:

1. **A population comfort prior (`PopulationPrior`)** used as the Day-0 starting point for PET-49’s on-the-fly prior-centred ridge fit. A wearer with a full wardrobe and zero surveys benefits immediately, and from the first usable survey their own ratings and thermal verdicts shift that same prior smoothly.
2. **In-memory virtual sample garments (`DefaultGarmentTemplates` & `DefaultWardrobeCatalogue`)** that fill missing body or weather roles during constructed candidate generation. A wearer with an empty wardrobe gets wearable outfits immediately, while a wearer with survey history and a missing layer (e.g. no jacket in the rain) still gets that missing role backfilled without disturbing their owned outfits.

Sample garments (`id < 0L`) never enter Room storage, the wardrobe tab, journal outfit logs, logged laundry replacements, Slot 3 novelty bonuses, or personal model training (`FeatureExtractor` and `ComfortModel.fit` filter `piece.id >= 0L`).

---

## 2. What Is Implemented in This Branch

### 2.1 PET-49 Preservation (Confirmed Against `90be16e`)

`PET-49-Suggestion-algo-improvement` (`90be16e`) is a direct ancestor of this branch. None of PET-49’s algorithm or PET-56 rebase changes were lost during rebasing:

- Pure-Kotlin Cholesky prior-centred ridge fit (`LinearAlgebra.kt`, `ComfortModel.kt`) with equal sample weighting and hierarchical features (`FeatureExtractor.kt`: 10 core features + up to 20 CBF types, 7 materials, 24 garment residuals, `FOOTWEAR_WARMTH_WEIGHT = 0.20`, and warm accessories).
- Feels-like temperature preference (`DayWeather.kt`, `TemperatureDistance.kt`, `EntryWeatherSnapshot.kt`).
- Modular candidate generation (`CandidateGenerator.kt`, `LoggedCandidateBuilder.kt`, `ConstructedCandidateBuilder.kt`, `ZoneOptionRules.kt`) with 3-role upper layering, weather-bounded footwear (`Rain Boots` rain-gated, `Boots` vs `Sneakers` at `10 °C`), and paired cold-weather thermal accessories (`Scarves`, `Gloves`).
- Database-first `ClothingTypeWithSupertype`, `MIGRATION_4_5` (`v5`, dropping `model_state` and aligning `Shorts` warmth to `0.20`), and shared `WardrobeRepository` / `OutfitLogRepository` in `App.kt`.
- Earlier `53b753a` PET-45 restrictions that interfered with personal wardrobes (filtering personal shorts in the cold, suppressing full-body or shorter stacks, forcing footwear when samples were present, the `0.02` virtual penalty, and the fewer-samples tie-breaker) have all been removed.

### 2.2 PET-45 Additions and Integrations

| Component | Files | Behaviour implemented |
| --- | --- | --- |
| Population prior | `PopulationPrior.kt`, `tools/default-dataset/fit_population_prior.py` | Supplies a fitted `FeatureScaler` and two 10-element core weight vectors (`ratingWeights`, `thermalWeights`) matching `ComfortPrior`. Both `RecommendationEngine.recommendOutfits` and `recommendOutfitsSuspending` use `PopulationPrior.prior` as default. |
| Sample garment templates | `DefaultGarmentTemplates.kt`, `shared/composeResources/drawable/default_*.png`, `tools/default-dataset/prepare_default_svgs.py` | Defines 8 in-memory negative-ID templates (`-1L..-8L`: `T-Shirt`, `Shirt`, `Sweater`, `Hoodie`, `Jacket`, `Jeans`, `Shorts`, `Cap`) backed by 8 bundled transparent PNGs. Resolves persisted Room `typeId`s when seeded and falls back to stable negative `ClothingTypeWithSupertype` entries (`-101L..-108L`) built directly from `BuiltInClothingTypes` before seeding completes. |
| Role-coverage backfill | `DefaultWardrobeCatalogue.kt`, `RecommendationEngine.kt`, `ConstructedCandidateBuilder.kt`, `WarmthEncoding.kt` | Augments only the constructed pool when `tempC != null` via `CandidateGenerator.generate`'s `augmentPool` hook. Shares PET-49’s layering thresholds (`needsMidOrOuterLayer`, `needsHeavyUpperStack`), withholds sample `Shorts` below `14.0 °C` and in cool/mild rain (`< 22.0 °C`), and backfills a sample `Jacket` in rain (`< 22.0 °C`) whenever no real outer layer is available. |
| Ideal-warmth scan & first-use summary | `Scoring.kt`, `SlateSelector.kt` | `Scoring.modelIdealWarmth` adjusts upper warmth while holding lower warmth at `min(warmthLowerMean, w / 2.0)` and stops at the upward zero-crossing (`prev <= 0 && curr >= 0`, returning `minW` when already warm at `w = minW`), avoiding spurious downward crossings from `PopulationPrior`'s negative `total_std^2` term. `SlateSelector.withPriorSummary` attaches `bandSuggestion` to Slot 1 only when `observationCount == 0 && tempC != null` (after scoring and deduplication). |
| Sample card UI | `DefaultClothingIcons.kt`, `DefaultClothingArtwork.kt`, `ClothingCard.kt`, `CandidateGroupRow.kt` | Renders `"default:<slug>"` drawables with a compact `"Sample"` badge (`DefaultPieceBadge`) and suppresses the laundry action on virtual pieces (`onLaundryClick = if (piece.isDefaultPiece) null else onMarkLaundry`). Keeps the single app-wide `MaterialSymbolsRenderingScope` in `App.kt`. |
| Verification suite | `PopulationPriorColdStartTest.kt`, `DefaultWardrobeAdaptationTest.kt`, `EvaluationHarness.kt`, `SyntheticPersonas.kt`, `LegacyAdditiveModel.kt`, `RecommendationContentTest.kt` | Covers cold-start monotonicity, role backfill and retirement, personal-wardrobe preservation, virtual ID exclusion from training and novelty, sync/async parity, first-use summary gating, chronological persona adaptation, and mixed-outfit UI rendering. |

### 2.3 Role-Coverage Backfill Rules

After filtering out archived garments and garments currently in the laundry (`tempC != null`), constructed candidates follow these rules:

| Clean wardrobe state | Backfill behaviour |
| --- | --- |
| Empty (or all pieces archived / in laundry) | Offers all weather-eligible sample pieces (`Shorts` withheld below `14 °C` and in rain below `22 °C`; `Cap` included as optional headwear). Resolves fallback types even before Room seeds built-in types. |
| Personal top only | Keeps the owned top as base and supplies sample bottoms (`Jeans`, plus `Shorts` at `>= 14 °C` dry or `>= 22 °C` rainy). Retires sample base tops and sample headwear. |
| Personal top and trousers | Keeps the owned outfit eligible. Adds sample `UPPER_MID` + `UPPER_OUTER` when layering is needed and neither is owned; adds sample `UPPER_OUTER` in rain (`< 22 °C`) when no outer layer is owned; adds whichever of `UPPER_MID` / `UPPER_OUTER` is missing when a heavy 3-layer stack is needed (`< 8 °C` or `idealWarmth > 1.55`). |
| Full-body piece (`Dresses`) | Counts as both upper-base and lower coverage. Still backfills weather-appropriate mid/outer layers if missing. |
| All weather-relevant roles covered | Returns the personal pool unchanged (zero sample pieces injected; identical candidates to unaugmented PET-49). |
| Missing forecast (`tempC == null`) | Skips sample augmentation entirely and preserves PET-49’s logged-outfit and textual fallback behaviour. |

---

## 3. Offer-Temperature Bounds Audit

`BuiltInClothingTypes.kt` stores `minOfferTempC` and `maxOfferTempC` on the database `clothing_types` rows. Because PET-49 decoupled core outfit construction from affiliate shopping bounds, these columns are **not** all enforced in the same places:

| Zone / Consumer | Types with bounds in `BuiltInClothingTypes.kt` | Effect on outfit suggestions (`RecommendationEngine`) | Effect on sponsored shopping (`ShoppingContext`) |
| --- | --- | --- | --- |
| `UPPER` | `T-Shirts` (`min 18 °C`), `Hoodies`/`Sweaters`/`Jackets`/`Vests`/`Blazers` (`max 19 °C`), `Coats` (`max 12 °C`) | **Not enforced.** Core upper pieces are never blocked by `minOfferTempC`/`maxOfferTempC`. Layering is controlled by `ConstructedCandidateBuilder` / `DefaultWardrobeCatalogue` (`< 14 °C` dry, `< 22 °C` rainy, or `idealWarmth > 1.10`). | Enforced against `min(currentTemp, 5-day forecast min)`. `T-Shirts` (`min 18 °C`) is strict in temperate climates because overnight lows often sit below `18 °C`. |
| `LOWER` | `Shorts` (`min 24 °C`), `Skirts` (`min 16 °C`), `Leggings`/`Joggers` (`max 19 °C`) | **Not enforced for personal garments.** Virtual sample `Shorts` are separately withheld below `14 °C` and in rain below `22 °C` in `DefaultWardrobeCatalogue`. | Enforced against the 5-day minimum temperature; `Shorts` (`min 24 °C`) rarely triggers outside tropical nights. |
| `FULL_BODY` & `HEAD` | `Beanies` (`max 12 °C`); `Dresses`, `Caps`, `Hats` unbounded | **Not enforced.** `ComfortModel` handles warm-day penalties against bare head. | Enforced for `Beanies` (`< 12 °C`). |
| `FEET` | `Boots` (`max 19 °C`), `Rain Boots` (`max 19 °C`, `suitableWhenWet = true`), `Sneakers` unbounded | **Enforced in `ZoneOptionRules.selectFootwear`.** `Boots` are omitted at `>= 19 °C` dry; `Rain Boots` are excluded when dry and allowed at any temperature when rainy. Never blocks an outfit because footwear is optional. | Enforced (`Rain Boots` offered when wet). |
| `ACCESSORIES` | `Scarves` (`max 15 °C`), `Gloves` (`max 10 °C`), `Sunglasses` (`min 18 °C`); `Ties`, `Belts` unbounded | **Enforced in `ZoneOptionRules.buildAccessoryBundles`.** Thermal accessories appear below their `maxOfferTempC`; `Sunglasses` require `!isRainy && tempC >= 18.0`. Never blocks an outfit because accessories are optional. | Enforced. |

Key takeaways:
- No `BuiltInClothingTypes` `minOfferTempC` / `maxOfferTempC` bound currently blocks core outfit recommendations.
- Sample `Shorts` were previously offered in cool/mild rain (`14–21.9 °C`), which produced `Sweater + Jacket + Shorts` in `15 °C` rain; withholding sample `Shorts` when `isRainy && tempC < 22.0` fixes that while preserving 3+ distinct sample outfits across all temperatures (at `14–17.9 °C` dry, only 2 sample bases are eligible because `MID_OR_OUTER_MAX_TEMP_C = 14.0`, so keeping sample `Shorts` available from `14 °C` dry keeps 4 distinct cores available).
- Note two calibration caveats for future tuning: (1) `PopulationPrior` currently has a slightly negative `lower_std` thermal weight (`-0.106`), so sample `Shorts` still outscore `Jeans` at `14–18 °C` dry until `PopulationPrior.kt` is re-fitted; (2) `MID_OR_OUTER_MAX_TEMP_C = 14.0` (inherited from PET-49) prevents mid/outer layers at `14–17 °C` dry even though `bandSuggestion` mentions a light sweater in `12–18 °C`. Both are left untouched here to preserve PET-49’s exact candidate behaviour.

---

## 4. Offline Holdout Benchmark

### 4.1 v3 Stratified Synthetic Walk Comparison (360 Test Walks, Seed 42)

Fitted via the pure-Kotlin JVM fitter (`PopulationPriorFitter.kt`, guarded by `PopulationPriorSyncTest.kt`) on the 2,400-walk v3 dataset (`shared/testResources@jvm/recommendation/population_prior_walks.json`) generated across 4 balanced temperature bands (`-10..5`, `5..14`, `14..22`, `22..35 °C`, 34.3% rainy), all 27 built-in types plus a 464-walk `default_wardrobe` slice covering all 15 bundled default garments, type-relative `warmthLevel` (`1..5`), explicit `waterResistance` (`NONE` / `WATER_RESISTANT` / `WATERPROOF`), and 5 counterfactual pair kinds. Using leak-free `stratifiedGroupSplit` (`train = 1,680`, `val = 360`, `test = 360`, selected `tau = 0.70`, `thermalReg = 0.25`, `ratingReg = 0.25`):

| Zero-survey metric on 360 held-out walks | Neutral fallback | `DefaultComfortPrior` (hand-tuned) | `PopulationPrior` (v3) |
| --- | ---: | ---: | ---: |
| Mean absolute rating error (1–5 scale, lower is better) | 0.8944 | 1.3626 | **0.8389** |
| Root mean squared rating error (lower is better) | 1.1279 | 1.6599 | **1.0037** |
| Ordinal thermal log loss (lower is better) | 1.0986 | 0.8687 | **0.5819** |
| Ordinal thermal Brier score (lower is better) | 0.6667 | 0.5050 | **0.3382** |
| Correct thermal verdicts | 30.0% | 59.7% | **76.1%** |
| Counterfactual concordance — `one_layer` | 0/14 (0.0%) | 11/14 (78.6%) | **12/14 (85.7%)** |
| Counterfactual concordance — `precipitation` | 0/10 (0.0%) | 6/10 (60.0%) | **8/10 (80.0%)** |
| Counterfactual concordance — `material` | 0/9 (0.0%) | 6/9 (66.7%) | **7/9 (77.8%)** |
| Counterfactual concordance — `warmth_level` | 0/7 (0.0%) | 4/7 (57.1%) | **4/7 (57.1%)** |
| Counterfactual concordance — `water_resistance`\* | 0/10 (0.0%) | 4/10 (40.0%) | 3/10 (30.0%) |

\* `water_resistance` concordance is expected to stay near baseline until the planned optional `WaterResistance` attribute is wired into `FeatureExtractor` (both garments in a `water_resistance` pair share `clothing_type` and matched `warmthLevel`).

Key checks verified by `PopulationPriorSyncTest`:
- `thermalWeights[lower_std] = +0.234610` (positive) and `thermalWeights[headFeet_std] = +0.098849` (positive).
- `PopulationPrior.kt` is fitted directly through production `BuiltInClothingTypes`, type-relative `WarmthEncoding`, `FeatureExtractor`, and `LinearAlgebra`, eliminating offline/on-device feature drift.

### 4.2 Earlier v2 Stratified Synthetic Walk Comparison (330 Test Walks, Seed 42)

Fitted via the pure-Kotlin JVM fitter (`PopulationPriorFitter.kt`, guarded by `PopulationPriorSyncTest.kt`) on the 2,200-walk v2 dataset (`shared/testResources@jvm/recommendation/population_prior_walks.json`) generated across 4 balanced temperature bands (`-10..5`, `5..14`, `14..22`, `22..35 °C`, 33.0% rainy), all 27 built-in types, explicit `app_material` + `warmthLevel` (`1..5`), and 4 counterfactual pair kinds. Using leak-free `stratifiedGroupSplit` (`train = 1,540`, `val = 330`, `test = 330`, selected `tau = 0.75`, `thermalReg = 1.0`, `ratingReg = 16.0`):

| Zero-survey metric on 330 held-out walks | Neutral fallback | `DefaultComfortPrior` (hand-tuned) | `PopulationPrior` (v2) |
| --- | ---: | ---: | ---: |
| Mean absolute rating error (1–5 scale, lower is better) | 0.9000 | 1.2843 | **0.8647** |
| Root mean squared rating error (lower is better) | 1.1133 | 1.6054 | **1.0292** |
| Ordinal thermal log loss (lower is better) | 1.0986 | 0.9557 | **0.5936** |
| Ordinal thermal Brier score (lower is better) | 0.6667 | 0.5330 | **0.3464** |
| Correct thermal verdicts | 26.7% | 58.2% | **74.2%** |
| Counterfactual concordance — `one_layer` | 0/16 (0.0%) | 15/16 (93.8%) | **15/16 (93.8%)** |
| Counterfactual concordance — `warmth_level` | 0/13 (0.0%) | 8/13 (61.5%) | **11/13 (84.6%)** |
| Counterfactual concordance — `material` | 0/12 (0.0%) | 8/12 (66.7%) | **10/12 (83.3%)** |
| Counterfactual concordance — `precipitation` | 0/13 (0.0%) | 6/13 (46.2%) | **7/13 (53.8%)** |

Key checks verified by `PopulationPriorSyncTest`:
- `thermalWeights[lower_std] = +0.273450` (positive, confirming the `FULL_BODY` 50/50 warmth split resolved the legacy negative lower-body thermal weight).
- `PopulationPrior.kt` is fitted directly through production `BuiltInClothingTypes`, `WarmthEncoding`, `FeatureExtractor`, and `LinearAlgebra`, eliminating offline/on-device feature drift.

### 4.3 Earlier v1 Baseline (150 Test Walks, 125 Groups, Seed 42)

For historical reference, the initial 1,000-walk v1 split (`700 / 150 / 150` walks) achieved Day-0 rating MAE `0.8542` vs `1.5626` for the analytical prior, `70.7%` vs `69.3%` thermal accuracy, log loss `0.6803` vs `2.4533`, Brier `0.4218` vs `0.9504`, `8/10` `one_layer`, and `5/5` `precipitation` concordance.
