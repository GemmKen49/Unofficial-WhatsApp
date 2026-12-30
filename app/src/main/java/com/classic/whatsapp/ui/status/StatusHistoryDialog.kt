package com.classic.whatsapp.ui.status

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.data.MessageEntity
import com.classic.whatsapp.ui.conversation.rememberBitmap
import kotlinx.coroutines.launch

/** Everything I posted, with how many people viewed each one (tap for the names). Stays until cleared by hand. */
@Composable
fun StatusHistoryDialog(onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as ClassicApp
    val scope = rememberCoroutineScope()
    val history by androidx.compose.runtime.remember(Unit) { app.repo.statusHistory() }.collectAsState(initial = emptyList())
    var viewersOf by remember { mutableStateOf<MessageEntity?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val fmt = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Status history", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    if (history.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear") }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                if (history.isEmpty()) {
                    Text("Nothing here yet. Statuses you post stay in this list until you clear it.", modifier = Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium)
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(history, key = { it.messageId }) { m ->
                        val views by produceState(0, m.messageId) { value = app.repo.receiptsOf(m.messageId).count { it.readAt > 0 } }
                        Row(
                            Modifier.fillMaxWidth().clickable { viewersOf = m }.padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(if (m.kind == "text" && m.statusBg != 0L) Color(m.statusBg.toInt() or 0xFF000000.toInt()) else MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                                val bmp = if (m.thumbPath.isNotBlank()) rememberBitmap(m.thumbPath, 200) else null
                                if (bmp != null) Image(bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                else Text(m.text.take(12), color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                Text(m.text.ifBlank { m.kind.replaceFirstChar { it.uppercase() } }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                Text(fmt.format(java.util.Date(m.timestamp)), style = MaterialTheme.typography.labelSmall)
                            }
                            Text("$views view${if (views == 1) "" else "s"}", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
    viewersOf?.let { StatusViewersSheet(it) { viewersOf = null } }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear status history?") },
            text = { Text("Your old statuses and the list of who viewed them are removed from this phone.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; scope.launch { app.repo.clearStatusHistory() } }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}
