package com.classic.whatsapp.ui.contactinfo

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.ui.Avatar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** One of the icon buttons under the name. */
@Composable
internal fun RowScope.ProfileAction(icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        FilledTonalIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(52.dp, 44.dp)) {
            Icon(painterResource(icon), contentDescription = label)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Collapsed until tapped; the member lists are only looked up then. */
@Composable
internal fun CommonGroups(ids: List<String>, onOpenChat: (String) -> Unit) {
    val repo = (LocalContext.current.applicationContext as ClassicApp).repo
    var expanded by remember { mutableStateOf(false) }
    var groups by remember(ids) { mutableStateOf<List<Pair<String, String>>?>(null) }
    var failed by remember(ids) { mutableStateOf(false) }
    LaunchedEffect(expanded, ids) {
        if (!expanded || groups != null) return@LaunchedEffect
        failed = false
        try {
            groups = repo.commonGroups(ids)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(16.dp)) {
        Text("Groups in common", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text((groups?.let { "${it.size}  " } ?: "") + if (expanded) "▾" else "▸", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (!expanded) return
    val list = groups
    when {
        failed -> Text("Could not load the groups. Close and open this to retry.", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        list == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        list.isEmpty() -> Text("No groups in common", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        else -> list.forEach { (id, groupName) ->
            Row(Modifier.fillMaxWidth().clickable { onOpenChat(id) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(id, groupName, Modifier.size(40.dp))
                Text(groupName, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}

/** Block, clear chat and delete chat, each in its own row and each asking first. */
@Composable
internal fun DangerRows(chatId: String, jid: String, blockLabel: String, name: String, onChatDeleted: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    var blocked by remember(jid) { mutableStateOf(false) }
    var asking by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(jid) {
        try {
            blocked = app.repo.blocked(jid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // unknown (offline, hidden number): offer "Block"
        }
    }

    @Composable
    fun row(label: String, key: String) = Text(
        label,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().clickable { asking = key }.padding(16.dp),
    )
    row((if (blocked) "Unblock " else "Block ") + blockLabel, "block")
    row("Clear chat", "clear")
    row("Delete chat", "delete")

    val what = asking ?: return
    val (title, body, confirm) = when (what) {
        "block" -> if (blocked) Triple("Unblock $name?", "They can message and call you again.", "Unblock")
        else Triple("Block $name?", "They can no longer message or call you.", "Block")
        "clear" -> Triple("Clear this chat?", "Deletes the messages and downloaded media on this device only.", "Clear")
        else -> Triple("Delete this chat?", "Deletes the chat, its messages and downloaded media on this device only.", "Delete")
    }
    AlertDialog(
        onDismissRequest = { asking = null },
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = {
                asking = null
                val wasBlocked = blocked
                app.appScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    try {
                        when (what) {
                            "block" -> { app.repo.setBlocked(jid, !wasBlocked); blocked = !wasBlocked }
                            "clear" -> app.repo.clearChat(chatId)
                            else -> app.repo.delete(chatId)
                        }
                        if (what == "delete") onChatDeleted()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Toast.makeText(ctx, e.message ?: "That did not work", Toast.LENGTH_LONG).show()
                    }
                }
            }) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = { asking = null }) { Text("Cancel") } },
    )
}

/** Like WhatsApp: pick one or more chats or contacts, then send them the contact card. */
@Composable
internal fun ShareContactDialog(name: String, number: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    val chats by app.repo.chats.collectAsState(initial = emptyList())
    val saved by app.repo.savedContacts.collectAsState(initial = emptyList())
    var picked by remember { mutableStateOf(emptySet<String>()) }
    val targets = remember(chats, saved) {
        val known = chats.filter { !it.chatId.endsWith("@newsletter") }.map { it.chatId to it.displayTitle }
        known + saved.filter { c -> known.none { it.first == c.jid } }.map { it.jid to it.name }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Send $name to") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(targets, key = { it.first }) { (id, title) ->
                    val toggle = { picked = if (id in picked) picked - id else picked + id }
                    Row(Modifier.fillMaxWidth().clickable(onClick = toggle).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(id, title, Modifier.size(36.dp))
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
                        Checkbox(checked = id in picked, onCheckedChange = { toggle() })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = picked.isNotEmpty(), onClick = {
                val chosen = picked
                app.appScope.launch {
                    chosen.forEach { id ->
                        // A saved contact without a chat yet gets one first.
                        if (chats.none { it.chatId == id }) app.repo.createChat(id.substringBefore('@'))
                        app.repo.sendContact(id, name, number)
                    }
                }
                Toast.makeText(ctx, "Sending contact", Toast.LENGTH_SHORT).show()
                onDismiss()
            }) { Text("Send") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun MuteDialog(chatId: String, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as ClassicApp
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mute notifications") },
        text = {
            Column {
                val hour = 60L * 60 * 1000
                listOf("8 hours" to 8 * hour, "1 week" to 7 * 24 * hour, "Always" to Long.MAX_VALUE).forEach { (label, span) ->
                    TextButton(onClick = {
                        val until = if (span == Long.MAX_VALUE) span else System.currentTimeMillis() + span
                        app.appScope.launch { app.repo.setMuted(chatId, until) }
                        onDismiss()
                    }) { Text(label) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
