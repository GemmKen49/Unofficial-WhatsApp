package com.classic.whatsapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.R

/** The popup opened by tapping a person's or group's picture. Any screen calls [show]; [PersonCardHost] draws it. */
object PersonCard {
    var target by mutableStateOf<Pair<String, String>?>(null)
        private set

    fun show(jid: String, name: String) {
        target = jid to name
    }

    fun dismiss() {
        target = null
    }
}

@Composable
fun PersonCardHost(onMessage: (String) -> Unit, onInfo: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as ClassicApp
    // Created outside the popup: a permission request must survive the popup closing.
    val startCall = com.classic.whatsapp.calls.rememberCallStarter()
    var photo by remember { mutableStateOf<Pair<String, String>?>(null) }
    photo?.let { (jid, name) -> PhotoViewerDialog(jid, name) { photo = null } }

    val (rawJid, name) = PersonCard.target ?: return
    val jid = app.avatars.normalize(rawJid)
    val group = jid.endsWith("@g.us")
    val number = if (jid.endsWith("@s.whatsapp.net")) jid.substringBefore('@') else app.avatars.phoneOf(jid).orEmpty()
    val callJid = if (number.isNotBlank()) "$number@s.whatsapp.net" else jid
    val accent = MaterialTheme.colorScheme.primary

    fun then(action: () -> Unit) {
        PersonCard.dismiss()
        action()
    }

    Dialog(onDismissRequest = { PersonCard.dismiss() }) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.widthIn(max = 300.dp)) {
            Column {
                Text(
                    name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 10.dp),
                )
                Avatar(
                    jid, name,
                    Modifier.fillMaxWidth().aspectRatio(1f).clickable { then { photo = jid to name } },
                    full = true,
                    shape = RectangleShape,
                )
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    listOf(
                        Triple(R.drawable.ic_chat, "Message") { then { onMessage(app.repo.resolveChat(jid)) } },
                        Triple(R.drawable.ic_call, if (group) "Group voice call" else "Voice call") { then { startCall(callJid, name, false, group) } },
                        Triple(R.drawable.ic_videocam, if (group) "Group video call" else "Video call") { then { startCall(callJid, name, true, group) } },
                        Triple(R.drawable.ic_info, if (group) "Group info" else "Contact info") { then { onInfo(jid) } },
                    ).forEach { (icon, label, action) ->
                        IconButton(onClick = action) { Icon(painterResource(icon), contentDescription = label, tint = accent) }
                    }
                }
            }
        }
    }
}
