#!/usr/bin/env python3
"""Unit tests for the synthetic outfit review pipeline."""

from __future__ import annotations

import json
import tempfile
import unittest
from collections import Counter
from pathlib import Path

from app_taxonomy import BUILT_IN_TYPES, MATERIALS, WARMTH_LEVEL_LABELS
from export_compact_dataset import export_dataset
from generate_walks import generate_walks, write_batches
from validate_batch import strip_json_fences, validate_review_file


class ReviewPipelineTest(unittest.TestCase):
    def test_generate_walks_stratification_and_counterfactuals(self) -> None:
        walks = generate_walks(count=2200, seed=42)
        self.assertEqual(len(walks), 2200)

        bands = Counter(w["weather"]["temp_band"] for w in walks)
        self.assertEqual(set(bands), {"cold", "cool", "mild", "warm"})
        for count in bands.values():
            self.assertEqual(count, 550)

        kinds = Counter(w["comparison_kind"] for w in walks)
        for kind in ("one_layer", "precipitation", "warmth_level", "material"):
            self.assertGreaterEqual(kinds[kind], 200, f"Expected >=200 walks for {kind}")

        covered_types = {item["clothing_type"] for w in walks for item in w["outfit"]}
        self.assertEqual(covered_types, {spec.name for spec in BUILT_IN_TYPES})

        # Verify warmth_level pairs hold type + material fixed while changing warmth_level.
        by_cid: dict[str, list[dict]] = {}
        for w in walks:
            if w["comparison_id"] is not None:
                by_cid.setdefault(str(w["comparison_id"]), []).append(w)

        for cid, pair in by_cid.items():
            self.assertEqual(len(pair), 2, f"Expected pair of 2 for {cid}")
            kind = pair[0]["comparison_kind"]
            if kind == "warmth_level":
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

    def test_validate_and_export_round_trip(self) -> None:
        walks = generate_walks(count=20, seed=7)
        with tempfile.TemporaryDirectory() as tmp:
            work_dir = Path(tmp)
            batches = write_batches(walks, work_dir, batch_size=10)
            source_path = work_dir / "source.json"
            reviews_dir = work_dir / "jsons"
            reviews_dir.mkdir()

            for idx, (batch_id, sample_ids) in enumerate(batches.items()):
                payload = {
                    "batch_id": batch_id,
                    "reviews": [
                        {
                            "sample_id": sid,
                            "review": {
                                "reasoning": "Balanced insulation for the walk.",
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


if __name__ == "__main__":
    unittest.main()
