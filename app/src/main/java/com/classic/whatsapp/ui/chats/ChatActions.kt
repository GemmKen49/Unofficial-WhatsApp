package com.classic.whatsapp.ui.chats

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.data.ChatEntity
import kotlinx.coroutines.launch

/** Local-only contact editing: rename, hide, delete. [onGone] runs after hide/delete. */
@Composable
fun ChatActionsDialog(chat: ChatEntity, onDismiss: () -> Unit, onGone: () -> Unit = {}, initialMode: String = "menu") {
    val app = LocalContext.current.applicationContext as ClassicApp
    // The dialog leaves the screen right after a choice, which would cancel a coroutine of its own scope.
    val scope = app.appScope
    var mode by remember { mutableStateOf(initialMode) }
    var name by remember { mutableStateOf(chat.customName.ifBlank { chat.title }) }
    val saved by app.repo.savedContacts.collectAsState(initial = emptyList())
    val isPerson = !chat.isGroup && !chat.chatId.endsWith("@newsletter") && chat.chatId != "status@broadcast"
    val isContact = saved.any { it.jid == chat.chatId }

    when (mode) {
        "rename" -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("Name (empty = original)") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { app.repo.rename(chat.chatId, name) }
                    onDismiss()
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
        "addcontact" -> {
            val knownDigits = if (chat.chatId.endsWith("@s.whatsapp.net")) {
                chat.chatId.substringBefore('@').substringBefore(':')
            } else {
                app.avatars.phoneOf(chat.chatId).orEmpty()
            }
            val shownName = chat.displayTitle
            com.classic.whatsapp.ui.contacts.ContactDialog(
                initial = null,
                prefillName = if (shownName.all { it.isDigit() || it == '+' || it == ' ' || it == '-' } || shownName.contains('@')) "" else shownName,
                prefillDigits = knownDigits,
                onDismiss = onDismiss,
                onSave = { newName, digits ->
                    scope.launch { app.repo.saveContact(newName, digits, fromChat = chat.chatId) }
                    onDismiss()
                    // The chat may have been merged into the number's chat: leave the old one.
                    if ("$digits@s.whatsapp.net" != chat.chatId) onGone()
                },
                onDelete = null,
            )
        }
        "mute" -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Mute notifications") },
            text = {
                Column {
                    val hour = 60L * 60 * 1000
                    listOf("8 hours" to 8 * hour, "1 week" to 7 * 24 * hour, "Always" to Long.MAX_VALUE).forEach { (label, span) ->
                        TextButton(onClick = {
                            val until = if (span == Long.MAX_VALUE) span else System.currentTimeMillis() + span
                            scope.launch { app.repo.setMuted(chat.chatId, until) }
                            onDismiss()
                        }) { Text(label) }
                    }
                    Text(
                        "Only on this device; it is not synced with your phone.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
        "delete" -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Delete chat?") },
            text = { Text("Deletes the messages and downloaded media on this device only.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { app.repo.delete(chat.chatId) }
                    onDismiss()
                    onGone()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
        else -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(chat.displayTitle) },
            text = {
                Column {
                    if (chat.mutedUntil > System.currentTimeMillis()) {
                        TextButton(onClick = {
                            scope.launch { app.repo.setMuted(chat.chatId, 0L) }
                            onDismiss()
                        }) { Text("Unmute notifications") }
                    } else {
                        TextButton(onClick = { mode = "mute" }) { Text("Mute notifications") }
                    }
                    if (isPerson && !isContact) {
                        TextButton(onClick = { mode = "addcontact" }) { Text("Add contact") }
                    } else {
                        TextButton(onClick = { mode = "rename" }) { Text(if (isContact) "Rename contact" else "Rename") }
                    }
                    if (chat.hidden) {
                        TextButton(onClick = {
                            scope.launch { app.repo.unhide(chat.chatId) }
                            onDismiss()
                        }) { Text("Unhide chat") }
                    } else {
                        TextButton(onClick = {
                            scope.launch { app.repo.hide(chat.chatId) }
                            onDismiss()
                            onGone()
                        }) { Text("Hide chat (returns on a new message)") }
                    }
                    TextButton(onClick = { mode = "delete" }) { Text("Delete chat") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
    }
}

/**
 * The chat actions as popover entries (no intermediate "More..." dialog). Flows that need input (mute time, rename, add contact,
 * delete confirmation) open [ChatActionsDialog] directly in that mode through [onDialog].
 */
@Composable
fun ChatActionItems(chat: ChatEntity, onDismissMenu: () -> Unit, onDialog: (String) -> Unit, onHidden: () -> Unit = {}) {
    val app = LocalContext.current.applicationContext as ClassicApp
    val scope = rememberCoroutineScope()
    val saved by app.repo.savedContacts.collectAsState(initial = emptyList())
    val isPerson = !chat.isGroup && !chat.chatId.endsWith("@newsletter") && chat.chatId != "status@broadcast"
    val isContact = saved.any { it.jid == chat.chatId }
    val muted = chat.mutedUntil > System.currentTimeMillis()
    DropdownMenuItem(text = { Text(if (muted) "Unmute notifications" else "Mute notifications") }, onClick = {
        onDismissMenu()
        if (muted) scope.launch { app.repo.setMuted(chat.chatId, 0L) } else onDialog("mute")
    })
    if (isPerson && !isContact) {
        DropdownMenuItem(text = { Text("Add contact") }, onClick = { onDismissMenu(); onDialog("addcontact") })
    } else {
        DropdownMenuItem(text = { Text(if (isContact) "Rename contact" else "Rename") }, onClick = { onDismissMenu(); onDialog("rename") })
    }
    DropdownMenuItem(text = { Text(if (chat.hidden) "Unhide chat" else "Hide chat") }, onClick = {
        onDismissMenu()
        if (chat.hidden) scope.launch { app.repo.unhide(chat.chatId) } else { scope.launch { app.repo.hide(chat.chatId) }; onHidden() }
    })
    DropdownMenuItem(text = { Text("Delete chat") }, onClick = { onDismissMenu(); onDialog("delete") })
}
