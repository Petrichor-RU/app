#!/usr/bin/env python3
"""Strict JSON schema and batch_id / sample_id validator for review batch outputs."""

from __future__ import annotations

import argparse
import json
import re
import sys
import zipfile
from pathlib import Path

REVIEW_FIELDS = {"reasoning", "comfort_score", "thermal_sensation", "got_wet", "wetness_details"}
VERDICTS = {"too_cold", "perfect", "too_warm"}
FENCED_JSON_RE = re.compile(r"^\s*```(?:json)?\s*\n?(.*?)\n?\s*```\s*$", re.DOTALL | re.IGNORECASE)


def strip_json_fences(raw_text: str) -> str:
    """Strip optional markdown code fences surrounding a JSON response."""
    match = FENCED_JSON_RE.match(raw_text)
    return match.group(1).strip() if match else raw_text.strip()


def unwrap_review_payload(payload: object) -> dict:
    """Unwrap single-key batch wrappers such as `{"0101-0110": {"batch_id": ..., "reviews": [...]}}`."""
    if isinstance(payload, dict) and "batch_id" not in payload and len(payload) == 1:
        inner = next(iter(payload.values()))
        if isinstance(inner, dict) and "batch_id" in inner:
            return inner
    if not isinstance(payload, dict):
        raise ValueError("Review payload must be a JSON object")
    return payload


def load_batches_map(source_path: Path) -> dict[str, list[int]]:
    if source_path.suffix == ".zip":
        with zipfile.ZipFile(source_path) as zf:
            source = json.loads(zf.read("source.json").decode("utf-8"))
    else:
        source = json.loads(source_path.read_text(encoding="utf-8"))
    return {str(k): [int(x) for x in v] for k, v in source["batches"].items()}


def validate_review_file(
    review_path: Path,
    batches: dict[str, list[int]],
    normalise: bool = False,
) -> dict[int, dict]:
    cleaned_text = strip_json_fences(review_path.read_text(encoding="utf-8-sig"))
    raw_payload = json.loads(cleaned_text)
    payload = unwrap_review_payload(raw_payload)
    batch_id = payload.get("batch_id")
    if batch_id not in batches:
        raise ValueError(f"{review_path.name}: unknown batch_id {batch_id!r}")
    allowed_ids = set(batches[batch_id])
    reviews = payload.get("reviews")
    if not isinstance(reviews, list):
        raise ValueError(f"{review_path.name}: reviews must be a list")

    labels: dict[int, dict] = {}
    for row in reviews:
        if not isinstance(row, dict) or "sample_id" not in row or "review" not in row:
            raise ValueError(f"{review_path.name}: malformed review row {row!r}")
        sid = row["sample_id"]
        review = row["review"]
        if type(sid) is not int or sid not in allowed_ids:
            raise ValueError(f"{review_path.name}: unexpected sample_id {sid!r} for batch {batch_id}")
        if not isinstance(review, dict) or set(review) != REVIEW_FIELDS:
            raise ValueError(f"{review_path.name}: incorrect review fields for sample {sid}")
        score = review["comfort_score"]
        if type(score) is not int or not 1 <= score <= 5:
            raise ValueError(f"{review_path.name}: invalid comfort_score {score!r} for sample {sid}")
        if review["thermal_sensation"] not in VERDICTS or type(review["got_wet"]) is not bool:
            raise ValueError(f"{review_path.name}: invalid thermal_sensation or got_wet for sample {sid}")
        if not all(isinstance(review[k], str) and review[k].strip() for k in ("reasoning", "wetness_details")):
            raise ValueError(f"{review_path.name}: empty review text for sample {sid}")
        if sid in labels and labels[sid] != review:
            raise ValueError(f"{review_path.name}: duplicate conflicting review for sample {sid}")
        labels[sid] = review

    missing = allowed_ids - set(labels)
    if missing:
        raise ValueError(f"{review_path.name}: missing sample_ids in batch {batch_id}: {sorted(missing)}")

    if normalise:
        normalised = {
            "batch_id": batch_id,
            "reviews": [{"sample_id": sid, "review": labels[sid]} for sid in batches[batch_id]],
        }
        review_path.write_text(json.dumps(normalised, indent=2) + "\n", encoding="utf-8")
    return labels


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, required=True, help="Path to source.json or legacy merge_kit.zip")
    parser.add_argument(
        "--normalise",
        action="store_true",
        help="Rewrite validated files in-place as clean, unfenced JSON",
    )
    parser.add_argument("files", nargs="+", type=Path, help="One or more review JSON files or directories")
    args = parser.parse_args()

    batches = load_batches_map(args.source)
    json_files: list[Path] = []
    for target in args.files:
        if target.is_dir():
            json_files.extend(sorted(target.glob("*.json")))
        else:
            json_files.append(target)

    if not json_files:
        print("No JSON files to validate.", file=sys.stderr)
        sys.exit(1)

    total_reviews = 0
    errors = 0
    for path in json_files:
        try:
            labels = validate_review_file(path, batches, normalise=args.normalise)
            total_reviews += len(labels)
        except Exception as exc:  # noqa: BLE001
            print(f"INVALID: {exc}", file=sys.stderr)
            errors += 1

    if errors:
        print(f"Validation failed: {errors}/{len(json_files)} file(s) invalid.", file=sys.stderr)
        sys.exit(1)
    print(f"OK: validated {len(json_files)} batch file(s), {total_reviews} reviews.")


if __name__ == "__main__":
    main()
