package nl.petrichor.app.ui.wardrobe

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import dev.catbit.material_symbols.MaterialSymbolsRenderingScope
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeCatalog
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.TestClothingTypes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class AddClothingDialogTest {
    private val jacketType = TestClothingTypes.entry("Jackets").copy(id = 1L)
    private val beltType = TestClothingTypes.entry("Belts").copy(id = 2L)
    private val catalog =
        ClothingTypeCatalog(
            listOf(jacketType, beltType),
            mapOf(jacketType.id to jacketType, beltType.id to beltType),
        )

    @Test
    fun `selecting a warmth level in add mode saves it onto the new piece`() =
        runDesktopComposeUiTest(width = 800, height = 800) {
            var saved: ClothingPiece? = null
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        AddClothingDialog(
                            clothing = null,
                            typeCatalog = catalog,
                            onDismiss = {},
                            onSave = { saved = it },
                        )
                    }
                }
            }

            onNodeWithContentDescription("Select type").performScrollTo().performClick()
            onNodeWithText("Jackets").performClick()

            onNodeWithContentDescription("Select warmth").performScrollTo().performClick()
            onNodeWithText("5 — Very warm").performClick()

            onNodeWithText("Save").performClick()
            waitForIdle()

            assertEquals(5, saved?.warmthLevel)
        }

    @Test
    fun `edit mode pre-populates warmthLevel and lets the user reset it to auto`() =
        runDesktopComposeUiTest(width = 800, height = 800) {
            val existing =
                ClothingPiece(
                    id = 42L,
                    name = "Rain Shell",
                    typeId = jacketType.id,
                    material = Material.POLYESTER,
                    notes = null,
                    imagePath = "",
                    thumbnailPath = "",
                    warmthLevel = 2,
                )
            var saved: ClothingPiece? = null
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        AddClothingDialog(
                            clothing = existing,
                            typeCatalog = catalog,
                            onDismiss = {},
                            onSave = { saved = it },
                        )
                    }
                }
            }

            onNodeWithText("2 — Light").performScrollTo().assertIsDisplayed()
            onNodeWithContentDescription("Select warmth").performClick()
            onNodeWithText("Auto (from type & material)").performClick()

            onNodeWithText("Save Changes").performClick()
            waitForIdle()

            assertNull(assertNotNull(saved).warmthLevel)
        }

    @Test
    fun `edit mode preserves existing image path when photo picker is cancelled`() =
        runDesktopComposeUiTest(width = 800, height = 800) {
            val existing =
                ClothingPiece(
                    id = 43L,
                    name = "  Rain Shell  ",
                    typeId = jacketType.id,
                    material = Material.POLYESTER,
                    notes = "   ",
                    imagePath = "/stored/rain-shell.jpg",
                    thumbnailPath = "/stored/rain-shell.jpg",
                )
            var saved: ClothingPiece? = null
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        AddClothingDialog(
                            clothing = existing,
                            typeCatalog = catalog,
                            onDismiss = {},
                            onSave = { saved = it },
                        )
                    }
                }
            }

            onNodeWithText("Gallery").performScrollTo().performClick()
            onNodeWithText("Save Changes").performClick()
            waitForIdle()

            val result = assertNotNull(saved)
            assertEquals("/stored/rain-shell.jpg", result.imagePath)
            assertEquals("Rain Shell", result.name)
            assertNull(result.notes)
        }

    @Test
    fun `non-thermal type hides warmth picker and clears any previously chosen warmth level`() =
        runDesktopComposeUiTest(width = 800, height = 800) {
            var saved: ClothingPiece? = null
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        AddClothingDialog(
                            clothing = null,
                            typeCatalog = catalog,
                            onDismiss = {},
                            onSave = { saved = it },
                        )
                    }
                }
            }

            onNodeWithContentDescription("Select warmth").performScrollTo().performClick()
            onNodeWithText("4 — Warm").performClick()

            onNodeWithContentDescription("Select type").performScrollTo().performClick()
            onNodeWithText("Belts").performClick()

            onNodeWithContentDescription("Select warmth").assertDoesNotExist()
            onNodeWithText("Save").performClick()
            waitForIdle()

            assertNull(assertNotNull(saved).warmthLevel)
        }
}
