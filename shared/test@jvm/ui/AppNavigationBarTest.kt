package nl.petrichor.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import dev.catbit.material_symbols.MaterialSymbolsRenderingScope
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class AppNavigationBarTest {
    @Test
    fun `every tab appears once, in the defined order`() =
        runDesktopComposeUiTest(width = 600, height = 200) {
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme { AppNavigationBar(selected = AppTab.entries.first(), onSelect = {}) }
                }
            }
            waitForIdle()

            val lefts =
                AppTab.entries.map { tab ->
                    assertEquals(1, onAllNodesWithText(tab.label).fetchSemanticsNodes().size)
                    onNodeWithText(tab.label).fetchSemanticsNode().positionInRoot.x
                }
            assertEquals(lefts.sorted(), lefts)
        }

    @Test
    fun `tapping a tab reports it and the bar then shows it as selected`() =
        runDesktopComposeUiTest(width = 600, height = 200) {
            var selected by mutableStateOf(AppTab.entries.first())
            val reported = mutableListOf<AppTab>()
            setContent {
                MaterialSymbolsRenderingScope {
                    MaterialTheme {
                        AppNavigationBar(selected = selected) { tab ->
                            reported += tab
                            selected = tab
                        }
                    }
                }
            }
            waitForIdle()

            onNodeWithText(AppTab.JOURNAL.label).performClick()
            waitForIdle()

            assertEquals(listOf(AppTab.JOURNAL), reported)
            onNodeWithText(AppTab.JOURNAL.label).assertIsSelected()
        }
}
