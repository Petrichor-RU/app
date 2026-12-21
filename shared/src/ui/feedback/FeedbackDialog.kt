package nl.petrichor.app.ui.feedback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import kotlinx.coroutines.launch
import nl.petrichor.app.AppConfig
import nl.petrichor.app.data.feedback.FeedbackCategory
import nl.petrichor.app.data.feedback.FeedbackMail
import nl.petrichor.app.platform.DeviceInfo
import nl.petrichor.app.platform.PlatformMail
import nl.petrichor.app.platform.currentDeviceInfo
import nl.petrichor.app.suspendRunCatching

/**
 * Feedback form: a category and a message, sent through the user's own mail app because the app
 * has no backend. Send stays disabled until both are filled in. The address is always shown with a
 * copy button; if no mail app opens, a hint explains how to send the message by hand.
 *
 * @param device platform details appended to the mail; injectable for tests.
 * @param openMail hands the `mailto:` link to the mail app and reports whether one opened; a thrown
 *   failure counts as not opened.
 */
@Composable
fun FeedbackDialog(
    onDismiss: () -> Unit,
    device: DeviceInfo = remember { currentDeviceInfo() },
    openMail: suspend (mailtoUri: String) -> Boolean = PlatformMail::compose,
) {
    var category by rememberSaveable { mutableStateOf<FeedbackCategory?>(null) }
    var message by rememberSaveable { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    var mailFailed by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!isSending) onDismiss() },
        title = { Text("Send feedback") },
        text = {
            FeedbackForm(
                category = category,
                onCategoryChange = { category = it },
                message = message,
                onMessageChange = { message = it },
                mailFailed = mailFailed,
                copyableMessage = category?.let { FeedbackMail.body(message, device) },
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val selected = category ?: return@TextButton
                    isSending = true
                    coroutineScope.launch {
                        val uri = FeedbackMail.mailtoUri(selected, message, device)
                        val opened = suspendRunCatching({ openMail(uri) }) { false }
                        isSending = false
                        if (opened) onDismiss() else mailFailed = true
                    }
                },
                enabled = !isSending && category != null && message.isNotBlank(),
            ) {
                Text("Send")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSending) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun FeedbackForm(
    category: FeedbackCategory?,
    onCategoryChange: (FeedbackCategory) -> Unit,
    message: String,
    onMessageChange: (String) -> Unit,
    mailFailed: Boolean,
    copyableMessage: String?,
) {
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("What is it about?", style = MaterialTheme.typography.bodyMedium)
        CategoryRow(category = category, onCategoryChange = onCategoryChange)
        OutlinedTextField(
            value = message,
            onValueChange = onMessageChange,
            label = { Text("Your feedback") },
            minLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "Your mail app opens with this message. Your platform and system version are added to help us with bugs.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (mailFailed) {
            Text(
                "No mail app opened. Copy the address and your message, then send it yourself.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        CopyRow(label = "Or email ${AppConfig.FEEDBACK_ADDRESS}", text = AppConfig.FEEDBACK_ADDRESS, copyDescription = "Copy address")
        if (mailFailed && copyableMessage != null) {
            CopyRow(label = "Your message", text = copyableMessage, copyDescription = "Copy message")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryRow(
    category: FeedbackCategory?,
    onCategoryChange: (FeedbackCategory) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in FeedbackCategory.entries) {
            FilterChip(
                selected = option == category,
                onClick = { onCategoryChange(option) },
                label = { Text(option.label) },
            )
        }
    }
}

/** A line of text with a button that copies [text] to the clipboard. */
@Composable
private fun CopyRow(
    label: String,
    text: String,
    copyDescription: String,
) {
    // LocalClipboard's replacement needs a platform-specific ClipEntry; the deprecated manager
    // still copies plain text from common code on every target.
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        IconButton(onClick = { clipboard.setText(AnnotatedString(text)) }) {
            MaterialSymbol(iconName = MaterialSymbols.CONTENT_COPY, contentDescription = copyDescription)
        }
    }
}
