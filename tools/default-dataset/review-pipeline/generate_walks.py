#!/usr/bin/env python3
"""Stratified synthetic walk generator for Petrichor's PopulationPrior review pipeline (v4).

Generates balanced walks (default: 2560) across:
- 4 equal temperature bands (-10..5, 5..14, 14..22, 22..35 C, ~30% rainy overall, ~70% rainy for
  water_resistance pairs),
- All 27 BuiltInClothingTypes AND a dedicated default-wardrobe cold-start slice using Petrichor's
  exact 15 bundled DefaultGarmentTemplates (without footwear),
- Type-relative `warmth_level` (1..5) and explicit `water_resistance` (NONE / WATER_RESISTANT /
  WATERPROOF) assuming the upcoming optional water-resistance wardrobe option,
- Band-aware over/under-dressing offsets and decoupled upper layer counts, and
- 8 counterfactual pair types (`one_layer`, `layer_tradeoff`, `extremities`, `lower_warmth`,
  `precipitation`, `warmth_level`, `material`, `water_resistance`).

Writes `source.json` (version 4) and batch prompt text files ready for LLM review.
"""

from __future__ import annotations

import argparse
import json
import math
import random
from collections import Counter
from pathlib import Path

from app_taxonomy import (
    COLD_LAYER_MAX_TEMP_C,
    DEFAULT_GARMENT_TEMPLATES,
    HEAVY_STACK_MAX_TEMP_C,
    OUTER_LAYER_MAX_TEMP_C,
    RAINY_OUTER_MAX_TEMP_C,
    outfit_zone_signals,
    piece_warmth,
    warmth_level_description,
    water_resistance_description,
)
from wardrobe_catalogue import BY_ROLE, CATALOGUE, DEFAULT_BY_ROLE, GarmentSpec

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

# Counterfactual share (50% of walks are pairs across 8 balanced pair kinds).
COUNTERFACTUAL_KINDS: tuple[str, ...] = (
    "one_layer",
    "layer_tradeoff",
    "extremities",
    "lower_warmth",
    "precipitation",
    "warmth_level",
    "material",
    "water_resistance",
)

DEFAULT_COUNTERFACTUAL_KINDS: frozenset[str] = frozenset(
    {"one_layer", "precipitation", "extremities", "lower_warmth"}
)

UPPER_ROLES: frozenset[str] = frozenset({"upper_base", "upper_mid", "upper_outer"})
THERMAL_EXTREMITY_TYPES: frozenset[str] = frozenset({"Beanies", "Caps", "Hats", "Scarves", "Gloves"})
COLD_ONLY_LOWER_TYPES: frozenset[str] = frozenset({"Joggers", "Leggings"})
LIGHT_LOWER_TYPES: frozenset[str] = frozenset({"Shorts", "Skirts"})

# Role preference order when creating water_resistance counterfactual swaps.
WATER_RESISTANCE_ROLE_PRIORITY: tuple[str, ...] = (
    "upper_outer",
    "footwear",
    "lower",
    "headwear",
    "upper_mid",
    "accessory",
    "upper_base",
    "full_body",
)

WATER_RESISTANCE_RANK: dict[str, int] = {
    "NONE": 0,
    "WATER_RESISTANT": 1,
    "WATERPROOF": 2,
}


def _garment_warmth(g: GarmentSpec) -> float:
    return piece_warmth(g.clothing_type, g.app_material, g.warmth_level)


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
        "default_template_key": g.default_template_key,
    }


def _target_warmth_level(dress_temp_c: float) -> float:
    """Rough desired type-relative warmth_level (1..5) for a given dressing temperature."""
    if dress_temp_c < 2.0:
        return 4.6
    if dress_temp_c < 10.0:
        return 3.8
    if dress_temp_c < 18.0:
        return 3.0
    if dress_temp_c < 25.0:
        return 2.2
    return 1.4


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
        if prefer_rain_ready:
            if g.water_resistance == "WATERPROOF":
                w *= 2.5
            elif g.water_resistance == "WATER_RESISTANT":
                w *= 1.8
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


def _sample_default_wardrobe_outfit(
    rng: random.Random,
    temp_c: float,
    is_rainy: bool,
) -> list[GarmentSpec]:
    """Samples an outfit strictly from Petrichor's 15 bundled default sample garments (no footwear)."""
    if temp_c >= 22.0:
        offset = rng.choices((-8.0, 0.0, 4.0), weights=(0.15, 0.65, 0.20), k=1)[0]
    else:
        offset = rng.choices((-10.0, 0.0, 10.0), weights=(0.22, 0.56, 0.22), k=1)[0]
    dress_temp = max(-10.0, min(35.0, temp_c + offset))
    target_lvl = _target_warmth_level(dress_temp)
    outfit: list[GarmentSpec] = []

    base_pool = DEFAULT_BY_ROLE["upper_base"]
    need_mid_or_outer = dress_temp < OUTER_LAYER_MAX_TEMP_C or (is_rainy and dress_temp < RAINY_OUTER_MAX_TEMP_C)
    need_heavy_stack = dress_temp < HEAVY_STACK_MAX_TEMP_C
    outer_pool = [
        g
        for g in DEFAULT_BY_ROLE["upper_outer"]
        if g.clothing_type != "Coats" or dress_temp < COLD_LAYER_MAX_TEMP_C
    ] or DEFAULT_BY_ROLE["upper_outer"]

    def pick_default_base(lvl: float) -> GarmentSpec:
        if dress_temp >= 23.0:
            if rng.random() < 0.70:
                return [g for g in base_pool if g.clothing_type == "T-Shirts"][0]
            return _pick_weighted(rng, base_pool, 1.6)
        if dress_temp < 10.0:
            return _pick_weighted(rng, base_pool, lvl)
        return _pick_weighted(rng, base_pool, lvl)

    if need_heavy_stack:
        layer_roll = rng.random()
        if layer_roll < 0.38:
            outfit.append(pick_default_base(1.8))
            outfit.append(_pick_weighted(rng, DEFAULT_BY_ROLE["upper_mid"], 2.5))
            outfit.append(_pick_weighted(rng, outer_pool, 3.2, prefer_rain_ready=is_rainy))
        elif layer_roll < 0.80:
            outfit.append(pick_default_base(4.0))
            if rng.random() < 0.70:
                outfit.append(_pick_weighted(rng, outer_pool, 4.9, prefer_rain_ready=is_rainy))
            else:
                outfit.append(_pick_weighted(rng, DEFAULT_BY_ROLE["upper_mid"], 4.9))
        else:
            single_pool = [
                g
                for g in DEFAULT_BY_ROLE["upper_base"] + DEFAULT_BY_ROLE["upper_mid"]
                if g.clothing_type in ("Longsleeves", "Sweaters", "Hoodies")
            ]
            outfit.append(_pick_weighted(rng, single_pool, 4.8))
    elif need_mid_or_outer:
        roll = rng.random()
        if roll < 0.25 and (not is_rainy or rng.random() < 0.50):
            if rng.random() < 0.75:
                warm_mids = [
                    g for g in DEFAULT_BY_ROLE["upper_mid"] if g.clothing_type in ("Sweaters", "Hoodies")
                ]
                outfit.append(_pick_weighted(rng, warm_mids, 4.5))
            else:
                outfit.append(pick_default_base(3.8))
        elif roll < 0.78:
            base_lvl = min(target_lvl, 2.0) if rng.random() < 0.45 else target_lvl
            layer_lvl = min(target_lvl, 2.5) if base_lvl <= 2.0 else target_lvl
            outfit.append(pick_default_base(base_lvl))
            if is_rainy and rng.random() < 0.65:
                outfit.append(_pick_weighted(rng, outer_pool, layer_lvl, prefer_rain_ready=True))
            elif rng.random() < 0.50:
                outfit.append(_pick_weighted(rng, DEFAULT_BY_ROLE["upper_mid"], layer_lvl))
            else:
                outfit.append(_pick_weighted(rng, outer_pool, layer_lvl, prefer_rain_ready=is_rainy))
        else:
            outfit.append(pick_default_base(1.5))
            outfit.append(_pick_weighted(rng, DEFAULT_BY_ROLE["upper_mid"], 2.2))
            outfit.append(_pick_weighted(rng, outer_pool, 2.0, prefer_rain_ready=is_rainy))
    else:
        outfit.append(pick_default_base(target_lvl))
        two_layer_prob = 0.28 if dress_temp < 26.0 else 0.12
        if rng.random() < two_layer_prob:
            light_layers = [
                g
                for g in DEFAULT_BY_ROLE["upper_mid"] + outer_pool
                if g.warmth_level <= 3 and g.clothing_type != "Coats"
            ]
            if light_layers:
                outfit.append(_pick_weighted(rng, light_layers, 2.0))

    lower_pool = DEFAULT_BY_ROLE["lower"]
    non_shorts = [g for g in lower_pool if g.clothing_type != "Shorts"]
    shorts_list = [g for g in lower_pool if g.clothing_type == "Shorts"]
    if dress_temp >= 24.0:
        if rng.random() < 0.62:
            outfit.append(shorts_list[0])
        else:
            outfit.append(_pick_weighted(rng, non_shorts, target_lvl))
    elif dress_temp >= 18.0:
        if rng.random() < 0.25:
            outfit.append(shorts_list[0])
        else:
            outfit.append(_pick_weighted(rng, non_shorts, target_lvl))
    else:
        if rng.random() < 0.92:
            outfit.append(_pick_weighted(rng, non_shorts, target_lvl))
        else:
            outfit.append(_pick_weighted(rng, lower_pool, target_lvl))

    if dress_temp < COLD_LAYER_MAX_TEMP_C:
        if rng.random() < 0.65:
            beanies = [g for g in DEFAULT_BY_ROLE["headwear"] if g.clothing_type == "Beanies"]
            outfit.append(beanies[0])
    elif rng.random() < 0.35:
        caps = [g for g in DEFAULT_BY_ROLE["headwear"] if g.clothing_type == "Caps"]
        outfit.append(caps[0])

    acc_by_type = {g.clothing_type: g for g in DEFAULT_BY_ROLE["accessory"]}
    if dress_temp < 15.0 and rng.random() < 0.55:
        outfit.append(acc_by_type["Scarves"])
    if dress_temp < 10.0 and rng.random() < 0.55:
        outfit.append(acc_by_type["Gloves"])

    return outfit


def _sample_outfit(
    rng: random.Random,
    temp_c: float,
    is_rainy: bool,
) -> list[GarmentSpec]:
    """App-aligned outfit combiner covering all 27 BuiltInClothingTypes."""
    # Band-aware over-/under-dressing offsets preserve crisp boundary coverage without hot-band saturation.
    if temp_c >= 22.0:
        offset = rng.choices((-10.0, 0.0, 4.0), weights=(0.15, 0.65, 0.20), k=1)[0]
    else:
        offset = rng.choices((-12.0, 0.0, 12.0), weights=(0.25, 0.50, 0.25), k=1)[0]
    dress_temp = max(-10.0, min(35.0, temp_c + offset))
    target_lvl = _target_warmth_level(dress_temp)
    outfit: list[GarmentSpec] = []

    if dress_temp >= 22.0:
        full_body_prob = 0.20
    elif dress_temp >= 12.0:
        full_body_prob = 0.15
    else:
        full_body_prob = 0.06
    use_full_body = rng.random() < full_body_prob
    has_collared_shirt = False
    has_trousers = False

    outer_pool = [
        g
        for g in BY_ROLE["upper_outer"]
        if g.clothing_type != "Coats" or dress_temp < COLD_LAYER_MAX_TEMP_C or (is_rainy and g.warmth_level <= 2)
    ] or BY_ROLE["upper_outer"]

    if use_full_body:
        dress = _pick_weighted(rng, BY_ROLE["full_body"], target_lvl)
        outfit.append(dress)
        if dress_temp < OUTER_LAYER_MAX_TEMP_C or (is_rainy and dress_temp < RAINY_OUTER_MAX_TEMP_C):
            layer_pool = BY_ROLE["upper_mid"] + outer_pool
            outfit.append(_pick_weighted(rng, layer_pool, target_lvl, prefer_rain_ready=is_rainy))
    else:
        def pick_full_base(lvl: float) -> GarmentSpec:
            if dress_temp >= 23.0 and rng.random() < 0.85:
                pool = [g for g in BY_ROLE["upper_base"] if g.clothing_type != "Longsleeves"]
                return _pick_weighted(rng, pool, 1.5)
            return _pick_weighted(rng, BY_ROLE["upper_base"], lvl)

        warm_mids = [g for g in BY_ROLE["upper_mid"] if g.clothing_type in ("Sweaters", "Hoodies")]
        need_mid_or_outer = dress_temp < OUTER_LAYER_MAX_TEMP_C or (is_rainy and dress_temp < RAINY_OUTER_MAX_TEMP_C)
        need_heavy_stack = dress_temp < HEAVY_STACK_MAX_TEMP_C
        if need_heavy_stack:
            layer_roll = rng.random()
            if layer_roll < 0.36:
                # 3-layer stack uses lighter base/mid so 3 layers != automatically maximum warmth.
                base = pick_full_base(min(target_lvl, 2.0))
                outfit.append(base)
                outfit.append(_pick_weighted(rng, BY_ROLE["upper_mid"], min(target_lvl, 2.3)))
                outfit.append(_pick_weighted(rng, outer_pool, min(target_lvl, 3.0), prefer_rain_ready=is_rainy))
                has_collared_shirt = base.clothing_type == "Shirts"
            elif layer_roll < 0.80:
                base = pick_full_base(4.4)
                outfit.append(base)
                has_collared_shirt = base.clothing_type == "Shirts"
                if rng.random() < 0.75:
                    outfit.append(_pick_weighted(rng, outer_pool, 4.9, prefer_rain_ready=is_rainy))
                else:
                    outfit.append(_pick_weighted(rng, BY_ROLE["upper_mid"], 4.9))
            else:
                if rng.random() < 0.85:
                    outfit.append(_pick_weighted(rng, warm_mids, 4.8))
                else:
                    base = pick_full_base(4.6)
                    outfit.append(base)
                    has_collared_shirt = base.clothing_type == "Shirts"
        elif need_mid_or_outer:
            layer_roll = rng.random()
            if layer_roll < 0.25 and (not is_rainy or rng.random() < 0.45):
                if rng.random() < 0.80:
                    outfit.append(_pick_weighted(rng, warm_mids, 4.5))
                else:
                    base = pick_full_base(3.8)
                    outfit.append(base)
                    has_collared_shirt = base.clothing_type == "Shirts"
            elif layer_roll < 0.78:
                light_two_layer = rng.random() < 0.40
                base_lvl = min(target_lvl, 1.8) if light_two_layer else target_lvl
                layer_lvl = min(target_lvl, 2.2) if light_two_layer else target_lvl
                base = pick_full_base(base_lvl)
                outfit.append(base)
                has_collared_shirt = base.clothing_type == "Shirts"
                if is_rainy and rng.random() < 0.65:
                    outfit.append(_pick_weighted(rng, outer_pool, layer_lvl, prefer_rain_ready=True))
                elif rng.random() < 0.50:
                    outfit.append(_pick_weighted(rng, BY_ROLE["upper_mid"], layer_lvl))
                else:
                    outfit.append(_pick_weighted(rng, outer_pool, layer_lvl, prefer_rain_ready=is_rainy))
            else:
                base = pick_full_base(min(target_lvl, 1.6))
                outfit.append(base)
                has_collared_shirt = base.clothing_type == "Shirts"
                outfit.append(_pick_weighted(rng, BY_ROLE["upper_mid"], min(target_lvl, 1.8)))
                outfit.append(_pick_weighted(rng, outer_pool, min(target_lvl, 2.0), prefer_rain_ready=is_rainy))
        else:
            if dress_temp < 23.0 and rng.random() < 0.15:
                outfit.append(_pick_weighted(rng, warm_mids, 3.8))
            else:
                base = pick_full_base(target_lvl)
                outfit.append(base)
                has_collared_shirt = base.clothing_type == "Shirts"
                two_layer_prob = 0.30 if dress_temp < 26.0 else 0.14
                if rng.random() < two_layer_prob:
                    light_mids = [
                        g
                        for g in BY_ROLE["upper_mid"] + outer_pool
                        if g.clothing_type in ("Vests", "Blazers", "Sweaters", "Jackets") and g.warmth_level <= 2
                    ]
                    if light_mids:
                        outfit.append(_pick_weighted(rng, light_mids, 1.4))

        lower_pool = BY_ROLE["lower"]
        if dress_temp < 16.0:
            lower_pool = [g for g in lower_pool if g.clothing_type not in LIGHT_LOWER_TYPES] or lower_pool
        elif dress_temp < 22.0:
            if rng.random() < 0.55:
                lower_pool = [g for g in lower_pool if g.clothing_type != "Shorts"] or lower_pool
        else:
            if rng.random() < 0.90:
                lower_pool = [g for g in lower_pool if g.clothing_type not in COLD_ONLY_LOWER_TYPES] or lower_pool
            if dress_temp >= 24.0 and rng.random() < 0.60:
                lower_pool = [g for g in lower_pool if g.clothing_type in LIGHT_LOWER_TYPES] or lower_pool
        lower = _pick_weighted(rng, lower_pool, target_lvl, prefer_rain_ready=is_rainy)
        outfit.append(lower)
        has_trousers = lower.clothing_type in ("Pants", "Jeans")

    # Footwear (mirrors ZoneOptionRules: Rain Boots when rainy, Boots vs Sneakers around 10 C).
    footwear_pool = BY_ROLE["footwear"]
    if is_rainy and dress_temp < OUTER_LAYER_MAX_TEMP_C and rng.random() < 0.45:
        rain_boots = [g for g in footwear_pool if g.clothing_type == "Rain Boots"]
        footwear = _pick_weighted(rng, rain_boots, target_lvl, prefer_rain_ready=True)
    elif dress_temp < 10.0:
        cold_shoes = [g for g in footwear_pool if g.clothing_type in ("Boots", "Rain Boots")]
        footwear = _pick_weighted(rng, cold_shoes, target_lvl, prefer_rain_ready=is_rainy)
    else:
        mild_shoes = [g for g in footwear_pool if g.clothing_type == "Sneakers"]
        footwear = _pick_weighted(rng, mild_shoes, target_lvl, prefer_rain_ready=is_rainy)
    outfit.append(footwear)

    # Headwear (mirrors Beanie < 12 C vs Cap >= 12 C).
    if dress_temp < COLD_LAYER_MAX_TEMP_C and rng.random() < 0.65:
        beanies = [g for g in BY_ROLE["headwear"] if g.clothing_type in ("Beanies", "Hats")]
        outfit.append(_pick_weighted(rng, beanies, target_lvl, prefer_rain_ready=is_rainy))
    elif dress_temp >= COLD_LAYER_MAX_TEMP_C and rng.random() < 0.30:
        head_pool = [g for g in BY_ROLE["headwear"] if g.clothing_type in ("Caps", "Hats")]
        outfit.append(_pick_weighted(rng, head_pool, target_lvl, prefer_rain_ready=is_rainy))

    # Accessories
    acc_by_type: dict[str, list[GarmentSpec]] = {}
    for g in BY_ROLE["accessory"]:
        acc_by_type.setdefault(g.clothing_type, []).append(g)

    if dress_temp < 15.0 and rng.random() < 0.45:
        outfit.append(_pick_weighted(rng, acc_by_type["Scarves"], target_lvl))
    if dress_temp < 10.0 and rng.random() < 0.45:
        outfit.append(_pick_weighted(rng, acc_by_type["Gloves"], target_lvl, prefer_rain_ready=is_rainy))
    if not is_rainy and dress_temp >= 18.0 and rng.random() < 0.25:
        outfit.append(rng.choice(acc_by_type["Sunglasses"]))
    if has_collared_shirt and rng.random() < 0.15:
        outfit.append(rng.choice(acc_by_type["Ties"]))
    if has_trousers and rng.random() < 0.20:
        outfit.append(rng.choice(acc_by_type["Belts"]))

    return outfit


def _make_water_resistance_partner(
    rng: random.Random,
    base_outfit: list[GarmentSpec],
    base_weather: dict[str, object],
) -> tuple[list[GarmentSpec], dict[str, object]] | None:
    """Swap one garment for another with the same clothing_type and different water_resistance."""
    role_rank = {role: idx for idx, role in enumerate(WATER_RESISTANCE_ROLE_PRIORITY)}
    indices = list(range(len(base_outfit)))
    rng.shuffle(indices)
    indices.sort(key=lambda i: role_rank.get(base_outfit[i].role, len(role_rank)))

    for idx in indices:
        orig = base_outfit[idx]
        same_type_diff_wr = [
            g
            for g in CATALOGUE
            if g.clothing_type == orig.clothing_type and g.water_resistance != orig.water_resistance
        ]
        if not same_type_diff_wr:
            continue

        # Prefer exact (material, warmth_level) match, then exact warmth_level, then within +-1 warmth_level.
        tiers = (
            [g for g in same_type_diff_wr if g.app_material == orig.app_material and g.warmth_level == orig.warmth_level],
            [g for g in same_type_diff_wr if g.warmth_level == orig.warmth_level],
            [g for g in same_type_diff_wr if abs(g.warmth_level - orig.warmth_level) <= 1],
        )
        for tier in tiers:
            if tier:
                tier.sort(
                    key=lambda g: abs(WATER_RESISTANCE_RANK[g.water_resistance] - WATER_RESISTANCE_RANK[orig.water_resistance]),
                    reverse=True,
                )
                chosen = rng.choice(tier[:2])
                new_outfit = list(base_outfit)
                new_outfit[idx] = chosen
                return new_outfit, dict(base_weather)
    return None


def _filter_layer_stacks(
    stacks: list[list[GarmentSpec]],
    base_upper_warmth: float,
    base_layers: int,
    is_rainy: bool,
    base_has_wet_outer: bool,
    tol: float,
) -> list[tuple[float, list[GarmentSpec]]]:
    matched: list[tuple[float, list[GarmentSpec]]] = []
    unmatched_wet: list[tuple[float, list[GarmentSpec]]] = []
    for stack in stacks:
        if len(stack) == base_layers:
            continue
        diff = abs(sum(_garment_warmth(g) for g in stack) - base_upper_warmth)
        if diff > tol:
            continue
        if is_rainy:
            has_wet = any(g.water_resistance in ("WATER_RESISTANT", "WATERPROOF") for g in stack)
            if has_wet == base_has_wet_outer:
                matched.append((diff, stack))
            else:
                unmatched_wet.append((diff, stack))
        else:
            matched.append((diff, stack))
    return matched if matched else unmatched_wet


def _make_layer_tradeoff_partner(
    rng: random.Random,
    base_outfit: list[GarmentSpec],
    base_weather: dict[str, object],
    use_default_pool: bool = False,
) -> tuple[list[GarmentSpec], dict[str, object]] | None:
    """Swap upper layers for a different upper layer count with matched total upper warmth."""
    if any(g.role == "full_body" for g in base_outfit):
        return None
    upper_pieces = [g for g in base_outfit if g.role in UPPER_ROLES]
    other_pieces = [g for g in base_outfit if g.role not in UPPER_ROLES]
    base_layers = len(upper_pieces)
    if base_layers not in (1, 2, 3):
        return None

    base_upper_warmth = sum(_garment_warmth(g) for g in upper_pieces)
    is_rainy = bool(base_weather["is_rainy"])
    base_has_wet_outer = any(g.water_resistance in ("WATER_RESISTANT", "WATERPROOF") for g in upper_pieces)
    role_map = DEFAULT_BY_ROLE if use_default_pool else BY_ROLE
    bases = role_map["upper_base"]
    mids = role_map["upper_mid"]
    outers = role_map["upper_outer"]

    def stacks_for_target(target_layers: int) -> list[list[GarmentSpec]]:
        if target_layers == 2:
            return [[b, o] for b in bases for o in outers] + [[b, m] for b in bases for m in mids]
        if target_layers == 1:
            return [[g] for g in bases + mids]
        if target_layers == 3:
            total = len(bases) * len(mids) * len(outers)
            if total <= 250:
                return [[b, m, o] for b in bases for m in mids for o in outers]
            return [[rng.choice(bases), rng.choice(mids), rng.choice(outers)] for _ in range(250)]
        return []

    if base_layers == 2:
        targets = [3, 1]
        rng.shuffle(targets)
    else:
        targets = [2]

    candidate_groups = [stacks_for_target(t) for t in targets]
    for tol in (0.16, 0.22):
        for stacks in candidate_groups:
            hits = _filter_layer_stacks(
                stacks,
                base_upper_warmth=base_upper_warmth,
                base_layers=base_layers,
                is_rainy=is_rainy,
                base_has_wet_outer=base_has_wet_outer,
                tol=tol,
            )
            if hits:
                # Prefer wet-matched hits if any exist inside hits; _filter_layer_stacks already enforces this.
                if is_rainy:
                    wet_hits = [
                        h
                        for h in hits
                        if any(g.water_resistance in ("WATER_RESISTANT", "WATERPROOF") for g in h[1])
                        == base_has_wet_outer
                    ]
                    if wet_hits:
                        hits = wet_hits
                hits.sort(key=lambda item: item[0])
                chosen_stack = rng.choice(hits[:5])[1]
                return [*chosen_stack, *other_pieces], dict(base_weather)
    return None


def _make_extremities_partner(
    rng: random.Random,
    base_outfit: list[GarmentSpec],
    base_weather: dict[str, object],
    use_default_pool: bool = False,
) -> tuple[list[GarmentSpec], dict[str, object]] | None:
    """Add or remove thermal headwear/accessories while holding all other garments & weather identical."""
    temp_c = float(base_weather["temperature_c"])
    is_rainy = bool(base_weather["is_rainy"])
    target_lvl = _target_warmth_level(temp_c)
    role_map = DEFAULT_BY_ROLE if use_default_pool else BY_ROLE

    existing_ext = [g for g in base_outfit if g.clothing_type in THERMAL_EXTREMITY_TYPES]
    if existing_ext:
        if len(existing_ext) == 1 or rng.random() < 0.55:
            removed_slugs = {g.slug for g in existing_ext}
        else:
            k = rng.randint(1, len(existing_ext) - 1)
            removed_slugs = {g.slug for g in rng.sample(existing_ext, k)}
        partner_outfit = [g for g in base_outfit if g.slug not in removed_slugs]
        if len(partner_outfit) == len(base_outfit):
            return None
        return partner_outfit, dict(base_weather)

    added: list[GarmentSpec] = []
    if temp_c < 16.0:
        pools: list[list[GarmentSpec]] = []
        if temp_c < 12.0:
            head_pool = [g for g in role_map["headwear"] if g.clothing_type == "Beanies"]
        else:
            head_pool = [g for g in role_map["headwear"] if g.clothing_type == "Hats"]
            if not head_pool:
                head_pool = [g for g in role_map["headwear"] if g.clothing_type == "Beanies"]
        if head_pool:
            pools.append(head_pool)
        if temp_c < 15.0:
            scarf_pool = [g for g in role_map["accessory"] if g.clothing_type == "Scarves"]
            if scarf_pool:
                pools.append(scarf_pool)
        if temp_c < 10.0:
            glove_pool = [g for g in role_map["accessory"] if g.clothing_type == "Gloves"]
            if glove_pool:
                pools.append(glove_pool)
        if not pools:
            return None
        if temp_c < 8.0 and len(pools) >= 2:
            k = rng.randint(2, min(3, len(pools)))
        else:
            k = rng.randint(1, min(2, len(pools)))
        for pool in rng.sample(pools, k):
            added.append(_pick_weighted(rng, pool, target_lvl, prefer_rain_ready=is_rainy))
    else:
        head_pool = [g for g in role_map["headwear"] if g.clothing_type in ("Caps", "Hats")]
        if not head_pool:
            return None
        added.append(_pick_weighted(rng, head_pool, target_lvl, prefer_rain_ready=is_rainy))

    if not added or sum(_garment_warmth(g) for g in added) <= 0.0:
        return None
    return [*base_outfit, *added], dict(base_weather)


def _make_lower_warmth_partner(
    rng: random.Random,
    base_outfit: list[GarmentSpec],
    base_weather: dict[str, object],
    use_default_pool: bool = False,
) -> tuple[list[GarmentSpec], dict[str, object]] | None:
    """Swap the lower-body garment for one with materially different warmth while holding everything else fixed."""
    if any(g.role == "full_body" for g in base_outfit):
        return None
    lower_indices = [i for i, g in enumerate(base_outfit) if g.role == "lower"]
    if not lower_indices:
        return None
    idx = lower_indices[0]
    orig = base_outfit[idx]
    orig_warmth = _garment_warmth(orig)
    temp_c = float(base_weather["temperature_c"])
    pool = DEFAULT_BY_ROLE["lower"] if use_default_pool else BY_ROLE["lower"]
    all_alts = [alt for alt in pool if alt.slug != orig.slug]
    if not all_alts:
        return None

    preferred_alts = (
        [alt for alt in all_alts if alt.clothing_type not in LIGHT_LOWER_TYPES]
        if temp_c < 10.0
        else all_alts
    )

    def pick_from_pool(candidates: list[GarmentSpec]) -> GarmentSpec | None:
        tiers = (
            [
                alt
                for alt in candidates
                if abs(_garment_warmth(alt) - orig_warmth) >= 0.18 and alt.clothing_type != orig.clothing_type
            ],
            [alt for alt in candidates if abs(_garment_warmth(alt) - orig_warmth) >= 0.15],
            [alt for alt in candidates if abs(_garment_warmth(alt) - orig_warmth) >= 0.10],
        )
        for tier in tiers:
            if tier:
                tier.sort(key=lambda alt: abs(_garment_warmth(alt) - orig_warmth), reverse=True)
                return rng.choice(tier[:3])
        return None

    chosen = pick_from_pool(preferred_alts)
    if chosen is None and temp_c < 10.0:
        chosen = pick_from_pool(all_alts)
    if chosen is None:
        return None

    new_outfit = list(base_outfit)
    new_outfit[idx] = chosen
    return new_outfit, dict(base_weather)


def _make_counterfactual_partner(
    rng: random.Random,
    kind: str,
    base_outfit: list[GarmentSpec],
    base_weather: dict[str, object],
    use_default_pool: bool = False,
) -> tuple[list[GarmentSpec], dict[str, object]] | None:
    """Create the partner walk for one of the 8 counterfactual pair types."""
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
        upper_pieces = [g for g in base_outfit if g.role in UPPER_ROLES]
        can_drop = len(upper_pieces) > 1 or any(g.role == "full_body" for g in base_outfit)
        removable = [g for g in upper_pieces if g.role in ("upper_mid", "upper_outer")] if can_drop else []
        if removable:
            drop = rng.choice(removable)
            return [g for g in base_outfit if g.slug != drop.slug], dict(base_weather)
        role_map = DEFAULT_BY_ROLE if use_default_pool else BY_ROLE
        extra = rng.choice(role_map["upper_mid"] + role_map["upper_outer"])
        return [*base_outfit, extra], dict(base_weather)

    if kind == "layer_tradeoff":
        return _make_layer_tradeoff_partner(rng, base_outfit, base_weather, use_default_pool=use_default_pool)

    if kind == "extremities":
        return _make_extremities_partner(rng, base_outfit, base_weather, use_default_pool=use_default_pool)

    if kind == "lower_warmth":
        return _make_lower_warmth_partner(rng, base_outfit, base_weather, use_default_pool=use_default_pool)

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

    if kind == "water_resistance":
        return _make_water_resistance_partner(rng, base_outfit, base_weather)

    raise ValueError(f"Unknown counterfactual kind: {kind!r}")


def generate_walks(count: int, seed: int, rain_rate: float = 0.30) -> list[dict[str, object]]:
    rng = random.Random(seed)
    walks: list[dict[str, object]] = []
    next_id = 1
    pair_counter = 1
    band_counts: Counter[str] = Counter()

    # Allocate 50% of total count to counterfactual pairs (evenly across 8 kinds & 4 temp bands).
    raw_pairs = int(round((count * 0.50) / 2.0))
    stride = len(TEMP_BANDS) * len(COUNTERFACTUAL_KINDS)
    n_pairs = (raw_pairs // stride) * stride if raw_pairs >= stride else raw_pairs

    for pair_idx in range(n_pairs):
        band_name, lo, hi = TEMP_BANDS[pair_idx % len(TEMP_BANDS)]
        kind = COUNTERFACTUAL_KINDS[(pair_idx // len(TEMP_BANDS)) % len(COUNTERFACTUAL_KINDS)]
        persona = dict(rng.choice(PERSONAS))
        # Bias water_resistance pairs toward rainy weather (~70%) while keeping ~30% dry breathability checks.
        effective_rain_rate = 0.70 if kind == "water_resistance" else rain_rate
        is_rainy = rng.random() < effective_rain_rate
        base_weather = _sample_weather(rng, band_name, lo, hi, is_rainy)

        use_default_pool = kind in DEFAULT_COUNTERFACTUAL_KINDS and ((pair_idx // stride) % 4 == 0)
        outfit_source = "default_wardrobe" if use_default_pool else "full_catalogue"

        partner = None
        base_outfit: list[GarmentSpec] = []
        for _ in range(32):
            if use_default_pool:
                base_outfit = _sample_default_wardrobe_outfit(rng, float(base_weather["temperature_c"]), is_rainy)
            else:
                base_outfit = _sample_outfit(rng, float(base_weather["temperature_c"]), is_rainy)
            partner = _make_counterfactual_partner(
                rng,
                kind,
                base_outfit,
                base_weather,
                use_default_pool=use_default_pool,
            )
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
                    "outfit_source": outfit_source,
                    "persona": persona,
                    "weather": weather,
                    "outfit": [_garment_dict(g) for g in outfit],
                }
            )
            band_counts[band_name] += 1
            next_id += 1

    # Fill the remainder with independent single walks evenly stratified across the 4 temp bands,
    # allocating ~25% of single walks to Petrichor's 15 default garments across every band.
    single_by_band: Counter[str] = Counter()
    band_index = {name: idx for idx, (name, _, _) in enumerate(TEMP_BANDS)}
    while len(walks) < count:
        band_name, lo, hi = min(TEMP_BANDS, key=lambda b: (band_counts[b[0]], band_index[b[0]]))
        persona = dict(rng.choice(PERSONAS))
        is_rainy = rng.random() < rain_rate
        weather = _sample_weather(rng, band_name, lo, hi, is_rainy)
        use_default_pool = (single_by_band[band_name] % 4) == 0
        single_by_band[band_name] += 1
        if use_default_pool:
            outfit = _sample_default_wardrobe_outfit(rng, float(weather["temperature_c"]), is_rainy)
            outfit_source = "default_wardrobe"
        else:
            outfit = _sample_outfit(rng, float(weather["temperature_c"]), is_rainy)
            outfit_source = "full_catalogue"
        walks.append(
            {
                "sample_id": next_id,
                "comparison_id": None,
                "comparison_kind": "single",
                "outfit_source": outfit_source,
                "persona": persona,
                "weather": weather,
                "outfit": [_garment_dict(g) for g in outfit],
            }
        )
        band_counts[band_name] += 1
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
        '        "reasoning": "<2-4 concise sentences evaluating layering, warmth_level, water_resistance, app_material, and weather>",',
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
        "- Pay close attention to `app_material`, `warmth_level` (1/5 Very light .. 5/5 Very warm), and",
        "  `water_resistance` (`NONE` / `WATER_RESISTANT` / `WATERPROOF`).",
        "- `warmth_level` is **relative to the garment's `clothing_type`** (e.g. a 5/5 T-shirt is",
        "  heavyweight for a T-shirt, not as warm as a jacket; a 1/5 coat is a light unlined trench,",
        "  whereas a 5/5 coat is a heavy winter parka). Always interpret `warmth_level` within that type.",
        "- Treat `water_resistance` as an explicit garment specification:",
        "  * `NONE`: absorbs rain quickly (untreated cotton/linen/suede chills fast when soaked; untreated wool",
        "    retains more warmth when damp but still gets wet and heavy).",
        "  * `WATER_RESISTANT`: sheds light rain or drizzle (DWR finish, smooth leather, dense melton wool) on",
        "    short-to-moderate walks, but can dampen through in steady or prolonged rain.",
        "  * `WATERPROOF`: blocks steady rain and sleet (seam-taped membrane, waxed canvas, rubber wellingtons),",
        "    keeping the wearer dry in wet weather; in mild or warm dry weather, waterproof shells are slightly",
        "    less breathable and can feel clammy or warmer than untreated equivalents.",
        "- Some scenarios omit footwear (representing default cold-start body outfits); evaluate the listed",
        "  garments fairly without penalising missing shoes.",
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
            wr = water_resistance_description(str(item["water_resistance"]))
            lines.append(
                f"  - {item['display_name']} | clothing_type={item['clothing_type']} ({item['supertype']}) "
                f"| app_material={item['app_material']} | warmth_level={wl} "
                f"| water_resistance={wr} | {item['fabric_details']}"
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
    source = {"version": 4, "batches": batches, "walks": walks}
    (output_dir / "source.json").write_text(json.dumps(source, indent=2) + "\n", encoding="utf-8")
    return batches


def _pearson_corr(xs: list[float], ys: list[float]) -> float:
    n = len(xs)
    if n < 2:
        return 0.0
    mx = sum(xs) / n
    my = sum(ys) / n
    num = sum((x - mx) * (y - my) for x, y in zip(xs, ys))
    den_x = math.sqrt(sum((x - mx) ** 2 for x in xs))
    den_y = math.sqrt(sum((y - my) ** 2 for y in ys))
    if den_x == 0.0 or den_y == 0.0:
        return 0.0
    return num / (den_x * den_y)


def compute_dataset_diagnostics(walks: list[dict[str, object]]) -> dict[str, object]:
    """Compute collinearity, layer distribution, warm-band balance, and pair-source diagnostics."""
    upper_warmths: list[float] = []
    upper_layers: list[float] = []
    layer_dist_by_band: dict[str, dict[int, int]] = {
        band_name: {1: 0, 2: 0, 3: 0} for band_name, _, _ in TEMP_BANDS
    }
    band_totals: Counter[str] = Counter()
    warm_light_or_dress = 0
    shorts_count = 0
    pair_counts_by_kind_and_source: Counter[tuple[str, str]] = Counter()
    seen_cids: set[str] = set()

    for w in walks:
        band = str(w["weather"]["temp_band"])
        band_totals[band] += 1
        signals = outfit_zone_signals(w["outfit"])
        upper_warmths.append(signals["warmth_upper"])
        layers_int = int(round(signals["layer_count_upper"]))
        upper_layers.append(float(layers_int))
        layer_dist_by_band.setdefault(band, {})[layers_int] = (
            layer_dist_by_band.setdefault(band, {}).get(layers_int, 0) + 1
        )

        types_in_outfit = {str(item["clothing_type"]) for item in w["outfit"]}
        if "Shorts" in types_in_outfit:
            shorts_count += 1
        if band == "warm" and (types_in_outfit & {"Shorts", "Skirts", "Dresses"}):
            warm_light_or_dress += 1

        cid = w.get("comparison_id")
        if cid is not None and str(cid) not in seen_cids:
            seen_cids.add(str(cid))
            pair_counts_by_kind_and_source[(str(w["comparison_kind"]), str(w.get("outfit_source", "full_catalogue")))] += 1

    cold_total = band_totals["cold"]
    cold_layers = layer_dist_by_band["cold"]
    cold_low_layer_share = (
        (cold_layers.get(1, 0) + cold_layers.get(2, 0)) / cold_total if cold_total > 0 else 0.0
    )
    warm_total = band_totals["warm"]
    warm_light_lower_or_dress_share = warm_light_or_dress / warm_total if warm_total > 0 else 0.0

    return {
        "corr_warmth_upper_layer_count": _pearson_corr(upper_warmths, upper_layers),
        "layer_dist_by_band": {b: dict(sorted(dist.items())) for b, dist in layer_dist_by_band.items()},
        "cold_low_layer_share": cold_low_layer_share,
        "cold_one_layer_count": cold_layers.get(1, 0),
        "warm_light_lower_or_dress_share": warm_light_lower_or_dress_share,
        "shorts_count": shorts_count,
        "pair_counts_by_kind_and_source": {
            f"{kind}:{source}": count
            for (kind, source), count in sorted(pair_counts_by_kind_and_source.items())
        },
    }


def print_summary(walks: list[dict[str, object]]) -> None:
    bands = Counter(w["weather"]["temp_band"] for w in walks)
    kinds = Counter(w["comparison_kind"] for w in walks)
    sources = Counter(w.get("outfit_source", "full_catalogue") for w in walks)
    rainy = sum(1 for w in walks if w["weather"]["is_rainy"])
    types = Counter(item["clothing_type"] for w in walks for item in w["outfit"])
    wr_counts = Counter(item["water_resistance"] for w in walks for item in w["outfit"])
    defaults_seen = {
        item["default_template_key"]
        for w in walks
        for item in w["outfit"]
        if item.get("default_template_key") is not None
    }
    diag = compute_dataset_diagnostics(walks)
    print(f"Generated {len(walks)} walks | rainy={rainy} ({rainy / len(walks):.1%})")
    print(f"Temp bands: {dict(sorted(bands.items()))}")
    print(f"Comparison kinds: {dict(sorted(kinds.items()))}")
    print(f"Outfit sources: {dict(sorted(sources.items()))}")
    print(f"Water resistance (garment occurrences): {dict(sorted(wr_counts.items()))}")
    print(f"Distinct clothing_types covered: {len(types)}/27")
    print(f"Default garment templates covered: {len(defaults_seen)}/{len(DEFAULT_GARMENT_TEMPLATES)}")
    print(f"corr(warmth_upper, layer_count_upper): {diag['corr_warmth_upper_layer_count']:.4f}")
    print(f"Upper layer dist by band: {diag['layer_dist_by_band']}")
    print(
        f"Cold 1/2-layer share: {diag['cold_low_layer_share']:.1%} "
        f"(1-layer cold={diag['cold_one_layer_count']})"
    )
    print(
        f"Warm Shorts/Skirts/Dresses share: {diag['warm_light_lower_or_dress_share']:.1%} "
        f"(total Shorts walks={diag['shorts_count']})"
    )
    print(f"Counterfactual pairs by (kind:source): {diag['pair_counts_by_kind_and_source']}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--count", type=int, default=2560, help="Total walks to generate (default: 2560)")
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
