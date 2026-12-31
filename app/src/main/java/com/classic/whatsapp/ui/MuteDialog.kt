package com.classic.whatsapp.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import kotlinx.coroutines.launch

private val ROW = 40.dp

/** Mutes the given chats for a time picked on three wheels (1 hour to start with), or until unmuted. */
@Composable
fun MuteDialog(chatIds: List<String>, onDismiss: () -> Unit, onMuted: () -> Unit = {}) {
    val app = LocalContext.current.applicationContext as ClassicApp
    var days by remember { mutableIntStateOf(0) }
    var hours by remember { mutableIntStateOf(1) }
    var minutes by remember { mutableIntStateOf(0) }
    var forever by remember { mutableStateOf(false) }
    val span = ((days * 24L + hours) * 60L + minutes) * 60_000L

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mute notifications") },
        text = {
            Column {
                if (!forever) Row(Modifier.fillMaxWidth()) {
                    Wheel("Days", 30, days) { days = it }
                    Wheel("Hours", 23, hours) { hours = it }
                    Wheel("Minutes", 59, minutes) { minutes = it }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { forever = !forever }.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = forever, onCheckedChange = { forever = it })
                    Text("Until I unmute")
                }
                Text(
                    "Only on this device; it is not synced with your phone.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = forever || span > 0, onClick = {
                val until = if (forever) Long.MAX_VALUE else System.currentTimeMillis() + span
                app.appScope.launch { chatIds.forEach { app.repo.setMuted(it, until) } }
                onDismiss()
                onMuted()
            }) { Text("Mute") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A number wheel from 0 to [max] that snaps; the number in the middle band is the value. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.Wheel(label: String, max: Int, value: Int, onChange: (Int) -> Unit) {
    // One blank row above and below, so the first visible item's index is the number in the middle.
    val state = rememberLazyListState(initialFirstVisibleItemIndex = value)
    val scope = rememberCoroutineScope()
    val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { ROW.toPx() }
    val middle by remember(state, rowPx) {
        derivedStateOf { (state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > rowPx / 2) 1 else 0).coerceIn(0, max) }
    }
    val report by rememberUpdatedState(onChange)
    LaunchedEffect(state) { snapshotFlow { middle }.collect { report(it) } }

    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Box(Modifier.fillMaxWidth().height(ROW * 3).padding(horizontal = 4.dp)) {
            Box(
                Modifier.align(Alignment.Center).fillMaxWidth().height(ROW)
                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp)),
            )
            LazyColumn(Modifier.fillMaxSize(), state = state, flingBehavior = rememberSnapFlingBehavior(state)) {
                items(max + 3) { i ->
                    val n = i - 1
                    Box(
                        Modifier.fillMaxWidth().height(ROW)
                            .clickable(enabled = n in 0..max) { scope.launch { state.animateScrollToItem(n) } },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (n in 0..max) Text(
                            n.toString(),
                            style = if (n == middle) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                            color = if (n == middle) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
