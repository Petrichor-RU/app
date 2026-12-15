# Synthetic Outfit Review Pipeline (v4)

Version-controlled pipeline for generating, validating, and exporting the synthetic walking
review dataset used to fit Petrichor's `PopulationPrior`.

## Files

- `app_taxonomy.py` — Canonical 27 `BuiltInClothingTypes`, 6 supertypes, 8 `Material` values,
  type-relative `1..5` `WarmthLevel` labels, `WATER_RESISTANCE_LEVELS` (`NONE`, `WATER_RESISTANT`,
  `WATERPROOF`), the 15 current `DefaultGarmentTemplates`, and Python warmth helpers
  (`piece_warmth`, `outfit_zone_signals`) mirroring `WarmthEncoding.kt` / `FeatureExtractor.kt`.
- `wardrobe_catalogue.py` — Expanded text garment catalogue (~155 garments) covering all 27
  built-in types and all 15 bundled default garments with deliberate within-`(clothing_type,
  app_material)` `warmth_level` and `water_resistance` contrasts.
- `generate_walks.py` — Stratified walk generator (default: **2,560 walks**) across 4 balanced
  temperature bands (`-10..5`, `5..14`, `14..22`, `22..35 °C`, ~30% rainy overall, ~70% rainy on
  `water_resistance` pairs), a dedicated default-wardrobe cold-start slice using the 15 current
  default garments (without footwear), decoupled upper layer counts and warm-rebalanced sampling,
  and 8 counterfactual pair types (`one_layer`, `layer_tradeoff`, `extremities`, `lower_warmth`,
  `precipitation`, `warmth_level`, `material`, `water_resistance`).
- `validate_batch.py` — Strict JSON schema and `batch_id` / `sample_id` validator.
- `export_compact_dataset.py` — Strips LLM prose and exports compact records (including
  `warmthLevel` and `waterResistance`) to
  `shared/testResources@jvm/recommendation/population_prior_walks.json`.
- `run_batches.sh` — Parallel batch runner with skip-if-valid resume.

## End-to-End Workflow (v4)

1. **Generate stratified walks and batch prompts (2,560 walks = 256 batches of 10):**
   ```bash
   python3 tools/default-dataset/review-pipeline/generate_walks.py \
     --count 2560 --seed 42 --output-dir tools/default-dataset/review-pipeline/out-v4
   ```
   Use `--dry-run` first to inspect band balance, `corr(warmth_upper, layer_count_upper)` and
   layer-distribution diagnostics, warm-band balance, counterfactual counts, and default-garment
   coverage.
2. **Run LLM reviews across batches (resumable, strips markdown code fences automatically):**
   ```bash
   REVIEW_CMD='your-llm-cli' \
     tools/default-dataset/review-pipeline/run_batches.sh tools/default-dataset/review-pipeline/out-v4 4
   ```
3. **Validate all batch JSON files:**
   ```bash
   python3 tools/default-dataset/review-pipeline/validate_batch.py \
     --source tools/default-dataset/review-pipeline/out-v4/source.json \
     tools/default-dataset/review-pipeline/out-v4/jsons
   ```
4. **Export the compact dataset into JVM test resources:**
   ```bash
   python3 tools/default-dataset/review-pipeline/export_compact_dataset.py \
     --source tools/default-dataset/review-pipeline/out-v4/source.json \
     --reviews-dir tools/default-dataset/review-pipeline/out-v4/jsons \
     --output shared/testResources@jvm/recommendation/population_prior_walks.json
   ```
5. **Re-fit `PopulationPrior.kt` and verify:**
   Run `./kotlin test -m shared -p jvm --include-classes nl.petrichor.app.data.recommendation.PopulationPriorSyncTest` —
   `PopulationPriorSyncTest` prints the full holdout metrics report (including concordance across all
   8 counterfactual pair types) and the exact 36 Kotlin constants to paste into `PopulationPrior.kt`
   whenever the fitted prior changes. After pasting the constants, re-run `PopulationPriorSyncTest`,
   `PopulationPriorColdStartTest`, and `DefaultWardrobeAdaptationTest`, then record the holdout
   metrics in `writeups/2026-12-12-DEFAULT-DATASET-AND-ZONE-RECOMMENDATIONS.md`.
