package com.classic.whatsapp.ui.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.data.MessageEntity

/** Strip under the top bar showing the pinned message (tap: jump to it, then to the next pin). */
@Composable
internal fun PinBanner(pinned: List<MessageEntity>, index: Int, onClick: () -> Unit) {
    if (pinned.isEmpty()) return
    val m = pinned[index.mod(pinned.size)]
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("📌", modifier = Modifier.padding(end = 8.dp))
            Text(
                m.text.ifBlank { m.kind.replaceFirstChar { it.uppercase() } },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            if (pinned.size > 1) Text("${index.mod(pinned.size) + 1}/${pinned.size}", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** WhatsApp pins for 24 hours, 7 days or 30 days. */
@Composable
internal fun PinDurationDialog(onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose how long your pin lasts") },
        text = {
            Column {
                TextButton(onClick = { onPick(24 * 3600) }) { Text("24 hours") }
                TextButton(onClick = { onPick(7 * 24 * 3600) }) { Text("7 days") }
                TextButton(onClick = { onPick(30 * 24 * 3600) }) { Text("30 days") }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
