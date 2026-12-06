# Synthetic Outfit Review Pipeline

Version-controlled pipeline for generating, validating, and exporting the synthetic walking
review dataset used to fit Petrichor's `PopulationPrior`.

## Files

- `app_taxonomy.py` — Canonical 27 `BuiltInClothingTypes`, 6 supertypes, 8 `Material` values,
  and `1..5` `WarmthLevel` labels, plus the legacy v1 → v5 type remap table.
- `wardrobe_catalogue.py` — Expanded text garment catalogue (~140 garments) covering all 27
  built-in types with deliberate within-`(clothing_type, app_material)` `warmth_level` variation.
- `generate_walks.py` — Stratified walk generator across 4 balanced temperature bands
  (`-10..5`, `5..14`, `14..22`, `22..35 °C`, ~30% rainy) and 4 counterfactual pair types
  (`one_layer`, `precipitation`, `warmth_level`, `material`).
- `validate_batch.py` — Strict JSON schema and `batch_id` / `sample_id` validator.
- `export_compact_dataset.py` — Strips LLM prose and exports compact records to
  `shared/testResources@jvm/recommendation/population_prior_walks.json`.
- `run_batches.sh` — Parallel batch runner with skip-if-valid resume.

## End-to-End Workflow (Phase 2)

1. **Generate stratified walks and batch prompts:**
   ```bash
   python3 tools/default-dataset/review-pipeline/generate_walks.py \
     --count 2200 --seed 42 --output-dir tools/default-dataset/review-pipeline/out
   ```
2. **Run LLM reviews across batches (resumable, strips markdown code fences automatically):**
   ```bash
   REVIEW_CMD='your-llm-cli' \
     tools/default-dataset/review-pipeline/run_batches.sh tools/default-dataset/review-pipeline/out 4
   ```
3. **Validate all batch JSON files:**
   ```bash
   python3 tools/default-dataset/review-pipeline/validate_batch.py \
     --source tools/default-dataset/review-pipeline/out/source.json \
     tools/default-dataset/review-pipeline/out/jsons
   ```
4. **Export the compact dataset into JVM test resources:**
   ```bash
   python3 tools/default-dataset/review-pipeline/export_compact_dataset.py \
     --source tools/default-dataset/review-pipeline/out/source.json \
     --reviews-dir tools/default-dataset/review-pipeline/out/jsons \
     --output shared/testResources@jvm/recommendation/population_prior_walks.json
   ```
5. **Re-fit `PopulationPrior.kt` and verify:**
   Run `./kotlin test -m shared -p jvm --include-classes nl.petrichor.app.data.recommendation.PopulationPriorSyncTest` —
   `PopulationPriorSyncTest` will print the full holdout metrics report (including concordance across all 4
   counterfactual pair types) and the exact 32 Kotlin constants to paste into `PopulationPrior.kt` whenever the
   fitted prior changes. After pasting the constants, re-run `PopulationPriorSyncTest`, `PopulationPriorColdStartTest`,
   and `DefaultWardrobeAdaptationTest`, then record the holdout metrics in `writeups/2026-11-30-DEFAULT-DATASET.md`.
