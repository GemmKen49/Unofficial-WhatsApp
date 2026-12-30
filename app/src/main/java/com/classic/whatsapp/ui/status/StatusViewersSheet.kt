package com.classic.whatsapp.ui.status

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.data.MessageEntity
import com.classic.whatsapp.ui.Avatar

/** Who has viewed one of my statuses (from the read receipts members with read receipts on send back). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatusViewersSheet(m: MessageEntity, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as ClassicApp
    val fmt = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }
    val viewers by produceState<List<Pair<String, Pair<String, Long>>>?>(null, m.messageId) {
        val receipts = app.repo.receiptsOf(m.messageId).filter { it.readAt > 0 }.sortedByDescending { it.readAt }
        value = receipts.map { it.participant to (app.repo.callPeerName(it.participant) to it.readAt) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            val list = viewers
            Text(
                if (list == null) "Viewers" else "Viewed by ${list.size}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            if (list == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else if (list.isEmpty()) {
                Text(
                    "No views yet. Only people with read receipts turned on show up here.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list, key = { it.first }) { (jid, nameAndTime) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(jid, nameAndTime.first, Modifier.size(36.dp))
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(nameAndTime.first, style = MaterialTheme.typography.bodyLarge)
                                Text(fmt.format(java.util.Date(nameAndTime.second)), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Drops repeats of the same status. Media: same person, kind and file size is the same picture or video, whether or not
 * one copy has a caption (the copy with a caption wins; a reshare never replaces an original). Text: same text within
 * 10 seconds (e.g. my local copy plus the server's echo, which arrive with different ids).
 */
internal fun dedupeStatuses(list: List<MessageEntity>, personKey: (String) -> String): List<MessageEntity> {
    fun same(a: MessageEntity, b: MessageEntity) =
        a.fromMe == b.fromMe && personKey(a.senderId) == personKey(b.senderId) && a.kind == b.kind &&
            if (a.kind == "text") a.text == b.text && kotlin.math.abs(a.timestamp - b.timestamp) < 10_000
            else a.fileLength > 0 && a.fileLength == b.fileLength
    val kept = ArrayList<MessageEntity>()
    for (m in list.sortedBy { it.timestamp }) {
        val i = kept.indexOfFirst { same(it, m) }
        if (i < 0) kept += m
        else if (kept[i].text.isBlank() && m.text.isNotBlank() || kept[i].reshared && !m.reshared) kept[i] = m
    }
    return kept
}
