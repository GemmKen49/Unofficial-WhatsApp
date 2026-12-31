package com.classic.whatsapp.ui.status

import android.net.Uri
import android.view.LayoutInflater
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlinx.coroutines.withTimeoutOrNull
import com.classic.whatsapp.ui.LinkText
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.R
import com.classic.whatsapp.STATUS_CHAT
import com.classic.whatsapp.data.MessageEntity
import com.classic.whatsapp.ui.conversation.rememberBitmap
import com.classic.whatsapp.ui.formatTime
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Full-screen status viewer. No timer: a status stays until you tap Next (right side; left side = previous).
 * Opening starts at the oldest unread status of the person (else their oldest); Next past the last status goes on to
 * the next person with unread statuses, in the order of the status strip, within the same session. The reply bar is
 * hidden until you swipe up (swipe down hides it again). Long text is cut at three lines; tap it or swipe up to read
 * all of it over the media.
 */
@Composable
fun StatusViewerScreen(senderId: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    val repo = app.repo
    val scope = rememberCoroutineScope()
    val all by androidx.compose.runtime.remember(System.currentTimeMillis() / 3_600_000L) { repo.statuses() }.collectAsState(initial = null as List<MessageEntity>?)
    var poster by remember { mutableStateOf(senderId) }
    var index by remember(poster) { mutableStateOf<Int?>(null) }
    var reply by remember { mutableStateOf("") }
    var replyVisible by remember { mutableStateOf(false) }
    var viewersOpen by remember { mutableStateOf(false) }
    val overlayScroll = rememberScrollState()
    var expanded by remember { mutableStateOf(false) }
    var truncated by remember { mutableStateOf(false) }
    var progressMs by remember { mutableLongStateOf(0L) }
    var totalMs by remember { mutableLongStateOf(0L) }
    var ended by remember { mutableStateOf(false) }
    var replayTick by remember { mutableIntStateOf(0) }
    var held by remember { mutableStateOf(false) } // finger resting on the status: playback waits
    val foreground by repo.foreground.collectAsState()

    val list = all
    if (list == null) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }

    // People to go through in this session, fixed when the viewer opens: this person first, then everyone else who
    // still has unread statuses (same order as the strip: newest first).
    val queue = remember(list.isEmpty()) {
        val unread = dedupeStatuses(list, app.avatars::personKey).groupBy { app.avatars.personKey(it.senderId) }
            .filter { (_, v) -> v.any { !it.fromMe && !it.incomingRead } }
            .entries.sortedByDescending { e -> e.value.maxOf { it.timestamp } }
            .map { it.value.last().senderId }
        listOf(senderId) + unread.filter { app.avatars.personKey(it) != app.avatars.personKey(senderId) }
    }

    val items = dedupeStatuses(list, app.avatars::personKey).filter { app.avatars.personKey(it.senderId) == app.avatars.personKey(poster) }
    if (items.isEmpty()) {
        LaunchedEffect(poster) { onBack() }
        return
    }
    // First unread status of this person when they are opened (their oldest if they are all read).
    val start = remember(poster, items.isEmpty()) {
        items.indexOfFirst { !it.fromMe && !it.incomingRead }.takeIf { it >= 0 } ?: 0
    }
    val i = (index ?: start).coerceIn(0, items.lastIndex)
    val m = items[i]

    fun next() {
        if (i < items.lastIndex) {
            index = i + 1
        } else {
            val nextPoster = queue.getOrNull(queue.indexOf(poster) + 1)
            if (nextPoster != null) poster = nextPoster else onBack()
        }
    }
    fun prev() { if (i > 0) index = i - 1 }

    // Fetch the media and tell the poster we viewed it (if read receipts are on).
    LaunchedEffect(m.messageId) {
        if ((m.kind == "image" || m.kind == "video" || m.kind == "audio") && m.mediaPath.isBlank()) repo.downloadMedia(STATUS_CHAT, m.messageId)
        repo.markStatusViewed(m)
    }
    // A new status starts collapsed with the reply bar hidden.
    LaunchedEffect(m.messageId) {
        expanded = false
        replyVisible = false
        progressMs = 0L
        totalMs = 0L
        ended = false
    }
    val timed = (m.kind == "video" || m.kind == "audio") && m.mediaPath.isNotBlank()

    val isTextOnly = m.kind == "text"
    val caption = m.text
    val density = LocalDensity.current
    val swipeThreshold = with(density) { 60.dp.toPx() }

    if (viewersOpen) StatusViewersSheet(m) { viewersOpen = false }

    // The swipe-up gesture covers the whole screen, so it also works over the status text.
    Box(
        Modifier.fillMaxSize()
            .background(if (m.kind == "text" && m.statusBg != 0L) Color(m.statusBg.toInt() or 0xFF000000.toInt()) else Color.Black)
            .statusBarsPadding().imePadding()
            // Watches vertical swipes without consuming them (so long texts can still scroll):
            // up = reply bar + full text, down = hide both.
            .pointerInput(m.messageId) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var total = 0f
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        total += change.positionChange().y
                    }
                    if (total < -swipeThreshold) {
                        replyVisible = !m.fromMe
                        if (m.fromMe) viewersOpen = true // swipe up on my own status: who viewed it
                        if (truncated && caption.isNotBlank() && !isTextOnly) expanded = true
                    } else if (total > swipeThreshold && !(expanded && overlayScroll.value > 0)) {
                        expanded = false
                        replyVisible = false
                    }
                }
            }
    ) {
        Column(Modifier.fillMaxSize()) {
            // Media area: never covered by the caption (the caption sits below it).
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .pointerInput(m.messageId, replyVisible, expanded) {
                        // Strict tap only: a swipe, a hold or a multi-finger touch never navigates. Holding pauses.
                        awaitStrictTap(onHold = { held = it }) { offset ->
                            when {
                                // Closed only by swiping down; taps must not navigate away meanwhile.
                                expanded || replyVisible -> Unit
                                offset.x < size.width / 3f -> prev()
                                else -> next()
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                when (m.kind) {
                    "image" -> {
                        val bmp = rememberBitmap(if (m.mediaPath.isNotBlank()) m.mediaPath else m.thumbPath, 1600)
                        if (bmp != null) Image(bmp, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        if (m.mediaPath.isBlank()) CircularProgressIndicator()
                    }
                    "video" -> if (m.mediaPath.isNotBlank()) {
                        key(m.messageId) {
                            VideoStatus(
                                m.mediaPath,
                                paused = !foreground || reply.isNotBlank() || viewersOpen || held,
                                replayTick = replayTick,
                                onProgress = { pos, total -> progressMs = pos; totalMs = total },
                                onEnded = { ended = it },
                            )
                        }
                    } else {
                        val bmp = rememberBitmap(m.thumbPath, 800)
                        if (bmp != null) Image(bmp, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        CircularProgressIndicator()
                    }
                    "audio" -> {
                        if (m.mediaPath.isNotBlank()) {
                            key(m.messageId) {
                            VideoStatus(
                                m.mediaPath,
                                paused = !foreground || reply.isNotBlank() || viewersOpen || held,
                                replayTick = replayTick,
                                onProgress = { pos, total -> progressMs = pos; totalMs = total },
                                onEnded = { ended = it },
                            )
                        }
                        } else {
                            CircularProgressIndicator()
                        }
                        Text(
                            "Voice status" + if (m.durationSecs > 0) " · ${formatDuration(m.durationSecs)}" else "",
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    "viewonce" -> Text("View-once status. Open it on your phone.", color = Color.White, modifier = Modifier.padding(24.dp))
                    // Text-only statuses are shown in full (scrollable when they do not fit the screen).
                    else -> Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        LinkText(
                            caption,
                            MaterialTheme.typography.headlineSmall.copy(color = Color.White, textAlign = TextAlign.Center),
                            Modifier.padding(24.dp),
                        )
                    }
                }

                // Replay once a video / voice status has ended.
                if (timed && ended) {
                    IconButton(
                        onClick = { ended = false; replayTick++ },
                        modifier = Modifier.align(Alignment.Center).size(72.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape),
                    ) { Icon(Icons.Default.Refresh, contentDescription = "Replay", tint = Color.White, modifier = Modifier.size(40.dp)) }
                }

                // Full text over the media.
                if (expanded && caption.isNotBlank()) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.7f)
                            .background(Color.Black.copy(alpha = 0.8f)),
                    ) {
                        LinkText(
                            caption,
                            MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                            Modifier.fillMaxSize().verticalScroll(overlayScroll).padding(16.dp),
                        )
                    }
                }
            }

            // Caption of photos/videos: below the media, at most three lines; tap to read all of it.
            if (!isTextOnly && caption.isNotBlank()) {
                LinkText(
                    caption,
                    MaterialTheme.typography.bodyMedium.copy(color = Color.White),
                    Modifier.fillMaxWidth()
                        .alpha(if (expanded) 0f else 1f)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { truncated = it.hasVisualOverflow },
                )
            }

            if (replyVisible && !m.fromMe) {
                Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = reply,
                        onValueChange = { reply = it },
                        placeholder = { Text("Reply…") },
                        maxLines = 3,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        enabled = reply.isNotBlank(),
                        onClick = {
                            val text = reply.trim()
                            reply = ""
                            replyVisible = false
                            scope.launch {
                                // Reply in the chat that already exists for this person (under their number or their anonymous id);
                                // a duplicate chat made by an earlier reply is merged into it.
                                val key = app.avatars.personKey(m.senderId)
                                val same = repo.chats.first().filter {
                                    !it.isGroup && !it.chatId.endsWith("@newsletter") && it.chatId != STATUS_CHAT && app.avatars.personKey(it.chatId) == key
                                }
                                val target = same.maxByOrNull { it.lastTimestamp }?.chatId ?: repo.resolveChat(m.senderId)
                                same.filter { it.chatId != target }.forEach { repo.mergeChat(it.chatId, target) }
                                repo.sendText(target, text, replyTo = m, quotedChat = STATUS_CHAT)
                                Toast.makeText(ctx, "Reply sent", Toast.LENGTH_SHORT).show()
                            }
                        },
                    ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send reply", tint = Color.White) }
                }
            }
        }

        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                items.indices.forEach { n ->
                    // The current status fills like a progress bar while a video / voice status plays.
                    val fraction = when {
                        n < i -> 1f
                        n > i -> 0f
                        timed && totalMs > 0 -> (progressMs.toFloat() / totalMs).coerceIn(0f, 1f)
                        timed -> 0f
                        else -> 1f
                    }
                    Box(Modifier.weight(1f).padding(horizontal = 2.dp).height(3.dp).background(Color.White.copy(alpha = 0.3f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(Color.White))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (if (m.fromMe) "You" else com.classic.whatsapp.ui.conversation.cleanName(m.senderName).ifBlank { poster.substringBefore('@') }) + " · " + formatTime(m.timestamp) + (if (m.reshared) " · Reshared" else ""),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                if (m.kind == "video" || m.kind == "audio") {
                    val totalSecs = if (totalMs > 0) (totalMs / 1000).toInt() else m.durationSecs
                    if (totalSecs > 0) {
                        if (timed) {
                            val still = held || ended || !foreground || reply.isNotBlank() || viewersOpen
                            Icon(
                                painterResource(if (still) R.drawable.ic_pause else R.drawable.ic_play),
                                contentDescription = if (still) "Paused" else "Playing",
                                tint = Color.White,
                                modifier = Modifier.padding(end = 4.dp).size(14.dp),
                            )
                        }
                        Text(
                            (if (timed) formatDuration((progressMs / 1000).toInt()) + " / " else "") + formatDuration(totalSecs),
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

private fun formatDuration(secs: Int): String = "%d:%02d".format(secs / 60, secs % 60)

/**
 * Story-style video/audio: no controls, stays put when it ends (or fails), pauses while [paused]. Recreated per file.
 * Reports its position ([onProgress], ms) and whether it has ended ([onEnded]); [replayTick] restarts it from the start.
 */
@Composable
private fun VideoStatus(
    path: String,
    paused: Boolean,
    replayTick: Int,
    onProgress: (Long, Long) -> Unit,
    onEnded: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val progress by rememberUpdatedState(onProgress)
    val endedCb by rememberUpdatedState(onEnded)
    val exo = remember(path) {
        ExoPlayer.Builder(ctx).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) endedCb(true) else if (state == Player.STATE_READY) endedCb(false)
                }

                override fun onPlayerError(error: PlaybackException) {
                    endedCb(true)
                }
            })
            prepare()
        }
    }
    DisposableEffect(exo) { onDispose { exo.release() } }
    LaunchedEffect(exo, paused) { exo.playWhenReady = !paused }
    LaunchedEffect(exo, replayTick) {
        if (replayTick > 0) {
            exo.seekTo(0)
            if (exo.playbackState == Player.STATE_IDLE) exo.prepare() // it stopped on an error
            exo.playWhenReady = !paused
            exo.play()
        }
    }
    LaunchedEffect(exo) {
        while (true) {
            progress(exo.currentPosition.coerceAtLeast(0L), exo.duration.coerceAtLeast(0L))
            delay(100)
        }
    }
    AndroidView(
        factory = { c ->
            (LayoutInflater.from(c).inflate(R.layout.status_player_view, null, false) as PlayerView).apply { player = exo }
        },
        update = { it.player = exo },
        modifier = Modifier.fillMaxSize(),
    )
}


/**
 * Calls [onTap] only for a proper tap: one finger, released within the long-press timeout, without moving past the touch
 * slop, and not already taken by something on top (the replay button, a link). A finger that stays put longer is a hold:
 * [onHold] is true until it lifts.
 */
private suspend fun PointerInputScope.awaitStrictTap(onHold: (Boolean) -> Unit, onTap: (Offset) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.isConsumed) return@awaitEachGesture
        val slop = viewConfiguration.touchSlop
        var isTap = true
        var lifted = false
        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.size > 1) isTap = false
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) { isTap = false; lifted = true; return@withTimeoutOrNull }
                if (change.isConsumed || (change.position - down.position).getDistance() > slop) isTap = false
                if (!change.pressed) {
                    lifted = true
                    if (isTap) onTap(down.position)
                    return@withTimeoutOrNull
                }
            }
        }
        if (!lifted && isTap) {
            onHold(true)
            try {
                while (awaitPointerEvent().changes.any { it.id == down.id && it.pressed }) Unit
            } finally {
                onHold(false)
            }
        }
    }
}
