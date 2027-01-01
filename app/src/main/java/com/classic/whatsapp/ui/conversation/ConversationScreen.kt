package com.classic.whatsapp.ui.conversation

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.Notifier
import com.classic.whatsapp.R
import com.classic.whatsapp.data.*
import com.classic.whatsapp.ui.chats.ChatActionItems
import com.classic.whatsapp.ui.chats.ChatActionsDialog
import com.classic.whatsapp.ui.Avatar
import com.classic.whatsapp.ui.LinkText
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.geometry.Rect
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import com.classic.whatsapp.data.Reactions
import com.classic.whatsapp.ui.formatTime
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** WhatsApp's read-receipt blue, fixed on purpose (independent of the dynamic theme colours). */
private val ReadBlue = Color(0xFF53BDEB)
private val MEDIA_KINDS = setOf("image", "video", "document", "audio")

private fun canReply(m: MessageEntity) = m.kind != "deleted" && m.status != STATUS_SENDING && m.status != STATUS_FAILED

internal fun hasFile(m: MessageEntity) = m.mediaPath.isNotBlank() && File(m.mediaPath).exists()

internal fun canForward(m: MessageEntity) =
    (m.kind == "text" && m.text.isNotBlank()) || (m.kind in MEDIA_KINDS && hasFile(m))

private fun mmss(secs: Long) = "%d:%02d".format(secs / 60, secs % 60)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ConversationScreen(
    chatId: String,
    onBack: () -> Unit,
    onViewMedia: (String) -> Unit = {},
    onOpenInfo: (String) -> Unit = {},
    onOpenStatus: (String) -> Unit = {},
    onOpenGroup: (String) -> Unit = {},
) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    val repo = app.repo
    val messages by androidx.compose.runtime.remember(chatId) { repo.messages(chatId) }.collectAsState(initial = emptyList())
    val chat by androidx.compose.runtime.remember(chatId) { repo.chat(chatId) }.collectAsState(initial = null as ChatEntity?)
    val startCall = com.classic.whatsapp.calls.rememberCallStarter()
    var callMenu by remember { mutableStateOf(false) }
    val foreground by repo.foreground.collectAsState()
    val downloading by repo.downloading.collectAsState()
    val error by repo.lastError.collectAsState()
    val share by app.pendingShare.collectAsState()
    val voiceState by app.voice.state.collectAsState()
    val playerState by app.player.state.collectAsState()
    val scope = rememberCoroutineScope()

    // Drafts (text and attachments with captions) are restored here and saved again whenever they change.
    val savedDraft = remember(chatId) { com.classic.whatsapp.data.Drafts.load(ctx, chatId) }
    var draft by remember(chatId) { mutableStateOf(savedDraft.text) }
    // The field keeps its own selection so the cursor can be moved (to the end after a mention is inserted).
    var draftValue by remember(chatId) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(savedDraft.text, androidx.compose.ui.text.TextRange(savedDraft.text.length))) }
    LaunchedEffect(draft) {
        if (draftValue.text != draft) draftValue = androidx.compose.ui.text.input.TextFieldValue(draft, androidx.compose.ui.text.TextRange(draft.length))
    }
    var mentionAllPicked by remember(chatId) { mutableStateOf(false) }
    var attach by remember(chatId) { mutableStateOf<List<PendingFile>>(savedDraft.files) }
    val captions = remember(chatId) { mutableStateMapOf<String, String>().apply { putAll(savedDraft.captions) } }
    var attachIdx by remember { mutableIntStateOf(0) }
    var captionSeed by remember { mutableStateOf("") }
    var attachMenu by remember { mutableStateOf(false) }
    var showPoll by remember { mutableStateOf(false) }
    var showStickers by remember { mutableStateOf(false) }
    var emojiFor by remember { mutableStateOf<MessageEntity?>(null) }
    var reactionsFor by remember { mutableStateOf<MessageEntity?>(null) }
    var showActions by remember { mutableStateOf(false) }
    var optionsMenu by remember { mutableStateOf(false) }
    var actionsMode by remember { mutableStateOf("menu") }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var replyTo by remember { mutableStateOf<MessageEntity?>(null) }
    val typingMap by repo.typing.collectAsState()
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<MessageEntity>>(emptyList()) }
    var resultIdx by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<MessageEntity?>(null) }
    var infoFor by remember { mutableStateOf<MessageEntity?>(null) }
    var reactFor by remember { mutableStateOf<MessageEntity?>(null) }
    var moreMenu by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Pair<MessageEntity, Rect?>?>(null) }
    var selectableFor by remember { mutableStateOf<MessageEntity?>(null) }
    var flashId by remember { mutableStateOf<String?>(null) }
    var flashAlbum by remember { mutableStateOf<String?>(null) } // a quoted stacked set: all its pictures light up
    LaunchedEffect(flashId) {
        if (flashId != null) {
            delay(1600)
            flashId = null
            flashAlbum = null
        }
    }
    var listBounds by remember { mutableStateOf<Rect?>(null) }

    // Auto-scroll rule: a new message scrolls the list to the newest one only if you were already at the bottom
    // (or you sent it yourself); while you are reading older messages the list stays where it is.
    val listState = rememberLazyListState()
    val imeVisibleState = rememberUpdatedState(WindowInsets.isImeVisible)
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val showJump by remember { derivedStateOf { listState.firstVisibleItemIndex > 3 } }

    // ---- group: members (for @mentions and the "from" filter), pins, search filters ----
    val isGroupChat = chat?.isGroup == true
    var members by remember(chatId) { mutableStateOf<List<com.classic.whatsapp.messaging.GroupMemberInfo>>(emptyList()) }
    var groupLocked by remember(chatId) { mutableStateOf(false) }
    LaunchedEffect(chatId, isGroupChat) {
        if (isGroupChat) {
            runCatching { app.messaging.groupDetails(chatId) }.getOrNull()?.let { members = it.members; groupLocked = it.locked }
        }
    }
    val ownJid by produceState("") { value = runCatching { app.messaging.ownJid() }.getOrDefault("") }
    val knownNames = remember(messages) {
        messages.filter { cleanName(it.senderName).isNotBlank() }.associate { userOf(it.senderId) to cleanName(it.senderName) }
    }
    fun memberName(mem: com.classic.whatsapp.messaging.GroupMemberInfo) =
        realName(knownNames[userOf(mem.jid)])
            ?: if (mem.phone.isNotBlank()) "+${mem.phone}" else if (mem.username.isNotBlank()) "@${mem.username.removePrefix("@")}" else "Unknown"
    val mentionNames = remember(members, knownNames) { members.associate { userOf(it.jid) to memberName(it) } + knownNames }
    val mentionPicks = remember(chatId) { mutableStateMapOf<String, String>() } // "@Name" -> jid
    val mentionToken = remember(draft) { Regex("(?:^|\\s)@([^\\s@]*)$").find(draft) }
    val me = remember(ownJid, members) {
        val own = userOf(ownJid)
        setOf(own) + members.filter { own.isNotEmpty() && it.phone == own }.map { userOf(it.jid) }
    }
    val isAdminMe = remember(members, me) { members.any { userOf(it.jid) in me && (it.isAdmin || it.isSuperAdmin) } }
    // WhatsApp: when only admins may edit group settings, only admins may pin.
    val canPin = isGroupChat && (!groupLocked || isAdminMe)

    // A chain is consecutive messages of one sender (not me), at most 20; only its first message shows name and picture.
    val chainStarts = remember(messages) {
        val starts = HashSet<String>()
        var prev: MessageEntity? = null
        var count = 0
        for (x in messages) {
            val p0 = prev
            if (p0 != null && !x.fromMe && !p0.fromMe && p0.senderId == x.senderId && count < 20) count++ else { starts += x.messageId; count = 1 }
            prev = x
        }
        starts
    }
    val pinnedRaw by androidx.compose.runtime.remember(chatId) { repo.pinned(chatId) }.collectAsState(initial = emptyList())
    val pinClock by produceState(System.currentTimeMillis()) { while (true) { delay(20_000); value = System.currentTimeMillis() } }
    val pinnedMessages = remember(pinnedRaw, pinClock) { pinnedRaw.filter { it.pinnedUntil > pinClock } }
    var pinFor by remember { mutableStateOf<MessageEntity?>(null) }

    var fromFilter by remember { mutableStateOf<String?>(null) }
    var dateFilter by remember { mutableStateOf<java.time.LocalDate?>(null) }
    var mentionFilter by remember { mutableStateOf(false) }
    var mediaFilter by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query, searching, fromFilter, dateFilter, mentionFilter, mediaFilter) {
        if (!searching) { results = emptyList(); return@LaunchedEffect }
        delay(250)
        val filtered = fromFilter != null || dateFilter != null || mentionFilter || mediaFilter != null
        val base = if (query.isBlank() && filtered) messages else repo.searchMessages(chatId, query)
        results = base.filter { m ->
            (fromFilter == null || if (fromFilter == "me") m.fromMe else (!m.fromMe && app.avatars.personKey(m.senderId) == app.avatars.personKey(fromFilter!!))) &&
                (dateFilter == null || localDateOf(m.timestamp) == dateFilter) &&
                (!mentionFilter || m.mentions.split(',').any { userOf(it) in me || it == "*all" }) &&
                (mediaFilter == null || matchesMedia(m, mediaFilter!!))
        }
        resultIdx = results.lastIndex
    }
    val currentHit = if (searching) results.getOrNull(resultIdx) else null
    LaunchedEffect(currentHit?.messageId) {
        val hit = currentHit ?: return@LaunchedEffect
        val idx = messages.indexOfFirst { it.messageId == hit.messageId }
        if (idx >= 0) listState.animateScrollToItem(messages.lastIndex - idx)
    }

    // Numbers and usernames of group members are only known from the group's member list: remember them for Contact info.
    LaunchedEffect(chatId) {
        if (!chatId.endsWith("@g.us")) return@LaunchedEffect
        try {
            repo.groupDetails(chatId).members.forEach { app.avatars.rememberPerson(it.jid, it.phone, it.username) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // offline: numbers just stay unknown
        }
    }
    var lastNewestId by remember(chatId) { mutableStateOf<String?>(null) }
    val newest = messages.lastOrNull()
    // Set while a scroll to the newest message is unfinished: a further message cancels the animation half way, and the
    // position alone would then look as if the reader had scrolled up. Only the reader's own drag clears it early.
    var catchingUp by remember(chatId) { mutableStateOf(false) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect {
            if (it is androidx.compose.foundation.interaction.DragInteraction.Start) catchingUp = false
        }
    }
    val latestMessages by rememberUpdatedState(messages)
    DisposableEffect(chatId) {
        onDispose {
            val all = latestMessages
            if (all.isNotEmpty()) {
                val index = listState.firstVisibleItemIndex
                val offset = listState.firstVisibleItemScrollOffset
                val first = all.getOrNull(all.lastIndex - index)
                if (first == null || (index == 0 && offset == 0)) ScrollMemory.at.remove(chatId)
                else ScrollMemory.at[chatId] = first.messageId to offset
            }
        }
    }
    LaunchedEffect(chatId, messages.isNotEmpty()) {
        val (id, offset) = ScrollMemory.at[chatId] ?: return@LaunchedEffect
        if (messages.isEmpty()) return@LaunchedEffect
        val idx = messages.indexOfFirst { it.messageId == id }
        if (idx >= 0 && ChatJump.target?.first != chatId) {
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            listState.scrollToItem(messages.lastIndex - idx, offset)
        }
        ScrollMemory.at.remove(chatId)
    }
    LaunchedEffect(ChatJump.target, messages.size) {
        val (chatOf, id) = ChatJump.target ?: return@LaunchedEffect
        if (chatOf != chatId || messages.isEmpty()) return@LaunchedEffect
        val idx = messages.indexOfFirst { it.messageId == id || it.albumId == id }
        if (idx >= 0) {
            // Let the first layout settle, or its own positioning would win.
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            catchingUp = false
            flashId = messages[idx].messageId
            listState.scrollToItem(messages.lastIndex - idx)
        }
        ChatJump.target = null
    }
    LaunchedEffect(newest?.messageId) {
        val n = newest ?: return@LaunchedEffect
        val prev = lastNewestId
        lastNewestId = n.messageId
        if (prev == null || prev == n.messageId) return@LaunchedEffect
        val prevIdx = messages.indexOfLast { it.messageId == prev }
        val rekeyed = prevIdx < 0 // e.g. a pending message got its real id: not a new message
        val added = if (rekeyed) 0 else messages.lastIndex - prevIdx
        val atBottom = listState.firstVisibleItemIndex <= added // the old newest message has moved down by `added`
        // Going to a particular message, or back to where the chat was left, instead.
        if (ChatJump.target?.first == chatId || chatId in ScrollMemory.at) return@LaunchedEffect
        if (atBottom || catchingUp || (!rekeyed && n.fromMe)) {
            catchingUp = true
            listState.animateScrollToItem(0)
            catchingUp = false
        }
    }

    // "N unread messages" divider: remember where the unread ones started before they are marked read.
    var unreadDivider by remember(chatId) { mutableStateOf<Pair<String, Int>?>(null) }
    var dividerChecked by remember(chatId) { mutableStateOf(false) }

    // With many unread messages open the chat at the divider instead of the bottom.
    LaunchedEffect(unreadDivider, messages.isNotEmpty()) {
        val d = unreadDivider ?: return@LaunchedEffect
        if (d.second < 6 || messages.isEmpty()) return@LaunchedEffect // few unread: they are on screen anyway
        val idx = messages.indexOfFirst { it.messageId == d.first }
        if (idx < 0) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
        val h = listState.layoutInfo.viewportSize.height
        // Reversed list (bottom = newest): a negative offset lifts the divider towards the top of the screen.
        listState.scrollToItem(messages.lastIndex - idx, -(h * 0.7f).toInt())
    }

    // Autosave the draft shortly after every change; it is removed once text and attachments are both empty.
    LaunchedEffect(chatId, draft, attach, captions.toMap(), editing) {
        delay(400)
        if (editing == null) com.classic.whatsapp.data.Drafts.save(ctx, chatId, draft, attach, captions.toMap())
    }

    val selecting = selected.isNotEmpty()
    val selectedMessages = messages.filter { it.messageId in selected }

    // Take over files/text shared or forwarded here once this chat was chosen as the target.
    LaunchedEffect(share, chatId) {
        val s = share
        if (s != null && s.target == chatId) {
            if (s.files.isNotEmpty()) {
                attach = attach + s.files
                if (s.text.isNotBlank()) captions[s.files.first().path] = s.text
                attachIdx = 0
            } else if (s.text.isNotBlank()) {
                draft = s.text
            }
            app.pendingShare.value = null
        }
    }

    // While this chat is visible: acknowledge incoming messages (read receipts) and clear unread.
    LaunchedEffect(chatId, foreground) {
        if (foreground) repo.openChat(chatId) else repo.closeChat()
    }
    LaunchedEffect(chatId, foreground, messages.size) {
        if (foreground) {
            if (!dividerChecked) {
                dividerChecked = true
                val pending = repo.unreadSnapshot(chatId).filter { it.kind != "deleted" }
                if (pending.isNotEmpty()) unreadDivider = pending.minBy { it.timestamp }.messageId to pending.size
            }
            repo.markConversationRead(chatId)
            Notifier.cancel(ctx, chatId)
        }
    }
    DisposableEffect(chatId) { onDispose { repo.closeChat() } }

    // Recording must not continue in the background (and "Ask every time" revokes the permission there).
    LaunchedEffect(foreground) {
        if (!foreground && app.voice.state.value is VoiceState.Recording) app.voice.stop()
    }

    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val added = withContext(Dispatchers.IO) { uris.mapNotNull { MediaFiles.importUri(ctx, it) } }
            attach = attach + added
            attachIdx = attach.lastIndex.coerceAtLeast(0)
        }
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val added = withContext(Dispatchers.IO) { uris.mapNotNull { MediaFiles.importUri(ctx, it) } }
            attach = attach + added
            attachIdx = attach.lastIndex.coerceAtLeast(0)
        }
    }

    fun startRecording() {
        try {
            app.player.stop()
            app.voice.start(chatId)
        } catch (e: Exception) {
            Toast.makeText(ctx, "Cannot start recording", Toast.LENGTH_SHORT).show()
        }
    }
    // The permission is checked on every tap and never remembered, so "Ask every time" works.
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else Toast.makeText(ctx, "Microphone permission denied", Toast.LENGTH_SHORT).show()
    }
    fun onMicClick() {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun playAudio(m: MessageEntity) {
        scope.launch {
            val path = if (hasFile(m)) m.mediaPath else {
                repo.downloadMedia(chatId, m.messageId)
                repo.mediaPath(chatId, m.messageId)
            }
            if (path != null) app.player.toggle(m.messageId, path)
        }
    }

    fun toggleSelect(id: String) {
        selected = if (id in selected) selected - id else selected + id
    }

    fun onTap(m: MessageEntity) {
        when {
            selecting -> toggleSelect(m.messageId)
            m.status == STATUS_FAILED -> scope.launch { repo.retry(chatId, m.messageId) }
            m.kind == "audio" -> playAudio(m)
            m.kind == "image" || m.kind == "video" -> {
                if (hasFile(m)) onViewMedia(m.messageId)
                else if (!m.fromMe) scope.launch { repo.downloadMedia(chatId, m.messageId) }
            }
            m.kind == "sticker" -> if (!hasFile(m) && !m.fromMe) scope.launch { repo.downloadMedia(chatId, m.messageId) }
            m.kind == "document" -> {
                if (hasFile(m)) openFile(ctx, m.mediaPath, m.mimeType)
                else if (!m.fromMe) scope.launch { repo.downloadMedia(chatId, m.messageId) }
            }
        }
    }

    fun forward(list: List<MessageEntity>) {
        scope.launch {
            val skipped = startForward(ctx, app, list)
            if (skipped > 0) Toast.makeText(ctx, "$skipped item(s) skipped (not downloaded or not forwardable)", Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        if (selecting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, contentDescription = "Clear selection") }
                Text("${selected.size} selected", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (selectedMessages.size == 1 && canReply(selectedMessages[0])) {
                    TextButton(onClick = { replyTo = selectedMessages[0]; selected = emptySet() }) { Text("Reply") }
                }
                TextButton(onClick = { forward(selectedMessages); selected = emptySet() }) { Text("Forward") }
                TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
                Box {
                    IconButton(onClick = { moreMenu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                        if (selectedMessages.any { it.text.isNotBlank() && it.kind != "deleted" }) {
                            DropdownMenuItem(text = { Text("Copy") }, onClick = {
                                moreMenu = false
                                val text = selectedMessages.filter { it.kind != "deleted" && it.text.isNotBlank() }.joinToString("\n") { it.text }
                                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("messages", text))
                                selected = emptySet()
                            })
                        }
                        val one = selectedMessages.singleOrNull()
                        if (one != null && one.kind != "deleted" && chatId != "status@broadcast" && !chatId.endsWith("@newsletter")) {
                            if (one.status != STATUS_SENDING && one.status != STATUS_FAILED) {
                                DropdownMenuItem(text = { Text("React") }, onClick = { moreMenu = false; reactFor = one; selected = emptySet() })
                            }
                            if (canEditMessage(one)) {
                                DropdownMenuItem(text = { Text("Edit") }, onClick = { moreMenu = false; editing = one; draft = one.text; selected = emptySet() })
                            }
                            if (one.fromMe) {
                                DropdownMenuItem(text = { Text("Info") }, onClick = { moreMenu = false; infoFor = one; selected = emptySet() })
                            }
                        }
                    }
                }
            }
        } else {
            if (searching) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { searching = false; query = "" }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close search") }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Search in chat") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (results.isEmpty()) (if (query.isBlank()) "" else "0") else "${resultIdx + 1}/${results.size}",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    IconButton(enabled = resultIdx > 0, onClick = { resultIdx-- }) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match") }
                    IconButton(enabled = resultIdx < results.lastIndex, onClick = { resultIdx++ }) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match") }
                }
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                val title = if (chat?.isGroup == true || chatId.endsWith("@newsletter")) chat?.displayTitle.orEmpty().ifBlank { "Unknown" }
                else app.avatars.personLabel(chatId, chat?.customName?.ifBlank { chat?.title })
                val isChannel = chatId.endsWith("@newsletter")
                val personal = chat?.isGroup != true && !isChannel
                Row(
                    Modifier.weight(1f).clickable(enabled = !isChannel) { if (personal) onOpenInfo(chatId) else onOpenGroup(chatId) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(
                        chatId, title,
                        Modifier.padding(end = 10.dp).size(36.dp)
                            .then(if (!isChannel) Modifier.clickable { com.classic.whatsapp.ui.PersonCard.show(chatId, title) } else Modifier),
                        MaterialTheme.typography.titleSmall,
                    )
                    Column {
                        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        typingMap[chatId]?.let { t ->
                            val who = if (chat?.isGroup == true) messages.lastOrNull { it.senderId == t.first && it.senderName.isNotBlank() }?.senderName else null
                            val doing = if (t.second == "recording") "recording audio…" else "typing…"
                            Text(
                                if (who != null) "$who is $doing" else doing,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                if (!isChannel) {
                    Box {
                        IconButton(onClick = { callMenu = true }) { Icon(Icons.Default.Call, contentDescription = "Call") }
                        DropdownMenu(expanded = callMenu, onDismissRequest = { callMenu = false }) {
                            DropdownMenuItem(text = { Text(if (chat?.isGroup == true) "Group voice call" else "Voice call") }, onClick = {
                                callMenu = false
                                startCall(chatId, title, false, chat?.isGroup == true)
                            })
                            DropdownMenuItem(text = { Text(if (chat?.isGroup == true) "Group video call" else "Video call") }, onClick = {
                                callMenu = false
                                startCall(chatId, title, true, chat?.isGroup == true)
                            })
                        }
                    }
                }
                IconButton(onClick = { searching = true }) { Icon(Icons.Default.Search, contentDescription = "Search in chat") }
                Box {
                    IconButton(onClick = { optionsMenu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Chat options") }
                    // Popover under the button, like WhatsApp; the longer flows (rename, mute time, delete) keep their dialogs.
                    DropdownMenu(expanded = optionsMenu, onDismissRequest = { optionsMenu = false }) {
                        chat?.let { c ->
                            ChatActionItems(c, onDismissMenu = { optionsMenu = false }, onDialog = { actionsMode = it; showActions = true }, onHidden = onBack)
                        }
                    }
                }
            }
        }
        HorizontalDivider()

        if (messages.any { it.kind == "masked" }) {
            Text(
                "Some messages here are hidden from linked devices (view-once media or a restricted chat). Open them on your phone.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    val readReceipts by androidx.compose.runtime.remember(chatId) { repo.readReceipts(chatId) }.collectAsState(initial = emptyList())
    // Each member's marker sits under the LAST of my messages that member has read (WhatsApp-style "seen up to here").
    val readerStacks: Map<String, List<String>> = remember(readReceipts, messages, chat?.isGroup, me) {
        if (chat?.isGroup != true || readReceipts.isEmpty()) emptyMap() else {
            val position = messages.withIndex().associate { it.value.messageId to it.index }
            val lastRead = HashMap<String, Pair<Int, String>>() // member -> (index, messageId)
            for (r in readReceipts) {
                val idx = position[r.messageId] ?: continue
                val member = r.participant.substringBefore(':').substringBefore('@') + "@" + r.participant.substringAfter('@')
                if (userOf(member) in me) continue
                val cur = lastRead[member]
                if (cur == null || idx > cur.first) lastRead[member] = idx to r.messageId
            }
            lastRead.entries.groupBy({ it.value.second }, { it.key })
        }
    }

        if (searching) {
            SearchFilters(
                senders = messages.filter { !it.fromMe }.distinctBy { app.avatars.personKey(it.senderId) }
                    .map { it.senderId to it.senderName.ifBlank { userOf(it.senderId) } },
                from = fromFilter, onFrom = { fromFilter = it },
                date = dateFilter, onDate = { dateFilter = it },
                mentionsMe = mentionFilter, onMentionsMe = { mentionFilter = it },
                media = mediaFilter, onMedia = { mediaFilter = it },
                isGroup = isGroupChat,
            )
        }
        if (!searching) {
            fun jumpToPin(target: MessageEntity) {
                val idx = messages.indexOfFirst { it.messageId == target.messageId }
                if (idx >= 0) {
                    flashId = target.messageId
                    scope.launch { listState.animateScrollToItem(messages.lastIndex - idx) }
                }
            }
            fun onScreen(): Set<Any> = listState.layoutInfo.visibleItemsInfo.map { it.key }.toSet()
            fun placeOf(id: String) = messages.indexOfFirst { it.messageId == id }
            var lastPinJump by remember(chatId) { mutableStateOf("") }
            // The pin shown is the newest one that is on the screen or above it; scrolled past all of them, the oldest.
            val pinShown by remember(chatId, pinnedMessages) {
                derivedStateOf {
                    val visible = onScreen()
                    val bottom = messages.indexOfLast { it.messageId in visible }.let { if (it < 0) messages.lastIndex else it }
                    val places = pinnedMessages.mapIndexed { i, p -> i to placeOf(p.messageId) }.filter { it.second >= 0 }
                    (places.filter { it.second <= bottom }.maxByOrNull { it.second } ?: places.minByOrNull { it.second })?.first ?: 0
                }
            }
            PinBanner(pinnedMessages, pinShown, onPick = ::jumpToPin) {
                // A pin already in view is not jumped to again: go on to the one above it (then round to the newest).
                val visible = onScreen()
                val seen = lastPinJump.takeIf { it in visible } ?: pinnedMessages.getOrNull(pinShown)?.messageId?.takeIf { it in visible }
                val byPlace = pinnedMessages.filter { placeOf(it.messageId) >= 0 }.sortedBy { placeOf(it.messageId) }
                val target = if (seen == null) pinnedMessages.getOrNull(pinShown)
                else byPlace.lastOrNull { placeOf(it.messageId) < placeOf(seen) } ?: byPlace.lastOrNull()
                if (target != null) {
                    lastPinJump = target.messageId
                    jumpToPin(target)
                }
            }
        }
        // [preview]: the copy shown on the message info page (no selection, menu or highlight).
        val messageBubble: @Composable (MessageEntity, Boolean) -> Unit = { m, preview ->
                    Bubble(
                        m,
                        isGroup = chat?.isGroup == true,
                        downloading = m.messageId in downloading,
                        selected = !preview && m.messageId in selected,
                        player = playerState,
                        onTap = { if (preview) infoFor = null; onTap(m) },
                        onLong = { measure ->
                            if (preview) Unit
                            else if (selecting) toggleSelect(m.messageId)
                            else scope.launch {
                                // The keyboard goes away on a long press; wait for it, so the menu is placed against the
                                // bubble's final position (it was placed against the old one before).
                                if (imeVisibleState.value) {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                    kotlinx.coroutines.withTimeoutOrNull(1500) { snapshotFlow { imeVisibleState.value }.first { !it } }
                                    delay(120)
                                }
                                menuFor = m to measure()
                            }
                        },
                        onPlay = { playAudio(m) },
                        onSender = { infoFor = null; onOpenInfo(m.senderId) },
                        onMention = { infoFor = null; onOpenInfo(it) },
                        onSenderPicture = {
                            com.classic.whatsapp.ui.PersonCard.show(m.senderId, app.avatars.personLabel(m.senderId, cleanName(m.senderName)))
                        },
                        highlighted = !preview && (m.messageId == currentHit?.messageId || m.messageId == menuFor?.first?.messageId || m.messageId == flashId || (flashAlbum != null && m.albumId == flashAlbum)),
                        mentionNames = mentionNames,
                        showAvatar = chat?.isGroup == true && !m.fromMe && m.messageId in chainStarts,
                        showSender = m.messageId in chainStarts,
                        onReplyClick = {
                            if (preview) infoFor = null // the quote leads back into the chat
                            if (m.replyToChat == "status@broadcast") {
                                // A reply to a status: open the status while it exists (24 h), else say it expired.
                                scope.launch {
                                    if (repo.statusAvailable(m.replyToId)) onOpenStatus(m.replyToSender.ifBlank { chatId })
                                    else Toast.makeText(ctx, "Status expired", Toast.LENGTH_SHORT).show()
                                }
                                return@Bubble
                            }
                            // A reply to a stacked set quotes the album header, which has no bubble: go to its first picture.
                            val direct = messages.indexOfFirst { it.messageId == m.replyToId }
                            val idx = if (direct >= 0) direct else messages.indexOfFirst { m.replyToId.isNotBlank() && it.albumId == m.replyToId }
                            if (idx >= 0) {
                                flashId = messages[idx].messageId
                                flashAlbum = if (direct >= 0) null else m.replyToId
                                scope.launch { listState.animateScrollToItem(messages.lastIndex - idx) }
                            } else {
                                Toast.makeText(ctx, "The original message is not available", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onVote = { sel -> scope.launch { repo.votePoll(chatId, m, sel) } },
                        onReactions = { reactionsFor = m },
                    )
        }
    infoFor?.let { m ->
        MessageInfoScreen(
            m,
            isGroup = chat?.isGroup == true,
            nameOf = { jid -> mentionNames[userOf(jid)] ?: userOf(jid) },
            // The live row, so a reaction or tick that arrives while the page is open shows up.
            preview = { messageBubble(messages.firstOrNull { it.messageId == m.messageId } ?: m, true) },
            onDismiss = { infoFor = null },
        )
    }

            Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { listBounds = it.boundsInWindow() }) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(messages.asReversed(), key = { _, m -> m.messageId }) { i, m ->
              Column(Modifier.fillMaxWidth()) {
                val reversedMessages = messages.asReversed()
                val older = reversedMessages.getOrNull(i + 1) // the message before this one in time
                val newer = reversedMessages.getOrNull(i - 1)
                if (older == null || !sameDay(older.timestamp, m.timestamp)) DayDivider(dayLabel(m.timestamp))
                if (m.messageId == unreadDivider?.first) UnreadDivider(unreadDivider?.second ?: 0)
                SwipeToAct(
                    enabled = !selecting && m.kind != "deleted",
                    onReply = { if (canReply(m)) replyTo = m },
                    onForward = {
                        if (canForward(m)) forward(listOf(m))
                        else Toast.makeText(ctx, "Nothing to forward (download the media first)", Toast.LENGTH_SHORT).show()
                    },
                ) {
                    messageBubble(m, false)
                }
                // Group: each member's marker under the last message of mine they read. It sits OUTSIDE the swipe box
                // (a box stacks its children, which put the markers on top of the bubble).
                readerStacks[m.messageId]?.let { readers ->
                    ReaderStack(
                        readers,
                        nameOf = { jid ->
                            app.avatars.personLabel(jid, cleanName(messages.firstOrNull { it.senderId == jid && it.senderName.isNotBlank() }?.senderName.orEmpty()))
                        },
                    )
                }
              }
            }
        }
        // The day of the oldest message on screen stays at the top. Hidden while that day's own divider is in view there.
        val stickyDay by remember(chatId) {
            derivedStateOf {
                val info = listState.layoutInfo
                val top = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf null
                val index = messages.lastIndex - top.index
                val m = messages.getOrNull(index) ?: return@derivedStateOf null
                val older = messages.getOrNull(index - 1)
                val ownDividerShows = (older == null || !sameDay(older.timestamp, m.timestamp)) &&
                    info.viewportEndOffset - (top.offset + top.size) >= 0
                if (ownDividerShows) null else dayLabel(m.timestamp)
            }
        }
        stickyDay?.let { Box(Modifier.align(Alignment.TopCenter)) { DayDivider(it) } }
        if (showJump) {
            SmallFloatingActionButton(
                onClick = { scope.launch { listState.animateScrollToItem(0) } },
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            ) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Go to latest message") }
        }
        }

        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
        }

        editing?.let {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(3.dp).height(32.dp).background(MaterialTheme.colorScheme.primary))
                Text("Editing message", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f).padding(start = 8.dp))
                IconButton(onClick = { editing = null; draft = "" }) { Icon(Icons.Default.Close, contentDescription = "Cancel edit") }
            }
        }

        replyTo?.let { r ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(3.dp).height(32.dp).background(MaterialTheme.colorScheme.primary))
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(
                        if (r.fromMe) "Replying to yourself" else "Replying to ${r.senderName.ifBlank { chat?.displayTitle.orEmpty() }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    val (quote, quotePills) = namedQuote(repo.quoteText(r), mentionNames)
                    com.classic.whatsapp.ui.LinkTextPlain(quote, quotePills, maxLines = 1)
                }
                IconButton(onClick = { replyTo = null }) { Icon(Icons.Default.Close, contentDescription = "Cancel reply") }
            }
        }

        if (attach.isNotEmpty()) {
            AttachmentTray(
                files = attach,
                captions = captions,
                selected = attachIdx,
                onSelect = { attachIdx = it },
                onRemove = { i ->
                    val f = attach[i]
                    File(f.path).delete()
                    captions.remove(f.path)
                    attach = attach.filterIndexed { n, _ -> n != i }
                    attachIdx = attachIdx.coerceAtMost((attach.size - 1).coerceAtLeast(0))
                },
                onCaption = { path, text -> captions[path] = text },
                onSend = {
                    val files = attach
                    val caps = captions.toMap()
                    attach = emptyList()
                    captions.clear()
                    attachIdx = 0
                    scope.launch { files.forEach { f -> repo.sendMedia(chatId, f, caps[f.path].orEmpty().trim()) } }
                },
                onClear = {
                    attach.forEach { File(it.path).delete() }
                    attach = emptyList()
                    captions.clear()
                    attachIdx = 0
                },
            )
        }

        if (isGroupChat && mentionToken != null) {
            val q = mentionToken.groupValues[1]
            MentionSuggestions(
                members = members.filter {
                    userOf(it.jid) !in me && app.avatars.personKey(it.jid) != app.avatars.personKey(ownJid) &&
                        memberName(it).contains(q, ignoreCase = true)
                },
                nameOf = { memberName(it) },
                showAll = q.isEmpty() || "all".startsWith(q, ignoreCase = true) || "everyone".startsWith(q, ignoreCase = true),
                onPickAll = {
                    draft = draft.removeSuffix("@$q") + "@all "
                    draftValue = androidx.compose.ui.text.input.TextFieldValue(draft, androidx.compose.ui.text.TextRange(draft.length))
                    mentionAllPicked = true
                },
                onPick = { mem ->
                    val name = memberName(mem)
                    draft = draft.removeSuffix("@$q") + "@$name "
                    draftValue = androidx.compose.ui.text.input.TextFieldValue(draft, androidx.compose.ui.text.TextRange(draft.length)) // cursor after the mention
                    mentionPicks["@$name"] = mem.jid
                },
            )
        }

        val recording = (voiceState as? VoiceState.Recording)?.takeIf { it.chatId == chatId }
        val ready = (voiceState as? VoiceState.Ready)?.takeIf { it.chatId == chatId }
        when {
            recording != null -> {
                var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
                LaunchedEffect(recording.startedAt) {
                    while (true) {
                        now = SystemClock.elapsedRealtime()
                        if (now - recording.startedAt >= 300_000) { app.voice.stop(); break } // 5 min limit
                        delay(250)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("● Recording  ${mmss((now - recording.startedAt) / 1000)}", color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    TextButton(onClick = { app.voice.discard() }) { Text("Cancel") }
                    Button(onClick = {
                        if (app.voice.stop() != null) {
                            app.voice.take()?.let { t -> scope.launch { repo.sendVoice(chatId, t.path, t.secs, t.waveform) } }
                        }
                    }) { Text("Send") }
                }
            }
            ready != null -> Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Voice note ${mmss(ready.secs.toLong())}", modifier = Modifier.weight(1f))
                TextButton(onClick = { app.voice.discard() }) { Text("Discard") }
                Button(onClick = {
                    app.voice.take()?.let { t -> scope.launch { repo.sendVoice(chatId, t.path, t.secs, t.waveform) } }
                }) { Text("Send") }
            }
            else -> Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom) {
                Box {
                    IconButton(onClick = { attachMenu = true }) { Icon(Icons.Default.Add, contentDescription = "Attach") }
                    DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                        DropdownMenuItem(text = { Text("Photo or video") }, onClick = {
                            attachMenu = false
                            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        })
                        DropdownMenuItem(text = { Text("File") }, onClick = {
                            attachMenu = false
                            pickFiles.launch(arrayOf("*/*"))
                        })
                        DropdownMenuItem(text = { Text("Sticker") }, onClick = {
                            attachMenu = false
                            showStickers = true
                        })
                        if (chat?.isGroup == true) {
                            DropdownMenuItem(text = { Text("Poll") }, onClick = {
                                attachMenu = false
                                showPoll = true
                            })
                        }
                    }
                }
                OutlinedTextField(
                    value = draftValue,
                    onValueChange = { draftValue = it; draft = it.text; repo.notifyTyping(chatId, it.text.isNotBlank() && editing == null) },
                    visualTransformation = MentionHighlight(
                        mentionPicks.keys.toList() + if (mentionAllPicked) listOf("@all") else emptyList(),
                        MaterialTheme.colorScheme.primary,
                    ),
                    placeholder = { Text("Message") },
                    maxLines = 5,
                    modifier = Modifier.weight(1f),
                )
                if (draft.isBlank()) {
                    IconButton(onClick = { onMicClick() }) {
                        Icon(painterResource(R.drawable.ic_mic), contentDescription = "Record voice note")
                    }
                } else {
                    IconButton(onClick = {
                        val text = draft.trim()
                        val quoted = replyTo
                        val edit = editing
                        draft = ""
                        replyTo = null
                        editing = null
                        repo.notifyTyping(chatId, false)
                        if (edit != null) scope.launch { repo.editMessage(chatId, edit.messageId, text) }
                        else {
                            // The wire text carries "@<number>" for each picked mention; the receiver shows the name.
                            var wire = text
                            val mentioned = mutableListOf<String>()
                            mentionPicks.forEach { (token, jid) -> if (wire.contains(token)) { wire = wire.replace(token, "@" + userOf(jid)); mentioned += jid } }
                            mentionPicks.clear()
                            // "@all": WhatsApp's marker plus every member's id, so everybody is notified.
                            if (mentionAllPicked && Regex("(^|\\s)@all(\\s|$)").containsMatchIn(wire)) {
                                mentioned += members.map { it.jid }.filter { userOf(it) !in me && it !in mentioned }
                                mentioned += "*all"
                            }
                            mentionAllPicked = false
                            scope.launch { repo.sendText(chatId, wire, quoted, mentions = mentioned) }
                        }
                    }) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send") }
                }
            }
        }
    }

    // ---- long-press menu ----
    menuFor?.let { (m, rect) ->
        val canReact = chatId != "status@broadcast" && !chatId.endsWith("@newsletter") && m.kind != "deleted" &&
            m.status != STATUS_SENDING && m.status != STATUS_FAILED
        val entries = buildList {
            if (canReply(m)) add(MenuEntry("Reply") { replyTo = m })
            if (m.text.isNotBlank() && m.kind != "deleted") {
                add(MenuEntry("Copy") {
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("message", m.text))
                })
            }
            if (m.text.isNotBlank() && m.kind != "deleted" && m.kind != "contact") add(MenuEntry("View selectable text") { selectableFor = m })
            if (canPin && m.kind != "deleted" && m.messageId.isNotBlank() && !m.messageId.startsWith("local-")) {
                val pinnedNow = m.pinnedUntil > System.currentTimeMillis()
                add(MenuEntry(if (pinnedNow) "Unpin" else "Pin") {
                    if (pinnedNow) scope.launch { runCatching { repo.pinMessage(chatId, m, 0) }.onFailure { Toast.makeText(ctx, it.message ?: "Could not unpin", Toast.LENGTH_LONG).show() } }
                    else pinFor = m
                })
            }
            if (m.kind != "deleted") add(MenuEntry("Forward") { forward(listOf(m)) })
            if (canEditMessage(m) && chatId != "status@broadcast" && !chatId.endsWith("@newsletter")) {
                add(MenuEntry("Edit") { editing = m; draft = m.text })
            }
            if (m.fromMe && m.kind != "deleted" && chatId != "status@broadcast" && !chatId.endsWith("@newsletter")) {
                add(MenuEntry("Info") { infoFor = m })
            }
            if (m.kind == "sticker" && hasFile(m)) {
                add(MenuEntry("Save to my stickers") {
                    Toast.makeText(ctx, if (app.stickers.add(File(m.mediaPath)) != null) "Added to My stickers" else "Could not save the sticker", Toast.LENGTH_SHORT).show()
                })
                add(MenuEntry("Download") {
                    val saved = MediaFiles.saveToGallery(ctx, m.mediaPath, "image", "image/webp", "")
                    Toast.makeText(ctx, if (saved != null) "Saved to your phone" else "Could not save the sticker", Toast.LENGTH_SHORT).show()
                })
            }
            if (m.reactions.isNotBlank() && m.kind != "deleted") add(MenuEntry("Reactions") { reactionsFor = m })
            add(MenuEntry("Delete", destructive = true) { selected = setOf(m.messageId); confirmDelete = true })
            add(MenuEntry("Select") { toggleSelect(m.messageId) })
        }
        MessageMenuPopup(
            bounds = rect,
            area = listBounds,
            fromMe = m.fromMe,
            myReaction = Reactions.mine(m.reactions),
            showReactions = canReact,
            entries = entries,
            onReact = { e -> scope.launch { repo.react(chatId, m.messageId, e) } },
            onMoreReactions = { emojiFor = m },
            onDismiss = { menuFor = null },
        )
    }

    pinFor?.let { target ->
        PinDurationDialog(onDismiss = { pinFor = null }, onPick = { secs ->
            pinFor = null
            scope.launch {
                try {
                    // WhatsApp keeps at most 3 pins: pinning another replaces the oldest one.
                    if (pinnedMessages.size >= 3) pinnedMessages.firstOrNull()?.let { repo.pinMessage(chatId, it, 0) }
                    repo.pinMessage(chatId, target, secs)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Toast.makeText(ctx, e.message ?: "Could not pin the message", Toast.LENGTH_LONG).show()
                }
            }
        })
    }

    selectableFor?.let { SelectableTextDialog(it.text) { selectableFor = null } }

    // ---- reaction picker / message info ----
    reactFor?.let { m ->
        AlertDialog(
            onDismissRequest = { reactFor = null },
            title = { Text("React") },
            text = {
                val mine = Reactions.mine(m.reactions)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf("👍", "❤️", "😂", "😮", "😢", "🙏").forEach { e ->
                        Text(
                            e,
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier
                                .background(if (e == mine) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color.Transparent, RoundedCornerShape(8.dp))
                                .clickable { reactFor = null; scope.launch { repo.react(chatId, m.messageId, e) } }
                                .padding(6.dp),
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { reactFor = null }) { Text("Close") } },
        )
    }
// Names by user id and by number: a reaction may arrive under either.
    val reactorNames = remember(mentionNames, members) {
        mentionNames + members.filter { it.phone.isNotBlank() }.mapNotNull { mem -> mentionNames[userOf(mem.jid)]?.let { mem.phone to it } }
    }
    reactionsFor?.let { m -> ReactionsDialog(m.reactions, onDismiss = { reactionsFor = null }, names = reactorNames) }

    if (showStickers) {
        StickerPickerDialog(
            onDismiss = { showStickers = false },
            onSend = { f ->
                showStickers = false
                scope.launch { repo.sendSticker(chatId, f) }
            },
        )
    }
    emojiFor?.let { m ->
        EmojiPickerDialog(
            current = Reactions.mine(m.reactions),
            onPick = { e -> emojiFor = null; scope.launch { repo.react(chatId, m.messageId, e) } },
            onDismiss = { emojiFor = null },
        )
    }
    if (showPoll) {
        CreatePollDialog(
            onDismiss = { showPoll = false },
            onCreate = { question, options, selectable ->
                showPoll = false
                scope.launch { repo.createPoll(chatId, question, options, selectable) }
            },
        )
    }

    // ---- delete selection ----
    if (confirmDelete) {
        val canAll = selectedMessages.isNotEmpty() && selectedMessages.all {
            it.fromMe && it.kind != "deleted" &&
                (it.status == STATUS_SENT || it.status == STATUS_DELIVERED || it.status == STATUS_READ)
        }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${selectedMessages.size} message(s)?") },
            text = { Text(if (canAll) "You can remove them for everyone or only on this device." else "They will be removed on this device only.") },
            confirmButton = {
                Column {
                    TextButton(onClick = {
                        val ids = selectedMessages.map { it.messageId }
                        confirmDelete = false
                        selected = emptySet()
                        scope.launch { ids.forEach { repo.deleteForMe(chatId, it) } }
                    }) { Text("Delete for me") }
                    if (canAll) TextButton(onClick = {
                        val ids = selectedMessages.map { it.messageId }
                        confirmDelete = false
                        selected = emptySet()
                        scope.launch { ids.forEach { repo.deleteForEveryone(chatId, it) } }
                    }) { Text("Delete for everyone") }
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }

    chat?.let { if (showActions) ChatActionsDialog(it, onDismiss = { showActions = false }, onGone = onBack, initialMode = actionsMode) }
}

/** Swipe right = reply, swipe left = forward. */
@Composable
internal fun SwipeToAct(
    enabled: Boolean,
    onReply: () -> Unit,
    onForward: () -> Unit,
    allowReply: Boolean = true,
    content: @Composable () -> Unit,
) {
    val threshold = with(LocalDensity.current) { 64.dp.toPx() }
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val shown by animateFloatAsState(
        targetValue = if (dragging) drag else 0f,
        animationSpec = tween(if (dragging) 0 else 140),
        label = "swipe",
    )
    Box(
        Modifier.fillMaxWidth().pointerInput(enabled) {
            if (enabled) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = {
                        dragging = false
                        if (drag > threshold) onReply() else if (drag < -threshold) onForward()
                        drag = 0f
                    },
                    onDragCancel = { dragging = false; drag = 0f },
                ) { _, delta -> drag = (drag + delta * 0.6f).coerceIn(-threshold * 1.6f, if (allowReply) threshold * 1.6f else 0f) }
            }
        },
    ) {
        val hintAlpha = min(1f, abs(shown) / threshold)
        if (shown > 8f) Text("↩ Reply", Modifier.align(Alignment.CenterStart).padding(start = 8.dp).alpha(hintAlpha), style = MaterialTheme.typography.labelMedium)
        else if (shown < -8f) Text("Forward ➜", Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).alpha(hintAlpha), style = MaterialTheme.typography.labelMedium)
        Box(Modifier.offset { IntOffset(shown.roundToInt(), 0) }) { content() }
    }
}

/** Forward = open the "Share to…" chooser; once a chat is picked each message is sent on its own. Returns how many were skipped. */
/** Channel posts keep their channel attribution when forwarded (WhatsApp shows "Forwarded from <channel>"). */
private suspend fun originOf(app: ClassicApp, m: MessageEntity): String =
    if (m.chatId.endsWith("@newsletter")) app.repo.channelOrigin(m) else ""

internal suspend fun startForward(ctx: Context, app: ClassicApp, list: List<MessageEntity>): Int {
    val items = mutableListOf<ForwardItem>()
    var skipped = 0
    withContext(Dispatchers.IO) {
        for (m in list) {
            when {
                m.kind == "text" && m.text.isNotBlank() -> items += ForwardItem(text = m.text, origin = originOf(app, m))
                m.kind in MEDIA_KINDS && hasFile(m) -> {
                    val src = File(m.mediaPath)
                    val dir = File(ctx.cacheDir, "outgoing").apply { mkdirs() }
                    val name = m.fileName.ifBlank { src.name }
                    val copy = File(dir, UUID.randomUUID().toString() + "-" + MediaFiles.safe(name))
                    src.copyTo(copy, overwrite = true)
                    items += ForwardItem(
                        text = m.text,
                        file = PendingFile(copy.path, name, m.mimeType.ifBlank { "application/octet-stream" }, copy.length()),
                        voice = m.voice,
                        durationSecs = m.durationSecs,
                        origin = originOf(app, m),
                    )
                }
                else -> skipped++
            }
        }
    }
    if (items.isNotEmpty()) {
        app.pendingShare.value = ShareRequest(emptyList(), "", forward = items)
    }
    return skipped
}

internal fun openFile(ctx: Context, path: String, mime: String) {
    try {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", File(path))
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime.ifBlank { "*/*" })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(ctx, "No app can open this file", Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(ctx, "Cannot open file", Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun rememberBitmap(path: String, maxSide: Int): ImageBitmap? {
    val key = "$path|$maxSide"
    // Keyed, so a new path never keeps showing the previous picture (the state used to survive the change).
    return androidx.compose.runtime.key(key) {
        val state = produceState<ImageBitmap?>(pictureCache.get(key)) {
            if (path.isBlank() || value != null) return@produceState // nothing to load, or decoded earlier
            val bmp = withContext(Dispatchers.IO) { MediaFiles.decodeSampled(path, maxSide)?.asImageBitmap() }
            if (bmp != null) pictureCache.put(key, bmp)
            value = bmp
        }
        state.value
    }
}

/** Pictures decoded for chat bubbles and the attachment tray (24 MB), so scrolling back does not decode them again. */
private val pictureCache = object : android.util.LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    m: MessageEntity,
    isGroup: Boolean,
    downloading: Boolean,
    selected: Boolean,
    player: PlayerState,
    onTap: () -> Unit,
    onLong: (() -> Rect?) -> Unit,
    onPlay: () -> Unit,
    onSender: () -> Unit,
    onSenderPicture: () -> Unit,
    onMention: (String) -> Unit,
    highlighted: Boolean = false,
    showAvatar: Boolean = false,
    showSender: Boolean = true,
    mentionNames: Map<String, String> = emptyMap(),
    onReplyClick: () -> Unit = {},
    onVote: (List<String>) -> Unit = {},
    onReactions: () -> Unit = {},
) {
    val senderLabel = (LocalContext.current.applicationContext as ClassicApp).avatars.personLabel(m.senderId, cleanName(m.senderName))
    val bubbleCtx = LocalContext.current
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val hasReactions = m.reactions.isNotBlank() && m.kind != "deleted"
    Row(
        // The whole row is the touch target (like WhatsApp), not just the bubble.
        Modifier.fillMaxWidth()
            .combinedClickable(
                onClick = onTap,
                onLongClick = { onLong { coords?.takeIf { it.isAttached }?.boundsInWindow() } },
            )
            .background(
                when {
                    selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                    highlighted -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.3f)
                    else -> Color.Transparent
                },
            ),
        horizontalArrangement = if (m.fromMe) Arrangement.End else Arrangement.Start,
    ) {
        if (isGroup && !m.fromMe) {
            // Discord style: the picture sits at the top of the sender's chain; the chain's other messages keep the gap.
            if (showAvatar) {
                com.classic.whatsapp.ui.Avatar(m.senderId, senderLabel, Modifier.size(28.dp).clickable(onClick = onSenderPicture))
            } else {
                Spacer(Modifier.width(28.dp))
            }
            Spacer(Modifier.width(4.dp))
        }
        Box(Modifier.padding(bottom = if (hasReactions) 12.dp else 0.dp)) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = when {
                m.kind == "sticker" -> Color.Transparent
                m.fromMe -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
            modifier = Modifier.widthIn(max = 300.dp).onGloballyPositioned { coords = it },
        ) {
            // The quote stretches to the bubble's inner width (measured, as intrinsic sizing would not suit every content).
            var contentWidth by remember(m.messageId, m.text, m.status) { mutableStateOf(0.dp) }
            val density = androidx.compose.ui.platform.LocalDensity.current
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp).onSizeChanged { contentWidth = with(density) { it.width.toDp() } }) {
                if (isGroup && !m.fromMe && showSender) {
                    Text(
                        senderLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(onClick = onSender),
                    )
                }
                if (m.forwarded && m.kind != "deleted") {
                    val from = m.forwardOrigin.split('\u0001').getOrNull(1).orEmpty()
                    Text(if (from.isNotBlank()) "↪ Forwarded from $from" else "↪ Forwarded", style = MaterialTheme.typography.labelSmall, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (m.replyToId.isNotBlank() && m.kind != "deleted") {
                    val (quote, quotePills) = namedQuote(
                        if (m.replyToChat == "status@broadcast") "[status]" else m.replyToText.ifBlank { "Message" },
                        mentionNames,
                    )
                    Row(
                        Modifier.padding(bottom = 4.dp).height(IntrinsicSize.Min).widthIn(min = contentWidth)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.16f))
                            .clickable(onClick = onReplyClick),
                    ) {
                        Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                        com.classic.whatsapp.ui.LinkTextPlain(quote, quotePills, Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
                    }
                }
                when (m.kind) {
                    "image" -> MediaPreview(m, downloading)
                    "video" -> if (m.fileName == GIF_FILE_NAME && m.mediaPath.isNotBlank()) GifContent(m.mediaPath, m.thumbPath) else MediaPreview(m, downloading)
                    "audio" -> AudioBubble(m, downloading, player, onPlay)
                    "document" -> Column(Modifier.padding(vertical = 4.dp)) {
                        Text(m.fileName.ifBlank { "File" }, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            when {
                                downloading -> "Downloading…"
                                m.mediaPath.isNotBlank() -> "Tap to open · ${MediaFiles.formatSize(m.fileLength)}"
                                m.fromMe -> MediaFiles.formatSize(m.fileLength)
                                else -> "Tap to download · ${MediaFiles.formatSize(m.fileLength)}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    "poll" -> PollContent(m, onVote)
                    "contact" -> contactsOf(m.text).forEach { (name, number) ->
                        Row(
                            Modifier.clickable(enabled = number.isNotBlank()) {
                                com.classic.whatsapp.ui.PersonCard.show("$number@s.whatsapp.net", name)
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            com.classic.whatsapp.ui.Avatar("$number@s.whatsapp.net", name, Modifier.size(40.dp))
                            Column(Modifier.padding(start = 10.dp)) {
                                Text(name, style = MaterialTheme.typography.titleSmall)
                                if (number.isNotBlank()) Text("+$number", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    "sticker" -> StickerContent(m.mediaPath, m.thumbPath, downloading)
                    "masked" -> Text(
                        "Hidden from linked devices (view-once media or a restricted chat). Open it on your phone.",
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                    )
                    "viewonce" -> Text(
                        "View-once message. Open it on your phone.",
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic,
                    )
                    "deleted" -> Text(
                        if (m.fromMe) "You deleted this message" else "This message was deleted",
                        style = MaterialTheme.typography.bodyMedium,
                        fontStyle = FontStyle.Italic,
                    )
                }
                if (m.text.isNotBlank() && m.kind != "deleted" && m.kind != "poll" && m.kind != "contact") {
                    LinkText(mentionText(m, mentionNames), MaterialTheme.typography.bodyMedium, pills = mentionPills(m, mentionNames), onPill = onMention)
                }

                Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    val dim = MaterialTheme.colorScheme.onSurfaceVariant
                    when (m.status) {
                        STATUS_SENDING -> Text("sending…", style = MaterialTheme.typography.labelSmall, color = dim)
                        STATUS_FAILED -> Text(
                            "failed to send · tap to retry",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        else -> {
                            if (m.edited && m.kind != "deleted") Text("edited · ", style = MaterialTheme.typography.labelSmall, color = dim)
                            Text(com.classic.whatsapp.ui.formatClock(m.timestamp), style = MaterialTheme.typography.labelSmall, color = dim)
                            if (m.fromMe && m.kind != "deleted") {
                                Icon(
                                    painterResource(if (m.status == STATUS_SENT) R.drawable.ic_done else R.drawable.ic_done_all),
                                    contentDescription = when (m.status) { STATUS_SENT -> "Sent"; STATUS_READ -> "Read"; else -> "Delivered" },
                                    tint = if (m.status == STATUS_READ) ReadBlue else dim,
                                    modifier = Modifier.padding(start = 3.dp).size(15.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (hasReactions) {
            ReactionPill(
                m.reactions,
                Modifier.align(if (m.fromMe) Alignment.BottomStart else Alignment.BottomEnd)
                    .offset(x = if (m.fromMe) 8.dp else (-8).dp, y = 12.dp),
                onClick = onReactions,
            )
        }
        }
    }
}

@Composable
private fun AudioBubble(m: MessageEntity, downloading: Boolean, ps: PlayerState, onPlay: () -> Unit) {
    val active = ps.messageId == m.messageId
    val totalMs = if (active && ps.durationMs > 0) ps.durationMs else m.durationSecs * 1000
    val fraction = if (active && totalMs > 0) (ps.positionMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f
    val shownSecs = if (active) (ps.positionMs / 1000).toLong() else m.durationSecs.toLong()
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (downloading) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
        } else {
            IconButton(onClick = onPlay) {
                Icon(
                    painterResource(if (active && ps.playing) R.drawable.ic_pause else R.drawable.ic_play),
                    contentDescription = "Play",
                )
            }
        }
        Column(Modifier.width(150.dp)) {
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            Text(
                (if (m.voice) "Voice message" else m.fileName.ifBlank { "Audio" }) + " · " + mmss(shownSecs),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // Speed chip: tap to cycle 1x / 1.5x / 2x / 0.75x, hold to play at 2x until released.
        val audioPlayer = (LocalContext.current.applicationContext as ClassicApp).player
        val speedLabel = if (ps.boosted) "2x" else (if (ps.speed % 1f == 0f) "${ps.speed.toInt()}x" else "${ps.speed}x")
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (ps.boosted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.padding(start = 6.dp).pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        tryAwaitRelease()
                        audioPlayer.hold(false)
                    },
                    onLongPress = { audioPlayer.hold(true) },
                    onTap = {
                        val next = when (ps.speed) { 1f -> 1.5f; 1.5f -> 2f; 2f -> 0.75f; else -> 1f }
                        audioPlayer.setSpeed(next)
                    },
                )
            },
        ) {
            Text(speedLabel, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
        }
    }
}

@Composable
private fun MediaPreview(m: MessageEntity, downloading: Boolean) {
    val path = if (m.kind == "image" && m.mediaPath.isNotBlank()) m.mediaPath else m.thumbPath
    val bmp = rememberBitmap(path, 800)
    Box(
        Modifier.width(220.dp).height(160.dp).background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        val label = when {
            downloading -> null
            m.mediaPath.isNotBlank() && m.kind == "video" -> "▶ Play"
            m.mediaPath.isBlank() && !m.fromMe -> "Tap to download ${MediaFiles.formatSize(m.fileLength)}".trim()
            else -> null
        }
        if (downloading) CircularProgressIndicator()
        else if (label != null) {
            Surface(color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f), shape = RoundedCornerShape(4.dp)) {
                Text(label, color = MaterialTheme.colorScheme.surface, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** WhatsApp-style marker above the first message that was unread when the chat was opened. */
@Composable
private fun UnreadDivider(count: Int) {
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(
            if (count == 1) "1 unread message" else "$count unread messages",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier
                .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}


/** WhatsApp lets you edit your own plain text messages for 15 minutes after sending them. */
private fun canEditMessage(m: MessageEntity): Boolean =
    m.fromMe && m.kind == "text" && m.replyToId.isBlank() && !m.forwarded &&
        m.status != STATUS_SENDING && m.status != STATUS_FAILED &&
        System.currentTimeMillis() - m.timestamp < 15 * 60_000L
