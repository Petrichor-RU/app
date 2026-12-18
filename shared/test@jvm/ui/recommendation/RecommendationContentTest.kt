package nl.petrichor.app.ui.recommendation

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import dev.catbit.material_symbols.MaterialSymbolsRenderingScope
import kotlinx.datetime.LocalDate
import nl.petrichor.app.data.outfit.OutfitEntry
import nl.petrichor.app.data.outfit.OutfitEntryWithPieces
import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.ForecastDay
import nl.petrichor.app.data.weather.Place
import nl.petrichor.app.data.weather.WeatherSnapshot
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RecommendationContentTest {
    private val today = LocalDate(2026, 6, 10)
    private val typeById =
        mapOf(
            10L to TestClothingTypes.entry("T-Shirts").copy(id = 10L),
            11L to TestClothingTypes.entry("Hoodies").copy(id = 11L),
            12L to TestClothingTypes.entry("Jeans").copy(id = 12L),
            13L to TestClothingTypes.entry("Jackets").copy(id = 13L),
            14L to TestClothingTypes.entry("Caps").copy(id = 14L),
            15L to TestClothingTypes.entry("Sneakers").copy(id = 15L),
        )

    @Test
    fun `opens scrolled below the calendar and shows the first candidate's groups`() =
        runDesktopComposeUiTest(width = 800, height = 600) {
            val candidates =
                listOf(
                    OutfitCandidate(
                        loggedEntry = null,
                        pieces =
                            listOf(
                                piece(1, "Tee", 10),
                                piece(2, "Jeans", 12),
                                piece(5, "Cap", 14),
                                piece(6, "Sneakers", 15),
                            ),
                        selfiePath = null,
                    ),
                    OutfitCandidate(null, listOf(piece(3, "Other tee", 10)), null),
                )
            setRecommendationContent(candidates = candidates)
            waitForIdle()

            // The calendar pager is scrolled out of view on open.
            onNodeWithTag("calendar_pager").assertIsNotDisplayed()
            // First candidate's dynamic groups are visible below the calendar.
            onNodeWithText("Headwear").assertIsDisplayed()
            onNode(hasText("Upper body") and hasAnyAncestor(hasTestTag("candidate_card_0"))).assertIsDisplayed()
            onNodeWithText("Tee").assertIsDisplayed()
            // The laundry badge sits on the card itself in the recommendation screen.
            onNodeWithContentDescription("Mark Tee in laundry").assertIsDisplayed()
        }

    @Test
    fun `only the real card in a mixed outfit exposes a laundry action`() =
        runDesktopComposeUiTest(width = 800, height = 600) {
            val virtualTee = piece(-1, "T-Shirt", -101).copy(imagePath = "default:t_shirt")
            val realJeans = piece(1, "My Jeans", 12L)
            val candidate = OutfitCandidate(null, listOf(virtualTee, realJeans), null)
            val laundryMarks = mutableListOf<Pair<Long, Int>>()
            setRecommendationContent(
                candidates = listOf(candidate),
                onMarkPieceLaundry = { id, days -> laundryMarks += id to days },
            )

            val virtualName = requireNotNull(virtualTee.name)
            onNodeWithText(virtualName).assertIsDisplayed()
            onNodeWithContentDescription(virtualName).assertIsDisplayed()
            onNodeWithText(requireNotNull(realJeans.name)).assertIsDisplayed()
            onAllNodesWithContentDescription("Mark $virtualName in laundry", useUnmergedTree = true).assertCountEquals(0)
            onNodeWithContentDescription("Mark ${realJeans.name} in laundry")
                .assertIsDisplayed()
                .assertHasClickAction()
                .performClick()
            onNodeWithText("For 1 day").performClick()
            runOnIdle { assertEquals(listOf(realJeans.id to 1), laundryMarks) }
        }

    @Test
    fun `empty candidate states distinguish missing forecast from missing suggestions without cards`() =
        runDesktopComposeUiTest(width = 800, height = 600) {
            var weather by mutableStateOf<WeatherSnapshot?>(null)
            setRecommendationContent {
                RecommendationUiState(
                    locationName = "Amsterdam",
                    weather = weather,
                    today = today,
                    candidates = emptyList(),
                    typeById = typeById,
                )
            }
            waitForIdle()

            onNodeWithTag("empty_candidates_no_forecast").assertIsDisplayed()
            onAllNodesWithTag("empty_candidates_no_suggestions").assertCountEquals(0)
            onAllNodesWithTag("candidate_card_0").assertCountEquals(0)

            weather =
                WeatherSnapshot(
                    place = Place("Amsterdam", Coordinates(52.37, 4.89)),
                    temperature = 16,
                    feelsLike = 16,
                    description = "Clear sky",
                    icon = "01d",
                    conditionId = 800,
                    humidity = 60,
                    windSpeedMs = 2.0,
                    forecast = listOf(ForecastDay(today.toString(), min = 12, max = 18, icon = "01d", conditionId = 800)),
                    hourly = emptyList(),
                )
            waitForIdle()

            onNodeWithTag("empty_candidates_no_suggestions").assertIsDisplayed()
            onAllNodesWithTag("empty_candidates_no_forecast").assertCountEquals(0)
            onAllNodesWithTag("candidate_card_0").assertCountEquals(0)
        }

    @Test
    fun `calendar top bar stays hidden at the top until a pull-down reveals it`() =
        runDesktopComposeUiTest(width = 800, height = 600) {
            // Tall candidate so the list opens scrolled below the calendar and can scroll up to it.
            val candidates =
                listOf(
                    OutfitCandidate(
                        null,
                        listOf(piece(1, "Tee", 10), piece(2, "Jeans", 12), piece(5, "Cap", 14), piece(6, "Sneakers", 15)),
                        null,
                    ),
                )
            setRecommendationContent(candidates = candidates)
            waitForIdle()

            // Small downward swipes scroll up until the calendar sits at the very top of the list;
            // each swipe stays below the reveal threshold, so the overshoot cannot reveal the top bar.
            var swipes = 0
            while (swipes < 20) {
                val pagerTop =
                    onAllNodesWithTag("calendar_pager")
                        .fetchSemanticsNodes()
                        .firstOrNull()
                        ?.positionInRoot
                        ?.y
                if (pagerTop != null && pagerTop >= 30f) break
                onNodeWithTag("recommendation_list").performTouchInput { swipe(center, center + Offset(0f, 30f)) }
                waitForIdle()
                swipes++
            }
            // One more small swipe settles the list at the very top.
            onNodeWithTag("recommendation_list").performTouchInput { swipe(center, center + Offset(0f, 30f)) }
            waitForIdle()
            onNodeWithTag("calendar_pager").assertIsDisplayed()
            onAllNodesWithTag("calendar_top_bar").assertCountEquals(0)

            // A deliberate pull-down at the very top reveals the top bar.
            repeat(4) {
                onNodeWithTag("recommendation_list").performTouchInput { swipe(center, center + Offset(0f, 30f)) }
                waitForIdle()
            }
            onNodeWithTag("calendar_top_bar").assertIsDisplayed()
        }

    @Test
    fun `top option selector switches between candidates and hides for a single candidate`() =
        runDesktopComposeUiTest(width = 360, height = 720) {
            val threeCandidates =
                listOf(
                    OutfitCandidate(null, listOf(piece(1, "Tee", 10)), null),
                    OutfitCandidate(null, listOf(piece(2, "Hoodie", 11)), null),
                    OutfitCandidate(null, listOf(piece(3, "Jacket", 13)), null),
                )
            var candidates by mutableStateOf(threeCandidates)
            setRecommendationContent {
                RecommendationUiState(
                    locationName = "Amsterdam",
                    weather = null,
                    today = today,
                    candidates = candidates,
                    typeById = typeById,
                )
            }
            waitForIdle()

            onNodeWithTag("outfit_option_0").assertIsDisplayed().assertIsSelected()
            onNodeWithTag("outfit_option_1").assertIsDisplayed().assertIsNotSelected()
            onNodeWithTag("outfit_option_2").assertIsDisplayed().assertIsNotSelected()

            onNodeWithTag("outfit_option_1").performClick()
            waitForIdle()

            onNodeWithTag("outfit_option_1").assertIsSelected()
            onNodeWithTag("outfit_option_0").assertIsNotSelected()
            onNodeWithText("Hoodie").assertIsDisplayed()

            candidates = listOf(threeCandidates.first())
            waitForIdle()

            onAllNodesWithTag("outfit_option_0").assertCountEquals(0)
            onAllNodesWithTag("outfit_option_1").assertCountEquals(0)
        }

    @Test
    fun `horizontal swipe over single-piece and multi-piece cards switches outfits`() =
        runDesktopComposeUiTest(width = 360, height = 720) {
            val candidates =
                listOf(
                    OutfitCandidate(
                        null,
                        listOf(piece(1, "Tee", 10), piece(2, "Sweatshirt", 11), piece(3, "Jeans", 12)),
                        null,
                    ),
                    OutfitCandidate(null, listOf(piece(4, "Parka", 13)), null),
                )
            setRecommendationContent(candidates = candidates)
            waitForIdle()

            // Swipe left directly on the multi-piece Upper body card ("Tee").
            onNodeWithText("Tee").performTouchInput { swipeLeft() }
            waitForIdle()

            onNodeWithTag("outfit_option_1").assertIsSelected()
            onNodeWithText("Parka").assertIsDisplayed()

            // Return to Option 1 and swipe left on the single-piece Lower body card ("Jeans").
            onNodeWithTag("outfit_option_0").performClick()
            waitForIdle()
            onNodeWithText("Jeans").performTouchInput { swipeLeft() }
            waitForIdle()

            onNodeWithTag("outfit_option_1").assertIsSelected()
            onNodeWithText("Parka").assertIsDisplayed()
        }

    @Test
    fun `multi-piece zone uses non-wrapping side previews and centre-tap wrapping`() =
        runDesktopComposeUiTest(width = 360, height = 720) {
            val candidate =
                OutfitCandidate(
                    null,
                    listOf(
                        piece(1, "Tee", 10),
                        piece(2, "Hoodie", 11),
                        piece(3, "Jacket", 13),
                        piece(4, "Jeans", 12),
                    ),
                    null,
                )
            setRecommendationContent(candidates = listOf(candidate))
            waitForIdle()

            // Single-piece zone exposes neither previous nor next side preview.
            onAllNodesWithContentDescription("Previous Lower body").assertCountEquals(0)
            onAllNodesWithContentDescription("Next Lower body").assertCountEquals(0)

            // Index 0: Tee active, no Previous preview, Next preview advances to Hoodie.
            onNodeWithContentDescription("Mark Tee in laundry").assertIsDisplayed()
            onAllNodesWithContentDescription("Previous Upper body").assertCountEquals(0)
            onNodeWithContentDescription("Next Upper body").assertIsDisplayed().performClick()
            waitForIdle()

            // Index 1: Hoodie active, both Previous and Next previews exist.
            onNodeWithContentDescription("Mark Hoodie in laundry").assertIsDisplayed()
            onNodeWithContentDescription("Previous Upper body").assertIsDisplayed().performClick()
            waitForIdle()
            onNodeWithContentDescription("Mark Tee in laundry").assertIsDisplayed()

            onNodeWithContentDescription("Next Upper body").performClick()
            waitForIdle()
            onNodeWithContentDescription("Next Upper body").performClick()
            waitForIdle()

            // Index 2: Jacket active, no Next preview (non-wrapping), centre tap wraps to Tee.
            onNodeWithContentDescription("Mark Jacket in laundry").assertIsDisplayed()
            onAllNodesWithContentDescription("Next Upper body").assertCountEquals(0)
            onNodeWithText("Jacket").performClick()
            waitForIdle()
            onNodeWithContentDescription("Mark Tee in laundry").assertIsDisplayed()
        }

    @Test
    fun `selfie and non-selfie candidate cards share top edge and height`() =
        runDesktopComposeUiTest(width = 360, height = 800) {
            val loggedPieces = listOf(piece(1, "Tee", 10), piece(2, "Jeans", 12))
            val loggedEntry = loggedOutfitWithSelfie(LocalDate(2026, 6, 1), loggedPieces)
            val candidates =
                listOf(
                    OutfitCandidate(loggedEntry, loggedPieces, selfiePath = loggedEntry.entry.photoPath),
                    OutfitCandidate(null, listOf(piece(3, "Hoodie", 11)), selfiePath = null),
                )
            setRecommendationContent(candidates = candidates)
            waitForIdle()

            val card0Bounds = onNodeWithTag("candidate_card_0").fetchSemanticsNode().boundsInRoot
            onNodeWithTag("outfit_option_1").performClick()
            waitForIdle()
            val card1Bounds = onNodeWithTag("candidate_card_1").fetchSemanticsNode().boundsInRoot

            assertTrue(
                abs(card0Bounds.top - card1Bounds.top) <= 1f,
                "Expected matching top Y, got ${card0Bounds.top} vs ${card1Bounds.top}",
            )
            assertTrue(
                abs(card0Bounds.height - card1Bounds.height) <= 1f,
                "Expected matching card height, got ${card0Bounds.height} vs ${card1Bounds.height}",
            )
        }

    @Test
    fun `multi-piece zone preserves laundry action on real pieces and omits it on default pieces`() =
        runDesktopComposeUiTest(width = 360, height = 720) {
            val realTee = piece(1, "My Tee", 10)
            val defaultHoodie = piece(-2, "Sample Hoodie", -104).copy(imagePath = "default:hoodie")
            val laundryMarks = mutableListOf<Pair<Long, Int>>()
            val candidate = OutfitCandidate(null, listOf(realTee, defaultHoodie), null)

            setRecommendationContent(
                candidates = listOf(candidate),
                onMarkPieceLaundry = { id, days -> laundryMarks += id to days },
            )
            waitForIdle()

            onNodeWithContentDescription("Mark My Tee in laundry").assertIsDisplayed().performClick()
            onNodeWithText("For 2 days").performClick()
            waitForIdle()
            runOnIdle { assertEquals(listOf(realTee.id to 2), laundryMarks) }

            // Advance via centre tap to the virtual default hoodie; it must expose no laundry badge.
            onNodeWithText("My Tee").performClick()
            waitForIdle()
            onAllNodesWithContentDescription("Mark Sample Hoodie in laundry", useUnmergedTree = true)
                .assertCountEquals(0)
        }

    @Test
    fun `changing selectedDate resets outfit selector back to Option 1`() =
        runDesktopComposeUiTest(width = 360, height = 720) {
            val tomorrow = LocalDate(2026, 6, 11)
            var selectedDate by mutableStateOf(today)
            var candidates by mutableStateOf(
                listOf(
                    OutfitCandidate(null, listOf(piece(1, "Tee", 10)), null),
                    OutfitCandidate(null, listOf(piece(2, "Hoodie", 11)), null),
                ),
            )
            setRecommendationContent {
                RecommendationUiState(
                    locationName = "Amsterdam",
                    weather = null,
                    today = today,
                    candidates = candidates,
                    typeById = typeById,
                    selectedDate = selectedDate,
                )
            }
            waitForIdle()

            onNodeWithTag("outfit_option_1").performClick()
            waitForIdle()
            onNodeWithTag("outfit_option_1").assertIsSelected()

            selectedDate = tomorrow
            candidates =
                listOf(
                    OutfitCandidate(null, listOf(piece(3, "Jacket", 13)), null),
                    OutfitCandidate(null, listOf(piece(4, "Jeans", 12)), null),
                )
            waitForIdle()

            onNodeWithTag("outfit_option_0").assertIsSelected()
            onNodeWithText("Jacket").assertIsDisplayed()
        }

    @Test
    fun `location note labels the current location when isCurrentLocation is true`() =
        runDesktopComposeUiTest(width = 360, height = 720) {
            setRecommendationContent {
                RecommendationUiState(
                    locationName = "Amsterdam",
                    isCurrentLocation = true,
                    weather = null,
                    today = today,
                    candidates = listOf(OutfitCandidate(null, listOf(piece(1, "Tee", 10)), null)),
                    typeById = typeById,
                )
            }
            waitForIdle()

            onNodeWithText("Current location · Amsterdam").assertIsDisplayed()
        }
}

private val TEST_TODAY = LocalDate(2026, 6, 10)
private val TEST_TYPE_BY_ID =
    mapOf(
        10L to TestClothingTypes.entry("T-Shirts").copy(id = 10L),
        11L to TestClothingTypes.entry("Hoodies").copy(id = 11L),
        12L to TestClothingTypes.entry("Jeans").copy(id = 12L),
        13L to TestClothingTypes.entry("Jackets").copy(id = 13L),
        14L to TestClothingTypes.entry("Caps").copy(id = 14L),
        15L to TestClothingTypes.entry("Sneakers").copy(id = 15L),
    )

@OptIn(ExperimentalTestApi::class)
@Suppress("LongParameterList") // test helper with named defaults matching RecommendationContent
private fun ComposeUiTest.setRecommendationContent(
    candidates: List<OutfitCandidate> = emptyList(),
    weather: WeatherSnapshot? = null,
    selectedDate: LocalDate = TEST_TODAY,
    onDateSelected: (LocalDate) -> Unit = {},
    onMarkPieceLaundry: (Long, Int) -> Unit = { _, _ -> },
    uiState: (() -> RecommendationUiState)? = null,
) {
    setContent {
        MaterialSymbolsRenderingScope {
            MaterialTheme {
                RecommendationContent(
                    uiState =
                        uiState?.invoke()
                            ?: RecommendationUiState(
                                locationName = "Amsterdam",
                                weather = weather,
                                today = TEST_TODAY,
                                candidates = candidates,
                                typeById = TEST_TYPE_BY_ID,
                                selectedDate = selectedDate,
                            ),
                    onDateSelect = onDateSelected,
                    onMarkPieceLaundry = onMarkPieceLaundry,
                )
            }
        }
    }
}

private fun piece(
    id: Long,
    name: String,
    typeId: Long,
) = ClothingPiece(
    id = id,
    name = name,
    typeId = typeId,
    material = Material.COTTON,
    notes = null,
    imagePath = "",
    thumbnailPath = "",
)

private fun loggedOutfitWithSelfie(
    wornOnDate: LocalDate,
    pieces: List<ClothingPiece>,
) = OutfitEntryWithPieces(
    entry =
        OutfitEntry(
            id = 1L,
            wornOnDate = wornOnDate,
            photoPath = "selfie.jpg",
            notes = null,
            temperatureC = 20.0,
            feelsLikeC = 20.0,
            minTempC = 15.0,
            maxTempC = 22.0,
            weatherDescription = null,
            weatherIcon = null,
            isRainy = false,
            surveyFeelingScore = null,
            surveyWarmthVerdict = null,
            surveyedAtEpochMs = null,
        ),
    pieces = pieces,
)
