package com.classic.whatsapp.ui.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.R
import com.classic.whatsapp.data.MessageEntity
import com.classic.whatsapp.data.ReceiptEntity
import com.classic.whatsapp.ui.formatClock

private val ReadBlue = Color(0xFF53BDEB)

private fun whenText(ms: Long) = if (ms > 0) "${dayLabel(ms)}, ${formatClock(ms)}" else "—"

@Composable
private fun Ticks(read: Boolean) = Icon(
    painterResource(R.drawable.ic_done_all),
    contentDescription = null,
    tint = if (read) ReadBlue else MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.size(18.dp),
)

/** Groups: "Read by" and "Delivered to", both collapsed at first. Personal chats: the two times. */
@Composable
internal fun MessageInfoScreen(
    m: MessageEntity,
    isGroup: Boolean,
    nameOf: (String) -> String,
    reactions: String,
    onReactions: () -> Unit,
    onDismiss: () -> Unit,
) {
    val repo = (LocalContext.current.applicationContext as ClassicApp).repo
    val receipts by produceState(emptyList<ReceiptEntity>(), m.messageId) { value = repo.receiptsOf(m.messageId) }
    val read = receipts.filter { it.readAt > 0 }.sortedByDescending { it.readAt }
    val delivered = receipts.filter { it.readAt == 0L && it.deliveredAt > 0 }.sortedByDescending { it.deliveredAt }
    var readOpen by remember { mutableStateOf(false) }
    var deliveredOpen by remember { mutableStateOf(false) }

    InfoScreen("Message info", onDismiss) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.End) {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.widthIn(max = 300.dp)) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.End) {
                            Text(m.text.ifBlank { m.kind.replaceFirstChar { it.uppercase() } }, maxLines = 8, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(formatClock(m.timestamp), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(end = 4.dp))
                                Ticks(m.readAt > 0)
                            }
                        }
                    }
                    ReactionPill(reactions, Modifier.padding(top = 4.dp, end = 8.dp), onClick = onReactions)
                }
                HorizontalDivider()
            }
            if (isGroup) {
                item { Heading("Read by ${read.size}", true, readOpen) { readOpen = !readOpen } }
                if (readOpen) items(read, key = { "r" + it.participant }) { PersonLine(it.participant, nameOf(it.participant), whenText(it.readAt)) }
                item { Heading("Delivered to ${delivered.size}", false, deliveredOpen) { deliveredOpen = !deliveredOpen } }
                if (deliveredOpen) items(delivered, key = { "d" + it.participant }) { PersonLine(it.participant, nameOf(it.participant), whenText(it.deliveredAt)) }
                item {
                    Text(
                        "Only members with read receipts turned on appear in the lists.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                item { Status("Read", true, whenText(m.readAt)) }
                item { HorizontalDivider(Modifier.padding(horizontal = 16.dp)) }
                item { Status("Delivered", false, whenText(m.deliveredAt)) }
            }
        }
    }
}

@Composable
private fun Heading(label: String, read: Boolean, open: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text((if (open) "▾  " else "▸  ") + label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Ticks(read)
    }
    HorizontalDivider()
}

@Composable
private fun Status(label: String, read: Boolean, time: String) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Ticks(read)
            Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
        }
        Text(time, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
