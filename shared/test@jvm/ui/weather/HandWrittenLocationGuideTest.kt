package nl.petrichor.app.ui.weather

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import dev.catbit.material_symbols.MaterialSymbolsRenderingScope
import nl.petrichor.app.data.guide.AdviceKind
import nl.petrichor.app.data.guide.ClimateProfile
import nl.petrichor.app.data.guide.GuideSection
import nl.petrichor.app.data.guide.HandWrittenGuide
import nl.petrichor.app.data.guide.MonthClimate
import nl.petrichor.app.data.weather.Coordinates
import nl.petrichor.app.data.weather.Place
import kotlin.test.Test

/**
 * UI tests for the bundled hand-written location guide: when a [HandWrittenGuide] applies to the
 * displayed place, its sections replace the automatic advice while the temperature/rain from the
 * place's own climate profile still shows.
 */
class HandWrittenLocationGuideTest {
    // A cold profile: every season would automatically trigger the deep-cold advice set.
    private val coldProfile =
        ClimateProfile(
            place = Place("Helsinki", Coordinates(60.17, 24.94)),
            months = (1..12).map { MonthClimate(it, avgHigh = -5.0, avgLow = -12.0, precipitationMm = 40.0, humidity = 0) },
        )

    private val guide =
        HandWrittenGuide(
            areaId = "test-area",
            areaName = "Test area",
            general = GuideSection(adviceKinds = listOf(AdviceKind.RAIN_GEAR), note = "A hand-written general note."),
            winter = GuideSection(adviceKinds = listOf(AdviceKind.SUN_PROTECTION)),
            spring = GuideSection(),
            summer = GuideSection(),
            autumn = GuideSection(),
        )

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun `header shows the matched guide area name as a subtitle`() =
        runDesktopComposeUiTest {
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        LocationGuide(profile = coldProfile, guide = guide, expanded = false, onToggleExpanded = {})
                    }
                }
            }
            waitForIdle()

            onNodeWithText("Location guide").assertIsDisplayed()
            onNodeWithText("Test area").assertIsDisplayed()
        }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun `header has no subtitle when no hand-written guide applies`() =
        runDesktopComposeUiTest {
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        LocationGuide(profile = coldProfile, guide = null, expanded = false, onToggleExpanded = {})
                    }
                }
            }
            waitForIdle()

            onNodeWithText("Location guide").assertIsDisplayed()
            onNodeWithText("Test area").assertDoesNotExist()
        }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun `expanded guide shows the manual advice and note instead of the automatic advice but keeps temperature`() =
        runDesktopComposeUiTest(width = 800, height = 1600) {
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        LocationGuide(profile = coldProfile, guide = guide, expanded = true, onToggleExpanded = {})
                    }
                }
            }
            waitForIdle()

            // Manual content: the general card's picked advice kind and its note, plus the winter
            // section's picked kind.
            onNodeWithText(AdviceKind.RAIN_GEAR.template).assertIsDisplayed()
            onNodeWithText("A hand-written general note.").assertIsDisplayed()
            onNodeWithText(AdviceKind.SUN_PROTECTION.template).assertIsDisplayed()
            // The automatic deep-cold advice for this profile is off.
            onNodeWithText(AdviceKind.THERMAL_BASE_LAYER.template).assertDoesNotExist()
            onNodeWithText(AdviceKind.THICK_JACKET.template).assertDoesNotExist()
            // The temperature of the place's own climate still shows on every season card.
            onNodeWithText("Winter").assertIsDisplayed()
            onAllNodesWithText("• -5° / -12°").assertCountEquals(4)
        }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun `an empty manual general section hides the general card and suppresses the automatic advice`() =
        runDesktopComposeUiTest(width = 800, height = 1600) {
            val emptyGeneralGuide = guide.copy(general = GuideSection())
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        LocationGuide(profile = coldProfile, guide = emptyGeneralGuide, expanded = true, onToggleExpanded = {})
                    }
                }
            }
            waitForIdle()

            onNodeWithText("General").assertDoesNotExist()
            onNodeWithText(AdviceKind.THERMAL_BASE_LAYER.template).assertDoesNotExist()
            // Season cards still render with their temperature header.
            onNodeWithText("Winter").assertIsDisplayed()
            onAllNodesWithText("• -5° / -12°").assertCountEquals(4)
        }
}
