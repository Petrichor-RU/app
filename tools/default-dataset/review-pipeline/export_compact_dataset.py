#!/usr/bin/env python3
"""Exports validated synthetic outfit reviews into the compact JVM test dataset.

Reads v2/v3 pipeline outputs (`source.json` + `jsons/*.json`) where `warmth_level` is
type-relative and `water_resistance` (`NONE`, `WATER_RESISTANT`, `WATERPROOF`) is exported when
present. Strips all LLM prose and persona narratives, emitting only the structured fields consumed
by `PopulationPriorFitter.kt`.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path

from app_taxonomy import (
    MATERIALS,
    TYPE_BY_NAME,
    WARMTH_LEVEL_LABELS,
    WATER_RESISTANCE_LEVELS,
)
from validate_batch import validate_review_file


def _resolve_clothing_type(item: dict) -> str:
    resolved = str(item["clothing_type"]).strip()
    if resolved not in TYPE_BY_NAME:
        raise ValueError(f"Unknown clothing_type {resolved!r}")
    return resolved


def _resolve_material(item: dict) -> str:
    material = str(item.get("app_material") or "UNKNOWN").strip().upper()
    if material not in MATERIALS:
        raise ValueError(f"Unknown app_material {material!r}")
    return material


def _resolve_water_resistance(item: dict) -> str | None:
    raw = item.get("water_resistance")
    if raw is None:
        return None
    level = str(raw).strip().upper()
    if not level:
        return None
    if level not in WATER_RESISTANCE_LEVELS:
        raise ValueError(f"Unknown water_resistance {level!r}")
    return level


def _resolve_warmth_level(item: dict) -> int | None:
    raw = item.get("warmth_level")
    if raw is None:
        return None
    level = int(raw)
    if level not in WARMTH_LEVEL_LABELS:
        raise ValueError(f"Out-of-range warmth_level {level!r}")
    return level


def export_dataset(source_path: Path, reviews_dir: Path, output_path: Path) -> list[dict[str, object]]:
    source = json.loads(source_path.read_text(encoding="utf-8"))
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
        cid = str(walk.get("comparison_id") or "").strip() or None
        ckind = str(walk.get("comparison_kind") or "single").strip() or "single"
        sensitivity = str(walk["persona"]["thermal_sensitivity"]).strip()
        weather = walk["weather"]
        review = labels[sid]

        outfit = []
        for item in walk["outfit"]:
            garment_record: dict[str, object] = {
                "type": _resolve_clothing_type(item),
                "material": _resolve_material(item),
                "warmthLevel": _resolve_warmth_level(item),
            }
            water_resistance = _resolve_water_resistance(item)
            if water_resistance is not None:
                garment_record["waterResistance"] = water_resistance
            outfit.append(garment_record)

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
    parser.add_argument("--source", type=Path, required=True, help="Path to source.json")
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
