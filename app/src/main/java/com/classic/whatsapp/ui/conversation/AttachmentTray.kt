package com.classic.whatsapp.ui.conversation

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.data.MediaFiles
import com.classic.whatsapp.data.PendingFile

/**
 * Files waiting to be sent, shown above the chat bar: a thumbnail per file (tap to select, x to remove), a larger
 * preview and its own caption for the selected one.
 */
@Composable
internal fun AttachmentTray(
    files: List<PendingFile>,
    captions: Map<String, String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onCaption: (String, String) -> Unit,
    onSend: () -> Unit,
    onClear: () -> Unit,
) {
    val current = files.getOrNull(selected.coerceIn(0, files.lastIndex)) ?: return
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${files.size} attachment(s)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).padding(start = 4.dp))
                TextButton(onClick = onClear) { Text("Clear") }
            }
            // Larger preview of the selected file.
            Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                val bmp = if (current.mime.startsWith("image/")) rememberBitmap(current.path, 900) else null
                if (bmp != null) {
                    Image(bmp, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (current.mime.startsWith("video/")) "Video" else "File", style = MaterialTheme.typography.titleMedium)
                        Text(current.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        Text(MediaFiles.formatSize(current.size), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            LazyRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(files, key = { _, f -> f.path }) { i, f ->
                    Box(
                        Modifier.size(64.dp).clip(RoundedCornerShape(8.dp))
                            .border(if (i == selected) 2.dp else 1.dp, if (i == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .clickable { onSelect(i) },
                        contentAlignment = Alignment.Center,
                    ) {
                        val t = if (f.mime.startsWith("image/")) rememberBitmap(f.path, 200) else null
                        if (t != null) Image(t, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        else Text(f.name.substringAfterLast('.', "file").take(4).uppercase(), style = MaterialTheme.typography.labelSmall)
                        IconButton(onClick = { onRemove(i) }, modifier = Modifier.align(Alignment.TopEnd).size(22.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(14.dp))
                        }
                        if (!captions[f.path].isNullOrBlank()) {
                            Text("Aa", style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.BottomStart).padding(2.dp))
                        }
                    }
                }
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = captions[current.path].orEmpty(),
                    onValueChange = { onCaption(current.path, it) },
                    placeholder = { Text("Caption for this file (optional)") },
                    maxLines = 3,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = onSend, modifier = Modifier.padding(start = 8.dp)) { Text("Send") }
            }
        }
    }
}
