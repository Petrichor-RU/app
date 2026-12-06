"""Expanded garment text catalogue covering all 27 BuiltInClothingTypes.

Includes deliberate within-(clothing_type, app_material) warmth_level variation (1..5)
so the review dataset teaches both material effects and per-piece insulation differences.
"""

from __future__ import annotations

from dataclasses import dataclass

from app_taxonomy import MATERIALS, TYPE_BY_NAME, WARMTH_LEVEL_LABELS


@dataclass(frozen=True)
class GarmentSpec:
    slug: str
    display_name: str
    clothing_type: str
    supertype: str
    role: str  # upper_base, upper_mid, upper_outer, lower, full_body, footwear, headwear, accessory
    app_material: str
    warmth_level: int  # 1..5
    water_resistance: str  # none, water_resistant, waterproof
    fabric_details: str


def _g(
    slug: str,
    display_name: str,
    clothing_type: str,
    role: str,
    app_material: str,
    warmth_level: int,
    water_resistance: str,
    fabric_details: str,
) -> GarmentSpec:
    spec = TYPE_BY_NAME[clothing_type]
    assert app_material in MATERIALS, f"Unknown material {app_material!r}"
    assert warmth_level in WARMTH_LEVEL_LABELS, f"Invalid warmth_level {warmth_level!r}"
    return GarmentSpec(
        slug=slug,
        display_name=display_name,
        clothing_type=clothing_type,
        supertype=spec.supertype,
        role=role,
        app_material=app_material,
        warmth_level=warmth_level,
        water_resistance=water_resistance,
        fabric_details=fabric_details,
    )


CATALOGUE: tuple[GarmentSpec, ...] = (
    # ---------------- UPPER_BODY: BASE ----------------
    # T-Shirts (varied materials + within-(T-Shirts, COTTON) warmth variation)
    _g("tee_cotton_ultralight", "Ultralight cotton jersey T-shirt", "T-Shirts", "upper_base", "COTTON", 1, "none", "130 gsm combed cotton, loose airy weave, absorbs moisture"),
    _g("tee_cotton_standard", "Standard everyday cotton T-shirt", "T-Shirts", "upper_base", "COTTON", 2, "none", "185 gsm ring-spun cotton jersey, classic fit"),
    _g("tee_cotton_heavy", "Heavyweight boxy cotton T-shirt", "T-Shirts", "upper_base", "COTTON", 3, "none", "280 gsm dense jersey cotton, structured drape, retains warmth"),
    _g("tee_linen_breezy", "Breathable linen jersey T-shirt", "T-Shirts", "upper_base", "LINEN", 1, "none", "145 gsm slub linen knit, very breathable, dries fast"),
    _g("tee_poly_mesh", "Ultralight polyester running T-shirt", "T-Shirts", "upper_base", "POLYESTER", 1, "none", "110 gsm moisture-wicking micro-mesh polyester, quick-dry"),
    _g("tee_wool_merino", "Fine merino wool walking T-shirt", "T-Shirts", "upper_base", "WOOL", 2, "none", "160 gsm merino jersey, regulates temperature and stays warm when damp"),
    _g("tee_silk_knit", "Light silk-knit T-shirt", "T-Shirts", "upper_base", "SILK", 1, "none", "125 gsm smooth silk jersey, cool against skin"),
    _g("tee_mix_blend", "Cotton-polyester blend T-shirt", "T-Shirts", "upper_base", "MIX", 2, "none", "175 gsm 60/40 cotton-poly blend, balanced breathability"),

    # Shirts (deliberate COTTON 1..3 + LINEN/WOOL/SILK/POLYESTER/UNKNOWN)
    _g("shirt_cotton_voile", "Ultralight cotton voile summer shirt", "Shirts", "upper_base", "COTTON", 1, "none", "95 gsm sheer plain-weave cotton voile, highly breathable"),
    _g("shirt_cotton_oxford", "Standard cotton Oxford button-down shirt", "Shirts", "upper_base", "COTTON", 2, "none", "175 gsm basketweave cotton Oxford, medium breathability"),
    _g("shirt_cotton_flannel", "Heavy brushed cotton flannel overshirt", "Shirts", "upper_base", "COTTON", 3, "none", "290 gsm double-brushed cotton flannel, cosy loft, chills if soaked"),
    _g("shirt_linen_summer", "Relaxed linen button-up shirt", "Shirts", "upper_base", "LINEN", 1, "none", "150 gsm open-weave European linen, very cool in heat"),
    _g("shirt_silk_twill", "Silk twill dress shirt", "Shirts", "upper_base", "SILK", 1, "none", "115 gsm fluid silk twill, light wind barrier, low bulk"),
    _g("shirt_wool_overshirt", "Heavy wool twill overshirt", "Shirts", "upper_base", "WOOL", 4, "none", "380 gsm brushed wool twill, warm and wind-resistant even when damp"),
    _g("shirt_poly_hiking", "UV water-repellent hiking shirt", "Shirts", "upper_base", "POLYESTER", 1, "water_resistant", "120 gsm ripstop polyester with DWR finish, vents under arms"),
    _g("shirt_unknown_casual", "Everyday woven casual shirt", "Shirts", "upper_base", "UNKNOWN", 2, "none", "Midweight woven button-up shirt of unspecified fibre"),

    # Longsleeves
    _g("ls_cotton_thin", "Thin cotton long-sleeve tee", "Longsleeves", "upper_base", "COTTON", 2, "none", "165 gsm single-jersey cotton long-sleeve, soft and breathable"),
    _g("ls_cotton_waffle", "Heavy cotton waffle thermal longsleeve", "Longsleeves", "upper_base", "COTTON", 3, "none", "270 gsm waffle-knit cotton, traps air pockets under layers"),
    _g("ls_wool_merino_light", "Lightweight merino base-layer longsleeve", "Longsleeves", "upper_base", "WOOL", 3, "none", "200 gsm merino wool base layer, warm even when damp"),
    _g("ls_wool_merino_heavy", "Heavyweight expedition merino thermal top", "Longsleeves", "upper_base", "WOOL", 4, "none", "300 gsm lofted terry-loop merino thermal top"),
    _g("ls_poly_tech", "Quick-dry technical polyester longsleeve", "Longsleeves", "upper_base", "POLYESTER", 2, "none", "150 gsm grid-fleece wicking polyester top"),
    _g("ls_linen_tunic", "Breezy linen long-sleeve shirt", "Longsleeves", "upper_base", "LINEN", 1, "none", "145 gsm airy linen longsleeve for sun protection"),

    # ---------------- UPPER_BODY: MID ----------------
    # Sweaters
    _g("sweater_linen_open", "Open-knit linen summer jumper", "Sweaters", "upper_mid", "LINEN", 2, "none", "220 gsm loose-gauge linen knit, lets breeze right through"),
    _g("sweater_cotton_light", "Lightweight cotton crewneck sweater", "Sweaters", "upper_mid", "COTTON", 2, "none", "260 gsm fine-gauge cotton knit, mild-weather layer"),
    _g("sweater_cotton_cable", "Heavy cotton fisherman cable jumper", "Sweaters", "upper_mid", "COTTON", 4, "none", "480 gsm chunky cotton cable knit, warm when dry, heavy if wet"),
    _g("sweater_wool_fine", "Fine merino wool cardigan", "Sweaters", "upper_mid", "WOOL", 3, "none", "240 gsm smooth merino knit, high warmth-to-weight ratio"),
    _g("sweater_wool_chunky", "Thick Scottish lambswool crewneck sweater", "Sweaters", "upper_mid", "WOOL", 4, "none", "460 gsm lofty lambswool knit, retains warmth in damp cold"),
    _g("sweater_wool_windlined", "Wind-lined Nordic wool jumper", "Sweaters", "upper_mid", "WOOL", 5, "water_resistant", "520 gsm boiled wool with windproof breathable lining"),
    _g("sweater_poly_fleece", "Midweight polar fleece pullover", "Sweaters", "upper_mid", "POLYESTER", 3, "none", "260 gsm anti-pill microfleece, fast-drying insulation"),
    _g("sweater_poly_highpile", "High-pile sherpa fleece sweater", "Sweaters", "upper_mid", "POLYESTER", 4, "none", "380 gsm deep-pile synthetic fleece, high loft warmth"),
    _g("sweater_silk_fine", "Fine silk-knit crewneck jumper", "Sweaters", "upper_mid", "SILK", 2, "none", "190 gsm mulberry silk knit, light refined insulation"),

    # Hoodies
    _g("hoodie_poly_sun", "Ventilated UPF polyester sun hoodie", "Hoodies", "upper_mid", "POLYESTER", 1, "none", "135 gsm ultralight breathable sun-shield polyester hoodie"),
    _g("hoodie_cotton_loopback", "Light French-terry loopback cotton hoodie", "Hoodies", "upper_mid", "COTTON", 2, "none", "280 gsm unbrushed loopback cotton hoodie, easy layering"),
    _g("hoodie_cotton_mid", "Standard brushed-fleece cotton hoodie", "Hoodies", "upper_mid", "COTTON", 3, "none", "360 gsm brushed-back cotton fleece hoodie"),
    _g("hoodie_cotton_heavy", "Heavyweight double-lined cotton hoodie", "Hoodies", "upper_mid", "COTTON", 4, "none", "500 gsm thick brushed cotton fleece, very warm dry, soggy in rain"),
    _g("hoodie_wool_merino", "Merino wool walking hoodie", "Hoodies", "upper_mid", "WOOL", 3, "none", "300 gsm merino terry hoodie, breathable and damp-resilient"),
    _g("hoodie_mix_dwr", "Sherpa-lined DWR commuter hoodie", "Hoodies", "upper_mid", "MIX", 4, "water_resistant", "440 gsm cotton-poly shell with sherpa lining and light rain beading"),

    # Vests
    _g("vest_cotton_light", "Lightweight cotton utility vest", "Vests", "upper_mid", "COTTON", 2, "none", "220 gsm unlined cotton canvas gilet, core wind break only"),
    _g("vest_poly_fleece", "Fleece midlayer gilet", "Vests", "upper_mid", "POLYESTER", 3, "none", "250 gsm polar fleece vest, warms torso with free arms"),
    _g("vest_poly_puffer", "Insulated synthetic down puffer vest", "Vests", "upper_mid", "POLYESTER", 4, "water_resistant", "High-loft recycled synthetic fill vest with DWR ripstop shell"),
    _g("vest_wool_knit", "Chunky merino wool sweater vest", "Vests", "upper_mid", "WOOL", 3, "none", "320 gsm ribbed wool slipover vest"),

    # Blazers
    _g("blazer_linen_unlined", "Unlined summer linen blazer", "Blazers", "upper_mid", "LINEN", 2, "none", "210 gsm breathable unlined linen jacket, airy weave"),
    _g("blazer_cotton_twill", "Structured cotton twill blazer", "Blazers", "upper_mid", "COTTON", 3, "none", "310 gsm half-lined cotton twill blazer"),
    _g("blazer_wool_tweed", "Heavy Harris tweed wool blazer", "Blazers", "upper_mid", "WOOL", 4, "water_resistant", "470 gsm dense wool tweed with satin lining, blocks chill wind"),
    _g("blazer_mix_travel", "Stretch travel-blend blazer", "Blazers", "upper_mid", "MIX", 2, "water_resistant", "240 gsm wrinkle-resistant wool-poly blend"),

    # ---------------- UPPER_BODY: OUTER ----------------
    # Jackets (deliberate POLYESTER 1..5 + COTTON/LEATHER/WOOL/LINEN)
    _g("jacket_poly_windshell", "Ultralight packable polyester windshell", "Jackets", "upper_outer", "POLYESTER", 1, "water_resistant", "65 gsm unlined ripstop windbreaker, blocks gusts, minimal warmth"),
    _g("jacket_poly_rainshell", "Waterproof 3-layer polyester rain shell", "Jackets", "upper_outer", "POLYESTER", 2, "waterproof", "150 gsm seam-taped waterproof breathable hardshell, uninsulated"),
    _g("jacket_poly_softshell", "Fleece-lined polyester softshell jacket", "Jackets", "upper_outer", "POLYESTER", 3, "water_resistant", "290 gsm windproof stretch softshell with brushed fleece backing"),
    _g("jacket_poly_puffer", "Insulated synthetic down puffer jacket", "Jackets", "upper_outer", "POLYESTER", 4, "water_resistant", "Baffled high-loft synthetic down jacket with DWR outer"),
    _g("jacket_poly_arctic", "Expedition insulated polyester winter jacket", "Jackets", "upper_outer", "POLYESTER", 5, "waterproof", "Heavy multi-layer synthetic insulation with waterproof shell and storm skirt"),
    _g("jacket_linen_unlined", "Unlined linen chore jacket", "Jackets", "upper_outer", "LINEN", 1, "none", "230 gsm breezy linen overshirt-jacket, zero rain protection"),
    _g("jacket_cotton_denim", "Classic midweight denim trucker jacket", "Jackets", "upper_outer", "COTTON", 3, "none", "410 gsm 13 oz cotton denim, sturdy wind block, chills when soaked"),
    _g("jacket_cotton_waxed", "Waxed cotton weatherproof field jacket", "Jackets", "upper_outer", "COTTON", 3, "waterproof", "380 gsm waxed canvas with light tartan lining, sheds rain well"),
    _g("jacket_leather_light", "Supple unlined lambskin leather jacket", "Jackets", "upper_outer", "LEATHER", 3, "water_resistant", "Thin windproof leather bomber, shrugs off light drizzle"),
    _g("jacket_leather_shearling", "Heavy shearling-lined leather winter jacket", "Jackets", "upper_outer", "LEATHER", 5, "water_resistant", "Thick cowhide outer with plush wool-shearling lining, blocks bitter wind"),
    _g("jacket_wool_blouson", "Melton wool zip jacket", "Jackets", "upper_outer", "WOOL", 4, "water_resistant", "480 gsm dense melton wool with quilted lining"),

    # Coats
    _g("coat_cotton_trench", "Lightweight water-repellent trench coat", "Coats", "upper_outer", "COTTON", 2, "water_resistant", "260 gsm gabardine cotton-blend trench with storm flap, uninsulated"),
    _g("coat_poly_mac", "Waterproof long commuter rain mac", "Coats", "upper_outer", "POLYESTER", 2, "waterproof", "Knee-length seam-sealed waterproof shell coat, no thermal fill"),
    _g("coat_wool_tailored", "Midweight tailored wool overcoat", "Coats", "upper_outer", "WOOL", 4, "water_resistant", "520 gsm virgin wool overcoat, knee-length wind and cold shield"),
    _g("coat_wool_heavy", "Heavy double-breasted winter wool greatcoat", "Coats", "upper_outer", "WOOL", 5, "water_resistant", "700 gsm heavy melton wool with quilted thermal lining"),
    _g("coat_poly_parka", "Long insulated waterproof winter parka", "Coats", "upper_outer", "POLYESTER", 5, "waterproof", "Thigh-length waterproof shell packed with heavy synthetic insulation and insulated hood"),
    _g("coat_mix_duffle", "Wool-blend hooded duffle coat", "Coats", "upper_outer", "MIX", 4, "water_resistant", "580 gsm wool-poly Melton cloth with double shoulder yoke"),

    # ---------------- LOWER_BODY ----------------
    # Shorts
    _g("shorts_linen_breezy", "Breezy linen walking shorts", "Shorts", "lower", "LINEN", 1, "none", "160 gsm airy linen shorts, very cool in hot weather"),
    _g("shorts_poly_athletic", "Quick-dry athletic polyester shorts", "Shorts", "lower", "POLYESTER", 1, "water_resistant", "115 gsm stretch woven running shorts, dry in minutes"),
    _g("shorts_cotton_chino", "Standard cotton chino shorts", "Shorts", "lower", "COTTON", 1, "none", "230 gsm breathable cotton twill shorts"),
    _g("shorts_cotton_denim", "Heavy denim Bermuda shorts", "Shorts", "lower", "COTTON", 2, "none", "360 gsm sturdy cotton denim knee-length shorts"),

    # Skirts
    _g("skirt_linen_midi", "Flowing linen midi skirt", "Skirts", "lower", "LINEN", 1, "none", "155 gsm airy linen A-line skirt, cool airflow"),
    _g("skirt_silk_slip", "Lightweight silk slip skirt", "Skirts", "lower", "SILK", 1, "none", "110 gsm bias-cut silk satin skirt"),
    _g("skirt_cotton_denim", "Midweight cotton denim midi skirt", "Skirts", "lower", "COTTON", 2, "none", "340 gsm structured cotton denim skirt"),
    _g("skirt_wool_pleated", "Warm wool pleated winter skirt", "Skirts", "lower", "WOOL", 4, "none", "420 gsm lined brushed wool skirt"),

    # Leggings
    _g("leggings_poly_thin", "Lightweight breathable athletic leggings", "Leggings", "lower", "POLYESTER", 2, "none", "190 gsm moisture-wicking stretch polyester leggings"),
    _g("leggings_cotton_everyday", "Everyday cotton-jersey leggings", "Leggings", "lower", "COTTON", 2, "none", "240 gsm soft cotton-elastane leggings"),
    _g("leggings_poly_fleece", "Fleece-lined winter thermal leggings", "Leggings", "lower", "POLYESTER", 4, "water_resistant", "340 gsm wind-resistant stretch leggings with plush fleece interior"),
    _g("leggings_wool_merino", "Warm merino wool knit leggings", "Leggings", "lower", "WOOL", 4, "none", "300 gsm dense merino interlock leggings"),

    # Pants
    _g("pants_linen_drawstring", "Relaxed linen drawstring trousers", "Pants", "lower", "LINEN", 1, "none", "165 gsm loose-weave linen trousers, cool in warm sun"),
    _g("pants_cotton_chinos", "Midweight cotton twill chinos", "Pants", "lower", "COTTON", 2, "none", "255 gsm breathable cotton chinos, everyday three-season wear"),
    _g("pants_cotton_corduroy", "Heavy cotton corduroy trousers", "Pants", "lower", "COTTON", 4, "none", "410 gsm 8-wale thick corduroy, warm dry, slow to dry when wet"),
    _g("pants_wool_flannel", "Brushed wool flannel trousers", "Pants", "lower", "WOOL", 4, "none", "360 gsm lined wool flannel trousers, blocks winter chill"),
    _g("pants_poly_hiking", "Water-resistant stretch hiking trousers", "Pants", "lower", "POLYESTER", 2, "water_resistant", "185 gsm quick-dry DWR nylon-poly trail pants"),
    _g("pants_poly_rain", "Waterproof breathable rain overpants", "Pants", "lower", "POLYESTER", 3, "waterproof", "Seam-taped waterproof shell trousers worn in heavy rain"),
    _g("pants_poly_snow", "Insulated waterproof snow pants", "Pants", "lower", "POLYESTER", 5, "waterproof", "Heavy synthetic-insulated ski trousers with waterproof membrane"),
    _g("pants_mix_travel", "Four-season travel-blend trousers", "Pants", "lower", "MIX", 3, "water_resistant", "270 gsm wool-poly blend trousers with light water beading"),

    # Jeans (deliberate COTTON 2..4)
    _g("jeans_cotton_summer", "Lightweight summer chambray denim jeans", "Jeans", "lower", "COTTON", 2, "none", "250 gsm 8 oz soft lightweight denim, noticeably cooler than standard jeans"),
    _g("jeans_cotton_standard", "Standard everyday cotton jeans", "Jeans", "lower", "COTTON", 3, "none", "370 gsm 12 oz classic cotton denim"),
    _g("jeans_cotton_fleece", "Fleece-lined winter denim jeans", "Jeans", "lower", "COTTON", 4, "none", "490 gsm heavy denim bonded with warm microfleece lining"),
    _g("jeans_mix_commuter", "Water-repellent stretch commuter jeans", "Jeans", "lower", "MIX", 3, "water_resistant", "350 gsm cotton-poly denim with DWR treatment for drizzle"),

    # Joggers
    _g("joggers_poly_light", "Lightweight woven polyester track joggers", "Joggers", "lower", "POLYESTER", 2, "water_resistant", "160 gsm breathable unlined stretch joggers"),
    _g("joggers_cotton_fleece", "Brushed cotton fleece joggers", "Joggers", "lower", "COTTON", 3, "none", "340 gsm cosy brushed cotton sweatpants"),
    _g("joggers_cotton_heavy", "Heavyweight thermal fleece joggers", "Joggers", "lower", "COTTON", 4, "none", "460 gsm thick double-fleece winter joggers"),
    _g("joggers_wool_knit", "Merino wool lounge joggers", "Joggers", "lower", "WOOL", 4, "none", "350 gsm warm breathable merino knit joggers"),

    # ---------------- FULL_BODY ----------------
    # Dresses (deliberate COTTON 1..4 + LINEN/SILK/WOOL)
    _g("dress_linen_maxi", "Breezy sleeveless linen maxi dress", "Dresses", "full_body", "LINEN", 1, "none", "150 gsm airy open-weave linen, very cool in summer heat"),
    _g("dress_silk_wrap", "Fluid silk wrap dress", "Dresses", "full_body", "SILK", 1, "none", "115 gsm lightweight crepe-de-chine silk dress"),
    _g("dress_cotton_sundress", "Thin cotton voile sundress", "Dresses", "full_body", "COTTON", 1, "none", "110 gsm airy cotton sundress, zero insulation"),
    _g("dress_cotton_shirt", "Midweight cotton shirt dress", "Dresses", "full_body", "COTTON", 2, "none", "190 gsm crisp cotton poplin knee-length shirt dress"),
    _g("dress_cotton_sweatshirt", "Heavy brushed cotton sweatshirt dress", "Dresses", "full_body", "COTTON", 4, "none", "390 gsm fleece-backed cotton long-sleeve dress"),
    _g("dress_wool_knit", "Chunky merino wool sweater dress", "Dresses", "full_body", "WOOL", 4, "none", "440 gsm thick ribbed merino midi dress, warm in cool/cold weather"),

    # ---------------- FOOTWEAR ----------------
    # Sneakers
    _g("sneakers_poly_mesh", "Breathable mesh running sneakers", "Sneakers", "footwear", "POLYESTER", 1, "none", "Open knit mesh upper, very cool dry, soaks immediately in puddles"),
    _g("sneakers_cotton_canvas", "Low-top cotton canvas sneakers", "Sneakers", "footwear", "COTTON", 2, "none", "Unlined cotton canvas upper with rubber sole, leaks in rain"),
    _g("sneakers_leather_classic", "Everyday smooth leather trainers", "Sneakers", "footwear", "LEATHER", 3, "water_resistant", "Full-grain leather upper sheds light drizzle, moderate warmth"),
    _g("sneakers_mix_waterproof", "Waterproof Gore-Tex walking trainers", "Sneakers", "footwear", "MIX", 3, "waterproof", "Waterproof-membrane mesh/synthetic trainers, dry in rain"),
    _g("sneakers_wool_lined", "Wool-lined high-top winter sneakers", "Sneakers", "footwear", "WOOL", 4, "water_resistant", "Felted wool lining with DWR leather outer, warm feet in cold"),

    # Boots
    _g("boots_leather_chelsea", "Unlined leather Chelsea boots", "Boots", "footwear", "LEATHER", 3, "water_resistant", "Smooth full-grain leather ankle boots, handles light rain"),
    _g("boots_leather_hiking", "Waterproof insulated leather hiking boots", "Boots", "footwear", "LEATHER", 4, "waterproof", "Thick oiled leather with waterproof membrane and warm lining"),
    _g("boots_wool_snow", "Heavy shearling-lined winter snow boots", "Boots", "footwear", "WOOL", 5, "waterproof", "Waterproof shell with deep wool-shearling insulation for freezing snow"),
    _g("boots_poly_winter", "Thermal synthetic winter boots", "Boots", "footwear", "POLYESTER", 5, "waterproof", "400g synthetic insulation with waterproof seam-sealed upper"),

    # Rain Boots
    _g("rainboots_poly_unlined", "Classic unlined waterproof rain boots", "Rain Boots", "footwear", "POLYESTER", 2, "waterproof", "Waterproof vulcanised synthetic wellingtons, dry but chilly in frost"),
    _g("rainboots_mix_neoprene", "Neoprene-lined thermal rain boots", "Rain Boots", "footwear", "MIX", 4, "waterproof", "Waterproof wellingtons with 5mm neoprene thermal lining for cold rain"),

    # ---------------- HEADWEAR ----------------
    # Caps
    _g("cap_poly_sun", "Ultralight perforated sun cap", "Caps", "headwear", "POLYESTER", 1, "water_resistant", "Breathable mesh-panel running cap, shades sun without trapping heat"),
    _g("cap_cotton_twill", "Classic cotton twill baseball cap", "Caps", "headwear", "COTTON", 1, "none", "Unlined 6-panel cotton cap, light sun/drizzle shade"),
    _g("cap_linen_flat", "Breathable linen flat cap", "Caps", "headwear", "LINEN", 1, "none", "Airy summer linen flat cap"),
    _g("cap_wool_flat", "Tweed wool flat cap", "Caps", "headwear", "WOOL", 3, "water_resistant", "Lined wool tweed cap, warms head in cool wind"),

    # Hats
    _g("hat_linen_sun", "Wide-brim linen sun hat", "Hats", "headwear", "LINEN", 1, "none", "Airy wide-brim sun hat for hot sunny walks"),
    _g("hat_poly_rain", "Waterproof brimmed rain hat", "Hats", "headwear", "POLYESTER", 2, "waterproof", "Seam-taped waterproof bucket rain hat keeps rain off face and neck"),
    _g("hat_wool_felt", "Water-repellent wool felt fedora hat", "Hats", "headwear", "WOOL", 3, "water_resistant", "Structured wool felt brimmed hat for cool damp weather"),
    _g("hat_mix_earflap", "Fleece-lined earflap winter walking hat", "Hats", "headwear", "MIX", 4, "water_resistant", "Windproof shell with warm fleece earflaps"),

    # Beanies
    _g("beanie_cotton_light", "Light ribbed cotton beanie", "Beanies", "headwear", "COTTON", 2, "none", "Single-layer cotton knit beanie for cool mornings"),
    _g("beanie_wool_merino", "Warm merino wool knit beanie", "Beanies", "headwear", "WOOL", 4, "none", "Double-cuff merino wool beanie, warm even in damp chill"),
    _g("beanie_wool_fleece", "Heavy fleece-lined wool winter beanie", "Beanies", "headwear", "WOOL", 5, "water_resistant", "Chunky cable wool beanie with wind-blocking microfleece band"),

    # ---------------- ACCESSORIES ----------------
    # Scarves
    _g("scarf_silk_light", "Light silk neck scarf", "Scarves", "accessory", "SILK", 1, "none", "Thin breathable silk scarf, minimal warmth"),
    _g("scarf_cotton_gauze", "Light cotton gauze scarf", "Scarves", "accessory", "COTTON", 2, "none", "Soft double-gauze cotton scarf for breezy days"),
    _g("scarf_wool_merino", "Warm merino wool winter scarf", "Scarves", "accessory", "WOOL", 4, "none", "Lofty brushed wool scarf sealing neck against cold drafts"),
    _g("scarf_wool_chunky", "Thick oversized lambswool blanket scarf", "Scarves", "accessory", "WOOL", 5, "none", "Heavy wrap-around lambswool scarf for freezing wind"),

    # Gloves
    _g("gloves_poly_liner", "Thin stretch polyester liner gloves", "Gloves", "accessory", "POLYESTER", 2, "none", "Light breathable running gloves for crisp mornings"),
    _g("gloves_leather_lined", "Cashmere-lined leather dress gloves", "Gloves", "accessory", "LEATHER", 4, "water_resistant", "Windproof leather exterior with soft wool lining"),
    _g("gloves_wool_knit", "Thick knitted wool winter gloves", "Gloves", "accessory", "WOOL", 4, "none", "Lofty wool gloves keeping hands warm in dry cold"),
    _g("gloves_poly_ski", "Waterproof insulated winter gloves", "Gloves", "accessory", "POLYESTER", 5, "waterproof", "Waterproof-membrane insulated gloves for freezing sleet and snow"),

    # Non-thermal accessories (warmth = 0.0 in BuiltInClothingTypes)
    _g("belt_leather", "Classic leather dress belt", "Belts", "accessory", "LEATHER", 1, "none", "Full-grain leather waist belt (non-thermal accessory)"),
    _g("belt_cotton_web", "Woven cotton webbing belt", "Belts", "accessory", "COTTON", 1, "none", "Casual canvas webbing belt (non-thermal accessory)"),
    _g("tie_silk", "Silk twill necktie", "Ties", "accessory", "SILK", 1, "none", "Classic silk necktie (non-thermal accessory)"),
    _g("tie_wool", "Knitted wool necktie", "Ties", "accessory", "WOOL", 2, "none", "Textured wool necktie (non-thermal accessory)"),
    _g("sunglasses_uv", "Polarised UV400 sunglasses", "Sunglasses", "accessory", "UNKNOWN", 1, "none", "Dark polarised lenses reducing glare on bright dry walks"),
)

BY_SLUG: dict[str, GarmentSpec] = {item.slug: item for item in CATALOGUE}
BY_ROLE: dict[str, list[GarmentSpec]] = {}
for _item in CATALOGUE:
    BY_ROLE.setdefault(_item.role, []).append(_item)


def verify_catalogue_coverage() -> None:
    covered = {item.clothing_type for item in CATALOGUE}
    missing = set(TYPE_BY_NAME) - covered
    if missing:
        raise AssertionError(f"Catalogue missing BuiltInClothingTypes: {sorted(missing)}")


verify_catalogue_coverage()
