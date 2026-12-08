# Project guidance

- Keep the app structure simple and consistent with the existing Compose architecture.
- The project should only have one `MaterialSymbolsRenderingScope`, and it must be defined in `App.kt`.
- Do not create additional `MaterialSymbolsRenderingScope` instances in other files or composables.
- Prefer updating the existing app-level scope in `App.kt` instead of introducing duplicate scopes elsewhere.
- Keep changes focused and avoid unrelated refactors.
- Use British English
- Commit messages have a header, a line break, and a body. The header should be a single line of at most 56 characters. The body can have multiple lines, each of at most 72 characters.
- Do not commit anything unless specifically instructed to do so
- Never test on static text. For example, if a header says "This is a header", do not make a test that tests if the header says "This is a header".
- No commas in test names
- Tests should make sense within the context of the project.
- Reuse code when possible. If a certain routine is used in multiple places, consider extracting it into a reusable function or composable.
- Consider giving each composable its own file. This is not always the solution, but it can make the code easier to understand and maintain.

When reviewing, consider the following:
- Is the code human-readable? Would a human be able to extend of modify the code?
- Is the code well-structured, according to existing conventions?
- Is the code easy to understand?
- Does the code achieve what it's supposed to achieve in a concise and effective way?
- Everything else you'd think of in a review
- Are the included (KDoc) comments consistent with the code?
For the clothing detail screen:
- State should be remember. If I open a detail view, switch tabs, and go back, the detail view should still be open
- The opening animation should only play when opening the tab
- The closing animation should only play when closing the tab

For the wardrobe feature:
- `WardrobeScreen` owns the selected filter, add/edit dialog visibility, selected clothing ID, detail transition state, and snackbar presentation.
- `WardrobeScreen` renders the detail screen from the selected clothing ID and keeps a separate closing item while the exit animation finishes. Deleting an item starts deletion and closes the detail screen; the detail transition must be allowed to finish before clearing its selection.
- `WardrobeFilterBar` reports `null` for “All Types” and a clothing type row ID for a specific filter. Filtering is performed by `WardrobeScreen`, not by the filter bar.
- Clothing types are database-first, supertypes are not: `ClothingType` is a Room entity of the `clothing_types` table (the `clothing.typeId` foreign key stays) carrying warmth, offer-temperature bounds, wet suitability and recommended count as columns, and `WardrobeRepository.getClothingTypeCatalog()` exposes types joined with their supertype as `ClothingTypeWithSupertype` rows via a Room flow, so a type inserted into the database is directly available app-wide. `ClothingSupertype` is a Room entity of the `clothing_supertypes` table too, but it is a fixed built-in set of six (ids 1..6) seeded by `MIGRATION_2_3`/`BuiltInClothingTypes` — users cannot add supertypes, only types.
- `AddClothingDialog` is shared by add and edit flows. A clothing type is required for a new item, while edit mode starts with the existing values and may retain or replace its image.
- `WardrobeRepository` is the business boundary around `ClothingDao`: new items receive a timestamp, existing timestamps are preserved, built-in types are inserted on the first type-flow collection, and mutations are dispatched off the UI thread.
- Keep wardrobe data/repository tests in `shared/test/data/wardrobe`. Use fakes for `ClothingDao` so tests do not depend on platform Room drivers, image picker state, or permanent image storage. UI tests should assert user-visible semantics and callbacks; animation timing and platform image selection are integration concerns. Tests that need a real Room driver (e.g. the MIGRATION_2_3 test) live in `shared/test@jvm/data/database`.
- JVM Compose UI tests live in `shared/test@jvm/ui/wardrobe` and use `runDesktopComposeUiTest`. The JVM test target needs `$compose.uiTest` plus the Linux Skiko runtime; wrap wardrobe UI content in `MaterialSymbolsRenderingScope` for the test environment because the production scope remains app-wide in `App.kt`.

For the weather feature UI:
- `WeatherScreen` renders the main weather screen which shows the weather for the picked location.
- `WeatherContent` (private, inside `WeatherScreen.kt`) renders the weather information for the main weather screen.
- `LocationPicker` renders the location picker UI from which the user can search new locations or pick one of the saved locations to see the weather for.
- `LocationPickerController` handles actions for search box, adding or removing the saved locations and moving the saved locations.
- `LocationHeader` renders the area which shows the current location and which the user can press to choose a different location.
- `LocationListItem` handles the rendering for a location item which the user can select or which the user can save or delete.

