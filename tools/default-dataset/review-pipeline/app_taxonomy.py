"""Canonical Petrichor taxonomy shared by the synthetic review pipeline.

Kept in lockstep with:
- `shared/src/data/wardrobe/BuiltInClothingTypes.kt` (27 built-in types, 6 supertypes)
- `shared/src/data/wardrobe/Material.kt` (8 materials)
- `shared/src/data/wardrobe/WarmthLevel.kt` (1..5 per-piece warmth labels)
"""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class ClothingTypeSpec:
    name: str
    supertype: str
    warmth: float
    suitable_when_wet: bool = False
    min_offer_temp_c: float | None = None
    max_offer_temp_c: float | None = None


SUPERTYPES: tuple[str, ...] = (
    "UPPER_BODY",
    "LOWER_BODY",
    "FULL_BODY",
    "FOOTWEAR",
    "HEADWEAR",
    "ACCESSORIES",
)

MATERIALS: tuple[str, ...] = (
    "COTTON",
    "POLYESTER",
    "WOOL",
    "LINEN",
    "SILK",
    "LEATHER",
    "MIX",
    "UNKNOWN",
)

WARMTH_LEVEL_LABELS: dict[int, str] = {
    1: "Very light",
    2: "Light",
    3: "Medium",
    4: "Warm",
    5: "Very warm",
}

BUILT_IN_TYPES: tuple[ClothingTypeSpec, ...] = (
    ClothingTypeSpec("T-Shirts", "UPPER_BODY", 0.30, min_offer_temp_c=18.0),
    ClothingTypeSpec("Hoodies", "UPPER_BODY", 0.85, max_offer_temp_c=19.0),
    ClothingTypeSpec("Sweaters", "UPPER_BODY", 0.75, max_offer_temp_c=19.0),
    ClothingTypeSpec("Shirts", "UPPER_BODY", 0.40),
    ClothingTypeSpec("Jackets", "UPPER_BODY", 1.00, suitable_when_wet=True, max_offer_temp_c=19.0),
    ClothingTypeSpec("Jeans", "LOWER_BODY", 0.60),
    ClothingTypeSpec("Pants", "LOWER_BODY", 0.55),
    ClothingTypeSpec("Shorts", "LOWER_BODY", 0.20, min_offer_temp_c=24.0),
    ClothingTypeSpec("Dresses", "FULL_BODY", 0.90),
    ClothingTypeSpec("Sneakers", "FOOTWEAR", 0.30),
    ClothingTypeSpec("Caps", "HEADWEAR", 0.30),
    ClothingTypeSpec("Ties", "ACCESSORIES", 0.0),
    ClothingTypeSpec("Longsleeves", "UPPER_BODY", 0.55),
    ClothingTypeSpec("Vests", "UPPER_BODY", 0.60, max_offer_temp_c=19.0),
    ClothingTypeSpec("Blazers", "UPPER_BODY", 0.65, max_offer_temp_c=19.0),
    ClothingTypeSpec("Coats", "UPPER_BODY", 1.00, suitable_when_wet=True, max_offer_temp_c=12.0),
    ClothingTypeSpec("Skirts", "LOWER_BODY", 0.45, min_offer_temp_c=16.0),
    ClothingTypeSpec("Leggings", "LOWER_BODY", 0.55, max_offer_temp_c=19.0),
    ClothingTypeSpec("Joggers", "LOWER_BODY", 0.70, max_offer_temp_c=19.0),
    ClothingTypeSpec("Boots", "FOOTWEAR", 0.80, max_offer_temp_c=19.0),
    ClothingTypeSpec("Rain Boots", "FOOTWEAR", 0.90, suitable_when_wet=True, max_offer_temp_c=19.0),
    ClothingTypeSpec("Beanies", "HEADWEAR", 0.70, max_offer_temp_c=12.0),
    ClothingTypeSpec("Hats", "HEADWEAR", 0.40),
    ClothingTypeSpec("Belts", "ACCESSORIES", 0.0),
    ClothingTypeSpec("Scarves", "ACCESSORIES", 0.20, max_offer_temp_c=15.0),
    ClothingTypeSpec("Gloves", "ACCESSORIES", 0.30, max_offer_temp_c=10.0),
    ClothingTypeSpec("Sunglasses", "ACCESSORIES", 0.0, min_offer_temp_c=18.0),
)

TYPE_BY_NAME: dict[str, ClothingTypeSpec] = {spec.name: spec for spec in BUILT_IN_TYPES}

# Maps legacy v1 synthetic garment categories onto the expanded v5 BuiltInClothingTypes.
LEGACY_CATEGORY_TO_V5_TYPE: dict[str, str] = {
    "wool_winter_beanie": "Beanies",
    "waterproof_rain_hat": "Hats",
    "earflap_walking_cap": "Hats",
    "wool_overcoat": "Coats",
    "trench_coat": "Coats",
    "insulated_ski_parka": "Coats",
    "arctic_expedition_parka": "Coats",
}


def warmth_level_description(level: int) -> str:
    label = WARMTH_LEVEL_LABELS[level]
    return f"{level}/5 ({label})"
