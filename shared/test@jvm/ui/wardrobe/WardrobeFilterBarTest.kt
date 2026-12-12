package nl.petrichor.app.ui.wardrobe

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import dev.catbit.material_symbols.MaterialSymbolsRenderingScope
import kotlinx.collections.immutable.persistentListOf
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WardrobeFilterBarTest {
    @Test
    @OptIn(ExperimentalTestApi::class)
    fun `filter menu exposes all types and clothing types`() =
        runDesktopComposeUiTest {
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        WardrobeFilterBar(
                            clothingTypes =
                                persistentListOf(
                                    TestClothingTypes.entry("T-Shirts"),
                                    TestClothingTypes.entry("Jeans"),
                                ),
                            onTypeSelect = {},
                        )
                    }
                }
            }

            onNodeWithContentDescription("Filter").performClick()

            onNodeWithText("All Types").assertIsDisplayed()
            onNodeWithText("T-Shirts").assertIsDisplayed()
            onNodeWithText("Jeans").assertIsDisplayed()
        }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun `selecting all types reports null`() =
        runDesktopComposeUiTest {
            var selectedType: Long? = TestClothingTypes.entry("Jackets").id
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        WardrobeFilterBar(
                            clothingTypes = persistentListOf(),
                            onTypeSelect = { selectedType = it },
                        )
                    }
                }
            }

            onNodeWithContentDescription("Filter").performClick()
            onNodeWithText("All Types").performClick()

            assertNull(selectedType)
        }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun `selecting a clothing type reports its row id`() =
        runDesktopComposeUiTest {
            var selectedType: Long? = null
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        WardrobeFilterBar(
                            clothingTypes =
                                persistentListOf(
                                    TestClothingTypes.entry("Jackets"),
                                ),
                            onTypeSelect = { selectedType = it },
                        )
                    }
                }
            }

            onNodeWithContentDescription("Filter").performClick()
            onNodeWithText("Jackets").performClick()

            assertEquals(TestClothingTypes.entry("Jackets").id, selectedType)
        }
}
