package com.classic.whatsapp.ui.contactinfo

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.R
import com.classic.whatsapp.data.MediaFiles
import com.classic.whatsapp.data.MessageEntity
import com.classic.whatsapp.ui.LinkText
import com.classic.whatsapp.ui.conversation.hasFile
import com.classic.whatsapp.ui.conversation.openFile
import com.classic.whatsapp.ui.conversation.rememberBitmap
import com.classic.whatsapp.ui.urlRegex
import kotlinx.coroutines.launch

/** Which tab a message belongs to (0 media, 1 links, 2 docs), or null. */
internal fun galleryKind(m: MessageEntity): Int? = when {
    m.kind == "image" || m.kind == "video" -> 0
    m.kind == "document" -> 2
    m.kind == "text" && urlRegex.containsMatchIn(m.text) -> 1
    else -> null
}

/** Everything shared in one chat: a 3-column square grid, one link per row, documents two to a row. Newest first. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatGalleryScreen(chatId: String, onBack: () -> Unit, onOpenMedia: (String) -> Unit, onJump: (String) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    val scope = rememberCoroutineScope()
    val messages by androidx.compose.runtime.remember(chatId) { app.repo.messages(chatId) }.collectAsState(initial = emptyList())
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    val shown = remember(messages, tab) { messages.asReversed().filter { galleryKind(it) == tab } }

    fun download(m: MessageEntity) {
        if (!m.fromMe) scope.launch { app.repo.downloadMedia(chatId, m.messageId) }
    }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text("Media, links and docs", style = MaterialTheme.typography.titleLarge)
        }
        TabRow(selectedTabIndex = tab) {
            listOf("Media", "Links", "Docs").forEachIndexed { i, label -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) }) }
        }
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Nothing here yet") }
            return@Column
        }
        when (tab) {
            0 -> LazyVerticalGrid(GridCells.Fixed(3), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(shown, key = { it.messageId }) { m ->
                    Box(
                        Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant)
                            .combinedClickable(onLongClick = { onJump(m.messageId) }) { if (hasFile(m)) onOpenMedia(m.messageId) else download(m) },
                        contentAlignment = Alignment.Center,
                    ) {
                        val path = if (m.kind == "image" && hasFile(m)) m.mediaPath else m.thumbPath
                        val bmp = rememberBitmap(path, 300)
                        if (bmp != null) Image(bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        if (m.kind == "video") Icon(painterResource(R.drawable.ic_play), contentDescription = "Video", tint = Color.White)
                    }
                }
            }
            1 -> LazyColumn {
                val links = shown.flatMap { m -> urlRegex.findAll(m.text).mapIndexed { i, hit -> "${m.messageId}/$i" to hit.value }.toList() }
                items(links, key = { it.first }) { (key, url) ->
                    Box(Modifier.fillMaxWidth().combinedClickable(onLongClick = { onJump(key.substringBeforeLast('/')) }) {}.padding(16.dp)) {
                        LinkText(url, MaterialTheme.typography.bodyMedium)
                    }
                    HorizontalDivider()
                }
            }
            else -> LazyVerticalGrid(
                GridCells.Fixed(2),
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(shown, key = { it.messageId }) { m ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Column(
                            Modifier.fillMaxWidth().combinedClickable(onLongClick = { onJump(m.messageId) }) {
                                if (hasFile(m)) openFile(ctx, m.mediaPath, m.mimeType) else download(m)
                            }.padding(12.dp),
                        ) {
                            Text(m.fileName.ifBlank { "File" }, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text(MediaFiles.formatSize(m.fileLength), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}
