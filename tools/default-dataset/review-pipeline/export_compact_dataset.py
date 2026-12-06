#!/usr/bin/env python3
"""Exports validated synthetic outfit reviews into the compact JVM test dataset.

Supports both:
- v2 pipeline outputs (`source.json` + `jsons/*.json`)
- Legacy v1 bootstrap (`merge_kit.zip` + `jsons/*.json`), applying the v5 BuiltInClothingTypes
  remap and preserving each garment's `warmth_score` as `warmthLevel`.

Strips all LLM prose and persona narratives, emitting only the structured fields consumed by
`PopulationPriorFitter.kt`.
"""

from __future__ import annotations

import argparse
import csv
import io
import json
import zipfile
from pathlib import Path

from app_taxonomy import LEGACY_CATEGORY_TO_V5_TYPE, MATERIALS, TYPE_BY_NAME, WARMTH_LEVEL_LABELS
from validate_batch import validate_review_file


def _load_source(source_path: Path) -> tuple[dict, dict[int, dict[str, str]]]:
    if source_path.suffix == ".zip":
        with zipfile.ZipFile(source_path) as zf:
            source = json.loads(zf.read("source.json").decode("utf-8"))
            csv_by_id: dict[int, dict[str, str]] = {}
            if "source.csv" in zf.namelist():
                with zf.open("source.csv") as f:
                    csv_by_id = {
                        int(row["sample_id"]): row
                        for row in csv.DictReader(io.TextIOWrapper(f, encoding="utf-8"))
                    }
            return source, csv_by_id
    return json.loads(source_path.read_text(encoding="utf-8")), {}


def _resolve_clothing_type(item: dict) -> str:
    category = str(item.get("category") or "").strip()
    if category in LEGACY_CATEGORY_TO_V5_TYPE:
        resolved = LEGACY_CATEGORY_TO_V5_TYPE[category]
    else:
        resolved = str(item["clothing_type"]).strip()
    if resolved not in TYPE_BY_NAME:
        raise ValueError(f"Unknown clothing_type {resolved!r} (category={category!r})")
    return resolved


def _resolve_material(item: dict) -> str:
    material = str(item.get("app_material") or "UNKNOWN").strip().upper()
    if material not in MATERIALS:
        raise ValueError(f"Unknown app_material {material!r}")
    return material


def _resolve_warmth_level(item: dict) -> int | None:
    raw = item.get("warmth_level")
    if raw is None:
        raw = item.get("warmth_score")
    if raw is None:
        return None
    level = int(raw)
    if level not in WARMTH_LEVEL_LABELS:
        raise ValueError(f"Out-of-range warmth_level {level!r}")
    return level


def export_dataset(source_path: Path, reviews_dir: Path, output_path: Path) -> list[dict[str, object]]:
    source, csv_by_id = _load_source(source_path)
    batches = {str(k): [int(x) for x in v] for k, v in source["batches"].items()}

    json_files = sorted(reviews_dir.glob("*.json"))
    if not json_files:
        raise ValueError(f"No review JSON files found in {reviews_dir}")

    labels: dict[int, dict] = {}
    for path in json_files:
        batch_labels = validate_review_file(path, batches)
        for sid, review in batch_labels.items():
            if sid in labels and labels[sid] != review:
                raise ValueError(f"Conflicting reviews for sample_id {sid} in {path.name}")
            labels[sid] = review

    expected_ids = {int(w["sample_id"]) for w in source["walks"]}
    missing = expected_ids - set(labels)
    if missing:
        raise ValueError(f"Missing {len(missing)} reviewed sample_ids (first few: {sorted(missing)[:10]})")

    records: list[dict[str, object]] = []
    for walk in sorted(source["walks"], key=lambda w: int(w["sample_id"])):
        sid = int(walk["sample_id"])
        csv_row = csv_by_id.get(sid, {})
        cid_raw = walk.get("comparison_id") or csv_row.get("comparison_id") or ""
        cid = str(cid_raw).strip() or None
        ckind = str(walk.get("comparison_kind") or csv_row.get("comparison_kind") or "single").strip() or "single"
        sensitivity = str(walk["persona"]["thermal_sensitivity"]).strip()
        weather = walk["weather"]
        review = labels[sid]

        outfit = [
            {
                "type": _resolve_clothing_type(item),
                "material": _resolve_material(item),
                "warmthLevel": _resolve_warmth_level(item),
            }
            for item in walk["outfit"]
        ]

        records.append(
            {
                "sampleId": sid,
                "comparisonId": cid,
                "comparisonKind": ckind,
                "thermalSensitivity": sensitivity,
                "tempC": float(weather["temperature_c"]),
                "isRainy": bool(weather["is_rainy"]),
                "comfortScore": int(review["comfort_score"]),
                "thermalSensation": str(review["thermal_sensation"]),
                "outfit": outfit,
            }
        )

    output_path.parent.mkdir(parents=True, exist_ok=True)
    output_path.write_text(json.dumps(records, separators=(",", ":")) + "\n", encoding="utf-8")
    return records


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, required=True, help="Path to source.json or legacy merge_kit.zip")
    parser.add_argument("--reviews-dir", type=Path, required=True, help="Directory containing validated batch *.json files")
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("shared/testResources@jvm/recommendation/population_prior_walks.json"),
        help="Destination compact JSON path",
    )
    args = parser.parse_args()

    records = export_dataset(args.source, args.reviews_dir, args.output)
    print(f"Exported {len(records)} walks to {args.output} ({args.output.stat().st_size:,} bytes)")


if __name__ == "__main__":
    main()
