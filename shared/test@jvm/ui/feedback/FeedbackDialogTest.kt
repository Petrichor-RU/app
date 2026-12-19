package nl.petrichor.app.ui.feedback

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import dev.catbit.material_symbols.MaterialSymbolsRenderingScope
import nl.petrichor.app.data.feedback.FeedbackCategory
import nl.petrichor.app.platform.DeviceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class FeedbackDialogTest {
    private val device = DeviceInfo(platform = "Desktop", system = "Test OS 1.0")

    @Test
    fun `send needs both a category and a message`() =
        runDesktopComposeUiTest(width = 600, height = 800) {
            showDialog(openMail = { true }, onDismiss = {})

            onNodeWithText("Send").assertIsNotEnabled()
            onNodeWithText(FeedbackCategory.BUG.label).performClick()
            onNodeWithText("Send").assertIsNotEnabled()
            onNodeWithText("Your feedback").performTextInput("The app crashed")
            onNodeWithText("Send").assertIsEnabled()
        }

    @Test
    fun `sending hands the mail app a link with the message and closes the dialog`() =
        runDesktopComposeUiTest(width = 600, height = 800) {
            val opened = mutableListOf<String>()
            var dismissed = false
            showDialog(
                openMail = { uri ->
                    opened += uri
                    true
                },
                onDismiss = { dismissed = true },
            )

            onNodeWithText(FeedbackCategory.IDEA.label).performClick()
            onNodeWithText("Your feedback").performTextInput("Umbrellas")
            onNodeWithText("Send").performClick()
            waitForIdle()

            assertEquals(1, opened.size)
            assertTrue(opened.single().startsWith("mailto:"))
            assertTrue(opened.single().contains("Umbrellas"))
            assertTrue(dismissed)
        }

    @Test
    fun `without a mail app the dialog stays open and offers to copy the message`() =
        runDesktopComposeUiTest(width = 600, height = 800) {
            var dismissed = false
            showDialog(openMail = { false }, onDismiss = { dismissed = true })
            assertEquals(0, onAllNodesWithContentDescription("Copy message").fetchSemanticsNodes().size)

            onNodeWithText(FeedbackCategory.OTHER.label).performClick()
            onNodeWithText("Your feedback").performTextInput("Hello")
            onNodeWithText("Send").performClick()
            waitForIdle()

            assertEquals(false, dismissed)
            assertEquals(1, onAllNodesWithContentDescription("Copy message").fetchSemanticsNodes().size)
        }

    @Test
    fun `a mail app that fails to launch keeps the dialog open and offers to copy the message`() =
        runDesktopComposeUiTest(width = 600, height = 800) {
            var dismissed = false
            showDialog(openMail = { error("mail client crashed") }, onDismiss = { dismissed = true })

            onNodeWithText(FeedbackCategory.BUG.label).performClick()
            onNodeWithText("Your feedback").performTextInput("Hello")
            onNodeWithText("Send").performClick()
            waitForIdle()

            assertEquals(false, dismissed)
            assertEquals(1, onAllNodesWithContentDescription("Copy message").fetchSemanticsNodes().size)
        }

    private fun ComposeUiTest.showDialog(
        openMail: suspend (String) -> Boolean,
        onDismiss: () -> Unit,
    ) {
        // The production MaterialSymbolsRenderingScope lives in App.kt; tests need their own.
        setContent {
            MaterialSymbolsRenderingScope {
                MaterialTheme { FeedbackDialog(onDismiss = onDismiss, device = device, openMail = openMail) }
            }
        }
        waitForIdle()
    }
}
