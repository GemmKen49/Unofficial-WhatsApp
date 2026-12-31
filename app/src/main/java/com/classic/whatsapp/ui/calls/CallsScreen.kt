package com.classic.whatsapp.ui.calls

import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.calls.rememberCallStarter
import com.classic.whatsapp.data.CallLogEntity
import kotlinx.coroutines.launch

/**
 * Call log of the calls this device saw, plus a number field to dial. The field uses the keyboard you
 * have installed and is never focused automatically, so no keyboard pops up when the tab opens.
 */
@Composable
fun CallsScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    val scope = rememberCoroutineScope()
    val log by app.repo.callLog.collectAsState(initial = emptyList())
    val startCall = rememberCallStarter()
    var number by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }

    fun dial(video: Boolean) {
        val digits = number.filter { it.isDigit() }
        if (digits.length < 6) {
            Toast.makeText(ctx, "Enter the number with its country code", Toast.LENGTH_SHORT).show()
            return
        }
        startCall("$digits@s.whatsapp.net", "+$digits", video, false)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Calls", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (log.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear log") }
        }
        val lastError by app.calls.lastError.collectAsState()
        if (lastError.isNotEmpty()) {
            Card(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Last call problem", style = MaterialTheme.typography.labelLarge)
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(lastError, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { app.calls.lastError.value = "" }) { Text("Dismiss") }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
            OutlinedTextField(
                value = number,
                onValueChange = { number = it.filter { c -> c.isDigit() || c == '+' || c == ' ' } },
                label = { Text("Dial a number (with country code)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { dial(false) }, modifier = Modifier.weight(1f)) { Text("Voice call") }
                FilledTonalButton(onClick = { dial(true) }, modifier = Modifier.weight(1f)) { Text("Video call") }
            }
        }
        if (log.isEmpty()) {
            Text(
                "No calls yet. Only calls placed or received on this device appear here.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(24.dp),
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(log, key = { it.id }) { row ->
                CallRow(row, onCall = { video -> startCall(row.peerId, row.peerName, video, row.isGroup) })
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear call log?") },
            text = { Text("This only removes the log on this device.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; scope.launch { app.repo.clearCallLog() } }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CallRow(row: CallLogEntity, onCall: (Boolean) -> Unit) {
    // Rows logged before the number was known show the long anonymous id as the name: look the number up now.
    val app = LocalContext.current.applicationContext as ClassicApp
    val shownName by produceState(row.peerName, row.peerId) {
        if (!row.isGroup && row.peerId.endsWith("@lid") && row.peerName.isNotEmpty() && row.peerName.all { it.isDigit() }) {
            val digits = runCatching { app.messaging.phoneForLid(row.peerId) }.getOrDefault("")
            if (digits.isNotBlank()) value = "+$digits"
        }
    }
    val missed = row.outcome == "missed"
    val outcome = when (row.outcome) {
        "answered" -> if (row.durationSec > 0) "%d:%02d".format(row.durationSec / 60, row.durationSec % 60) else "Answered"
        "missed" -> "Missed"
        "declined" -> "Declined"
        "unanswered" -> "No answer"
        else -> "Failed"
    }
    val direction = if (row.incoming) "Incoming" else "Outgoing"
    val kind = (if (row.isGroup) "Group " else "") + (if (row.isVideo) "video" else "voice")
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        com.classic.whatsapp.ui.Avatar(
            row.peerId, shownName,
            Modifier.padding(end = 12.dp).size(40.dp).clickable { com.classic.whatsapp.ui.PersonCard.show(row.peerId, shownName) },
        )
        Column(Modifier.weight(1f)) {
            Text(
                shownName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                color = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "$direction $kind · $outcome · ${DateUtils.getRelativeTimeSpanString(row.startedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = { onCall(false) }) { Text("Call") }
        TextButton(onClick = { onCall(true) }) { Text("Video") }
    }
}
