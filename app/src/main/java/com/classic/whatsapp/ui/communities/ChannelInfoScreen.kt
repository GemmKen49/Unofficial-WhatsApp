package com.classic.whatsapp.ui.communities

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.ui.Avatar
import com.classic.whatsapp.ui.LinkText
import com.classic.whatsapp.ui.PhotoViewerDialog

/** Everything known about a channel: picture, name, verified badge, followers, description, latest post time. */
@Composable
fun ChannelInfoScreen(chatId: String, onBack: () -> Unit) {
    val repo = (LocalContext.current.applicationContext as ClassicApp).repo
    val chat by androidx.compose.runtime.remember(chatId) { repo.chat(chatId) }.collectAsState(initial = null)
    val meta = remember(chatId, chat) { repo.channelMeta(chatId) }
    var photo by remember { mutableStateOf(false) }
    val name = meta?.name?.ifBlank { null } ?: chat?.displayTitle ?: "Channel"

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text("Channel info", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Avatar(chatId, name, Modifier.size(140.dp).clickable { photo = true }, MaterialTheme.typography.displayMedium, full = true)
            Text(name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 12.dp))
            if (meta?.verified == true) Text("Verified channel", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            if ((meta?.subscribers ?: 0L) > 0) {
                Text("${meta?.subscribers} followers", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Description", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val description = meta?.description.orEmpty()
            if (description.isBlank()) Text("No description available.") else LinkText(description, MaterialTheme.typography.bodyLarge)
        }
        chat?.lastTimestamp?.takeIf { it > 0 }?.let { ts ->
            HorizontalDivider()
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Latest post", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(ts)))
            }
        }
    }
    if (photo) PhotoViewerDialog(chatId, name, onDismiss = { photo = false })
}
