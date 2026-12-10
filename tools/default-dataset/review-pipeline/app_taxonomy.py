"""Canonical Petrichor taxonomy shared by the synthetic review pipeline.

Kept in lockstep with:
- `shared/src/data/wardrobe/BuiltInClothingTypes.kt` (27 built-in types, 6 supertypes)
- `shared/src/data/wardrobe/Material.kt` (8 materials)
- `shared/src/data/wardrobe/WarmthLevel.kt` (1..5 type-relative per-piece warmth labels)
- `shared/src/data/recommendation/DefaultGarmentTemplates.kt` (15 bundled default garments)
- Planned optional per-piece `WaterResistance` attribute (`NONE`, `WATER_RESISTANT`, `WATERPROOF`)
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


@dataclass(frozen=True)
class DefaultGarmentTemplate:
    template_key: str
    display_name: str
    clothing_type: str
    role: str
    app_material: str
    warmth_level: int
    water_resistance: str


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

WATER_RESISTANCE_LEVELS: tuple[str, ...] = (
    "NONE",
    "WATER_RESISTANT",
    "WATERPROOF",
)

WATER_RESISTANCE_LABELS: dict[str, str] = {
    "NONE": "Not water-resistant",
    "WATER_RESISTANT": "Water-resistant",
    "WATERPROOF": "Waterproof",
}

# Shared layering thresholds aligned with BuiltInClothingTypes.kt and DefaultWardrobeCatalogue.kt.
OUTER_LAYER_MAX_TEMP_C: float = 19.0
COLD_LAYER_MAX_TEMP_C: float = 12.0
RAINY_OUTER_MAX_TEMP_C: float = 22.0
HEAVY_STACK_MAX_TEMP_C: float = 8.0

BUILT_IN_TYPES: tuple[ClothingTypeSpec, ...] = (
    ClothingTypeSpec("T-Shirts", "UPPER_BODY", 0.30, min_offer_temp_c=18.0),
    ClothingTypeSpec("Hoodies", "UPPER_BODY", 0.85, max_offer_temp_c=OUTER_LAYER_MAX_TEMP_C),
    ClothingTypeSpec("Sweaters", "UPPER_BODY", 0.75, max_offer_temp_c=OUTER_LAYER_MAX_TEMP_C),
    ClothingTypeSpec("Shirts", "UPPER_BODY", 0.40),
    ClothingTypeSpec("Jackets", "UPPER_BODY", 1.00, suitable_when_wet=True, max_offer_temp_c=OUTER_LAYER_MAX_TEMP_C),
    ClothingTypeSpec("Jeans", "LOWER_BODY", 0.60),
    ClothingTypeSpec("Pants", "LOWER_BODY", 0.55),
    ClothingTypeSpec("Shorts", "LOWER_BODY", 0.20, min_offer_temp_c=24.0),
    ClothingTypeSpec("Dresses", "FULL_BODY", 0.90),
    ClothingTypeSpec("Sneakers", "FOOTWEAR", 0.30),
    ClothingTypeSpec("Caps", "HEADWEAR", 0.30),
    ClothingTypeSpec("Ties", "ACCESSORIES", 0.0),
    ClothingTypeSpec("Longsleeves", "UPPER_BODY", 0.55),
    ClothingTypeSpec("Vests", "UPPER_BODY", 0.60, max_offer_temp_c=OUTER_LAYER_MAX_TEMP_C),
    ClothingTypeSpec("Blazers", "UPPER_BODY", 0.65, max_offer_temp_c=OUTER_LAYER_MAX_TEMP_C),
    ClothingTypeSpec("Coats", "UPPER_BODY", 1.00, suitable_when_wet=True, max_offer_temp_c=COLD_LAYER_MAX_TEMP_C),
    ClothingTypeSpec("Skirts", "LOWER_BODY", 0.45, min_offer_temp_c=16.0),
    ClothingTypeSpec("Leggings", "LOWER_BODY", 0.55, max_offer_temp_c=OUTER_LAYER_MAX_TEMP_C),
    ClothingTypeSpec("Joggers", "LOWER_BODY", 0.70, max_offer_temp_c=OUTER_LAYER_MAX_TEMP_C),
    ClothingTypeSpec("Boots", "FOOTWEAR", 0.80, max_offer_temp_c=OUTER_LAYER_MAX_TEMP_C),
    ClothingTypeSpec("Rain Boots", "FOOTWEAR", 0.90, suitable_when_wet=True, max_offer_temp_c=OUTER_LAYER_MAX_TEMP_C),
    ClothingTypeSpec("Beanies", "HEADWEAR", 0.70, max_offer_temp_c=COLD_LAYER_MAX_TEMP_C),
    ClothingTypeSpec("Hats", "HEADWEAR", 0.40),
    ClothingTypeSpec("Belts", "ACCESSORIES", 0.0),
    ClothingTypeSpec("Scarves", "ACCESSORIES", 0.20, max_offer_temp_c=15.0),
    ClothingTypeSpec("Gloves", "ACCESSORIES", 0.30, max_offer_temp_c=10.0),
    ClothingTypeSpec("Sunglasses", "ACCESSORIES", 0.0, min_offer_temp_c=18.0),
)

TYPE_BY_NAME: dict[str, ClothingTypeSpec] = {spec.name: spec for spec in BUILT_IN_TYPES}

# Mirrors the 15 bundled sample garments in DefaultGarmentTemplates.kt.
DEFAULT_GARMENT_TEMPLATES: tuple[DefaultGarmentTemplate, ...] = (
    DefaultGarmentTemplate("t_shirt", "T-Shirt", "T-Shirts", "upper_base", "COTTON", 2, "NONE"),
    DefaultGarmentTemplate("shirt", "Shirt", "Shirts", "upper_base", "COTTON", 3, "NONE"),
    DefaultGarmentTemplate("longsleeve", "Longsleeve", "Longsleeves", "upper_base", "COTTON", 3, "NONE"),
    DefaultGarmentTemplate("sweater", "Sweater", "Sweaters", "upper_mid", "WOOL", 4, "NONE"),
    DefaultGarmentTemplate("hoodie", "Hoodie", "Hoodies", "upper_mid", "COTTON", 3, "NONE"),
    DefaultGarmentTemplate("vest", "Vest", "Vests", "upper_mid", "POLYESTER", 3, "NONE"),
    DefaultGarmentTemplate("jacket", "Light Jacket", "Jackets", "upper_outer", "POLYESTER", 2, "WATER_RESISTANT"),
    DefaultGarmentTemplate("coat", "Coat", "Coats", "upper_outer", "WOOL", 5, "WATER_RESISTANT"),
    DefaultGarmentTemplate("jeans", "Jeans", "Jeans", "lower", "COTTON", 3, "NONE"),
    DefaultGarmentTemplate("trousers", "Trousers", "Pants", "lower", "COTTON", 2, "NONE"),
    DefaultGarmentTemplate("shorts", "Shorts", "Shorts", "lower", "COTTON", 2, "NONE"),
    DefaultGarmentTemplate("cap", "Cap", "Caps", "headwear", "COTTON", 2, "NONE"),
    DefaultGarmentTemplate("beanie", "Beanie", "Beanies", "headwear", "WOOL", 4, "NONE"),
    DefaultGarmentTemplate("scarf", "Scarf", "Scarves", "accessory", "WOOL", 3, "NONE"),
    DefaultGarmentTemplate("gloves", "Gloves", "Gloves", "accessory", "WOOL", 4, "NONE"),
)

DEFAULT_TEMPLATE_BY_KEY: dict[str, DefaultGarmentTemplate] = {
    tpl.template_key: tpl for tpl in DEFAULT_GARMENT_TEMPLATES
}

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
    return f"{level}/5 ({label} for this type)"


def water_resistance_description(level: str) -> str:
    label = WATER_RESISTANCE_LABELS[level]
    return f"{level} ({label})"
