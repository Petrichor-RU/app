# Suggestions Tab UI & Interaction Improvement Plan

Date: 7 December 2026  
Branch target: `PET-45-Implement-a-default-dataset`  
Status: **Design agreed — ready for implementation**

---

## 1. Background & Root Cause Diagnosis

The Suggestions tab (`shared/src/ui/recommendation/`) currently suffers from four interconnected usability and visual issues:

1. **Horizontal swiping between outfits only responds in a tiny invisible strip**:
   In `CandidateGroupRow.kt`, every clothing zone wraps its card in a full-width `HorizontalPager` (`Modifier.fillMaxWidth().height(150.dp).nestedScroll(consumeHorizontalScroll)`) — even when the zone contains only a single piece. `consumeHorizontalScroll` (defined in `RecommendationCalendar.kt`) consumes all remaining horizontal scroll and fling velocity, so dragging left or right anywhere across a 150 dp row band never reaches the outer outfit `HorizontalPager` in `CandidatePager.kt`. Only thin gaps (labels, spacers, or `SelfieCard`) respond to outfit swipes.
2. **Same-axis swipe conflict between outfits and clothing layers**:
   When a zone has multiple pieces (for example, `Upper body` with a base, mid, and outer layer, or multiple `Accessories`), both the outer outfit carousel and the inner zone row compete on the horizontal swipe axis.
   *(Note: `App.kt` already sets `userScrollEnabled = false` on the root bottom-tab `HorizontalPager`, so horizontal swipes inside the Suggestions tab belong cleanly to outfit switching once the inner pager is removed.)*
3. **The top-3 outfit options are hard to discover**:
   `CandidatePager.kt` currently renders full-width unframed pages and places three tiny non-interactive 6–8 dp dots at the very bottom of the entire outfit column — typically below the fold on mobile screens. There is no visual framing, peeking edge, or visible indicator near the top of the viewport.
4. **Vertical jump when switching between logged-photo outfits and non-photo outfits**:
   `CandidatePager.kt` uses `HorizontalPager` with its default `verticalAlignment = Alignment.CenterVertically` and `beyondViewportPageCount = 0`. When one candidate includes a `loggedEntry` banner and a 4:3 `SelfieCard` while the next has neither, the shorter page is vertically centred against the taller one mid-swipe and then snaps to its own height once the taller page leaves the viewport.

---

## 2. Agreed Design Decisions

All design choices below are final and should be implemented as specified:

1. **Top-3 outfit discoverability & peeking framed cards**:
   - Place a clickable **top selector bar** (`Option 1`, `Option 2`, `Option 3`) directly below `LocationNote` and above the outfit carousel whenever `candidates.size > 1` (hidden when `candidates.size <= 1`).
   - Show a subtle journal icon on any selector pill whose candidate comes from a logged journal entry (`candidate.loggedEntry != null`).
   - Remove the tiny dots at the bottom of `CandidatePager`.
   - Wrap each outfit candidate in a translucent `Card` matching `RecommendationCalendar` (`MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)`), arranged in an edge-to-edge `HorizontalPager` with peeking adjacent cards (`contentPadding` + `pageSpacing`).
   - Cap the Suggestions content/carousel width on wide/desktop windows so cards and selfie photos do not stretch awkwardly across wide monitors.
   - Keep the existing `RecommendationCalendar` behaviour unchanged (opens scrolled below the calendar at `initialFirstVisibleItemIndex = 1`, with pull-down revealing the calendar top bar).

2. **Full-card horizontal swiping & single-card zone switcher with tappable side previews**:
   - Remove the inner `HorizontalPager`, `GroupPagerControls`, and `consumeHorizontalScroll` from `CandidateGroupRow.kt` completely. Horizontal dragging anywhere across an outfit card must smoothly swipe between Options 1, 2, and 3.
   - Keep a **single centred `ClothingCard` (`140 dp`)** per zone so cards remain compact vertically.
   - For multi-piece zones (`pieces.size > 1`):
     - Display a position counter next to the zone label (e.g. `Upper body · 1 / 3`).
     - Render **tappable dimmed mini-previews** of the adjacent piece(s) on the left and right flanks beside the centre card, overlaid with a chevron badge (`<` / `>`) and an optional clipped 1-line piece name beneath the preview so the user can see what is waiting on either side.
     - Keep side previews **non-wrapping** (left preview only when `currentIndex > 0`; right preview only when `currentIndex < pieces.lastIndex`) so 2-piece zones do not mirror the same garment on both sides, while keeping balanced flank widths so the centre card stays dead-centre.
     - Keep **tapping the centre `ClothingCard`** advancing to the next piece (`(currentIndex + 1) % pieces.size`, wrapping back to index `0` from the last piece so tapping the centre card is always responsive). Tapping the card's top-right laundry badge must continue opening `PieceLaundryDialog`.
   - For single-piece zones (`pieces.size == 1`), show only the zone label and the centred `ClothingCard` with no flanks or counter.

3. **Level sliding with zero vertical jump & balanced selfie sizing**:
   - Top-align all pages (`verticalAlignment = Alignment.Top`) and compose all candidates (`beyondViewportPageCount = (candidates.size - 1).coerceAtLeast(0)`).
   - Enforce a **uniform card height** across the current candidate set so all 3 framed outfit cards share the exact same top and bottom edges both mid-swipe and on settle (resetting whenever `candidates` or container width changes).
   - Size logged selfies responsively by outfit type:
     - **Selfie + clothing pieces** (`selfiePath != null && groups.isNotEmpty()`): compact landscape banner (`180–200 dp` tall, `ContentScale.Crop`) so selfie cards stay close in height to non-selfie cards and minimise empty space on sibling cards.
     - **Selfie-only logged outfit** (`selfiePath != null && groups.isEmpty()`): fuller `4:3` photo (height-capped on desktop) so the photo fills the card cleanly instead of looking squashed.

---

## 3. Project Constraints & Conventions

Review `AGENTS.md` before coding. Key rules that apply directly to this task:

- **Single `MaterialSymbolsRenderingScope`**: Defined only in `shared/src/App.kt`. Never create another `MaterialSymbolsRenderingScope` in production composables. In JVM Compose UI tests (`runDesktopComposeUiTest`), wrap test content in `MaterialSymbolsRenderingScope`.
- **British English**: Use British English in comments, KDoc, and documentation.
- **No unrequested commits**: Do not run `git commit` unless explicitly instructed.
- **Focused changes & modular composables**: Consider giving each cohesive composable its own file (e.g. `OutfitOptionSelector.kt` and `SidePiecePreview.kt`) and keep changes strictly scoped to the Suggestions UI and its tests.
- **Reuse existing components**: Reuse `ClothingCard`, `rememberDefaultClothingPainter`, `rememberStoredImagePainter`, `PhotoPlaceholderIcon`, `ScreenHorizontalMargin`, `ListMaxWidth`, and `centredWithMaxWidth` rather than duplicating logic.
- **Tests**: Never write tests that merely assert static text. Assert meaningful user-visible semantics, interactions, geometry, and callbacks.
- **Static analysis (`detekt.yml`)**: Keep composable functions concise and avoid triggering `LongMethod`, `CyclomaticComplexMethod`, or `MagicNumber` rules; keep KDoc comments consistent with code.

---

## 4. Detailed Implementation Specification

### 4.1 Layout Geometry Budget (360 dp Phone vs Wide Desktop)

Keep these exact width numbers in mind so nothing clips or crowds on narrow mobile screens:

- **360 dp phone viewport**:
  - Outfit `HorizontalPager` runs edge-to-edge with `contentPadding = PaddingValues(horizontal = 24.dp)` and `pageSpacing = 12.dp` (when `candidates.size > 1`).
  - Adjacent card peek on each edge: `24.dp - 12.dp = 12.dp`.
  - Active outfit `Card` outer width: `360 - 48 = 312 dp`.
  - With `14.dp` horizontal card padding, inner content width is `284 dp`.
  - Inside `CandidateGroupRow`: centre `ClothingCard` is `140.dp` wide, leaving `144 dp` (`72 dp` per flank).
  - With a `58.dp` side preview thumbnail and `8.dp` spacing from the centre card (`66 dp` per flank), every flank retains `6 dp` of breathing room and exceeds the `48 dp` minimum touch target.
- **Single-candidate case (`candidates.size == 1`)**:
  - Use `contentPadding = PaddingValues(horizontal = ScreenHorizontalMargin)` (`16.dp`) so the sole outfit card aligns cleanly with `RecommendationCalendar`.
- **Wide / desktop windows**:
  - Cap `RecommendationCalendar`, `LocationNote`, and `OutfitOptionSelector` using `centredWithMaxWidth(SUGGESTION_MAX_WIDTH)` (e.g. `560.dp`, or `ListMaxWidth = 720.dp` for the calendar/header and `560.dp` for the outfit carousel — using a single shared constant such as `SUGGESTION_MAX_WIDTH = 560.dp` keeps the calendar, selector pills, and peeking cards neatly aligned on desktop).

---

### 4.2 `shared/src/ui/recommendation/RecommendationScreen.kt`

- Keep `RecommendationScreen`, `CalendarHeaderPullController`, `rememberCalendarHeaderPull`, and `LazyColumn(initialFirstVisibleItemIndex = 1)` behaviour intact.
- Keep `testTag("recommendation_list")`, `testTag("calendar_pager")`, and `testTag("calendar_top_bar")` unchanged.
- **Horizontal margin adjustment**:
  - Remove `.padding(horizontal = ScreenHorizontalMargin)` from the `LazyColumn` modifier so item 1's peeking `HorizontalPager` is not clipped 16 dp away from the screen edges.
  - Apply `Modifier.centredWithMaxWidth(SUGGESTION_MAX_WIDTH).padding(horizontal = ScreenHorizontalMargin)` to `RecommendationCalendar` (item 0) and to `LocationNote` inside item 1.
  - Pass `selectedDate = selectedDate` into `CandidatePager` so `CandidatePager` can reset back to Option 1 cleanly when the user selects a different day on the calendar.

---

### 4.3 `shared/src/ui/recommendation/OutfitOptionSelector.kt` (New File)

Create a focused, reusable composable for the top outfit switcher bar:

```kotlin
@Composable
internal fun OutfitOptionSelector(
    candidates: List<OutfitCandidate>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
)
```

Behaviour and styling:
- Only called when `candidates.size > 1` (or returns early if `candidates.size <= 1`).
- Renders a centred `Row` (bounded by `centredWithMaxWidth(SUGGESTION_MAX_WIDTH)` + `padding(horizontal = ScreenHorizontalMargin)` with `Arrangement.spacedBy(8.dp)`).
- Each pill represents one candidate (`index` in `candidates.indices`):
  - Label: `"Option ${index + 1}"` (`MaterialTheme.typography.labelLarge`, `maxLines = 1`, `softWrap = false`).
  - If `candidates[index].loggedEntry != null`, show a small leading `MaterialSymbol(iconName = MaterialSymbols.BOOK, contentDescription = null, modifier = Modifier.size(14.dp))` tinted to match the pill's text colour.
  - Colours animate smoothly (`animateColorAsState`):
    - Selected: container `MaterialTheme.colorScheme.primary`, content `MaterialTheme.colorScheme.onPrimary` (or `primaryContainer` / `onPrimaryContainer` with subtle border for high legibility over the translucent park scrim).
    - Unselected: container `MaterialTheme.colorScheme.surface.copy(alpha = 0.80f)`, content `MaterialTheme.colorScheme.onSurfaceVariant`, with a subtle hairline border (`outlineVariant.copy(alpha = 0.5f)`).
  - Equal width pills (`Modifier.weight(1f)`) with comfortable touch height (`heightIn(min = 36.dp)` or `40.dp`), pill/rounded shape (`CircleShape` or `RoundedCornerShape(12.dp)`).
  - Semantics:
    - `Modifier.semantics { selected = isSelected }`
    - `Modifier.clickable(role = Role.Tab, onClick = { onSelect(index) })`
    - `Modifier.testTag("outfit_option_$index")` (optional helper tag alongside semantics; keep semantics sufficient for accessibility and tests).

---

### 4.4 `shared/src/ui/recommendation/CandidatePager.kt`

Refactor `CandidatePager` and `CandidatePage` around the peeking framed carousel and uniform height tracking:

1. **Signature**:
   - Add `selectedDate: LocalDate` (or pass it so date switches reset the pager to page `0`).
2. **Empty state**:
   - Preserve exact existing messages when `candidates.isEmpty()`:
     - `!hasForecast` → `"No forecast available — check the Weather tab"`
     - `hasForecast` → `"No suggestions yet — add pieces in the Wardrobe tab or log an outfit."`
   - Pad the `BoxMessage` with `centredWithMaxWidth(SUGGESTION_MAX_WIDTH).padding(horizontal = ScreenHorizontalMargin)`.
3. **Pager state & lifecycle**:
   - `val pagerState = rememberPagerState(initialPage = 0, pageCount = { candidates.size })`
   - `LaunchedEffect(selectedDate) { pagerState.scrollToPage(0) }` so switching calendar dates always starts on Option 1.
   - `LaunchedEffect(candidates.size) { if (pagerState.currentPage >= candidates.size) pagerState.scrollToPage(0) }` to guard against candidate count shrinking after a laundry mark.
   - Wire `OutfitOptionSelector` directly above the `HorizontalPager` (with `Spacer(Modifier.height(10.dp))` between selector and pager). Clicking pill `index` launches `coroutineScope.launch { pagerState.animateScrollToPage(index) }`.
   - Remove the old bottom dot indicator block completely.
4. **Uniform card height (preventing Compose `HorizontalPager` height jumps)**:
   - **Important Compose subtlety**: In Compose Foundation `HorizontalPager`, `PagerMeasure` computes the pager's cross-axis size from `visiblePagesInfo` only — it does **not** include `beyondViewportPageCount` pages in its automatic cross-axis max height. Simply passing `beyondViewportPageCount` alone will still let the pager shrink and jump when a taller page scrolls off-screen.
   - **Solution**:
     - Wrap the pager area in `BoxWithConstraints(modifier = Modifier.centredWithMaxWidth(SUGGESTION_MAX_WIDTH))`.
     - Track natural inner heights per page keyed on `(candidates, maxWidth)`:
       ```kotlin
       val pageHeightsPx = remember(candidates, maxWidth) { mutableStateMapOf<Int, Int>() }
       val density = LocalDensity.current
       val uniformMinHeight = with(density) { (pageHeightsPx.values.maxOrNull() ?: 0).toDp() }
       ```
     - Configure `HorizontalPager`:
       ```kotlin
       HorizontalPager(
           state = pagerState,
           contentPadding =
               PaddingValues(
                   horizontal = if (candidates.size > 1) PEEK_CONTENT_PADDING else ScreenHorizontalMargin,
               ),
           pageSpacing = 12.dp,
           verticalAlignment = Alignment.Top,
           beyondViewportPageCount = (candidates.size - 1).coerceAtLeast(0),
           modifier =
               Modifier
                   .fillMaxWidth()
                   .nestedScroll(consumeHorizontalScroll)
                   .testTag("candidate_pager"),
       ) { page ->
           CandidateCard(
               candidate = candidates[page],
               typeById = typeById,
               minHeight = uniformMinHeight,
               onContentHeightMeasured = { heightPx ->
                   if (pageHeightsPx[page] != heightPx) {
                       pageHeightsPx[page] = heightPx
                   }
               },
               onMarkPieceLaundry = onMarkPieceLaundry,
               modifier = Modifier.testTag("candidate_card_$page"),
           )
       }
       ```
     - Inside `CandidateCard`:
       - Outer `Card` gets `Modifier.fillMaxWidth().heightIn(min = minHeight)` and `colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))`.
       - Inner `Column` (wrapping padding + card contents) gets `Modifier.fillMaxWidth().onSizeChanged { onContentHeightMeasured(it.height) }.padding(horizontal = 14.dp, vertical = 14.dp)` — **measure the inner `Column`, not the outer `Card`**, so `heightIn(min = ...)` never creates a feedback loop or prevents shrinking when `candidates` changes.
       - Because `beyondViewportPageCount = candidates.size - 1` (at most 2 extra pages), all candidates compose and report their natural height immediately, so every card renders at the exact tallest height with top alignment from the first settled frame onward.
5. **Journal header & Selfie sizing inside `CandidateCard`**:
   - If `candidate.loggedEntry != null`: show a compact journal header `Row` with `MaterialSymbols.BOOK` (`14.dp`, tinted `primary` or `onSurfaceVariant`) and `"From your journal — ${logged.entry.wornOnDate.longLabel()}"` (`labelMedium`, `onSurfaceVariant`).
   - Compute `val groups = RecommendationEngine.groupsFor(candidate.pieces, typeById)`.
   - If `candidate.selfiePath != null`:
     - When `groups.isNotEmpty()` (selfie + pieces): render `SelfieBanner(photoPath = candidate.selfiePath, isSelfieOnly = false)` at a compact fixed height of `190.dp` (`Modifier.fillMaxWidth().height(190.dp)`), rounded with `MaterialTheme.shapes.medium`, `ContentScale.Crop`.
     - When `groups.isEmpty()` (selfie-only logged outfit): render `SelfieBanner(photoPath = candidate.selfiePath, isSelfieOnly = true)` with `Modifier.fillMaxWidth().aspectRatio(4f / 3f).heightIn(max = 360.dp)`, rounded with `MaterialTheme.shapes.medium`, `ContentScale.Crop`.
   - If `groups.isEmpty() && candidate.selfiePath == null`: preserve `"No matching pieces in your wardrobe yet."`.
   - Render each `OutfitGroup` with `CandidateGroupRow`.
   - Keep `PieceLaundryDialog` unchanged.

---

### 4.5 `shared/src/ui/recommendation/CandidateGroupRow.kt`

Replace the nested `HorizontalPager` and `GroupPagerControls` with a drag-free, tap-driven zone switcher:

1. **State**:
   - `val pieces = group.pieces`
   - `var currentIndex by remember(group.zone, pieces) { mutableIntStateOf(0) }`
   - `val safeIndex = currentIndex.coerceIn(0, (pieces.size - 1).coerceAtLeast(0))`
   - `val activePiece = pieces.getOrNull(safeIndex) ?: return`
   - Helper lambdas:
     - `goPrevious`: `if (safeIndex > 0) currentIndex = safeIndex - 1`
     - `goNext`: `if (safeIndex < pieces.lastIndex) currentIndex = safeIndex + 1`
     - `advanceFromCentre`: `if (pieces.size > 1) currentIndex = (safeIndex + 1) % pieces.size`
2. **Zone header**:
   - Display `group.label` (`MaterialTheme.typography.labelMedium`, `onSurfaceVariant`).
   - When `pieces.size > 1`, show the counter right beside it (e.g. `"${group.label} · ${safeIndex + 1} / ${pieces.size}"` or a `Row` with the label and a compact `"${safeIndex + 1} / ${pieces.size}"` badge).
3. **Single-piece layout (`pieces.size == 1`)**:
   - Render `ClothingCard` centred at `Modifier.width(GROUP_CARD_WIDTH)` (`140.dp`), `onClick = {}`, `onLaundryClick = if (activePiece.isDefaultPiece) null else { { onMarkLaundry(activePiece) } }`.
   - No `HorizontalPager`, no side flanks, no arrows, no dots.
4. **Multi-piece layout (`pieces.size > 1`)**:
   - Render a full-width 3-slot `Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically)`:
     - **Left flank** (`Box(modifier = Modifier.weight(1f).padding(end = 8.dp), contentAlignment = Alignment.CenterEnd)`):
       - When `safeIndex > 0`, render `SidePiecePreview(piece = pieces[safeIndex - 1], direction = StepDirection.PREVIOUS, groupLabel = group.label, onClick = goPrevious)`.
       - When `safeIndex == 0`, render nothing (preserving the balanced `weight(1f)` space so the centre card never shifts horizontally).
     - **Centre slot**:
       - `AnimatedContent(targetState = safeIndex, transitionSpec = ..., label = "group_piece_transition")`:
         - Direction-aware subtle horizontal slide + fade:
           - Moving forward (`targetState > initialState`, or wrapping `last -> 0` when `pieces.size > 1`): slide in slightly from the right + fade in, slide out slightly to the left + fade out.
           - Moving backward (`targetState < initialState` when not wrapping `last -> 0`): reverse direction.
           - Note: handle the wrap case cleanly (e.g. track a `lastDirection` integer `+1` / `-1` alongside `currentIndex` so tapping the centre card on the last piece animates forward `last -> 0` instead of sliding backwards!).
         - Inside `AnimatedContent`: render `ClothingCard` at `Modifier.width(GROUP_CARD_WIDTH)` (`140.dp`), `onClick = advanceFromCentre`, `onLaundryClick = if (piece.isDefaultPiece) null else { { onMarkLaundry(piece) } }`.
     - **Right flank** (`Box(modifier = Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.CenterStart)`):
       - When `safeIndex < pieces.lastIndex`, render `SidePiecePreview(piece = pieces[safeIndex + 1], direction = StepDirection.NEXT, groupLabel = group.label, onClick = goNext)`.
       - When `safeIndex == pieces.lastIndex`, render nothing.
   - **Critical gesture requirement**: Do **not** attach any horizontal drag modifier, `HorizontalPager`, or `consumeHorizontalScroll` anywhere inside `CandidateGroupRow` or `SidePiecePreview`. All touch interactions inside a zone are pure clicks (`Modifier.clickable`), allowing horizontal drag gestures starting anywhere on the card to pass directly to the outer outfit `HorizontalPager`.

---

### 4.6 `shared/src/ui/recommendation/SidePiecePreview.kt` (New File)

Create a small, dedicated composable for the tappable dimmed side previews:

```kotlin
internal enum class StepDirection { PREVIOUS, NEXT }

@Composable
internal fun SidePiecePreview(
    piece: ClothingPiece,
    direction: StepDirection,
    groupLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
)
```

Visual and accessibility specification:
- Outer clickable container: `Column` centred horizontally (`Modifier.width(58.dp).clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClickLabel = actionLabel, onClick = onClick)`), where `actionLabel` / `contentDescription` is `"Previous $groupLabel${piece.name?.let { ": $it" }.orEmpty()}"` or `"Next $groupLabel${piece.name?.let { ": $it" }.orEmpty()}"`.
- Thumbnail box (`Modifier.size(58.dp).clip(MaterialTheme.shapes.small)`):
  - Renders the garment artwork dimmed (`alpha(0.55f)`):
    - Default piece (`rememberDefaultClothingPainter(piece.imagePath) != null`): `Image` with `ContentScale.Fit` on `surfaceContainerLow` background (`padding(6.dp)`).
    - Real piece (`rememberStoredImagePainter(piece.imagePath, ImageSize.THUMBNAIL)`): `Image` with `ContentScale.Crop`.
    - Fallback (`null` painter): `PhotoPlaceholderIcon` centred on `surfaceContainerLow`.
  - Subtle scrim overlay (`MaterialTheme.colorScheme.surface.copy(alpha = 0.28f)`) so the chevron stays legible over both light and dark garment photos.
  - Centred circular chevron badge (`size(28.dp)`, `CircleShape`, `surface.copy(alpha = 0.90f)`) containing `MaterialSymbol(iconName = if (direction == PREVIOUS) MaterialSymbols.CHEVRON_LEFT else MaterialSymbols.CHEVRON_RIGHT, contentDescription = null, modifier = Modifier.size(18.dp))`.
- Optional 1-line piece name directly beneath the thumbnail (when `!piece.name.isNullOrBlank()`):
  - `Spacer(Modifier.height(4.dp))`
  - `Text(text = piece.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)`
- Minimum touch target: `58.dp` wide × `58–76.dp` tall comfortably exceeds the 48 dp Material touch target without crowding a 360 dp phone screen.
- Attach semantics `contentDescription` on the clickable container (e.g. `"Previous $groupLabel"` / `"Next $groupLabel"` or with the piece name) so both screen readers and Compose UI tests can locate and click the side previews reliably.

---

### 4.7 Files Explicitly Out of Scope

Do **not** modify these files unless a minor visibility/helper adjustment proves strictly necessary:
- `shared/src/data/recommendation/*` (ranking engine, candidate generation, models)
- `shared/src/ui/recommendation/RecommendationController.kt`
- `shared/src/ui/recommendation/RecommendationCalendar.kt` (keep `consumeHorizontalScroll` available for both `RecommendationCalendar` and the outer `CandidatePager`)
- `shared/src/ui/wardrobe/ClothingCard.kt`
- `shared/src/App.kt`

---

## 5. Verification & Testing Plan

### 5.1 Existing Tests That Must Stay Green
- `shared/test@jvm/ui/recommendation/RecommendationContentTest.kt`
- `shared/test@jvm/ui/recommendation/RecommendationCalendarTest.kt`
- `shared/test@jvm/ui/recommendation/CalendarHeaderPullControllerTest.kt`
- `shared/test/ui/recommendation/RecommendationControllerTest.kt`

### 5.2 New Behavioural Tests in `RecommendationContentTest.kt`

Follow the project rule: **never test static text alone** — verify actual interactions, state transitions, gesture routing, and geometry:

1. **Top option selector visibility & navigation**:
   - With 3 candidates, the 3 option selector tabs are rendered, Option 1 is marked `selected`, and clicking Option 2 updates selection and reveals Option 2's pieces.
   - With only 1 candidate, no option selector tabs are rendered.
2. **Horizontal swipe over a `ClothingCard` switches outfits (no inner swipe trap)**:
   - Render 2 candidates (Candidate 0 has `"Tee"` and `"Jeans"`, Candidate 1 has `"Hoodie"`).
   - Perform `swipeLeft()` directly on the `"Tee"` card node (both for a single-piece zone AND for a multi-piece zone).
   - Assert Candidate 1's `"Hoodie"` is displayed and Option 2 becomes selected.
3. **Multi-piece zone switcher (non-wrapping side previews + centre tap advance)**:
   - Render a candidate whose `Upper body` group has 3 pieces (`"Tee"`, `"Hoodie"`, `"Jacket"`).
   - At index 0: `"Tee"` is displayed, no `"Previous Upper body"` preview exists, `"Next Upper body"` preview exists and clicking it advances to `"Hoodie"`.
   - At index 1: both `"Previous Upper body"` and `"Next Upper body"` previews exist; clicking `"Previous Upper body"` returns to `"Tee"`, clicking `"Next Upper body"` advances to `"Hoodie"`, then `"Jacket"`.
   - At index 2 (`"Jacket"`): no `"Next Upper body"` preview exists (non-wrapping).
   - Clicking the centre `"Jacket"` `ClothingCard` advances/wraps back to `"Tee"`.
   - For a single-piece zone (`"Jeans"`), neither previous nor next side preview exists.
4. **Level sliding between selfie and non-selfie candidates**:
   - Render Candidate 0 with a `loggedEntry` and `selfiePath` + pieces, and Candidate 1 with pieces only (`loggedEntry = null`, `selfiePath = null`).
   - Record the root top Y and height of `candidate_card_0`, switch to Option 2, and assert `candidate_card_1` has the same top Y coordinate and matching card height (within 1 px tolerance).
5. **Laundry action remains intact alongside centre-tap advancing**:
   - On a multi-piece group containing real pieces, clicking the laundry badge opens the laundry dialog and invokes `onMarkPieceLaundry` without breaking piece display; default pieces still expose no laundry action.
6. **Date selection resets to Option 1**:
   - Switch to Option 2 on `today`, then recompose with a new `selectedDate` and new candidates; assert Option 1 is selected again.

### 5.3 Commands to Run

Run these commands from the repository root (`/home/ondermic/app`) after implementation:

```shell
./kotlin test -m shared
./kotlin build
```

If desktop rendering is available, also do a quick visual check on both a narrow phone-like window (~360 dp wide) and a wider desktop window (~900 dp wide) via:

```shell
./kotlin run -m desktopApp
```
