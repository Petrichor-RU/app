# NOTES — Local Shops: deviations from the 2026-12-15 implementation plan

This document records where the **as-built** Local Shops feature differs from
`2026-12-15-LOCAL-SHOPS.md`. Section numbers below refer to the original plan. Where this NOTES
document and the original disagree, this document wins.

The feature shipped as planned: a single geolocation-bound shop banner as the wardrobe grid's
first full-span row, opening a detail overlay with a "Navigate to store" `geo:` action, with
no banner outside all geofences.

---

## Amendments by section

### §3.4 / §4.1 — shop image storage and loading (changed)

- **Original:** regular PNGs in `composeResources/drawable`, mapped by an `image` key to
  `painterResource(Res.drawable.<name>)`.
- **As-built:** `Res.drawable.*` accessors do not resolve from the common `shared/src`
  compilation in this toolchain setup — even the pre-existing `Res.drawable.compose_multiplatform`
  is unresolved there (verified by a probe compile), which is why the project never references
  `Res.drawable` anywhere. The shop image therefore ships as
  `composeResources/files/het_duurzame_warenhuis.jpg` and loads through the existing
  `loadBundledImagePainter` (`Res.readBytes`), exactly like the bundled `hm_jeans.jpg`
  affiliate photo. `LocalShopImages` maps the GeoJSON `image` key to the resource *path*
  (`files/het_duurzame_warenhuis.jpg`), and `rememberLocalShopPainter(imageKey)` loads it
  suspend-style inside the composable; an unknown key yields null and callers show the
  STOREFRONT placeholder.
- **Note:** the bundled image is the store's real photo
  (`files/het_duurzame_warenhuis.jpg`, 2560×1778 JPEG supplied by the product owner). The
  coarse Nijmegen polygon in `local_shops.geojson` still needs replacing with the actual service
  area before release, as the plan itself flags.

### §4.2 — banner grid placement (clarified)

- The banner entry is prepended to the grid entries in `WardrobeScreen` — to the *merged* list,
  after `mergeSponsoredIntoGrid` runs — so it always occupies the first entry slot. In
  `WardrobeGrid` it is rendered as its own `item(span = { maxLineSpan })`; see the post-plan note
  below for its final position relative to the empty-wardrobe/empty-filter message. (A
  `LazyVerticalGrid` `items()` block cannot span per-item, so the banner is pulled out of the
  entry list for rendering.)
- `WardrobeGridEntry` gained a `ShopBanner(LocalShop)` variant. Because the sealed interface must
  stay in its package, the variant lives in `ui/wardrobe/affiliate/WardrobeGridEntry.kt` next to
  the other variants.
- The private `SponsoredBadge` in `SponsoredClothingCard.kt` was generalised to an internal
  `GridCardBadge(text)` so the banner's "Store" badge reuses the identical treatment.

### §3.5 — repository shape (clarified, behaviour identical)

- `LocalShopRepository` takes an injectable `shopFor: suspend (Coordinates) -> LocalShop?`
  (defaulting to `LocalShopLocator::shopFor`) so repository tests run against fixture GeoJSON
  without touching compose resources. The resolution chain (fresh cached fix < 15 min →
  `currentCoordinates()` → first non-null `selectedPlace` emission → null) and the per-coordinates
  result cache are exactly as planned; fetches dispatch off the UI thread via `ioDispatcher`.

### §4.3 — detail screen layout (clarified)

- `LocalShopDetailOverlay` mirrors `AffiliateDetailOverlay` (AnimatedVisibility slide+fade,
  selection cleared only after the exit settles). `LocalShopDetailScreen` is a single scrolling
  column — image, name (`titleLarge`, semibold), address row (`LOCATION_ON`), description
  (`bodyMedium`), opening-hours row (`SCHEDULE`), primary "Navigate to store" button — without
  the affiliate screen's ≥600 dp two-pane variant, which the plan did not ask for.
- The `geo:` URI builder lives in the data layer (`LocalShop.geoUri()` in `LocalShopModels.kt`)
  with a small percent-encoder, so it is unit-testable; `WardrobeScreen` opens it via
  `PlatformBrowser`.

### §5 — tests (additions)

- Beyond the three planned files in `shared/test/data/localshop/`
  (`LocalShopLocatorTest`, `LocalShopRepositoryTest`, `LocalShopParsingTest`), two were added:
  - `LocalShopGeoUriTest.kt` (same folder) for the `geo:` URI format and query encoding.
  - `shared/test@jvm/data/localshop/BundledLocalShopsTest.kt`, mirroring `BundledGuideAreasTest`:
    reads the real bundled `local_shops.geojson` (compose resources are unavailable in Android
    local unit tests), asserts it parses as Polygon features with unique ids and that every
    shop's `point` lies inside its own geofence.
- The locator tests also cover MultiPolygon containment (supported via the same
  `PolygonGeometry` cast as `GuideAreaLocator`, which turf's `contains` handles for both) and
  ignoring non-polygon geometries.

## Post-plan UI adjustments (2026-12-15, same day)

- **Detail image height on wide screens:** the store image on the detail overlay always spans
  the full width; on screens ≥ 600 dp wide its height is capped at `ShopDetailImageWideHeight`
  (320 dp) instead of following the 2:1 ratio, so it does not become very tall on desktop.
  The wardrobe banner card stays full grid width at 2:1.
- **Opening hours line breaks:** `LocalShop.openingHoursLines()` splits the bundled
  semicolon-separated `openingHours` into trimmed lines; the detail overlay renders them one per
  line (`DetailRow` with `isMultiline`).
- **Description icon:** the description is rendered as a `DetailRow` with the `INFO` symbol,
  matching the address and opening-hours rows.
- **Banner position:** the banner row now renders *beneath* the empty-wardrobe / empty-filter
  message instead of directly under the filter bar.
- **Geofence extent:** the bundled polygon's northern edge moved slightly north (51.87 → 51.90)
  so the geofence also contains Oosterhout (Overbetuwe, 51.8833 N, 5.8333 E) alongside Nijmegen.
  It is still a coarse bounding box — replace it with the actual service area before release.

## Verification

- `tools/lint.sh` (ktlint 2.0.0 + detekt 2.0.0-alpha.7 + compose-rules): clean.
- `./kotlin test -m shared -p jvm`: 435/435 pass. `-p android`: 340/340 pass. `-p wasmJs`: 339/339
  pass.
- `./kotlin build -m desktopApp` and `-m androidApp`: build successful.
