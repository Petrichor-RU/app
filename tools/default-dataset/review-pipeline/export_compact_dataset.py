#!/usr/bin/env python3
"""Exports validated synthetic outfit reviews into the compact JVM test dataset.

Supports both:
- v2/v3 pipeline outputs (`source.json` + `jsons/*.json`) where `warmth_level` is type-relative
  and `water_resistance` (`NONE`, `WATER_RESISTANT`, `WATERPROOF`) is exported when present
- Legacy v1 bootstrap (`merge_kit.zip` + `jsons/*.json`), applying the v5 BuiltInClothingTypes
  remap and remapping legacy absolute `warmth_score` values onto the type-relative `1..5` scale.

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

from app_taxonomy import (
    LEGACY_CATEGORY_TO_V5_TYPE,
    MATERIALS,
    TYPE_BY_NAME,
    WARMTH_LEVEL_LABELS,
    WATER_RESISTANCE_LEVELS,
)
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


# Legacy v1 exports encoded warmth_score on an absolute 1..5 scale, compressing lighter or
# heavier types to one end. Remap those legacy values onto each type's relative 1..5 scale.
LEGACY_WARMTH_LEVEL_REMAP: dict[str, dict[int, int]] = {
    "T-Shirts": {1: 2, 2: 4},
    "Shorts": {1: 2, 2: 4},
    "Caps": {1: 2, 2: 4},
    "Shirts": {1: 1, 2: 3, 3: 5},
    "Dresses": {1: 1, 2: 3, 3: 5},
    "Coats": {3: 2, 4: 4, 5: 5},
    "Hoodies": {1: 1, 2: 2, 3: 3, 4: 5},
    "Sweaters": {1: 1, 2: 2, 3: 3, 4: 5},
    "Sneakers": {1: 1, 2: 2, 3: 4, 4: 5},
}


def remap_legacy_warmth_level(clothing_type: str, warmth_level: int | None) -> int | None:
    if warmth_level is None:
        return None
    return LEGACY_WARMTH_LEVEL_REMAP.get(clothing_type, {}).get(warmth_level, warmth_level)


def remap_compact_records(records: list[dict[str, object]]) -> list[dict[str, object]]:
    remapped: list[dict[str, object]] = []
    for record in records:
        outfit = [
            {
                **item,
                "warmthLevel": remap_legacy_warmth_level(str(item["type"]), item.get("warmthLevel")),
            }
            for item in record["outfit"]
        ]
        remapped.append({**record, "outfit": outfit})
    return remapped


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


def _resolve_warmth_level(
    item: dict,
    clothing_type: str,
    is_legacy_v1: bool,
) -> int | None:
    raw = item.get("warmth_level")
    if raw is None:
        raw = item.get("warmth_score")
    if raw is None:
        return None
    level = int(raw)
    if level not in WARMTH_LEVEL_LABELS:
        raise ValueError(f"Out-of-range warmth_level {level!r}")
    return remap_legacy_warmth_level(clothing_type, level) if is_legacy_v1 else level


def export_dataset(source_path: Path, reviews_dir: Path, output_path: Path) -> list[dict[str, object]]:
    source, csv_by_id = _load_source(source_path)
    is_legacy_v1 = int(source.get("version", 1)) < 2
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

        outfit = []
        for item in walk["outfit"]:
            clothing_type = _resolve_clothing_type(item)
            garment_record: dict[str, object] = {
                "type": clothing_type,
                "material": _resolve_material(item),
                "warmthLevel": _resolve_warmth_level(item, clothing_type, is_legacy_v1),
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
