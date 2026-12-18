#!/usr/bin/env python3
"""Unit tests for the synthetic outfit review pipeline (v4)."""

from __future__ import annotations

import json
import tempfile
import unittest
from collections import Counter
from pathlib import Path

from app_taxonomy import (
    BUILT_IN_TYPES,
    DEFAULT_GARMENT_TEMPLATES,
    MATERIALS,
    WARMTH_LEVEL_LABELS,
    WATER_RESISTANCE_LEVELS,
    outfit_zone_signals,
    piece_warmth,
)
from export_compact_dataset import export_dataset
from generate_walks import (
    COUNTERFACTUAL_KINDS,
    DEFAULT_COUNTERFACTUAL_KINDS,
    THERMAL_EXTREMITY_TYPES,
    UPPER_ROLES,
    compute_dataset_diagnostics,
    format_batch_prompt,
    generate_walks,
    write_batches,
)
from validate_batch import strip_json_fences, validate_review_file
from wardrobe_catalogue import CATALOGUE, DEFAULT_GARMENTS


class ReviewPipelineTest(unittest.TestCase):
    def test_generate_walks_stratification_defaults_and_counterfactuals(self) -> None:
        walks = generate_walks(count=2560, seed=42)
        self.assertEqual(len(walks), 2560)

        bands = Counter(w["weather"]["temp_band"] for w in walks)
        self.assertEqual(set(bands), {"cold", "cool", "mild", "warm"})
        for count in bands.values():
            self.assertEqual(count, 640)

        kinds = Counter(w["comparison_kind"] for w in walks)
        for kind in COUNTERFACTUAL_KINDS:
            self.assertGreaterEqual(kinds[kind], 150, f"Expected >=150 walks for {kind}")

        covered_types = {item["clothing_type"] for w in walks for item in w["outfit"]}
        self.assertEqual(covered_types, {spec.name for spec in BUILT_IN_TYPES})

        # Verify all 15 bundled default garments appear and the default_wardrobe slice spans all 4 bands.
        default_walks = [w for w in walks if w["outfit_source"] == "default_wardrobe"]
        self.assertGreaterEqual(len(default_walks), 420)
        default_bands = Counter(w["weather"]["temp_band"] for w in default_walks)
        self.assertEqual(set(default_bands), {"cold", "cool", "mild", "warm"})
        for w in default_walks:
            for item in w["outfit"]:
                self.assertIsNotNone(item["default_template_key"])
                self.assertNotEqual(item["supertype"], "FOOTWEAR")
        default_keys_seen = {
            item["default_template_key"]
            for w in default_walks
            for item in w["outfit"]
        }
        self.assertEqual(default_keys_seen, {tpl.template_key for tpl in DEFAULT_GARMENT_TEMPLATES})
        default_cf_kinds = {
            w["comparison_kind"] for w in default_walks if w["comparison_id"] is not None
        }
        self.assertEqual(default_cf_kinds, DEFAULT_COUNTERFACTUAL_KINDS)

        # Verify counterfactual pairs preserve the right invariants.
        by_cid: dict[str, list[dict]] = {}
        for w in walks:
            if w["comparison_id"] is not None:
                by_cid.setdefault(str(w["comparison_id"]), []).append(w)

        wr_exact_warmth_matches = 0
        wr_total_pairs = 0
        wr_rainy_pairs = 0
        lw_total_pairs = 0
        lw_large_diff_pairs = 0
        for cid, pair in by_cid.items():
            self.assertEqual(len(pair), 2, f"Expected pair of 2 for {cid}")
            kind = pair[0]["comparison_kind"]
            if kind == "layer_tradeoff":
                self.assertEqual(pair[0]["weather"], pair[1]["weather"])
                for side in pair:
                    self.assertFalse(any(item["role"] == "full_body" for item in side["outfit"]))
                non_upper_a = Counter(
                    item["slug"] for item in pair[0]["outfit"] if item["role"] not in UPPER_ROLES
                )
                non_upper_b = Counter(
                    item["slug"] for item in pair[1]["outfit"] if item["role"] not in UPPER_ROLES
                )
                self.assertEqual(non_upper_a, non_upper_b)
                sig_a = outfit_zone_signals(pair[0]["outfit"])
                sig_b = outfit_zone_signals(pair[1]["outfit"])
                self.assertNotEqual(sig_a["layer_count_upper"], sig_b["layer_count_upper"])
                self.assertLessEqual(abs(sig_a["warmth_upper"] - sig_b["warmth_upper"]), 0.22)
            elif kind == "extremities":
                self.assertEqual(pair[0]["weather"], pair[1]["weather"])
                non_ext_a = Counter(
                    item["slug"]
                    for item in pair[0]["outfit"]
                    if item["clothing_type"] not in THERMAL_EXTREMITY_TYPES
                )
                non_ext_b = Counter(
                    item["slug"]
                    for item in pair[1]["outfit"]
                    if item["clothing_type"] not in THERMAL_EXTREMITY_TYPES
                )
                self.assertEqual(non_ext_a, non_ext_b)
                sig_a = outfit_zone_signals(pair[0]["outfit"])
                sig_b = outfit_zone_signals(pair[1]["outfit"])
                self.assertNotEqual(sig_a["warmth_head_and_feet"], sig_b["warmth_head_and_feet"])
            elif kind == "lower_warmth":
                lw_total_pairs += 1
                self.assertEqual(pair[0]["weather"], pair[1]["weather"])
                for side in pair:
                    self.assertFalse(any(item["role"] == "full_body" for item in side["outfit"]))
                non_lower_a = Counter(
                    item["slug"] for item in pair[0]["outfit"] if item["role"] != "lower"
                )
                non_lower_b = Counter(
                    item["slug"] for item in pair[1]["outfit"] if item["role"] != "lower"
                )
                self.assertEqual(non_lower_a, non_lower_b)
                lower_a = [item for item in pair[0]["outfit"] if item["role"] == "lower"]
                lower_b = [item for item in pair[1]["outfit"] if item["role"] == "lower"]
                self.assertEqual(len(lower_a), 1)
                self.assertEqual(len(lower_b), 1)
                self.assertNotEqual(lower_a[0]["slug"], lower_b[0]["slug"])
                sig_a = outfit_zone_signals(pair[0]["outfit"])
                sig_b = outfit_zone_signals(pair[1]["outfit"])
                diff = abs(sig_a["warmth_lower"] - sig_b["warmth_lower"])
                self.assertGreaterEqual(diff, 0.10)
                if diff >= 0.15:
                    lw_large_diff_pairs += 1
            elif kind == "warmth_level":
                diffs = [
                    (a, b)
                    for a, b in zip(pair[0]["outfit"], pair[1]["outfit"])
                    if a["slug"] != b["slug"]
                ]
                self.assertEqual(len(diffs), 1)
                a, b = diffs[0]
                self.assertEqual(a["clothing_type"], b["clothing_type"])
                self.assertEqual(a["app_material"], b["app_material"])
                self.assertNotEqual(a["warmth_level"], b["warmth_level"])
            elif kind == "material":
                diffs = [
                    (a, b)
                    for a, b in zip(pair[0]["outfit"], pair[1]["outfit"])
                    if a["slug"] != b["slug"]
                ]
                self.assertEqual(len(diffs), 1)
                a, b = diffs[0]
                self.assertEqual(a["clothing_type"], b["clothing_type"])
                self.assertNotEqual(a["app_material"], b["app_material"])
            elif kind == "water_resistance":
                wr_total_pairs += 1
                if pair[0]["weather"]["is_rainy"]:
                    wr_rainy_pairs += 1
                diffs = [
                    (a, b)
                    for a, b in zip(pair[0]["outfit"], pair[1]["outfit"])
                    if a["slug"] != b["slug"]
                ]
                self.assertEqual(len(diffs), 1)
                a, b = diffs[0]
                self.assertEqual(a["clothing_type"], b["clothing_type"])
                self.assertNotEqual(a["water_resistance"], b["water_resistance"])
                self.assertLessEqual(abs(int(a["warmth_level"]) - int(b["warmth_level"])), 1)
                if a["warmth_level"] == b["warmth_level"]:
                    wr_exact_warmth_matches += 1

        self.assertGreaterEqual(lw_total_pairs, 75)
        self.assertGreaterEqual(lw_large_diff_pairs / lw_total_pairs, 0.85)
        self.assertGreaterEqual(wr_total_pairs, 75)
        self.assertGreaterEqual(wr_exact_warmth_matches / wr_total_pairs, 0.70)
        self.assertGreaterEqual(wr_rainy_pairs / wr_total_pairs, 0.55)
        self.assertLessEqual(wr_rainy_pairs / wr_total_pairs, 0.85)

        # Distribution & collinearity guards.
        diag = compute_dataset_diagnostics(walks)
        self.assertLessEqual(diag["corr_warmth_upper_layer_count"], 0.85)
        self.assertGreaterEqual(diag["cold_low_layer_share"], 0.25)
        self.assertGreaterEqual(diag["cold_one_layer_count"], 25)
        self.assertGreaterEqual(diag["warm_light_lower_or_dress_share"], 0.45)
        self.assertGreaterEqual(diag["shorts_count"], 160)

    def test_piece_warmth_parity_with_kotlin(self) -> None:
        self.assertAlmostEqual(piece_warmth("T-Shirts", "COTTON", 2), 0.16764, places=6)
        self.assertAlmostEqual(piece_warmth("Coats", "WOOL", 5), 1.08, places=6)
        self.assertAlmostEqual(piece_warmth("Shorts", "COTTON", 2), 0.11176, places=6)
        self.assertAlmostEqual(piece_warmth("Ties", "SILK", 1), 0.0, places=6)

    def test_validate_and_export_round_trip(self) -> None:
        walks = generate_walks(count=20, seed=7)
        with tempfile.TemporaryDirectory() as tmp:
            work_dir = Path(tmp)
            batches = write_batches(walks, work_dir, batch_size=10)
            source_path = work_dir / "source.json"
            source_payload = json.loads(source_path.read_text(encoding="utf-8"))
            self.assertEqual(source_payload["version"], 4)
            reviews_dir = work_dir / "jsons"
            reviews_dir.mkdir()

            for idx, (batch_id, sample_ids) in enumerate(batches.items()):
                payload = {
                    "batch_id": batch_id,
                    "reviews": [
                        {
                            "sample_id": sid,
                            "review": {
                                "reasoning": "Balanced insulation and rain protection for the walk.",
                                "comfort_score": 4,
                                "thermal_sensation": "perfect",
                                "got_wet": False,
                                "wetness_details": "Dry conditions throughout.",
                            },
                        }
                        for sid in sample_ids
                    ],
                }
                review_file = reviews_dir / f"{batch_id}.json"
                if idx == 0:
                    # Wrap first batch in markdown fences and a single-key object to test normalisation.
                    wrapped = json.dumps({batch_id: payload})
                    review_file.write_text(f"```json\n{wrapped}\n```\n", encoding="utf-8")
                    validate_review_file(review_file, batches, normalise=True)
                    reloaded = json.loads(review_file.read_text(encoding="utf-8"))
                    self.assertEqual(reloaded["batch_id"], batch_id)
                else:
                    review_file.write_text(json.dumps(payload), encoding="utf-8")
                    validate_review_file(review_file, batches)

            out_path = work_dir / "compact.json"
            records = export_dataset(source_path, reviews_dir, out_path)
            self.assertEqual(len(records), 20)
            for rec in records:
                self.assertIn(rec["thermalSensation"], {"too_cold", "perfect", "too_warm"})
                self.assertIn(rec["comfortScore"], range(1, 6))
                for garment in rec["outfit"]:
                    self.assertIn(garment["material"], MATERIALS)
                    self.assertIn(garment["warmthLevel"], WARMTH_LEVEL_LABELS)
                    self.assertIn(garment["waterResistance"], WATER_RESISTANCE_LEVELS)

    def test_strip_json_fences_and_reject_missing_sample(self) -> None:
        self.assertEqual(strip_json_fences('```json\n{"a": 1}\n```'), '{"a": 1}')
        with tempfile.TemporaryDirectory() as tmp:
            bad_file = Path(tmp) / "0001-0002.json"
            bad_file.write_text(
                json.dumps(
                    {
                        "batch_id": "0001-0002",
                        "reviews": [
                            {
                                "sample_id": 1,
                                "review": {
                                    "reasoning": "Fine.",
                                    "comfort_score": 4,
                                    "thermal_sensation": "perfect",
                                    "got_wet": False,
                                    "wetness_details": "Dry.",
                                },
                            }
                        ],
                    }
                ),
                encoding="utf-8",
            )
            with self.assertRaises(ValueError):
                validate_review_file(bad_file, {"0001-0002": [1, 2]})

    def test_type_relative_catalogue_defaults_and_prompt(self) -> None:
        self.assertEqual(len(DEFAULT_GARMENTS), 15)
        by_type: dict[str, set[int]] = {}
        wr_by_type: dict[str, set[str]] = {}
        for item in CATALOGUE:
            by_type.setdefault(item.clothing_type, set()).add(item.warmth_level)
            wr_by_type.setdefault(item.clothing_type, set()).add(item.water_resistance)

        self.assertEqual(by_type["T-Shirts"], {1, 2, 3, 4, 5})
        self.assertEqual(by_type["Shorts"], {1, 2, 4})
        self.assertEqual(by_type["Coats"], {1, 2, 3, 4, 5})
        for cold_type in ("Beanies", "Scarves", "Gloves"):
            self.assertEqual(min(by_type[cold_type]), 1)
            self.assertEqual(max(by_type[cold_type]), 5)

        for rain_type in ("Jackets", "Coats", "Pants", "Sneakers", "Boots", "Caps", "Gloves"):
            self.assertEqual(
                wr_by_type[rain_type],
                {"NONE", "WATER_RESISTANT", "WATERPROOF"},
                f"Expected full 3-level water_resistance span for {rain_type}",
            )

        walks = generate_walks(count=4, seed=9)
        prompt = format_batch_prompt("0001-0004", walks)
        self.assertIn("relative to the garment's `clothing_type`", prompt)
        self.assertIn("for this type)", prompt)
        self.assertIn("Treat `water_resistance` as an explicit garment specification", prompt)
        self.assertIn("WATER_RESISTANT", prompt)


if __name__ == "__main__":
    unittest.main()
