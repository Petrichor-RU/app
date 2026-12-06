#!/usr/bin/env python3
"""Stratified synthetic walk generator for Petrichor's PopulationPrior review pipeline.

Generates balanced walks across 4 equal temperature bands (-10..5, 5..14, 14..22, 22..35 C,
~30% rainy), app-aligned outfits covering all 27 BuiltInClothingTypes, intentional over/under-
dressing offsets, and 4 counterfactual pair types (`one_layer`, `precipitation`,
`warmth_level`, `material`). Writes `source.json` and batch prompt text files ready for LLM
review.
"""

from __future__ import annotations

import argparse
import json
import random
from collections import Counter
from dataclasses import asdict
from pathlib import Path

from app_taxonomy import warmth_level_description
from wardrobe_catalogue import BY_ROLE, CATALOGUE, GarmentSpec

TEMP_BANDS: tuple[tuple[str, float, float], ...] = (
    ("cold", -10.0, 5.0),
    ("cool", 5.0, 14.0),
    ("mild", 14.0, 22.0),
    ("warm", 22.0, 35.0),
)

PERSONAS: tuple[dict[str, str], ...] = (
    {"climate_region": "Northern Europe", "climate_notes": "used to cool, damp, breezy weather", "thermal_sensitivity": "average"},
    {"climate_region": "Temperate UK / Netherlands", "climate_notes": "accustomed to mild, frequently rainy conditions", "thermal_sensitivity": "average"},
    {"climate_region": "Central Europe", "climate_notes": "experiences four distinct seasons", "thermal_sensitivity": "average"},
    {"climate_region": "Subarctic Canada", "climate_notes": "accustomed to harsh, freezing winters", "thermal_sensitivity": "runs_warm"},
    {"climate_region": "Nordic Coastal", "climate_notes": "comfortable in crisp wind and brisk temperatures", "thermal_sensitivity": "runs_warm"},
    {"climate_region": "Mediterranean Coast", "climate_notes": "used to warm dry summers and mild winters", "thermal_sensitivity": "runs_cold"},
    {"climate_region": "Subtropical Coastal", "climate_notes": "accustomed to warm humid weather year-round", "thermal_sensitivity": "runs_cold"},
)

LOCATIONS_BY_BAND: dict[str, tuple[str, ...]] = {
    "cold": ("Oslo", "Helsinki", "Montreal", "Munich", "Edinburgh"),
    "cool": ("Amsterdam", "Dublin", "Seattle", "Copenhagen", "Prague"),
    "mild": ("London", "Paris", "San Francisco", "Melbourne", "Zurich"),
    "warm": ("Barcelona", "Lisbon", "Rome", "Austin", "Athens"),
}

SEASONS_BY_BAND: dict[str, tuple[str, ...]] = {
    "cold": ("winter morning", "winter afternoon", "late autumn evening"),
    "cool": ("autumn morning", "early spring afternoon", "cool overcast day"),
    "mild": ("spring afternoon", "mild autumn day", "early summer morning"),
    "warm": ("summer afternoon", "warm late morning", "hot summer day"),
}

RAIN_PRECIP_COLD = ("sleet", "freezing drizzle", "cold steady rain")
RAIN_PRECIP_MILD = ("light rain", "steady rain", "passing rain showers")
WIND_LEVELS = ("calm", "light breeze", "moderate breeze", "brisk wind")
HUMIDITY_LEVELS = ("low", "moderate", "high")

# Counterfactual share (~40% of walks are pairs: 10% each across the 4 pair kinds).
COUNTERFACTUAL_KINDS: tuple[str, ...] = ("one_layer", "precipitation", "warmth_level", "material")


def _garment_dict(g: GarmentSpec) -> dict[str, object]:
    return {
        "slug": g.slug,
        "display_name": g.display_name,
        "clothing_type": g.clothing_type,
        "supertype": g.supertype,
        "role": g.role,
        "app_material": g.app_material,
        "warmth_level": g.warmth_level,
        "water_resistance": g.water_resistance,
        "fabric_details": g.fabric_details,
    }


def _target_warmth_level(dress_temp_c: float) -> float:
    """Rough desired per-garment warmth_level (1..5) for a given dressing temperature."""
    if dress_temp_c < 2.0:
        return 4.5
    if dress_temp_c < 10.0:
        return 3.5
    if dress_temp_c < 18.0:
        return 2.5
    if dress_temp_c < 25.0:
        return 1.6
    return 1.0


def _pick_weighted(
    rng: random.Random,
    candidates: list[GarmentSpec],
    target_level: float,
    prefer_rain_ready: bool = False,
) -> GarmentSpec:
    weights = []
    for g in candidates:
        dist = abs(g.warmth_level - target_level)
        w = 1.0 / (0.6 + dist * dist)
        if prefer_rain_ready and g.water_resistance in ("water_resistant", "waterproof"):
            w *= 2.2
        weights.append(w)
    return rng.choices(candidates, weights=weights, k=1)[0]


def _sample_weather(
    rng: random.Random,
    band_name: str,
    lo: float,
    hi: float,
    is_rainy: bool,
) -> dict[str, object]:
    temp_c = round(rng.uniform(lo, hi), 1)
    if is_rainy:
        precip = rng.choice(RAIN_PRECIP_COLD if temp_c <= 3.0 else RAIN_PRECIP_MILD)
        sky = "overcast"
        humidity = "high"
    else:
        precip = "none"
        sky = rng.choice(("clear sunny", "partly cloudy", "overcast"))
        humidity = rng.choice(HUMIDITY_LEVELS)
    return {
        "temperature_c": temp_c,
        "temp_band": band_name,
        "is_rainy": is_rainy,
        "precipitation": precip,
        "wind": rng.choice(WIND_LEVELS),
        "sky": sky,
        "humidity": humidity,
        "walk_minutes": rng.choice((20, 30, 45, 60)),
        "walk_location": rng.choice(LOCATIONS_BY_BAND[band_name]),
        "local_season": rng.choice(SEASONS_BY_BAND[band_name]),
    }


def _sample_outfit(
    rng: random.Random,
    temp_c: float,
    is_rainy: bool,
) -> list[GarmentSpec]:
    """App-aligned outfit combiner mirroring ConstructedCandidateBuilder & ZoneOptionRules."""
    # Intentional over-/under-dressing offsets capture crisp too_cold / perfect / too_warm boundaries.
    offset = rng.choices((-12.0, 0.0, 12.0), weights=(0.25, 0.50, 0.25), k=1)[0]
    dress_temp = max(-10.0, min(35.0, temp_c + offset))
    target_lvl = _target_warmth_level(dress_temp)
    outfit: list[GarmentSpec] = []

    use_full_body = rng.random() < (0.16 if dress_temp >= 12.0 else 0.08)
    has_collared_shirt = False
    has_trousers = False

    if use_full_body:
        dress = _pick_weighted(rng, BY_ROLE["full_body"], target_lvl)
        outfit.append(dress)
        if dress_temp < 18.0 or (is_rainy and dress_temp < 22.0):
            layer_pool = BY_ROLE["upper_mid"] + BY_ROLE["upper_outer"]
            outfit.append(_pick_weighted(rng, layer_pool, target_lvl, prefer_rain_ready=is_rainy))
    else:
        base = _pick_weighted(rng, BY_ROLE["upper_base"], target_lvl)
        outfit.append(base)
        has_collared_shirt = base.clothing_type == "Shirts"

        need_mid_or_outer = dress_temp < 18.0 or (is_rainy and dress_temp < 22.0)
        need_heavy_stack = dress_temp < 8.0
        if need_heavy_stack:
            outfit.append(_pick_weighted(rng, BY_ROLE["upper_mid"], target_lvl))
            outfit.append(_pick_weighted(rng, BY_ROLE["upper_outer"], target_lvl, prefer_rain_ready=is_rainy))
        elif need_mid_or_outer:
            roll = rng.random()
            if is_rainy and roll < 0.65:
                outfit.append(_pick_weighted(rng, BY_ROLE["upper_outer"], target_lvl, prefer_rain_ready=True))
            elif roll < 0.45:
                outfit.append(_pick_weighted(rng, BY_ROLE["upper_mid"], target_lvl))
            elif roll < 0.85:
                outfit.append(_pick_weighted(rng, BY_ROLE["upper_outer"], target_lvl, prefer_rain_ready=is_rainy))
            else:
                outfit.append(_pick_weighted(rng, BY_ROLE["upper_mid"], target_lvl))
                outfit.append(_pick_weighted(rng, BY_ROLE["upper_outer"], target_lvl, prefer_rain_ready=is_rainy))

        lower_pool = BY_ROLE["lower"]
        if dress_temp < 16.0:
            lower_pool = [g for g in lower_pool if g.clothing_type not in ("Shorts", "Skirts")] or lower_pool
        lower = _pick_weighted(rng, lower_pool, target_lvl, prefer_rain_ready=is_rainy)
        outfit.append(lower)
        has_trousers = lower.clothing_type in ("Pants", "Jeans")

    # Footwear (mirrors ZoneOptionRules: Rain Boots when rainy, Boots vs Sneakers around 10 C).
    footwear_pool = BY_ROLE["footwear"]
    if is_rainy and dress_temp < 19.0 and rng.random() < 0.45:
        rain_boots = [g for g in footwear_pool if g.clothing_type == "Rain Boots"]
        footwear = _pick_weighted(rng, rain_boots, target_lvl, prefer_rain_ready=True)
    elif dress_temp < 10.0:
        cold_shoes = [g for g in footwear_pool if g.clothing_type in ("Boots", "Rain Boots")]
        footwear = _pick_weighted(rng, cold_shoes, target_lvl, prefer_rain_ready=is_rainy)
    else:
        mild_shoes = [g for g in footwear_pool if g.clothing_type == "Sneakers"]
        footwear = _pick_weighted(rng, mild_shoes, target_lvl, prefer_rain_ready=is_rainy)
    outfit.append(footwear)

    # Headwear
    if dress_temp < 10.0 and rng.random() < 0.65:
        beanies = [g for g in BY_ROLE["headwear"] if g.clothing_type in ("Beanies", "Hats")]
        outfit.append(_pick_weighted(rng, beanies, target_lvl, prefer_rain_ready=is_rainy))
    elif rng.random() < 0.30:
        head_pool = [g for g in BY_ROLE["headwear"] if g.clothing_type in ("Caps", "Hats")]
        outfit.append(_pick_weighted(rng, head_pool, target_lvl, prefer_rain_ready=is_rainy))

    # Accessories
    acc_by_type: dict[str, list[GarmentSpec]] = {}
    for g in BY_ROLE["accessory"]:
        acc_by_type.setdefault(g.clothing_type, []).append(g)

    if dress_temp <= 15.0 and rng.random() < 0.40:
        outfit.append(_pick_weighted(rng, acc_by_type["Scarves"], target_lvl))
    if dress_temp <= 10.0 and rng.random() < 0.40:
        outfit.append(_pick_weighted(rng, acc_by_type["Gloves"], target_lvl, prefer_rain_ready=is_rainy))
    if not is_rainy and dress_temp >= 18.0 and rng.random() < 0.25:
        outfit.append(rng.choice(acc_by_type["Sunglasses"]))
    if has_collared_shirt and rng.random() < 0.15:
        outfit.append(rng.choice(acc_by_type["Ties"]))
    if has_trousers and rng.random() < 0.20:
        outfit.append(rng.choice(acc_by_type["Belts"]))

    return outfit


def _make_counterfactual_partner(
    rng: random.Random,
    kind: str,
    base_outfit: list[GarmentSpec],
    base_weather: dict[str, object],
) -> tuple[list[GarmentSpec], dict[str, object]] | None:
    """Create the partner walk for one of the 4 counterfactual pair types."""
    if kind == "precipitation":
        partner_weather = dict(base_weather)
        new_rain = not bool(base_weather["is_rainy"])
        partner_weather["is_rainy"] = new_rain
        if new_rain:
            temp_c = float(base_weather["temperature_c"])
            partner_weather["precipitation"] = rng.choice(RAIN_PRECIP_COLD if temp_c <= 3.0 else RAIN_PRECIP_MILD)
            partner_weather["sky"] = "overcast"
            partner_weather["humidity"] = "high"
        else:
            partner_weather["precipitation"] = "none"
            partner_weather["sky"] = "partly cloudy"
            partner_weather["humidity"] = "moderate"
        return list(base_outfit), partner_weather

    if kind == "one_layer":
        removable = [g for g in base_outfit if g.role in ("upper_mid", "upper_outer")]
        if removable:
            drop = rng.choice(removable)
            return [g for g in base_outfit if g.slug != drop.slug], dict(base_weather)
        # Add a mid or outer layer if none is present.
        extra = rng.choice(BY_ROLE["upper_mid"] + BY_ROLE["upper_outer"])
        return [*base_outfit, extra], dict(base_weather)

    if kind == "warmth_level":
        # Swap one garment for another with the SAME clothing_type AND app_material, different warmth_level.
        indices = list(range(len(base_outfit)))
        rng.shuffle(indices)
        for idx in indices:
            orig = base_outfit[idx]
            alts = [
                g
                for g in CATALOGUE
                if g.clothing_type == orig.clothing_type
                and g.app_material == orig.app_material
                and abs(g.warmth_level - orig.warmth_level) >= 1
            ]
            if alts:
                alts.sort(key=lambda g: abs(g.warmth_level - orig.warmth_level), reverse=True)
                chosen = rng.choice(alts[:2])
                new_outfit = list(base_outfit)
                new_outfit[idx] = chosen
                return new_outfit, dict(base_weather)
        return None

    if kind == "material":
        # Swap one garment for another with the SAME clothing_type and DIFFERENT app_material.
        indices = list(range(len(base_outfit)))
        rng.shuffle(indices)
        for idx in indices:
            orig = base_outfit[idx]
            alts = [
                g
                for g in CATALOGUE
                if g.clothing_type == orig.clothing_type
                and g.app_material != orig.app_material
            ]
            if alts:
                chosen = rng.choice(alts)
                new_outfit = list(base_outfit)
                new_outfit[idx] = chosen
                return new_outfit, dict(base_weather)
        return None

    raise ValueError(f"Unknown counterfactual kind: {kind!r}")


def generate_walks(count: int, seed: int, rain_rate: float = 0.30) -> list[dict[str, object]]:
    rng = random.Random(seed)
    walks: list[dict[str, object]] = []
    next_id = 1
    pair_counter = 1

    # Allocate ~40% of total count to counterfactual pairs (evenly across 4 kinds & 4 temp bands).
    n_pairs = int(round((count * 0.40) / 2.0))
    for pair_idx in range(n_pairs):
        band_name, lo, hi = TEMP_BANDS[pair_idx % len(TEMP_BANDS)]
        kind = COUNTERFACTUAL_KINDS[(pair_idx // len(TEMP_BANDS)) % len(COUNTERFACTUAL_KINDS)]
        persona = dict(rng.choice(PERSONAS))
        is_rainy = rng.random() < rain_rate
        base_weather = _sample_weather(rng, band_name, lo, hi, is_rainy)

        partner = None
        base_outfit: list[GarmentSpec] = []
        for _ in range(12):
            base_outfit = _sample_outfit(rng, float(base_weather["temperature_c"]), is_rainy)
            partner = _make_counterfactual_partner(rng, kind, base_outfit, base_weather)
            if partner is not None:
                break
        if partner is None:
            continue

        partner_outfit, partner_weather = partner
        cid = f"{kind}_{pair_counter:04d}"
        pair_counter += 1
        for outfit, weather in ((base_outfit, base_weather), (partner_outfit, partner_weather)):
            walks.append(
                {
                    "sample_id": next_id,
                    "comparison_id": cid,
                    "comparison_kind": kind,
                    "persona": persona,
                    "weather": weather,
                    "outfit": [_garment_dict(g) for g in outfit],
                }
            )
            next_id += 1

    # Fill the remainder with independent single walks evenly stratified across the 4 temp bands.
    single_idx = 0
    while len(walks) < count:
        band_name, lo, hi = TEMP_BANDS[single_idx % len(TEMP_BANDS)]
        single_idx += 1
        persona = dict(rng.choice(PERSONAS))
        is_rainy = rng.random() < rain_rate
        weather = _sample_weather(rng, band_name, lo, hi, is_rainy)
        outfit = _sample_outfit(rng, float(weather["temperature_c"]), is_rainy)
        walks.append(
            {
                "sample_id": next_id,
                "comparison_id": None,
                "comparison_kind": "single",
                "persona": persona,
                "weather": weather,
                "outfit": [_garment_dict(g) for g in outfit],
            }
        )
        next_id += 1

    return walks[:count]


def format_batch_prompt(batch_id: str, batch_walks: list[dict[str, object]]) -> str:
    lines = [
        "You are an expert apparel thermal-comfort evaluator.",
        "Evaluate each outdoor walking scenario below and return ONLY valid JSON matching this schema:",
        "{",
        f'  "batch_id": "{batch_id}",',
        '  "reviews": [',
        "    {",
        '      "sample_id": <int>,',
        '      "review": {',
        '        "reasoning": "<2-4 concise sentences evaluating layering, warmth_level, app_material, and weather>",',
        '        "comfort_score": <int 1..5 where 1=miserable, 3=tolerable, 5=ideal>,',
        '        "thermal_sensation": "<too_cold | perfect | too_warm>",',
        '        "got_wet": <true | false>,',
        '        "wetness_details": "<brief note on rain/dampness impact or dry conditions>"',
        "      }",
        "    }",
        "  ]",
        "}",
        "",
        "Evaluation rules:",
        "- Pay close attention to BOTH `app_material` AND `warmth_level` (1/5 Very light .. 5/5 Very warm).",
        "  `warmth_level` reflects actual garment insulation/thickness even when `clothing_type + app_material` looks",
        "  lighter or heavier on paper (e.g. a 5/5 polyester winter parka is far warmer than a 2/5 polyester rain shell).",
        "- Account for material properties: cotton chills when soaked, wool retains warmth when damp, linen breathes",
        "  in heat, leather blocks wind, waterproof/water-resistant polyester sheds rain.",
        "- Judge against the walker's persona thermal sensitivity, walk duration, temperature, wind, and precipitation.",
        "",
        "Scenarios:",
    ]
    for w in batch_walks:
        p = w["persona"]
        wx = w["weather"]
        lines.append(f"\n--- Sample {w['sample_id']} ---")
        lines.append(
            f"Persona: {p['climate_region']} ({p['climate_notes']}); thermal_sensitivity={p['thermal_sensitivity']}"
        )
        lines.append(
            f"Weather: {wx['temperature_c']} C, rainy={wx['is_rainy']} ({wx['precipitation']}), "
            f"wind={wx['wind']}, sky={wx['sky']}, humidity={wx['humidity']}, "
            f"{wx['walk_minutes']} min walk in {wx['walk_location']} ({wx['local_season']})"
        )
        lines.append("Outfit:")
        for item in w["outfit"]:
            wl = warmth_level_description(int(item["warmth_level"]))
            lines.append(
                f"  - {item['display_name']} | clothing_type={item['clothing_type']} ({item['supertype']}) "
                f"| app_material={item['app_material']} | warmth_level={wl} "
                f"| water_resistance={item['water_resistance']} | {item['fabric_details']}"
            )
    return "\n".join(lines) + "\n"


def write_batches(walks: list[dict[str, object]], output_dir: Path, batch_size: int) -> dict[str, list[int]]:
    prompts_dir = output_dir / "prompts"
    prompts_dir.mkdir(parents=True, exist_ok=True)
    batches: dict[str, list[int]] = {}
    for start in range(0, len(walks), batch_size):
        chunk = walks[start : start + batch_size]
        first_id = int(chunk[0]["sample_id"])
        last_id = int(chunk[-1]["sample_id"])
        batch_id = f"{first_id:04d}-{last_id:04d}"
        batches[batch_id] = [int(w["sample_id"]) for w in chunk]
        (prompts_dir / f"batch_{batch_id}.txt").write_text(
            format_batch_prompt(batch_id, chunk),
            encoding="utf-8",
        )
    source = {"version": 2, "batches": batches, "walks": walks}
    (output_dir / "source.json").write_text(json.dumps(source, indent=2) + "\n", encoding="utf-8")
    return batches


def print_summary(walks: list[dict[str, object]]) -> None:
    bands = Counter(w["weather"]["temp_band"] for w in walks)
    kinds = Counter(w["comparison_kind"] for w in walks)
    rainy = sum(1 for w in walks if w["weather"]["is_rainy"])
    types = Counter(item["clothing_type"] for w in walks for item in w["outfit"])
    print(f"Generated {len(walks)} walks | rainy={rainy} ({rainy / len(walks):.1%})")
    print(f"Temp bands: {dict(sorted(bands.items()))}")
    print(f"Comparison kinds: {dict(sorted(kinds.items()))}")
    print(f"Distinct clothing_types covered: {len(types)}/27")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--count", type=int, default=2200, help="Total walks to generate (default: 2200)")
    parser.add_argument("--seed", type=int, default=42, help="Deterministic RNG seed")
    parser.add_argument("--batch-size", type=int, default=10, help="Walks per prompt batch")
    parser.add_argument("--output-dir", type=Path, default=Path("out"), help="Directory for source.json and prompts/")
    parser.add_argument("--dry-run", action="store_true", help="Print summary without writing files")
    args = parser.parse_args()

    walks = generate_walks(count=args.count, seed=args.seed)
    print_summary(walks)
    if not args.dry_run:
        batches = write_batches(walks, args.output_dir, args.batch_size)
        print(f"Wrote {len(batches)} batches and source.json to {args.output_dir}")


if __name__ == "__main__":
    main()
