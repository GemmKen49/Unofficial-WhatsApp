package com.classic.whatsapp.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.data.StorageRow
import com.classic.whatsapp.data.StorageStats

/** Messages and media stored on this device, per chat, group, channel and community group. */
@Composable
fun StorageScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    var stats by remember { mutableStateOf<StorageStats?>(null) }
    LaunchedEffect(Unit) { stats = app.repo.storageStats() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text("Storage", style = MaterialTheme.typography.titleLarge)
        }
        val s = stats
        if (s == null) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        val all = s.chats + s.groups + s.communityGroups + s.channels
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                    Text(
                        "${Formatter.formatFileSize(ctx, all.sumOf { it.mediaBytes })} of media, ${all.sumOf { it.messages }} messages",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        "Media size counts downloaded files and thumbnails kept on this device.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            section("Chats", s.chats, ctx)
            section("Groups", s.groups, ctx)
            section("Community groups", s.communityGroups, ctx, note = "Only communities opened in the Communities tab are recognised here.")
            section("Channels", s.channels, ctx)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(
    title: String,
    rows: List<StorageRow>,
    ctx: android.content.Context,
    note: String? = null,
) {
    item {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 4.dp)) {
            Text("$title (${rows.size})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            if (note != null && rows.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (rows.isEmpty()) {
        item { Text("None", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) }
    }
    items(rows, key = { it.chatId }) { r ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                Text("${r.messages} messages", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(Formatter.formatFileSize(ctx, r.mediaBytes), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
