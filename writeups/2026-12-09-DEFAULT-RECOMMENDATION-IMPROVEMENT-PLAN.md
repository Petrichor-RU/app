# Default Recommendation Logic, Type-Relative Warmth, and Sample Garment Improvement Plan

Date: 9 December 2026  
Status: **Design agreed — ready for implementation**  
Database migration: **None required** (all existing `clothing_types` names, IDs, and columns stay unchanged)

---

## 1. Goals and Agreed Decisions

This plan resolves three areas of the default recommendation and warmth modelling system based on our design review:

1. **Type-relative per-piece warmth (`WarmthEncoding`, `AddClothingDialog`, `PopulationPrior`, review pipeline)**
   - Replace the zone-only `warmthLevel` lookup curves in `WarmthEncoding.kt` with a **type-relative multiplicative formula** anchored to `type.warmth`:
     $$\text{warmth}(\text{piece}, \text{type}) = \text{type.warmth} \times f(\text{warmthLevel}) \times \text{materialNudge}$$
     with $f(1..5) = [0.40, 0.55, 0.70, 0.85, 1.00]$ and the existing `±8%` material nudge `1.0 + 0.16 * (materialWarmth - 0.50)`.
   - Unrated pieces (`warmthLevel == null`) keep `materialWarmth * type.warmth`; non-thermal types (`type.warmth <= 0.0`) always return `0.0`.
   - Every jacket (`≥ 0.38`) stays strictly warmer than every T-shirt (`≤ 0.32`), and every pair of jeans stays strictly warmer than every pair of shorts, while custom user-added clothing types work automatically with zero database migration.
   - Keep `WarmthLevel`'s `1..5` labels (`Very light` … `Very warm`) and clarify the label in `AddClothingDialog.kt` (`"Warmth for this type (optional):"`).
   - Remap the bundled `population_prior_walks.json` warmth levels where the legacy absolute `1..5` scale compressed a type to one end, re-fit `PopulationPrior.kt` via `PopulationPriorFitter`, and update `tools/default-dataset/review-pipeline/` (`wardrobe_catalogue.py` and prompts) for future v2 runs.

2. **Expand default sample garments for 7 upcoming pictures and ensure recommendation coverage**
   - Add templates and icon definitions for the 7 upcoming garments — **`gloves`**, **`scarf`**, **`beanie`**, **`coat`**, **`longsleeve`**, **`trousers`**, and **`vest`** — bringing the sample catalogue to 15 distinct garments across 15 distinct built-in types.
   - **No image files are added by this plan.** Instead, wire drawable resolution through Compose Multiplatform's generated `Res.allDrawableResources` using `DefaultClothingIcon.drawableName` (`"default_<slug>"`), so dropping the 7 PNG files manually into `shared/composeResources/drawable/` later activates them automatically with **zero Kotlin edits**. Until a PNG is dropped in, cards still recognise the piece as a default garment (never trying to decode `"default:*"` from user storage, keeping the `"Sample"` badge and name overlay, and showing a clean placeholder inside `DefaultClothingArtwork`).
   - Replace the temporary `"Winter Jacket"` (`Jackets`, reusing `default_jacket.png`) template with **`"Coat"`** (`Coats`, `DefaultClothingIcon.COAT`), keeping `"Light Jacket"` (`Jackets`, `DefaultClothingIcon.JACKET`).
   - Add `DefaultGarmentRole.ACCESSORY` and extend partial-wardrobe backfill in `DefaultWardrobeCatalogue` so cold-weather **`Beanie`** (`< 12 °C`), **`Scarf`** (`< 15 °C`), and **`Gloves`** (`< 10 °C`) are also backfilled for partial wardrobes:
     - `Beanie` is backfilled below `12 °C` unless the user already has cold-eligible headwear (`type.maxOfferTempC != null || type.warmth >= 0.50`) — owning a summer `Cap` does not suppress `Beanie`.
     - `Scarf` (`< 15 °C`) and `Gloves` (`< 10 °C`) are checked independently by type so owning a `Scarf` still offers sample `Gloves` below `10 °C` (pairing cleanly in `ZoneOptionRules.buildAccessoryBundles`).
     - `Cap` is withheld below `12 °C` (`BuiltInClothingTypes.COLD_LAYER_MAX_TEMP_C`) so `Beanie` cleanly takes over winter headwear, and `Cap` continues to appear on empty wardrobes only (not partial wardrobes).
   - Keep outfit scoring purely model-driven first, add a temperature-sweep coverage test (`-5 °C .. 28 °C`, dry and rainy) verifying that all 7 new garments appear in recommended top-3 slates under the re-fitted `PopulationPrior`, and only consider a cold-weather extremity preference if `Beanie`/`Scarf`/`Gloves` still get dropped when 3-layer stacks saturate `idealWarmth`.

3. **Eliminate drift between sample garments, drawables, and `BuiltInClothingTypes`**
   - **Single-source drawable link (`DefaultClothingIcon` + `Res.allDrawableResources` + sync test)**: Introduce a closed `DefaultClothingIcon` enum that owns both `imagePath` (`"default:<slug>"`) and `drawableName` (`"default_<slug>"`), remove the duplicated string map in `DefaultClothingIcons.kt` in favour of `Res.allDrawableResources[icon.drawableName]`, prevent `ClothingCard`/`SidePiecePreview` from ever treating a default garment as a user photo path, and guard against missing or misspelled PNG filenames in unit tests.
   - **Remove hardcoded type-name strings**: Expose typed `BuiltInClothingTypes` constants (preserving exact seed list order) and a reusable `ClothingType.withSupertype(...)` helper in `ClothingType.kt`, eliminating string lookups in `DefaultGarmentTemplates`, `WarmthEncoding`, `TestClothingTypes`, and `PopulationPriorFitter`.
   - **Single source of truth for temperature rules**:
     - Unify mid/outer layering cutoff on `BuiltInClothingTypes.OUTER_LAYER_MAX_TEMP_C` (`19.0 °C`), removing `DefaultWardrobeCatalogue.MID_OR_OUTER_MAX_TEMP_C` (`18.0 °C`).
     - Derive sample eligibility directly from `spec.builtInType`:
       - `Shorts`: gated by `Shorts.minOfferTempC` (`24.0 °C`) in both dry and rainy weather (removing `SHORTS_MIN_DRY_TEMP_C = 18.0`).
       - `T-Shirt` (all `UPPER_BASE` specs): exempt from `minOfferTempC` so `T-Shirt` remains eligible year-round as a base layer under sweaters/jackets/coats despite `T-Shirts.minOfferTempC = 18.0` for affiliate shopping.
       - `Coat`: gated strictly by `Coats.maxOfferTempC` (`12.0 °C`) in both dry and rainy weather (`Light Jacket` covers `12–22 °C` rain), removing `HEAVY_OUTER_MAX_DRY_TEMP_C`, `HEAVY_OUTER_MAX_RAINY_TEMP_C`, and the `warmthLevel >= 5` special case.
       - `Light Jacket` (`Jackets`): `< 19.0 °C` dry, `< 22.0 °C` rainy (`RAINY_OUTER_MAX_TEMP_C`).
       - `Sweater`, `Hoodie`, `Vest`: `< 19.0 °C`.
       - `Beanie`: `< 12.0 °C`; `Cap`: `≥ 12.0 °C`; `Scarf`: `< 15.0 °C`; `Gloves`: `< 10.0 °C`.

---

## 2. Detailed Implementation Plan

### 2.1 Shared `BuiltInClothingTypes` Constants and `ClothingType.withSupertype` (Issue 3.2)

- **`shared/src/data/wardrobe/ClothingType.kt`**
  - Add a member helper on `ClothingType`, symmetric with `ClothingTypeWithSupertype.toEntity()`:
    ```kotlin
    fun withSupertype(
        supertype: ClothingSupertype,
        id: Long = this.id,
    ): ClothingTypeWithSupertype =
        ClothingTypeWithSupertype(
            id = id,
            name = name,
            searchTerm = searchTerm,
            supertypeId = supertypeId,
            warmth = warmth,
            minOfferTempC = minOfferTempC,
            maxOfferTempC = maxOfferTempC,
            suitableWhenWet = suitableWhenWet,
            recommendedCount = recommendedCount,
            supertype = supertype,
        )
    ```
  - Enforce `require(supertype.id == supertypeId)` (or document the precondition) so mismatched supertypes are caught immediately.

- **`shared/src/data/wardrobe/BuiltInClothingTypes.kt`**
  - Promote the two temperature bounds from `private const val` to public `const val`:
    - `const val OUTER_LAYER_MAX_TEMP_C = 19.0`
    - `const val COLD_LAYER_MAX_TEMP_C = 12.0`
  - Define named `val` properties for all 27 built-in `ClothingType` seeds (`T_SHIRTS`, `HOODIES`, `SWEATERS`, `SHIRTS`, `JACKETS`, `JEANS`, `PANTS`, `SHORTS`, `DRESSES`, `SNEAKERS`, `CAPS`, `TIES`, `LONGSLEEVES`, `VESTS`, `BLAZERS`, `COATS`, `SKIRTS`, `LEGGINGS`, `JOGGERS`, `BOOTS`, `RAIN_BOOTS`, `BEANIES`, `HATS`, `BELTS`, `SCARVES`, `GLOVES`, `SUNGLASSES`).
  - Assemble `val types: List<ClothingType>` from those properties in the **exact existing order** (preserving row IDs `1..27` in fresh databases, `TestClothingTypes`, and `PopulationPriorFitter`).
  - Add lookup/join helpers on `BuiltInClothingTypes`:
    - `fun supertypeFor(type: ClothingType): ClothingSupertype = supertypeById.getValue(type.supertypeId)`
    - `fun withSupertype(type: ClothingType, id: Long = type.id): ClothingTypeWithSupertype = type.withSupertype(supertypeFor(type), id)`
    - Optionally `fun ClothingTypeWithSupertype.matchesBuiltIn(builtIn: ClothingType): Boolean = supertypeId == builtIn.supertypeId && name == builtIn.name` (matching the database's `(supertype_id, name)` unique index).
  - Keep all existing column values, type names (including `"Pants"`), `searchTerm` values, and supertype IDs `1..6` untouched — zero migration.

- **Reuse `withSupertype(...)` in existing duplicate call sites**
  - `shared/test/data/wardrobe/TestClothingTypes.kt`: replace the manual 10-field `ClothingTypeWithSupertype(...)` construction with `BuiltInClothingTypes.withSupertype(type, id = index + 1L)`.
  - `shared/test@jvm/data/recommendation/PopulationPriorFitter.kt`: replace the manual 10-field construction in `builtInCatalogByName` with `BuiltInClothingTypes.withSupertype(type, id = (index + 1).toLong())`.
  - `shared/src/data/recommendation/DefaultGarmentTemplates.kt`: replace the manual 10-field construction in `fallbackTypeById` (see Section 2.4).

---

### 2.2 Type-Relative Warmth Encoding and UI Clarity (Problem 2 + Issue 3.2)

- **`shared/src/data/recommendation/WarmthEncoding.kt`**
  - Replace hardcoded `MID_TYPE_NAMES` / `OUTER_TYPE_NAMES` string sets with sets derived from `BuiltInClothingTypes`:
    ```kotlin
    private val MID_TYPE_KEYS =
        setOf(
            BuiltInClothingTypes.SWEATERS,
            BuiltInClothingTypes.HOODIES,
            BuiltInClothingTypes.VESTS,
            BuiltInClothingTypes.BLAZERS,
        ).map { it.supertypeId to it.name }.toSet()

    private val OUTER_TYPE_KEYS =
        setOf(
            BuiltInClothingTypes.JACKETS,
            BuiltInClothingTypes.COATS,
        ).map { it.supertypeId to it.name }.toSet()
    ```
    and compare `(type.supertypeId to type.name)` in `upperRole(...)`.
  - Replace the four zone curves (`upperAndFullBodyCurve`, `lowerBodyCurve`, `headAndFeetCurve`, `accessoryCurve`) with a single type-relative multiplier table:
    ```kotlin
    // Type-relative multipliers for warmthLevel 1..5, aligned with the unrated W_M * W_T scale.
    private val levelMultipliers = doubleArrayOf(0.40, 0.55, 0.70, 0.85, 1.00)
    ```
  - Update `WarmthEncoding.warmth(piece, type)`:
    - If `type == null || type.warmth <= 0.0` → `0.0`.
    - If `piece.warmthLevel == null` → `matWarmth * type.warmth` (unchanged).
    - If `piece.warmthLevel != null`:
      ```kotlin
      val levelIndex = rawLevel.coerceIn(WarmthLevel.MIN, WarmthLevel.MAX) - WarmthLevel.MIN
      val materialNudge = 1.0 + MATERIAL_NUDGE_STRENGTH * (matWarmth - NEUTRAL_MATERIAL_WARMTH)
      type.warmth * levelMultipliers[levelIndex] * materialNudge
      ```
  - Resulting warmth ranges (at neutral material `1.00×`, cotton `1.016×`, wool `1.08×`, linen `0.952×`):

| Type (`type.warmth`) | `1` (Very light) | `2` (Light) | `3` (Medium) | `4` (Warm) | `5` (Very warm) | Min (Linen `1`) – Max (Wool `5`) |
| --- | --: | --: | --: | --: | --: | --- |
| T-Shirts (`0.30`) | `0.120` | `0.165` | `0.210` | `0.255` | `0.300` | `0.114 – 0.324` |
| Shirts (`0.40`) | `0.160` | `0.220` | `0.280` | `0.340` | `0.400` | `0.152 – 0.432` |
| Longsleeves (`0.55`) | `0.220` | `0.303` | `0.385` | `0.468` | `0.550` | `0.209 – 0.594` |
| Vests (`0.60`) | `0.240` | `0.330` | `0.420` | `0.510` | `0.600` | `0.228 – 0.648` |
| Sweaters (`0.75`) | `0.300` | `0.413` | `0.525` | `0.638` | `0.750` | `0.286 – 0.810` |
| Hoodies (`0.85`) | `0.340` | `0.468` | `0.595` | `0.723` | `0.850` | `0.324 – 0.918` |
| Jackets / Coats (`1.00`) | `0.400` | `0.550` | `0.700` | `0.850` | `1.000` | `0.381 – 1.080` |
| Shorts (`0.20`) | `0.080` | `0.110` | `0.140` | `0.170` | `0.200` | `0.076 – 0.216` |
| Pants (`0.55`) | `0.220` | `0.303` | `0.385` | `0.468` | `0.550` | `0.209 – 0.594` |
| Jeans (`0.60`) | `0.240` | `0.330` | `0.420` | `0.510` | `0.600` | `0.228 – 0.648` |
| Caps (`0.30`) | `0.120` | `0.165` | `0.210` | `0.255` | `0.300` | `0.114 – 0.324` |
| Beanies (`0.70`) | `0.280` | `0.385` | `0.490` | `0.595` | `0.700` | `0.267 – 0.756` |
| Scarves (`0.20`) | `0.080` | `0.110` | `0.140` | `0.170` | `0.200` | `0.076 – 0.216` |
| Gloves (`0.30`) | `0.120` | `0.165` | `0.210` | `0.255` | `0.300` | `0.114 – 0.324` |

  - Note on `upperRole(...)` for custom upper types: with type-relative warmth, `effectiveWarmth = maxOf(typeWarmth(type), warmth(piece, type))` can exceed `type.warmth` by at most `8%` (Wool at level 5), so a custom base-layer type (e.g. `type.warmth = 0.50`) will no longer jump to `UpperRole.OUTER` when rated `5/5`, whereas a custom heavy outer type (`type.warmth = 0.90`, `WOOL`, `5/5` → `0.972`) still reaches `UpperRole.OUTER` (`>= 0.95`). Update KDoc and `WarmthEncodingTest` accordingly.
  - Keep `FULL_BODY` 50/50 zone split in `zoneWarmth(...)` untouched.

- **`shared/src/data/wardrobe/WarmthLevel.kt` & `shared/src/ui/wardrobe/AddClothingDialog.kt`**
  - Update `WarmthLevel` KDoc to document that `1..5` represents thermal warmth **relative to the piece's clothing type** (`1` = very light for that type, `3` = medium/typical for that type, `5` = very warm for that type). Keep labels (`"Very light"` … `"Very warm"`) and `optionLabel(...)` unchanged.
  - In `AddClothingDialog.kt`, change the dropdown heading from `"Warmth (optional):"` to `"Warmth for this type (optional):"` so users immediately understand the scale is type-relative.
  - Keep `ClothingDetailScreen.kt` `"Warmth"` detail row unchanged (displays the selected label when non-null).

---

### 2.3 Typed Drawable Binding for Zero-Edit Picture Drop-In (Problem 1 + Issue 3.1)

- **New file: `shared/src/data/recommendation/DefaultClothingIcon.kt`**
  - Define a closed enum covering all 15 sample illustrations (the 8 existing PNGs plus the 7 pictures to be dropped in manually later):
    ```kotlin
    enum class DefaultClothingIcon(
        val slug: String,
    ) {
        T_SHIRT("t_shirt"),
        SHIRT("shirt"),
        LONGSLEEVE("longsleeve"),
        SWEATER("sweater"),
        HOODIE("hoodie"),
        VEST("vest"),
        JACKET("jacket"),
        COAT("coat"),
        JEANS("jeans"),
        TROUSERS("trousers"),
        SHORTS("shorts"),
        CAP("cap"),
        BEANIE("beanie"),
        SCARF("scarf"),
        GLOVES("gloves"),
        ;

        /** Virtual `"default:<slug>"` image path stored on in-memory default [ClothingPiece]s. */
        val imagePath: String
            get() = "$IMAGE_PATH_PREFIX$slug"

        /** Expected Compose Multiplatform drawable resource name (`"default_<slug>"`). */
        val drawableName: String
            get() = "${DRAWABLE_PREFIX}$slug"

        companion object {
            const val IMAGE_PATH_PREFIX = "default:"
            const val DRAWABLE_PREFIX = "default_"
            private val bySlug: Map<String, DefaultClothingIcon> = entries.associateBy { it.slug }

            fun fromImagePath(imagePath: String): DefaultClothingIcon? =
                if (imagePath.startsWith(IMAGE_PATH_PREFIX)) {
                    bySlug[imagePath.removePrefix(IMAGE_PATH_PREFIX)]
                } else {
                    null
                }
        }
    }
    ```
  - Remove `DefaultGarmentTemplates.IMAGE_PATH_PREFIX` (or delegate it to `DefaultClothingIcon.IMAGE_PATH_PREFIX`).

- **`shared/src/ui/wardrobe/DefaultClothingIcons.kt`**
  - Replace the manually duplicated `defaultClothingDrawables: Map<String, DrawableResource>` with a direct lookup against Compose Multiplatform's generated `Res.allDrawableResources` (confirmed generated across `common`, `android`, `ios`, `jvm`, and `wasmJs`):
    ```kotlin
    /** Resolves a default garment's `"default:<slug>"` [imagePath] to its bundled [DrawableResource], or `null`. */
    internal fun resolveDefaultClothingDrawable(imagePath: String): DrawableResource? {
        val icon = DefaultClothingIcon.fromImagePath(imagePath) ?: return null
        return Res.allDrawableResources[icon.drawableName]
    }

    @Composable
    fun rememberDefaultClothingPainter(imagePath: String): Painter? {
        val drawable = resolveDefaultClothingDrawable(imagePath) ?: return null
        return painterResource(drawable)
    }
    ```
  - **How adding the 7 pictures manually works later**: Simply place the PNGs in `shared/composeResources/drawable/` alongside the existing 8 PNGs with these exact filenames — **no Kotlin code edits required**:
    - `default_gloves.png`
    - `default_scarf.png`
    - `default_beanie.png`
    - `default_coat.png`
    - `default_longsleeve.png`
    - `default_trousers.png`
    - `default_vest.png`
    Compose Resources automatically adds each new file to `Res.allDrawableResources` on the next build.

- **`shared/src/ui/wardrobe/DefaultClothingArtwork.kt`, `ClothingCard.kt`, and `SidePiecePreview.kt`**
  - Fix the silent fallback bug from Issue 3.1 so a default garment is **never** treated as a user photo path even before its PNG is added:
    - Update `DefaultClothingArtwork` to accept `painter: Painter?`: when `painter != null`, render the illustrated `Image`; when `painter == null` (picture not yet added), render `PhotoPlaceholderIcon` inside the same `surfaceContainerLow` container.
    - In `ClothingCard.kt`, branch on `clothing.isDefaultPiece || DefaultClothingIcon.fromImagePath(clothing.imagePath) != null` instead of `defaultPainter != null`: default garments always render `DefaultClothingArtwork(...)` + `DefaultPieceBadge` (`"Sample"`) and never invoke `UserClothingArtwork` / `rememberStoredImagePainter`.
    - In `SidePiecePreview.kt`, apply the same guard in `SidePreviewArtwork`: when the piece is a default garment (`piece.isDefaultPiece || DefaultClothingIcon.fromImagePath(piece.imagePath) != null`), render `defaultPainter` if present or `PhotoPlaceholderIcon`, without calling `rememberStoredImagePainter`.

- **Test-enforced drawable sync (Issue 3.1 guard)**
  - In unit tests (using `Res.allDrawableResources`, which works in pure common/JVM unit tests without a UI runtime):
    1. Assert every key in `Res.allDrawableResources.keys` starting with `DefaultClothingIcon.DRAWABLE_PREFIX` (`"default_"`) matches a `DefaultClothingIcon.drawableName` — immediately catching any misspelled PNG filename (e.g. `default_glove.png` or `default_long_sleeve.png`) when pictures are dropped in manually.
    2. Assert every `DefaultGarmentTemplates.specs` entry's `icon.drawableName` exists in `Res.allDrawableResources`, excluding only an explicit `PENDING_DEFAULT_ICONS` set for the 7 pictures not yet added (`COAT`, `LONGSLEEVE`, `VEST`, `TROUSERS`, `BEANIE`, `SCARF`, `GLOVES`). Once all 7 PNGs are added manually, removing that one set gives strict 100% missing-picture enforcement across every template.

---

### 2.4 Expanded `DefaultGarmentTemplates` (Problem 1 + Issues 3.1, 3.2, 3.4)

- **`shared/src/data/recommendation/DefaultGarmentTemplates.kt`**
  - Add `ACCESSORY` to `DefaultGarmentRole`:
    ```kotlin
    internal enum class DefaultGarmentRole {
        UPPER_BASE,
        UPPER_MID,
        UPPER_OUTER,
        LOWER,
        HEAD,
        ACCESSORY,
    }
    ```
  - Refactor `DefaultPieceSpec` so it references `DefaultClothingIcon` and `BuiltInClothingTypes` directly — removing `imageKey: String`, `typeName: String`, and `groupZone: CoverageZone` constructor fields:
    ```kotlin
    internal data class DefaultPieceSpec(
        val id: Long,
        val name: String,
        val icon: DefaultClothingIcon,
        val fallbackTypeId: Long,
        val builtInType: ClothingType,
        val role: DefaultGarmentRole,
        val material: Material,
        val warmthLevel: Int,
    ) {
        val supertype: ClothingSupertype
            get() = BuiltInClothingTypes.supertypeFor(builtInType)

        val groupZone: CoverageZone
            get() = supertype.groupZone

        val typeKey: Pair<Long, String>
            get() = builtInType.supertypeId to builtInType.name
    }
    ```
  - Simplify `fallbackTypeById`:
    ```kotlin
    val fallbackTypeById: Map<Long, ClothingTypeWithSupertype> =
        specs.associate { spec ->
            spec.fallbackTypeId to BuiltInClothingTypes.withSupertype(spec.builtInType, id = spec.fallbackTypeId)
        }
    ```
  - Update `instantiate(spec, typeById)` to match persisted Room types by `(it.supertypeId == spec.builtInType.supertypeId && it.name == spec.builtInType.name)` and populate `imagePath = spec.icon.imagePath` / `thumbnailPath = spec.icon.imagePath`.
  - Complete 15-garment `specs` table (replaces `"Winter Jacket"` with `"Coat"` on `id = -9L`; adds 6 new IDs `-10L..-15L` and fallback type IDs `-109L..-115L`):

| ID | Fallback Type ID | Display Name | `DefaultClothingIcon` | `BuiltInClothingTypes` | `DefaultGarmentRole` | Material | Type-Relative `warmthLevel` | Effective Warmth |
| --: | --: | --- | --- | --- | --- | --- | --: | --: |
| `-1` | `-101` | `T-Shirt` | `T_SHIRT` | `T_SHIRTS` (`0.30`) | `UPPER_BASE` | `COTTON` | `2` (Light) | `0.168` |
| `-2` | `-102` | `Shirt` | `SHIRT` | `SHIRTS` (`0.40`) | `UPPER_BASE` | `COTTON` | `3` (Medium) | `0.284` |
| `-10` | `-110` | `Longsleeve` | `LONGSLEEVE` | `LONGSLEEVES` (`0.55`) | `UPPER_BASE` | `COTTON` | `3` (Medium) | `0.391` |
| `-3` | `-103` | `Sweater` | `SWEATER` | `SWEATERS` (`0.75`) | `UPPER_MID` | `WOOL` | `4` (Warm) | `0.689` |
| `-4` | `-104` | `Hoodie` | `HOODIE` | `HOODIES` (`0.85`) | `UPPER_MID` | `COTTON` | `3` (Medium) | `0.605` |
| `-11` | `-111` | `Vest` | `VEST` | `VESTS` (`0.60`) | `UPPER_MID` | `POLYESTER` | `3` (Medium) | `0.420` |
| `-5` | `-105` | `Light Jacket` | `JACKET` | `JACKETS` (`1.00`) | `UPPER_OUTER` | `POLYESTER` | `2` (Light) | `0.550` |
| `-9` | `-109` | `Coat` | `COAT` | `COATS` (`1.00`) | `UPPER_OUTER` | `WOOL` | `5` (Very warm) | `1.080` |
| `-6` | `-106` | `Jeans` | `JEANS` | `JEANS` (`0.60`) | `LOWER` | `COTTON` | `3` (Medium) | `0.427` |
| `-12` | `-112` | `Trousers` | `TROUSERS` | `PANTS` (`0.55`) | `LOWER` | `COTTON` | `2` (Light) | `0.307` |
| `-7` | `-107` | `Shorts` | `SHORTS` | `SHORTS` (`0.20`) | `LOWER` | `COTTON` | `2` (Light) | `0.112` |
| `-8` | `-108` | `Cap` | `CAP` | `CAPS` (`0.30`) | `HEAD` | `COTTON` | `2` (Light) | `0.168` |
| `-13` | `-113` | `Beanie` | `BEANIE` | `BEANIES` (`0.70`) | `HEAD` | `WOOL` | `4` (Warm) | `0.643` |
| `-14` | `-114` | `Scarf` | `SCARF` | `SCARVES` (`0.20`) | `ACCESSORY` | `WOOL` | `3` (Medium) | `0.151` |
| `-15` | `-115` | `Gloves` | `GLOVES` | `GLOVES` (`0.30`) | `ACCESSORY` | `WOOL` | `4` (Warm) | `0.275` |

  - Note on warmth progression within every role:
    - `UPPER_BASE`: `T-Shirt (0.168)` < `Shirt (0.284)` < `Longsleeve (0.391)`
    - `UPPER_MID`: `Vest (0.420)` < `Hoodie (0.605)` < `Sweater (0.689)`
    - `UPPER_OUTER`: `Light Jacket (0.550)` < `Coat (1.080)`
    - `LOWER`: `Shorts (0.112)` < `Trousers (0.307)` < `Jeans (0.427)`
    - `HEAD`: `Cap (0.168, ≥ 12 °C)` vs `Beanie (0.643, < 12 °C)`
    - `ACCESSORY`: `Scarf (0.151, < 15 °C)` and `Gloves (0.275, < 10 °C)`

---

### 2.5 Unified Temperature Bounds and Cold-Weather Backfill in `DefaultWardrobeCatalogue` (Problems 1 & 3.3, 3.4)

- **`shared/src/data/recommendation/DefaultWardrobeCatalogue.kt`**
  - **Remove duplicated temperature constants**:
    - Delete `MID_OR_OUTER_MAX_TEMP_C` (`18.0`) → use `BuiltInClothingTypes.OUTER_LAYER_MAX_TEMP_C` (`19.0`).
    - Delete `SHORTS_MIN_DRY_TEMP_C` (`18.0`) → use `BuiltInClothingTypes.SHORTS.minOfferTempC` (`24.0`).
    - Delete `HEAVY_OUTER_MAX_DRY_TEMP_C` (`12.0`), `HEAVY_OUTER_MAX_RAINY_TEMP_C` (`14.0`), and `HEAVY_OUTER_MIN_WARMTH_LEVEL` (`5`) → use `BuiltInClothingTypes.COATS.maxOfferTempC` (`12.0`).
    - Retain recommendation-specific policy constants:
      - `RAINY_OUTER_MAX_TEMP_C = 22.0` (rain-shell grace above `19.0 °C` dry)
      - `MID_OR_OUTER_MIN_IDEAL_WARMTH = 1.10`
      - `HEAVY_STACK_MAX_TEMP_C = 8.0`
      - `HEAVY_STACK_MIN_IDEAL_WARMTH = 1.55`
      - `COLD_HEADWEAR_MIN_WARMTH = 0.50` (distinguishes warm headwear like `Beanies` `0.70` from summer `Caps` `0.30` / `Hats` `0.40`)
  - **Update `effectiveTypeMap`**: key existing types by `(it.supertypeId to it.name)` matching `spec.typeKey`.
  - **Update `needsMidOrOuterLayer`**:
    ```kotlin
    internal fun needsMidOrOuterLayer(
        tempC: Double,
        isRainy: Boolean,
        idealWarmth: Double,
    ): Boolean =
        tempC < BuiltInClothingTypes.OUTER_LAYER_MAX_TEMP_C ||
            (isRainy && tempC < RAINY_OUTER_MAX_TEMP_C) ||
            idealWarmth > MID_OR_OUTER_MIN_IDEAL_WARMTH
    ```
  - **Type-driven `isWeatherEligibleSample(spec, tempC, isRainy)`**:
    ```kotlin
    private fun isWeatherEligibleSample(
        spec: DefaultPieceSpec,
        tempC: Double,
        isRainy: Boolean,
    ): Boolean {
        val type = spec.builtInType
        if (spec.role != DefaultGarmentRole.UPPER_BASE && type.minOfferTempC != null && tempC < type.minOfferTempC) {
            return false
        }
        if (type == BuiltInClothingTypes.CAPS && tempC < BuiltInClothingTypes.COLD_LAYER_MAX_TEMP_C) {
            return false
        }
        val maxTemp = type.maxOfferTempC ?: return true
        return if (type == BuiltInClothingTypes.JACKETS && isRainy) {
            tempC < RAINY_OUTER_MAX_TEMP_C
        } else {
            tempC < maxTemp
        }
    }
    ```
    Summary of sample eligibility across weather conditions:
    - `T-Shirt`, `Shirt`, `Longsleeve`, `Jeans`, `Trousers`: always eligible.
    - `Shorts`: eligible at `tempC >= 24.0` (both dry and rainy).
    - `Sweater`, `Hoodie`, `Vest`: eligible at `tempC < 19.0`.
    - `Light Jacket`: eligible at `tempC < 19.0` dry, `tempC < 22.0` rainy.
    - `Coat`: eligible at `tempC < 12.0` (both dry and rainy).
    - `Cap`: eligible at `tempC >= 12.0`.
    - `Beanie`: eligible at `tempC < 12.0`.
    - `Scarf`: eligible at `tempC < 15.0`.
    - `Gloves`: eligible at `tempC < 10.0`.
    - *Note*: If a cold-sensitive user with surveys has `idealWarmth > MID_OR_OUTER_MIN_IDEAL_WARMTH` at `≥ 19.0 °C` dry, verify during implementation whether sample mid/outer layers should also unlock when `idealWarmth > MID_OR_OUTER_MIN_IDEAL_WARMTH` or remain capped at `maxOfferTempC = 19.0 °C`.
  - **Extend `WardrobeRoleCoverage` and partial-wardrobe backfill (`measureCoverage` + `augmentConstructedPool`)**:
    - Track two additional fields in `WardrobeRoleCoverage`:
      - `hasRealColdHeadwear: Boolean` — true if any real `HEAD` piece has `type.maxOfferTempC != null || type.warmth >= COLD_HEADWEAR_MIN_WARMTH` (so a summer `Cap` with `warmth = 0.30, maxOfferTempC = null` does not suppress sample `Beanie`, whereas a real `Beanie` or warm custom hat does).
      - `realAccessoryTypeKeys: Set<Pair<Long, String>>` — `(type.supertypeId to type.name)` for every real `ACCESSORIES` piece in `realPool`.
    - For a non-empty `realPool`, include a `spec` from `DefaultGarmentTemplates.specs` whenever `isWeatherEligibleSample(spec, tempC, isRainy)` is true AND one of:
      1. `spec.role in neededBodyRoles` (`UPPER_BASE`, `UPPER_MID`, `UPPER_OUTER`, `LOWER` from `resolveNeededRoles`),
      2. `spec.role == DefaultGarmentRole.HEAD && spec.builtInType.maxOfferTempC != null && !coverage.hasRealColdHeadwear` (backfills `Beanie` below `12 °C`, never `Cap`), or
      3. `spec.role == DefaultGarmentRole.ACCESSORY && spec.typeKey !in coverage.realAccessoryTypeKeys` (independently backfills `Scarf` below `15 °C` and `Gloves` below `10 °C`).
    - When `realPool.isEmpty()`, all weather-eligible specs (including `Cap` at `≥ 12 °C`) continue to populate the cold-start pool.

---

### 2.6 Re-Fit `PopulationPrior` and Update the Synthetic Review Pipeline (Problem 2)

- **Bundled dataset remapping (`shared/testResources@jvm/recommendation/population_prior_walks.json`)**
  - The existing 1,000 walks exported from v1 stored `warmthLevel` on the old absolute `1..5` scale (e.g. `T-Shirts` only `{1, 2}`, `Shorts` only `{1, 2}`, `Caps` only `{1, 2}`, `Shirts` `{1, 2, 3}`, `Dresses` `{1, 2, 3}`, `Coats` `{3, 4, 5}`, `Beanies` `{5}`).
  - Add a deterministic, documented type-relative remapping step in `tools/default-dataset/review-pipeline/export_compact_dataset.py` (used for legacy v1 bootstrap exports) and regenerate `population_prior_walks.json`:
    - `T-Shirts`, `Shorts`, `Caps`: `{1 → 2, 2 → 4}` (light vs heavier everyday variants)
    - `Shirts`, `Dresses`: `{1 → 1, 2 → 3, 3 → 5}`
    - `Coats`: `{3 → 2, 4 → 4, 5 → 5}`
    - `Hoodies`, `Sweaters`: `{1 → 1, 2 → 2, 3 → 3, 4 → 5}`
    - `Sneakers`: `{1 → 1, 2 → 2, 3 → 4, 4 → 5}`
    - `Jackets` (`{1, 2, 3, 5}`), `Jeans` (`{2, 3, 4}`), `Pants` (`{1..5}`), `Hats` (`{2, 4}`), `Beanies` (`{5}`): already align with type-relative `1..5`.
  - During implementation, run `PopulationPriorSyncTest` on both the remapped and unremapped walks to confirm the remapping improves or matches holdout MAE, LogLoss, Brier score, `one_layer` concordance, and positive `lower_std` weight.

- **Re-fit `shared/src/data/recommendation/PopulationPrior.kt`**
  - Run `PopulationPriorSyncTest` (which invokes `PopulationPriorFitter.fitFromBundledDataset()` using the updated `WarmthEncoding`) and update the 32 constants in `PopulationPrior.kt` with the fitter's formatted output.
  - Check `DefaultWardrobeCatalogue.MID_OR_OUTER_MIN_IDEAL_WARMTH` (`1.10`) and `HEAVY_STACK_MIN_IDEAL_WARMTH` (`1.55`) against `Scoring.modelIdealWarmth(FittedComfortModel.fromPrior(PopulationPrior.prior), tempC, isRainy)` across `0..25 °C` to verify the ideal-warmth layering thresholds remain aligned with the new prior scale.

- **Ensure recommendation coverage of all 7 new garments (Problem 1 verification & fallback contingency)**
  - Run a full temperature-sweep check (`-5, 0, 4, 8, 11, 14, 17, 20, 24, 28 °C`, dry and rainy) against `RecommendationEngine.recommendOutfits` on an empty wardrobe (and targeted partial wardrobes) under the re-fitted `PopulationPrior`.
  - Verify that every single one of the 7 newly added sample garments — **`Coat`**, **`Longsleeve`**, **`Vest`**, **`Trousers`**, **`Beanie`**, **`Scarf`**, and **`Gloves`** — appears in at least one recommended top-3 slate in its appropriate weather regime:
    - `Coat`, `Beanie`, `Scarf`, `Gloves`: cold (`-5..8 °C`, `Scarf` also up to `14 °C`)
    - `Longsleeve`: cool/cold (`4..16 °C`)
    - `Vest`: mild/cool (`11..18 °C`)
    - `Trousers`: mild/warm (`14..24 °C` dry, and warm rain)
  - **Contingency (per design agreement)**: Keep scoring purely model-driven first. Only if the post-refit coverage test shows `Beanie`, `Scarf`, or `Gloves` failing to appear in cold weather because 3-layer upper stacks saturate `idealWarmth` while `headFeet_std` has a negative rating weight, introduce a minimal, well-tested cold-weather extremity adjustment (either tuning the sample body stack / prior calibration or making cold headwear/accessories non-optional in `ConstructedCandidateBuilder` below a freezing threshold) and document the exact trade-off before changing scorer behaviour.

- **Upgrade synthetic review pipeline for future v2 dataset runs (`tools/default-dataset/review-pipeline/`)**
  - **`wardrobe_catalogue.py`**: Re-author `warmth_level` across all 27 types on the **type-relative `1..5` scale** (so e.g. `T-Shirts` spans `1..5` from ultralight 110 gsm running mesh to 280 gsm heavyweight boxy cotton, `Shorts` spans `1..4`, `Coats` spans `1..5` from light unlined trench to arctic parka, and `Beanies`/`Scarves`/`Gloves` span `1..5` within their type).
  - **`generate_walks.py`**:
    - Update the review prompt wording so the reviewer explicitly treats `warmth_level` (`1/5 Very light .. 5/5 Very warm`) as **relative to the clothing type** (e.g. a `5/5` T-shirt is heavyweight for a T-shirt, not as warm as a jacket).
    - Re-check `_target_warmth_level(dress_temp_c)` sampling so garment picking in walks still selects realistic type-relative insulation levels per temperature band.
  - **`app_taxonomy.py` & `test_pipeline.py`**: Update comments and unit tests to verify the type-relative catalogue and counterfactual `warmth_level` pair generation.

---

## 3. Files Touched (Summary)

| Area | File | Planned Change |
| --- | --- | --- |
| Wardrobe data | `shared/src/data/wardrobe/ClothingType.kt` | Add `ClothingType.withSupertype(supertype, id)` helper |
| Wardrobe data | `shared/src/data/wardrobe/BuiltInClothingTypes.kt` | Expose `OUTER_LAYER_MAX_TEMP_C`, `COLD_LAYER_MAX_TEMP_C`, named type constants (exact order preserved), `supertypeFor(...)`, `withSupertype(...)` |
| Wardrobe data | `shared/src/data/wardrobe/WarmthLevel.kt` | Update KDoc for type-relative semantics |
| Recommendation data | `shared/src/data/recommendation/DefaultClothingIcon.kt` *(new)* | Closed 15-entry enum with `slug`, `IMAGE_PATH_PREFIX`, `DRAWABLE_PREFIX`, `imagePath`, `drawableName`, `fromImagePath(...)` |
| Recommendation data | `shared/src/data/recommendation/WarmthEncoding.kt` | Type-relative multiplier formula `[0.40, 0.55, 0.70, 0.85, 1.00]` × `type.warmth` × `±8%` material nudge; replace hardcoded `MID_TYPE_NAMES` / `OUTER_TYPE_NAMES` with `BuiltInClothingTypes` references |
| Recommendation data | `shared/src/data/recommendation/DefaultGarmentTemplates.kt` | 15 specs (replace `Winter Jacket` with `Coat`, add `Longsleeve`, `Vest`, `Trousers`, `Beanie`, `Scarf`, `Gloves`); add `ACCESSORY` role; bind `DefaultClothingIcon` and `BuiltInClothingTypes` directly; reuse `withSupertype` |
| Recommendation data | `shared/src/data/recommendation/DefaultWardrobeCatalogue.kt` | Remove duplicated temperature constants; unify mid/outer cutoff at `19 °C`; derive sample eligibility from `spec.builtInType` (`Shorts >= 24 °C`, `T-Shirt` year-round, `Coat < 12 °C`, `Cap >= 12 °C`, `Beanie < 12 °C`, `Scarf < 15 °C`, `Gloves < 10 °C`); add partial-wardrobe cold backfill for `Beanie`, `Scarf`, and `Gloves` |
| Recommendation data | `shared/src/data/recommendation/PopulationPrior.kt` | Re-fit 32 constants from `PopulationPriorFitter` under the new type-relative formula |
| UI | `shared/src/ui/wardrobe/DefaultClothingIcons.kt` | Resolve via `DefaultClothingIcon.fromImagePath(imagePath)` + `Res.allDrawableResources[icon.drawableName]` (zero code edits needed when new PNGs are dropped in) |
| UI | `shared/src/ui/wardrobe/DefaultClothingArtwork.kt`, `ClothingCard.kt`, `shared/src/ui/recommendation/SidePiecePreview.kt` | Branch on `isDefaultPiece` / `DefaultClothingIcon.fromImagePath(...) != null` so default pieces never hit `rememberStoredImagePainter` and keep `DefaultPieceBadge` + placeholder until PNGs are added |
| UI | `shared/src/ui/wardrobe/AddClothingDialog.kt` | Clarify dropdown heading to `"Warmth for this type (optional):"` |
| Dataset & pipeline | `shared/testResources@jvm/recommendation/population_prior_walks.json` | Remap legacy absolute `warmthLevel` to type-relative `1..5` |
| Dataset & pipeline | `tools/default-dataset/review-pipeline/{export_compact_dataset,wardrobe_catalogue,generate_walks,app_taxonomy,test_pipeline}.py` | Type-relative `warmth_level` catalogue, prompts, remapper, and tests |
| Tests | `shared/test/data/wardrobe/{TestClothingTypes,BuiltInClothingTypesTest}.kt` | Reuse `withSupertype`; verify named constants match `types` order |
| Tests | `shared/test/data/recommendation/{WarmthEncodingTest,DefaultWardrobeAdaptationTest,CandidateGeneratorTest,PopulationPriorColdStartTest}.kt` | Update thresholds & expectations; add type-relative invariants, icon/template integrity tests, partial-wardrobe cold backfill tests, and 7-garment recommendation coverage test |
| Tests (JVM) | `shared/test@jvm/data/recommendation/{PopulationPriorFitter,PopulationPriorSyncTest}.kt` | Reuse `withSupertype`; verify fitted `PopulationPrior` passes all holdout gates and sync checks |

---

## 4. Verification and Test Plan

Following `AGENTS.md`, tests assert domain invariants and behaviour (never static UI text), and no database migration is introduced.

1. **Wardrobe tests (`shared/test/data/wardrobe`)**
   - `BuiltInClothingTypesTest`: verify `types` matches the named built-in constants in order, `withSupertype(...)` preserves every column and round-trips through `toEntity()`, and existing offer-bound assertions still hold.
2. **Warmth encoding tests (`shared/test/data/recommendation/WarmthEncodingTest.kt`)**
   - Verify type-relative `warmthLevel` formula across `1..5` and materials (`±8%` nudge), `warmthLevel = null` fallback (`W_M * W_T`), non-thermal `0.0` invariant, and `FULL_BODY` 50/50 split.
   - Verify ordering invariants: a `5/5` wool `T-Shirt` (`0.324`) remains strictly colder than a `1/5` linen `Jacket` (`0.381`), and a `5/5` wool `Shorts` (`0.216`) remains strictly colder than a `1/5` linen `Jeans` (`0.228`).
   - Verify `upperRole(...)` uses `BuiltInClothingTypes` references without hardcoded strings and keeps custom base-layer types in `BASE` even at `warmthLevel = 5`, while heavy custom outer types (`type.warmth = 0.90`, `WOOL`, `5/5`) classify as `OUTER`.
3. **Default garment templates, icons, and catalogue tests (`shared/test/data/recommendation/DefaultWardrobeAdaptationTest.kt` + `CandidateGeneratorTest.kt`)**
   - **Template & icon integrity**: verify every `DefaultClothingIcon` has a unique non-blank slug and round-trips through `fromImagePath(icon.imagePath)`; verify every `DefaultGarmentTemplates.specs` entry has a unique negative `id`, unique negative `fallbackTypeId`, `builtInType in BuiltInClothingTypes.types`, `warmthLevel in WarmthLevel.RANGE`, and distinct `icon`; verify every `"default_*"` key in `Res.allDrawableResources` matches a `DefaultClothingIcon.drawableName` (catching filename typos) and every non-pending `DefaultGarmentTemplates.specs` icon exists in `Res.allDrawableResources`.
   - **Unified temperature bounds**:
     - Update `CandidateGeneratorTest` warm boundary from `18.0 °C` to `19.0 °C` (dry mid/outer cutoff now unified with `OUTER_LAYER_MAX_TEMP_C = 19.0`).
     - Verify sample `Shorts` are withheld below `24.0 °C` (e.g. `18 °C`, `23 °C`) and eligible at `≥ 24.0 °C` both dry and rainy.
     - Verify sample `T-Shirt` remains eligible below `18 °C` as a base layer.
     - Verify sample `Coat` is eligible below `12.0 °C` and withheld at `≥ 12.0 °C` both dry and rainy (replacing the `Winter Jacket` assertions), while `Light Jacket` covers `12.0..18.9 °C` dry and `12.0..21.9 °C` rainy.
     - Verify `Cap` is withheld below `12.0 °C` while `Beanie` is withheld at `≥ 12.0 °C`; `Scarf` is withheld at `≥ 15.0 °C`; `Gloves` are withheld at `≥ 10.0 °C`.
   - **Partial-wardrobe cold backfill**:
     - Verify a wardrobe with core body pieces + a summer `Cap` still receives sample `Beanie` (`< 12 °C`), `Scarf` (`< 15 °C`), and `Gloves` (`< 10 °C`).
     - Verify adding a real `Beanie` suppresses sample `Beanie` while keeping sample `Scarf` and `Gloves`.
     - Verify adding a real `Scarf` suppresses sample `Scarf` while still backfilling sample `Gloves` below `10 °C`.
     - Verify adding real `Beanie`, `Scarf`, and `Gloves` alongside core body pieces yields zero sample pieces even at `3–4 °C` (updating the full-coverage fixtures in `DefaultWardrobeAdaptationTest` to include real cold headwear and thermal accessories).
   - **End-to-end 7-garment recommendation coverage**:
     - Sweep `RecommendationEngine.recommendOutfits` across representative forecasts (`-5, 0, 4, 8, 11, 14, 17, 20, 24, 28 °C`, dry and rainy) on an empty wardrobe and assert that every one of the 7 newly added garments (`Coat`, `Longsleeve`, `Vest`, `Trousers`, `Beanie`, `Scarf`, `Gloves`) appears in at least one recommended top-3 slate.
4. **Prior sync & cold-start tests**
   - `PopulationPriorSyncTest`: passes all holdout gates (MAE, LogLoss, Brier, `one_layer` concordance, positive `lower_std` weight) and confirms `PopulationPrior.kt` matches `PopulationPriorFitter` within `1e-5`.
   - `PopulationPriorColdStartTest`: monotonicity across `4 °C → 15 °C → 28 °C` (empty, wardrobe, wardrobe + dress, dry and rainy), directional feedback adaptation, and ridge persona evaluation all remain green.
5. **Tooling & lint**
   - Run `python3 -m unittest` on `tools/default-dataset/review-pipeline/test_pipeline.py`.
   - Run `./kotlin test` across `shared/test/data/recommendation`, `shared/test/data/wardrobe`, and JVM prior/UI suites.
   - Run `./tools/lint.sh` (ktlint + detekt clean; single `MaterialSymbolsRenderingScope` preserved in `App.kt`).

---

## 5. Recommended Implementation Order

1. **Pure structural refactors**: `ClothingType.withSupertype`, `BuiltInClothingTypes` named constants + public temp constants, `DefaultClothingIcon` enum, `Res.allDrawableResources`-backed `DefaultClothingIcons.kt`, `DefaultClothingArtwork`/`ClothingCard`/`SidePiecePreview` default-piece guard, and `WarmthEncoding` type-key sets.
2. **Type-relative warmth + prior re-fit**: update `WarmthEncoding.warmth`, `WarmthLevel` KDoc, `AddClothingDialog` label, remap `population_prior_walks.json`, re-fit `PopulationPrior.kt`, and update `tools/default-dataset/review-pipeline/`.
3. **15 sample templates + unified catalogue rules**: update `DefaultGarmentTemplates.kt` and `DefaultWardrobeCatalogue.kt`.
4. **Tests & coverage verification**: update existing tests, add the drawable-sync test, partial-wardrobe cold backfill tests, and 7-garment coverage sweep, confirm all 7 new garments surface cleanly across forecasts, and run `./tools/lint.sh`.
5. **Later (manual, outside this plan)**: drop `default_gloves.png`, `default_scarf.png`, `default_beanie.png`, `default_coat.png`, `default_longsleeve.png`, `default_trousers.png`, and `default_vest.png` into `shared/composeResources/drawable/` (zero Kotlin changes required) and remove `PENDING_DEFAULT_ICONS` from the drawable-sync test.
