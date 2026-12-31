package com.classic.whatsapp.ui.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.data.MessageEntity

private val PIN_ROW = 44.dp

private fun preview(m: MessageEntity) = m.text.ifBlank { m.kind.replaceFirstChar { it.uppercase() } }

/**
 * Strip under the top bar showing a pinned message (tap: jump to it, then to the next pin). With several pins the arrow
 * lists them all, one per row; more than four rows scroll.
 */
@Composable
internal fun PinBanner(pinned: List<MessageEntity>, index: Int, onPick: (MessageEntity) -> Unit, onClick: () -> Unit) {
    if (pinned.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val open = expanded && pinned.size > 1
    val current = index.mod(pinned.size)
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth().height(PIN_ROW).clickable { if (open) expanded = false else onClick() }.padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("📌", modifier = Modifier.padding(end = 8.dp))
                Text(
                    if (open) "${pinned.size} pinned messages" else preview(pinned[current]),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (pinned.size > 1) {
                    if (!open) Text("${current + 1}/${pinned.size}", style = MaterialTheme.typography.labelSmall)
                    IconButton(onClick = { expanded = !expanded }) {
                        Icon(
                            if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (open) "Hide pinned messages" else "Show all pinned messages",
                        )
                    }
                } else {
                    Spacer(Modifier.width(16.dp))
                }
            }
            if (open) {
                LazyColumn(Modifier.heightIn(max = PIN_ROW * 4)) {
                    items(pinned, key = { it.messageId }) { m ->
                        HorizontalDivider()
                        Box(
                            Modifier.fillMaxWidth().height(PIN_ROW).clickable { expanded = false; onPick(m) }.padding(horizontal = 16.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) { Text(preview(m), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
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
