# Petrichor: Local shops (geolocation-bound shop banners in the wardrobe)

Implementation plan for the Local Shops feature on branch `dev`. Written to be executed by an  
agentic developer, in the same style as `2026-11-26-LOCATION-GUIDES.md`. Read together with  
`AGENTS.md` (binding rules).

All product decisions below were confirmed with the product owner on 2026-12-15. "MUST" statements  
are binding.

---

## 1. Summary

The Wardrobe tab gets a **shop banner as its first grid row, spanning both columns** ("two cards  
wide"). The banner is **bound to the user's real location via a bundled GeoJSON geofence**: when the  
device is inside a shop's polygon, that shop's banner shows at the top of the wardrobe. Tapping the  
banner opens a **detail overlay** (same pattern as `AffiliateDetailOverlay`) with the store's image,  
name, address, description, opening hours and a **"Navigate to store" button** that opens the system  
maps app through a `geo:` URI. When no geofence contains the location, **no banner shows at all** — the  
grid simply starts with the user's own clothing.

The banner is **independent of the wardrobe type filter** and of the sponsored (affiliate) cards:  
it always shows when a shop matches, and the sponsored cards keep sprinkling through the grid as  
today.

## 2. Confirmed decisions

| Decision | Choice |
| --- | --- |
| Placement | First item of the wardrobe `LazyVerticalGrid`, full line span (two cards wide) |
| Number of banners | Exactly one: the most specific containing geofence (smallest bounding box wins; ties go to the first feature in the file) |
| Shop data source | Bundled GeoJSON resource `composeResources/files/local_shops.geojson`, parsed with maplibre spatialk like `guide_areas.geojson` |
| Geofence match target | Device GPS first (fresh cached fix < 15 min, else a new `currentCoordinates()` call), fallback to the selected weather location's coordinates; if neither is available, no banner |
| Location permission | The Wardrobe tab may trigger the system location permission prompt (Compass requests it on first `currentCoordinates()` call); denial falls back silently to the selected location |
| Desktop/JVM | `currentCoordinates()` is null on JVM → use the selected weather location; with neither, no banner |
| Banner content | Store image + a "Store" badge (like the "Sponsored" badge); **no store name on the card** — the name appears in the detail overlay |
| Detail view | Overlay mirroring `AffiliateDetailOverlay`: image, name, address, description, opening hours, navigate button |
| Detail fields | `id`, `name`, `address`, `description`, `openingHours`, `image`, `point` (per GeoJSON feature) |
| Navigate action | Opens the maps app via a `geo:` URI built from the feature's stored `point` coordinates, through the existing `PlatformBrowser` |
| Distance display | Not shown anywhere |
| Type filter interaction | Banner always shows when a shop matches; the wardrobe filter does not affect it |
| Sponsored cards | Fully independent; both can be visible at once |
| Outside all geofences / no location | No banner, no placeholder, no explanation |
| Fix caching | Last fix cached in memory in the repository with a timestamp; reused while younger than 15 minutes; not persisted across process death |
| Shop images | Regular PNGs in `composeResources/drawable`, referenced from the GeoJSON by an `image` key mapped in code; placeholder icon when the key is unknown |
| Tests | Data-layer tests only (`shared/test/data/localshop`); no UI tests for the first pass |

## 3. Data layer (`shared/src/data/localshop/`)

### 3.1 `local_shops.geojson` (`shared/composeResources/files/`)

A bundled GeoJSON `FeatureCollection` (RFC 7946, WGS84, coordinates as `[longitude, latitude]`),  
authored by us and shipped with the app — no storage, no network, users cannot add shops. Each  
feature:

- **geometry**: a `Polygon` (the geofence). `MultiPolygon` may be supported by the locator, but the  
  bundled file uses `Polygon` only.
- **properties**:

```json
{
  "id": "het_duurzame_warenhuis",
  "name": "Het Duurzame Warenhuis",
  "address": "Burchtstraat 126, 6511 RK Nijmegen",
  "description": "The first and largest sustainable department store in the Netherlands. Organic and fair-trade clothing for women, men and children, sustainable homeware and cosmetics, a zero-waste refill station, a clothing repair service, and Het Café with organic, locally sourced food and drink.",
  "openingHours": "Mon–Fri 10:00–18:00; Sat 10:00–17:00; Sun 12:00–17:00",
  "image": "het_duurzame_warenhuis",
  "point": [5.868306, 51.846329]
}
```

`point` is the store's actual location used for the `geo:` navigate URI (NOT the polygon centroid —  
a centroid can land in the middle of a block). `image` keys into the drawable map (3.4).

**Example feature — Het Duurzame Warenhuis, Nijmegen** (the store this feature ships with; shown  
whenever the user is in Nijmegen). Information looked up from the store's own site  
(duurzamewarenhuis.nl) on 2026-12-15:

```json
{
  "type": "Feature",
  "properties": {
    "id": "het_duurzame_warenhuis",
    "name": "Het Duurzame Warenhuis",
    "address": "Burchtstraat 126, 6511 RK Nijmegen",
    "description": "The first and largest sustainable department store in the Netherlands. Organic and fair-trade clothing for women, men and children, sustainable homeware and cosmetics, a zero-waste refill station, a clothing repair service, and Het Café with organic, locally sourced food and drink.",
    "openingHours": "Mon–Fri 10:00–18:00; Sat 10:00–17:00; Sun 12:00–17:00",
    "image": "het_duurzame_warenhuis",
    "point": [5.868306, 51.846329]
  },
  "geometry": {
    "type": "Polygon",
    "coordinates": [[[5.79, 51.80], [5.95, 51.80], [5.95, 51.87], [5.79, 51.87], [5.79, 51.80]]]
  }
}
```

The polygon above is a coarse Nijmegen bounding box that contains the store point  
(51.846329, 5.868306); before release it should be replaced with the actual service area (e.g. the  
Nijmegen municipal boundary), extracted the same way the Netherlands guide-area geometry was  
(see the datahub.io note in `BundledGuideAreas.kt`).

### 3.2 `LocalShopModels.kt`

```kotlin
@Serializable
data class LocalShopProperties(
    val id: String,
    val name: String,
    val address: String,
    val description: String,
    val openingHours: String,
    val image: String,
    val point: List<Double>, // GeoJSON order: [longitude, latitude]
)

data class LocalShop(
    val id: String,
    val name: String,
    val address: String,
    val description: String,
    val openingHours: String,
    val imageKey: String,
    val longitude: Double,
    val latitude: Double,
)
```

### 3.3 `BundledLocalShops.kt` + `LocalShopLocator.kt`

Mirror the guide-area pair (`BundledGuideAreas.kt` / `GuideAreaLocator.kt`):

- `BundledLocalShops` reads `files/local_shops.geojson` from compose resources once, caches the  
  parsed features in memory, and returns an empty list when the resource cannot be read (e.g.  
  Android local unit tests).
- `LocalShopLocator.shopFor(coordinates)`: point-in-polygon containment via turf's  
  `PolygonGeometry.contains` (boundary counts as inside, holes honoured) — exactly  
  `GuideAreaLocator`'s semantics — and when several polygons contain the point, the one with the  
  **smallest bounding-box area wins** ("most specific"); ties go to the first feature in the file.  
  Returns null when nothing contains the point. The pure, synchronous overload taking the parsed  
  features (or raw GeoJSON text) as parameters is `internal` for tests, like `GuideAreaLocator`.

### 3.4 Image mapping

A single map in the localshop package, e.g. `LocalShopImages`, from `image` key to a  
`painterResource(Res.drawable.<name>)` for the bundled PNGs in `composeResources/drawable`. An  
unknown or missing key falls back to a `STOREFRONT` Material Symbol placeholder  
(`ui/icons/`, app-wide rendering scope).

### 3.5 `LocalShopRepository.kt`

Business boundary around the locator and the location sources, mirroring `WardrobeRepository`'s  
"dispatch mutations/fetches off the UI thread" rule:

```kotlin
suspend fun currentShop(): LocalShop?
```

Resolution chain for the coordinates to match:

1. If the in-memory cached fix is **younger than 15 minutes**, reuse it.
2. Otherwise call `currentCoordinates()` (Compass; may trigger the system permission prompt —  
   allowed from the wardrobe; denial/failure/timeout returns null and is NOT an error). Cache a  
   non-null result with its timestamp. The cache is in-memory only, never persisted.
3. If no device fix is available, use the **selected weather location's** coordinates from  
   `SelectedLocationStore.selectedPlace` (first non-null emission; the place's own coordinates,  
   which for "Current location" are the device fix anyway).
4. If neither exists (also always the case on JVM, where `currentCoordinates()` = null), return  
   null → no banner.

The resolved coordinates go through `LocalShopLocator.shopFor`. The whole suspend function is safe  
to call from a `LaunchedEffect`; results are cached per coordinates so repeat wardrobe entries  
within the freshness window are pure.

## 4. UI layer (`shared/src/ui/wardrobe/localshop/`)

### 4.1 `LocalShopBanner.kt`

The banner composable, visually a wide sibling of `SponsoredClothingCard`:

- A `Card` with the store image (bundled PNG via the image map, placeholder icon otherwise),  
  aspect ratio suited to a two-column-wide banner (e.g. 2:1), and a **"Store" badge** at top-start  
  in the theme secondary container colour — the same badge treatment as the "Sponsored" tag.
- **No store name and no other text on the card.** The whole card is clickable → opens the detail  
  overlay.
- Icons use the app-wide `MaterialSymbolsRenderingScope` from `App.kt`; this file MUST NOT create  
  its own rendering scope.

### 4.2 Wiring into the wardrobe grid

`WardrobeGrid`'s `LazyVerticalGrid(columns = GridCells.Adaptive(160.dp))` gets the banner as its  
**first item with `span { maxLineSpan }`** so it occupies a full row — two cards wide on phones.  
The banner entry is prepended in `WardrobeScreen` (which owns wardrobe state per AGENTS.md)  
**before** `mergeSponsoredIntoGrid` runs, so sponsored placement is untouched. The banner ignores the  
selected type filter entirely.

State rules (AGENTS.md clothing-detail conventions):

- The current `LocalShop?` and the detail-overlay visibility are `remember`ed state owned by  
  `WardrobeScreen`, so the overlay **survives tab switches**.
- The shop is resolved via `LaunchedEffect(Unit)` calling `LocalShopRepository.currentShop()`; while  
  unresolved or null, no banner item is emitted (the grid renders exactly as today — no spinner, no  
  placeholder).
- The detail overlay's **opening animation plays only when opening and the closing animation only  
  when closing** (`AnimatedVisibility` with enter/exit transitions, as with the clothing detail  
  screen).

### 4.3 `LocalShopDetailOverlay.kt`

Mirrors `AffiliateDetailOverlay` (`ui/wardrobe/affiliate/`): full-screen overlay over the wardrobe  
showing, in order — store image, name (`titleLarge`, semibold), address row with a `LOCATION_ON`  
  symbol, description (`bodyMedium`), opening hours row with a `SCHEDULE` symbol, and a primary  
  **"Navigate to store"** button. The button builds the URI and opens it via `PlatformBrowser`:

```
geo:<latitude>,<longitude>?q=<URL-encoded store name>
```

E.g. for the example shop: `geo:51.846329,5.868306?q=Het%20Duurzame%20Warenhuis`. This opens the  
  user's default maps app on Android and iOS. Typography from `MaterialTheme.typography` only; no  
  opaque custom colours beyond the existing overlay/card patterns.

## 5. Tests (`shared/test/data/localshop/`)

Data-layer tests only, with fakes — no platform Room drivers, no Compose, consistent with the  
wardrobe/guide test conventions:

- `LocalShopLocatorTest.kt`: synthetic GeoJSON — point inside → shop returned; point outside all  
  polygons → null; boundary counts as inside; holes honoured; overlapping polygons → smallest  
  bounding box wins; exact tie → first feature in the file; features whose geometry is not a  
  polygon are ignored.
- `LocalShopRepositoryTest.kt`: fake `deviceCoordinates` lambda + fake selected-place flow. Cases:  
  fresh cached fix reused (device lambda not called again); stale fix (> 15 min) → new fix  
  requested; device fix null (permission denied / JVM) → falls back to the selected location's  
  coordinates; both null → null (no banner); shop found / not found end-to-end through the  
  locator with a small fixture GeoJSON.
- `LocalShopParsingTest.kt`: bundled-schema fixture text → `LocalShop` models, asserting property  
  mapping including the `[longitude, latitude]` → `longitude`/`latitude` order of `point`.

## 6. Implementation order

1. `local_shops.geojson` (example feature above) + `BundledLocalShops.kt` + `LocalShopModels.kt` +  
   parsing test
2. `LocalShopLocator.kt` + locator tests
3. `LocalShopRepository.kt` + repository tests
4. `LocalShopImages` map + the example PNG in `composeResources/drawable`
5. `LocalShopBanner.kt` + `LocalShopDetailOverlay.kt`, wired into `WardrobeScreen`/`WardrobeGrid`

Each step leaves the app in a working state; steps 1–3 have no UI footprint.

## 7. Out of scope (explicitly)

- Showing distance from the user to the store
- More than one banner at a time, or a scrollable row of nearby shops
- Any interaction between the banner and the wardrobe type filter
- Replacing or suppressing the sponsored (affiliate) grid cards
- A remote shop feed; shops are bundled app data
- Persisting the location fix across process restarts
- UI tests (banner placement, overlay behaviour); animation timing is a visual concern
- An in-app map; navigation always leaves the app via the `geo:` URI
- Internationalisation of shop content (GeoJSON text is data, authored in English/Dutch as-is)
- Caching the resolved shop across location changes beyond the 15-minute fix freshness window
