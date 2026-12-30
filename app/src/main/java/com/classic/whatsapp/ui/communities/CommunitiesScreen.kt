package com.classic.whatsapp.ui.communities

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import com.classic.whatsapp.ui.conversation.rememberBitmap
import com.classic.whatsapp.ClassicApp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.classic.whatsapp.data.ChatEntity
import com.classic.whatsapp.messaging.Community
import com.classic.whatsapp.messaging.CommunityGroup
import com.classic.whatsapp.ui.Avatar
import com.classic.whatsapp.ui.formatTime
import kotlinx.coroutines.launch

/**
 * Communities (browse only; tap a group to open it) with the followed channels as a collapsible row of cards pinned at
 * the bottom; a card with new posts is highlighted.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommunitiesScreen(
    onOpenChat: (String) -> Unit,
    onOpenCommunityInfo: (String) -> Unit = {},
    onOpenChannel: (String) -> Unit,
    vm: CommunitiesViewModel = viewModel(),
) {
    val ui by vm.state.collectAsState()
    val channelChats by vm.channelChats.collectAsState()
    val channelsOpen by vm.channelsExpanded.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { vm.loadIfNeeded() }

    val channels = channelChats.sortedWith(
        compareByDescending<ChatEntity> { it.unread > 0 }.thenByDescending { it.lastTimestamp },
    )
    val unreadTotal = channels.sumOf { it.unread }
    val showChannels = channels.isNotEmpty()
    val list = ui.communities

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Communities", style = MaterialTheme.typography.titleLarge)
                val saved = list != null && !ui.live
                if (ui.loading && saved) Text("Updating…", style = MaterialTheme.typography.labelSmall)
                else if (saved) Text("Showing saved data", style = MaterialTheme.typography.labelSmall)
            }
        }
        // Communities take the space above; the Channels cards are pinned at the bottom (collapsible).
        PullToRefreshBox(
            isRefreshing = ui.loading,
            onRefresh = { vm.refresh() },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            when {
                list == null && ui.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                list == null -> Message((ui.error ?: "Waiting for connection…") + "\n\nPull down to try again.")
                list.isEmpty() -> Message("You are not in any community.")
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(list, key = { it.id }) { c ->
                        CommunityBlock(
                            modifier = Modifier.animateItem(),
                            c = c,
                            expanded = c.id in ui.expanded,
                            groups = ui.groups[c.id],
                            loading = c.id in ui.loadingGroups,
                            error = ui.groupErrors[c.id],
                            onInfo = { onOpenCommunityInfo(c.id) },
                            onToggle = { vm.toggle(c.id) },
                            onRetry = { vm.loadGroups(c.id) },
                            onOpen = { g -> scope.launch { onOpenChat(vm.chatFor(g)) } },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
        if (showChannels) ChannelsRow(channels, unreadTotal, channelsOpen, vm::toggleChannels, onOpenChannel)
    }
}

/** Collapsible "Channels" section: a row of cards, one per followed channel; a card with new posts is highlighted. */
@Composable
private fun ChannelsRow(
    channels: List<ChatEntity>,
    unreadTotal: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpen: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Channels", style = MaterialTheme.typography.titleMedium)
                Text(if (unreadTotal > 0) "New posts" else "${channels.size} followed", style = MaterialTheme.typography.bodySmall)
            }
            if (unreadTotal > 0) CountBadge(unreadTotal, Modifier.padding(end = 12.dp))
            Text(if (expanded) "▲" else "▼", style = MaterialTheme.typography.labelMedium)
        }
        if (expanded) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(channels, key = { it.chatId }) { c -> ChannelTile(c) { onOpen(c.chatId) } }
            }
        }
    }
}

/** Avatar on top, name, and below it the picture of the newest post (or its first lines of text). */
@Composable
private fun ChannelTile(chat: ChatEntity, onClick: () -> Unit) {
    val app = LocalContext.current.applicationContext as ClassicApp
    val latest by remember(chat.chatId) { app.repo.latestPost(chat.chatId) }.collectAsState(initial = null)
    val unread = chat.unread > 0
    Card(
        onClick = onClick,
        modifier = Modifier.width(150.dp),
        colors = if (unread) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                Avatar(chat.chatId, chat.displayTitle, Modifier.size(52.dp))
                if (unread) CountBadge(chat.unread, Modifier.align(Alignment.TopEnd))
            }
            Text(
                chat.displayTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (unread) FontWeight.Bold else null,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
            val post = latest
            val bmp = if (post != null && post.thumbPath.isNotBlank()) rememberBitmap(post.thumbPath, 400) else null
            Box(
                Modifier.padding(top = 8.dp).fillMaxWidth().height(72.dp)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.5f), RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    bmp != null -> Image(bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)))
                    post != null && post.text.isNotBlank() -> Text(
                        post.text,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(6.dp),
                    )
                    else -> Text("No posts yet", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    // Scrollable, so the pull-down refresh also works on this screen.
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun CommunityBlock(
    modifier: Modifier = Modifier,
    c: Community,
    expanded: Boolean,
    groups: List<CommunityGroup>?,
    loading: Boolean,
    error: String?,
    onInfo: () -> Unit,
    onToggle: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (CommunityGroup) -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(c.id, c.name.ifBlank { "Community" }, Modifier.padding(end = 12.dp).size(44.dp).clickable(onClick = onInfo))
            Column(Modifier.weight(1f)) {
                Text(c.name.ifBlank { "Community" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    groups?.let { "${it.size} group(s)" } ?: "Tap to show groups",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(if (expanded) "▲" else "▼", style = MaterialTheme.typography.labelMedium)
        }
        if (expanded) {
            when {
                groups != null -> groups.forEach { g -> GroupRow(g, onClick = { onOpen(g) }) }
                loading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                }
                error != null -> Column(Modifier.padding(horizontal = 32.dp, vertical = 8.dp)) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onRetry) { Text("Retry") }
                }
            }
        }
    }
}

@Composable
private fun GroupRow(g: CommunityGroup, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 32.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)) {
        Text(
            g.name.ifBlank { "Group" },
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val tag = when {
            g.announcement -> "Announcements"
            g.general -> "General"
            else -> "Group"
        }
        Text(
            if (g.members > 0) "$tag · ${g.members} members" else tag,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
