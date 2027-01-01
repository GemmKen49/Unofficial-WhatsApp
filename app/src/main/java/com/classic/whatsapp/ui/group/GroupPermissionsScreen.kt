package com.classic.whatsapp.ui.group

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.messaging.GroupDetailsInfo
import com.classic.whatsapp.ui.conversation.InfoScreen

/**
 * All group settings in one place. Without admin rights they are shown read-only. [onSet] takes a permission key and its
 * value (0 / 1, seconds for "ephemeral").
 */
@Composable
internal fun GroupPermissionsScreen(
    d: GroupDetailsInfo,
    admin: Boolean,
    busy: Boolean,
    onSet: (String, Long) -> Unit,
    onCopyLink: () -> Unit,
    onResetLink: () -> Unit,
    onDismiss: () -> Unit,
) {
    val can = admin && !busy
    fun flag(b: Boolean) = if (b) 1L else 0L

    @Composable
    fun heading(text: String) = Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )

    @Composable
    fun toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) =
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f).padding(end = 8.dp))
            Switch(checked = checked, onCheckedChange = onChange, enabled = can)
        }

    InfoScreen("Group permissions", onDismiss) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (!admin) Text("Only admins can change these.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
            heading("Members can")
            toggle("Edit group settings (name, picture, description)", !d.locked) { onSet("locked", flag(!it)) }
            toggle("Send messages", !d.announce) { onSet("announce", flag(!it)) }
            toggle("Add other members", d.membersAdd) { onSet("members_add", flag(it)) }
            toggle("Invite others with the group link", d.membersLink) { onSet("members_link", flag(it)) }
            toggle("Share message history with new members", d.membersHistory) { onSet("members_history", flag(it)) }

            heading("Admins")
            toggle("Approve new members", d.approval) { onSet("approval", flag(it)) }
            toggle("Members can report messages to admins", d.adminReports) { onSet("admin_reports", flag(it)) }

            heading("Disappearing messages")
            // Members may change this one while they are allowed to edit group settings.
            val canTimer = !busy && (admin || !d.locked)
            listOf("Off" to 0L, "24 hours" to 86_400L, "7 days" to 604_800L, "90 days" to 7_776_000L).forEach { (label, secs) ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = d.ephemeralSecs == secs, enabled = canTimer, onClick = { onSet("ephemeral", secs) })
                    Text(label)
                }
            }

            heading("Invite link")
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton(onClick = onCopyLink) { Text("Copy link") }
                if (admin) TextButton(onClick = onResetLink) { Text("Reset link") }
            }
        }
    }
}
