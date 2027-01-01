package com.classic.whatsapp.ui.chats

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import kotlin.math.roundToInt
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Person
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.data.personLabel
import com.classic.whatsapp.R
import androidx.compose.ui.res.painterResource
import com.classic.whatsapp.data.ChatEntity
import com.classic.whatsapp.data.MessageEntity
import com.classic.whatsapp.ui.Avatar
import com.classic.whatsapp.ui.formatTime
import kotlinx.coroutines.launch

/** The last chat list shown; only a first frame while the database is read again. */
private var lastChats: List<ChatEntity>? = null
private var lastStatuses: List<MessageEntity> = emptyList()

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ChatsScreen(
    onOpen: (String) -> Unit,
    onStatus: (String) -> Unit,
    onContacts: () -> Unit = {},
    onSettings: () -> Unit = {},
    onOpenInfo: (String) -> Unit = {},
    onOpenGroup: (String) -> Unit = {},
    /** Shows the chats the user hid instead of the normal list (opened from Settings). */
    hiddenOnly: Boolean = false,
    onBack: () -> Unit = {},
    /** The app's navigation bar; the selection toolbar takes its place while chats are selected. */
    bottomBar: @Composable () -> Unit = {},
) {
    val app = LocalContext.current.applicationContext as ClassicApp
    val chats by app.repo.chats.collectAsState(initial = lastChats)
    SideEffect { lastChats = chats }
    val status by app.status.collectAsState()
    val statuses by androidx.compose.runtime.remember(System.currentTimeMillis() / 3_600_000L) { app.repo.statuses() }.collectAsState(initial = lastStatuses)
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val hiddenChats by app.repo.hiddenChats.collectAsState(initial = emptyList())
    var actionsFor by remember { mutableStateOf<ChatEntity?>(null) }
    var actionsMode by remember { mutableStateOf("menu") }
    val pinned by app.settings.pinnedChats.collectAsState()
    var selectedChats by remember { mutableStateOf<Set<String>>(emptySet()) }
    var groupDialog by remember { mutableStateOf(false) }
    var createStatus by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    // Statuses are minimized to a thin row of avatars; a pull-down at the top opens them, the next pull-down reloads.
    // The status strip behaves like a collapsing top bar: scrolling the list up shrinks it first, pulling down at the top opens
    // it before the list moves, and on release it snaps to open or closed. 0 = minimized (avatars in the top bar), 1 = open.
    var headerFraction by remember { mutableFloatStateOf(if (!hiddenOnly && StripMemory.open) 1f else 0f) }
    if (!hiddenOnly) LaunchedEffect(Unit) {
        snapshotFlow { headerFraction }.collect { if (it == 0f || it == 1f) StripMemory.open = it == 1f }
    }
    var topBarPx by remember { mutableIntStateOf(0) }
    val reloadEnabled by remember { derivedStateOf { headerFraction >= 0.99f } }
    val statusGroups = rememberStatusGroups(statuses)
    val headerRead = remember { { headerFraction } }
    SideEffect { lastStatuses = statuses }
    val chatListState = androidx.compose.foundation.lazy.rememberLazyListState()
    // Safety net: when the list has moved away from the top the strip must be closed, whatever the scroll events did.
    LaunchedEffect(Unit) {
        snapshotFlow { (chatListState.firstVisibleItemIndex > 0 || chatListState.firstVisibleItemScrollOffset > 0) && headerFraction > 0f }.collect { stuck ->
            if (stuck) androidx.compose.animation.core.animate(headerFraction, 0f, animationSpec = androidx.compose.animation.core.tween(180)) { v, _ -> headerFraction = v }
        }
    }
    // A message makes its chat jump to the top of the list: when the list was at the top, keep it there (it would stay anchored to the old first chat).
    val topChatId = chats?.filter { !it.hidden || hiddenOnly }?.firstOrNull()?.chatId
    LaunchedEffect(topChatId) {
        if (chatListState.firstVisibleItemIndex <= 1) chatListState.animateScrollToItem(0)
    }
    val selecting = selectedChats.isNotEmpty()
    val ctx = LocalContext.current
    androidx.activity.compose.BackHandler(enabled = selecting) { selectedChats = emptySet() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
      val stripScrollable by remember { derivedStateOf { headerFraction > 0.9f } }
      val stripScrolling = androidx.compose.foundation.gestures.rememberScrollableState { delta ->
          val before = StripMemory.scroll.floatValue.coerceAtMost(StripMemory.maxScroll)
          StripMemory.scroll.floatValue = (before - delta).coerceIn(0f, StripMemory.maxScroll)
          before - StripMemory.scroll.floatValue
      }
      Box(
          Modifier.fillMaxWidth().scrollable(
              state = stripScrolling,
              orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
              enabled = stripScrollable,
          ),
      ) {
        Column {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp).onSizeChanged { topBarPx = it.height },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hiddenOnly) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            if (selecting) {
                Text("${selectedChats.size} selected", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { selectedChats = emptySet() }) { Text("Cancel") }
            } else
            Column(Modifier.weight(1f)) {
                Text(if (hiddenOnly) "Hidden chats" else "Chats", style = MaterialTheme.typography.titleLarge)
                if (!hiddenOnly) Text(status, style = MaterialTheme.typography.bodySmall)
            }
            if (!hiddenOnly && !selecting) {
                IconButton(onClick = onContacts) { Icon(Icons.Default.Person, contentDescription = "Contacts") }
                IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
            }
        }
        // Room for the open strip (its height follows the scroll); the avatars themselves are drawn by StatusMorph on top.
        if (!hiddenOnly) {
            // The height is read while measuring, so the animation only re-lays-out; it does not recompose the screen every frame.
            Box(Modifier.fillMaxWidth().layout { _, constraints ->
                layout(constraints.maxWidth, (STRIP_HEIGHT.roundToPx() * headerFraction).roundToInt()) {}
            })
        }
        }
        if (!hiddenOnly) StatusMorph(statusGroups, headerRead, topBarPx, onOpen = onStatus, onCreate = { createStatus = true }, onHistory = { historyOpen = true }, modifier = Modifier.matchParentSize())
      }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search (name, text or @username)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )

        val list = if (hiddenOnly) hiddenChats else chats
        var refreshing by remember { mutableStateOf(false) }
        val pullState = rememberPullToRefreshState()
        val headerPx = with(androidx.compose.ui.platform.LocalDensity.current) { STRIP_HEIGHT.toPx() }
        val expandConnection = remember(hiddenOnly, headerPx) {
            object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
                var direction = 0f // last drag direction: > 0 opening, < 0 closing
                var closing: kotlinx.coroutines.Job? = null // fold started by an upward flick
                private fun move(dy: Float): Float {
                    val before = headerFraction
                    headerFraction = (headerFraction + dy / headerPx).coerceIn(0f, 1f)
                    return (headerFraction - before) * headerPx
                }
                override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                    if (refreshing) return available // reloading: the list stays put until it has finished
                    if (hiddenOnly || available.y == 0f) return androidx.compose.ui.geometry.Offset.Zero
                    if (source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) { closing?.cancel(); closing = null }
                    if (closing?.isActive == true) return androidx.compose.ui.geometry.Offset.Zero // the flick is already folding it
                    direction = available.y
                    // Scrolling the list up: the open strip folds first, the list only moves afterwards.
                    return if (available.y < 0f && headerFraction > 0f) androidx.compose.ui.geometry.Offset(0f, move(available.y)) else androidx.compose.ui.geometry.Offset.Zero
                }
                override fun onPostScroll(consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                    if (hiddenOnly || available.y <= 0f || headerFraction >= 1f) return androidx.compose.ui.geometry.Offset.Zero
                    // The list is at its top and the finger keeps moving down: the strip opens (and swallows the pull).
                    return androidx.compose.ui.geometry.Offset(0f, move(available.y))
                }
                override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                    if (refreshing) return available
                    if (!hiddenOnly && available.y < -FLICK_PX_PER_S && headerFraction > 0f) {
                        // An upward flick always closes. Not awaited, so the list starts scrolling at once.
                        closing = scope.launch {
                            androidx.compose.animation.core.animate(headerFraction, 0f, animationSpec = androidx.compose.animation.core.tween(180)) { v, _ -> headerFraction = v }
                        }
                    } else settle()
                    return androidx.compose.ui.unit.Velocity.Zero
                }
                override suspend fun onPostFling(consumed: androidx.compose.ui.unit.Velocity, available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                    if (closing?.isActive != true) settle()
                    return androidx.compose.ui.unit.Velocity.Zero
                }
                private suspend fun settle() {
                    if (hiddenOnly || headerFraction <= 0f || headerFraction >= 1f) return
                    // Snap: a pull that already opened a fifth of it opens fully, a fold that already closed a fifth closes fully.
                    val target = if (direction >= 0f) (if (headerFraction > 0.2f) 1f else 0f) else (if (headerFraction < 0.8f) 0f else 1f)
                    androidx.compose.animation.core.animate(headerFraction, target, animationSpec = androidx.compose.animation.core.tween(220)) { v, _ -> headerFraction = v }
                }
            }
        }
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .pullToRefresh(
                    state = pullState,
                    isRefreshing = refreshing,
                    enabled = hiddenOnly || reloadEnabled, // reloading only once the statuses are fully open
                    onRefresh = {
                        refreshing = true
                        scope.launch {
                            app.refreshNow()
                            kotlinx.coroutines.delay(700)
                            refreshing = false
                        }
                    },
                )
                .nestedScroll(expandConnection),
        ) {
        when {
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            list.isEmpty() -> EmptyState(
                if (hiddenOnly) "No hidden chats." else "No conversations yet.\nIncoming messages appear here, or open Contacts to start one.",
            )
            else -> {
                val filtered = if (query.isBlank()) list else list.filter {
                    // "@name" or "name" also finds a chat by the person's WhatsApp username (known from group member lists).
                    val handle = query.trim().removePrefix("@")
                    it.displayTitle.contains(query, ignoreCase = true) || it.lastText.contains(query, ignoreCase = true) ||
                        (handle.isNotEmpty() && app.avatars.usernameOf(it.chatId)?.contains(handle, ignoreCase = true) == true)
                }
                if (filtered.isEmpty()) EmptyState("No matches.")
                else LazyColumn(Modifier.fillMaxSize(), state = chatListState, userScrollEnabled = !refreshing) {
                    // Pinned chats first, then by day; the heading of the part being scrolled stays at the top.
                    val sections = filtered.sortedByDescending { it.chatId in pinned }.groupBy {
                        when {
                            it.chatId in pinned -> "Pinned"
                            it.lastTimestamp > 0 -> com.classic.whatsapp.ui.conversation.dayLabel(it.lastTimestamp)
                            else -> "Earlier"
                        }
                    }
                    sections.forEach { (heading, inSection) ->
                    stickyHeader(key = "heading:$heading") { com.classic.whatsapp.ui.conversation.DayDivider(heading) }
                    items(inSection, key = { it.chatId }) { c ->
                        ChatRow(
                            c,
                            selected = c.chatId in selectedChats,
                            pinned = c.chatId in pinned,
                            onClick = {
                                if (selecting) selectedChats = if (c.chatId in selectedChats) selectedChats - c.chatId else selectedChats + c.chatId
                                else onOpen(c.chatId)
                            },
                            onLongClick = { selectedChats = selectedChats + c.chatId },
                            onAvatar = {
                                when {
                                    selecting -> selectedChats = if (c.chatId in selectedChats) selectedChats - c.chatId else selectedChats + c.chatId
                                    c.chatId.endsWith("@newsletter") -> onOpen(c.chatId)
                                    else -> com.classic.whatsapp.ui.PersonCard.show(c.chatId, c.displayTitle.ifBlank { "Unknown" })
                                }
                            },
                        )
                    }
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.TopCenter)) { PullToRefreshDefaults.Indicator(state = pullState, isRefreshing = refreshing) }
        }
        val chosen = (if (hiddenOnly) hiddenChats else chats.orEmpty()).filter { it.chatId in selectedChats }
        if (selecting) {
            SelectionBar(
                chosen,
                pinned = pinned,
                onDone = { selectedChats = emptySet() },
                onDialog = { mode, chat -> actionsMode = mode; actionsFor = chat },
                onCreateGroup = { groupDialog = true },
            )
        } else bottomBar()
    }

    actionsFor?.let { ChatActionsDialog(it, onDismiss = { actionsFor = null }, initialMode = actionsMode) }
    if (createStatus) com.classic.whatsapp.ui.status.CreateStatusDialog { createStatus = false }
    if (historyOpen) com.classic.whatsapp.ui.status.StatusHistoryDialog { historyOpen = false }

    if (groupDialog) {
        var subject by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!busy) groupDialog = false },
            title = { Text("New group with ${selectedChats.size} chat(s)") },
            text = {
                OutlinedTextField(value = subject, onValueChange = { subject = it.take(100) }, singleLine = true, label = { Text("Group name") })
            },
            confirmButton = {
                TextButton(enabled = subject.isNotBlank() && !busy, onClick = {
                    busy = true
                    val members = selectedChats.toList()
                    scope.launch {
                        try {
                            val id = app.messaging.createGroup(subject.trim(), members)
                            groupDialog = false
                            selectedChats = emptySet()
                            onOpen(id)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.widget.Toast.makeText(ctx, e.message ?: "Could not create the group", android.widget.Toast.LENGTH_LONG).show()
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(if (busy) "Creating…" else "Create") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { groupDialog = false }) { Text("Cancel") } },
        )
    }

}

private class StatusGroups(val mine: List<MessageEntity>, val others: List<Map.Entry<String, List<MessageEntity>>>)

/** My statuses and everyone else's grouped per person (whatever id they used), unseen first, then newest. */
@Composable
private fun rememberStatusGroups(all: List<MessageEntity>): StatusGroups {
    val app = LocalContext.current.applicationContext as ClassicApp
    return remember(all) {
        val statuses = com.classic.whatsapp.ui.status.dedupeStatuses(all, app.avatars::personKey)
        StatusGroups(
            mine = statuses.filter { it.fromMe },
            others = statuses.filter { !it.fromMe }.groupBy { app.avatars.personKey(it.senderId) }.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, List<MessageEntity>>> { e -> e.value.any { !it.incomingRead } }
                        .thenByDescending { e -> e.value.maxOf { it.timestamp } },
                ),
        )
    }
}

/** The status strip as it was left, for as long as the app stays open (cleared when it is started again). */
internal object StripMemory {
    var open = false
    val scroll = mutableFloatStateOf(0f)
    var maxScroll = 0f

    fun reset() {
        open = false
        scroll.floatValue = 0f
    }
}

private val MINI_AVATAR = 26.dp
private val FULL_AVATAR = 52.dp
private val SLOT_WIDTH = 64.dp

/**
 * The status avatars, small and overlapping in the middle of the top bar when minimized, large and labelled below the title
 * when open. Every avatar is laid out once at full size and only moved and scaled while drawing, along a straight line
 * between its two places. So an animation frame recomposes nothing and nothing is squeezed or clipped on the way.
 */
@Composable
private fun StatusMorph(
    groups: StatusGroups,
    fraction: () -> Float,
    topBarPx: Int,
    onOpen: (String) -> Unit,
    onCreate: () -> Unit,
    onHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (topBarPx == 0) return
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outlineVariant
    val density = androidx.compose.ui.platform.LocalDensity.current
    val open by remember(fraction) { derivedStateOf { fraction() > 0.9f } }
    val mine = groups.mine
    val others = groups.others
    var menu by remember { mutableStateOf(false) }
    var scroll by StripMemory.scroll

    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth.toFloat()
        fun px(dp: androidx.compose.ui.unit.Dp) = with(density) { dp.toPx() }
        val mini = px(MINI_AVATAR)
        val full = px(FULL_AVATAR)
        val miniStep = mini - px(9.dp)
        val inMiniRow = others.size.coerceAtMost(5)
        val miniFirstX = (width - mini - (inMiniRow - 1).coerceAtLeast(0) * miniStep) / 2f + mini / 2f
        val miniY = topBarPx / 2f
        val openY = topBarPx + px(8.dp) + full / 2f
        val myX = px(12.dp) + px(SLOT_WIDTH) / 2f
        val dividerX = px(12.dp) + px(SLOT_WIDTH) + px(12.dp)
        val firstOtherX = dividerX + px(1.dp) + px(12.dp) + px(SLOT_WIDTH) / 2f
        val otherStep = px(SLOT_WIDTH) + px(12.dp)
        val content = if (others.isEmpty()) width else firstOtherX + (others.size - 1) * otherStep + px(SLOT_WIDTH) / 2f + px(12.dp)
        val maxScroll = (content - width).coerceAtLeast(0f)
        SideEffect { StripMemory.maxScroll = maxScroll }

        // Places a full-size item (avatar centre at SLOT_WIDTH/2, FULL_AVATAR/2) for the current fraction.
        fun Modifier.travel(miniX: Float, openX: Float, fade: (Float) -> Float) =
            wrapContentSize(Alignment.TopStart, unbounded = true).graphicsLayer {
                val f = fraction().coerceIn(0f, 1f)
                val scale = androidx.compose.ui.util.lerp(mini / full, 1f, f)
                val x = androidx.compose.ui.util.lerp(miniX, openX - scroll.coerceAtMost(maxScroll), f)
                val y = androidx.compose.ui.util.lerp(miniY, openY, f)
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                scaleX = scale
                scaleY = scale
                translationX = x - scale * SLOT_WIDTH.toPx() / 2f
                translationY = y - scale * FULL_AVATAR.toPx() / 2f
                alpha = fade(f)
            }
        // "My status" and the divider are not in the minimized row: they fade in late, clear of the title.
        val late: (Float) -> Float = { ((it - 0.6f) / 0.4f).coerceIn(0f, 1f) }

        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.travel(miniFirstX, myX, late).width(SLOT_WIDTH).then(if (open) Modifier.clickable { menu = true } else Modifier),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(FULL_AVATAR)) {
                    Box(
                        Modifier.fillMaxSize()
                            .border(if (mine.isNotEmpty()) 2.dp else 1.dp, if (mine.isNotEmpty()) primary else outline, CircleShape)
                            .padding(5.dp),
                    ) { Avatar(mine.lastOrNull()?.senderId ?: "me", "You", Modifier.fillMaxSize()) }
                    Box(Modifier.align(Alignment.BottomEnd).size(20.dp).clip(CircleShape).background(primary), contentAlignment = Alignment.Center) {
                        Text("+", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
                    }
                }
                Text("My status", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Add status") }, onClick = { menu = false; onCreate() })
                    DropdownMenuItem(
                        text = { Text("View status") },
                        enabled = mine.isNotEmpty(), // greyed out when there is nothing to view
                        onClick = { menu = false; onOpen(mine.last().senderId) },
                    )
                    DropdownMenuItem(text = { Text("Status history") }, onClick = { menu = false; onHistory() })
                }
            }
            if (others.isNotEmpty()) {
                Box(
                    Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                        .graphicsLayer {
                            val f = fraction().coerceIn(0f, 1f)
                            translationX = dividerX - scroll.coerceAtMost(maxScroll)
                            translationY = androidx.compose.ui.util.lerp(miniY, openY, f) - full / 2f
                            alpha = late(f)
                        }
                        .height(FULL_AVATAR).width(1.dp).background(outline),
                )
            }
            others.forEachIndexed { i, e ->
                key(e.key) {
                    val extra = i >= 5 // beyond the five in the minimized row: they fade in
                    val unseen = e.value.any { !it.incomingRead }
                    val newest = e.value.maxByOrNull { it.timestamp }!!
                    val name = newest.senderName.ifBlank { newest.senderId.substringBefore('@') }
                    Column(
                        Modifier.travel(miniFirstX + i.coerceAtMost(4) * miniStep, firstOtherX + i * otherStep) { f -> if (extra) late(f) else 1f }
                            .width(SLOT_WIDTH),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(FULL_AVATAR).clip(CircleShape).background(MaterialTheme.colorScheme.surface)
                                .then(if (open) Modifier.clickable { onOpen(newest.senderId) } else Modifier)
                                .border(if (unseen) 3.dp else 1.dp, if (unseen) primary else outline, CircleShape)
                                .padding(5.dp),
                        ) { Avatar(newest.senderId, name, Modifier.fillMaxSize()) }
                        Text(name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp).graphicsLayer { val f = fraction(); alpha = f * f })
                    }
                }
            }
        }
    }
}

private val STRIP_HEIGHT = 96.dp
private const val FLICK_PX_PER_S = 200f

@Composable
private fun EmptyState(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(c: ChatEntity, onClick: () -> Unit, onLongClick: () -> Unit, onAvatar: () -> Unit, selected: Boolean = false, pinned: Boolean = false) {
    val unread = c.unread > 0
    val label = chatLabel(c)
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(
            c.chatId,
            label,
            Modifier.padding(end = 12.dp).size(48.dp).combinedClickable(onClick = onAvatar, onLongClick = onLongClick),
        )
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (unread) FontWeight.Bold else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            com.classic.whatsapp.ui.MentionPreview(
                c.lastText,
                MaterialTheme.typography.bodyMedium.copy(
                    color = if (unread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (unread) FontWeight.Medium else null,
                ),
            )
        }
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 12.dp)) {
            Text(
                com.classic.whatsapp.ui.formatListTime(c.lastTimestamp),
                style = MaterialTheme.typography.labelSmall,
                color = if (unread) UnreadGreen else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (pinned && !unread) Text("📌", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
            if (unread) {
                Box(
                    Modifier.padding(top = 4.dp).defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                        .background(UnreadGreen, CircleShape).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (c.unread > 99) "99+" else c.unread.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

/** Actions for the selected chats, shown where the navigation bar normally is. */
@Composable
private fun SelectionBar(
    chats: List<ChatEntity>,
    pinned: Set<String>,
    onDone: () -> Unit,
    onDialog: (String, ChatEntity) -> Unit,
    onCreateGroup: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as ClassicApp
    val saved by app.repo.savedContacts.collectAsState(initial = emptyList())
    var confirm by remember { mutableStateOf<String?>(null) }
    val one = chats.singleOrNull()
    val allPinned = chats.isNotEmpty() && chats.all { it.chatId in pinned }
    val allMuted = chats.isNotEmpty() && chats.all { it.mutedUntil > System.currentTimeMillis() }
    val allHidden = chats.isNotEmpty() && chats.all { it.hidden }

    NavigationBar {
        @Composable
        fun action(icon: Int, label: String, onClick: () -> Unit) = NavigationBarItem(
            selected = false,
            enabled = chats.isNotEmpty(),
            onClick = onClick,
            icon = { Icon(painterResource(icon), contentDescription = null) },
            label = { Text(label, maxLines = 1) },
        )
        action(R.drawable.ic_push_pin, if (allPinned) "Unpin" else "Pin") {
            app.settings.setPinned(chats.map { it.chatId }, !allPinned)
            onDone()
        }
        action(if (allMuted) R.drawable.ic_notifications else R.drawable.ic_notifications_off, if (allMuted) "Unmute" else "Mute") {
            when {
                allMuted -> { app.appScope.launch { chats.forEach { app.repo.setMuted(it.chatId, 0L) } }; onDone() }
                one != null -> { onDialog("mute", one); onDone() }
                else -> confirm = "mute"
            }
        }
        if (one != null) {
            val isPerson = !one.isGroup && !one.chatId.endsWith("@newsletter")
            val isContact = saved.any { it.jid == one.chatId }
            if (isPerson && !isContact) action(R.drawable.ic_person_add, "Add") { onDialog("addcontact", one); onDone() }
            else action(R.drawable.ic_edit, "Rename") { onDialog("rename", one); onDone() }
        }
        action(if (allHidden) R.drawable.ic_visibility else R.drawable.ic_visibility_off, if (allHidden) "Unhide" else "Hide") {
            app.appScope.launch { chats.forEach { if (allHidden) app.repo.unhide(it.chatId) else app.repo.hide(it.chatId) } }
            onDone()
        }
        action(R.drawable.ic_delete, "Delete") {
            if (one != null) { onDialog("delete", one); onDone() } else confirm = "delete"
        }
        if (chats.isNotEmpty() && chats.all { !it.isGroup && it.chatId.endsWith("@s.whatsapp.net") }) {
            action(R.drawable.ic_group_add, "Group", onCreateGroup)
        }
    }

    if (confirm == "mute") com.classic.whatsapp.ui.MuteDialog(chats.map { it.chatId }, onDismiss = { confirm = null }, onMuted = onDone)
    if (confirm == "delete") AlertDialog(
        onDismissRequest = { confirm = null },
        title = { Text("Delete ${chats.size} chats?") },
        text = { Text("Deletes the messages and downloaded media on this device only.") },
        confirmButton = {
            TextButton(onClick = {
                app.appScope.launch { chats.forEach { app.repo.delete(it.chatId) } }
                confirm = null
                onDone()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
    )
}

/** A person's row title: name, else number, else @username, else "Unknown". Groups and channels keep theirs. */
@Composable
private fun chatLabel(c: ChatEntity): String {
    if (c.isGroup || c.chatId.endsWith("@newsletter")) return c.displayTitle.ifBlank { "Unknown" }
    val avatars = (LocalContext.current.applicationContext as ClassicApp).avatars
    return avatars.personLabel(c.chatId, c.customName.ifBlank { c.title })
}

private val UnreadGreen = Color(0xFF25D366)
