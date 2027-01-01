package com.classic.whatsapp

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import com.classic.whatsapp.data.AppDatabase
import com.classic.whatsapp.data.AppSettings
import com.classic.whatsapp.data.AudioPlayer
import com.classic.whatsapp.data.AvatarStore
import com.classic.whatsapp.data.VoiceRecorder
import com.classic.whatsapp.data.ShareRequest
import com.classic.whatsapp.data.ChatRepository
import com.classic.whatsapp.data.SessionStore
import com.classic.whatsapp.data.StickerStore
import com.classic.whatsapp.messaging.MessagingClient
import com.classic.whatsapp.messaging.MessagingEvent
import com.classic.whatsapp.messaging.RustMessagingClient
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val STATUS_CHAT = "status@broadcast"
private const val AUTO_DOWNLOAD_MAX_BYTES = 8L * 1024 * 1024
private const val VOICE_AUTO_MAX_BYTES = 4L * 1024 * 1024

class ClassicApp : Application() {
    lateinit var session: SessionStore
        private set
    lateinit var messaging: MessagingClient
        private set
    lateinit var db: AppDatabase
        private set
    lateinit var repo: ChatRepository
        private set
    lateinit var settings: AppSettings
        private set
    lateinit var avatars: AvatarStore
        private set
    lateinit var stickers: StickerStore
        private set
    lateinit var voice: VoiceRecorder
        private set
    lateinit var player: AudioPlayer
        private set

    /** Files/text shared into the app from another app; consumed by the share screen. */
    val pendingShare = MutableStateFlow<ShareRequest?>(null)

    /** Chat id requested by a notification tap; consumed by the navigation host. */
    val openRequest = MutableStateFlow<String?>(null)

    /** A WhatsApp link waiting to be opened. */
    val linkRequest = MutableStateFlow<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Lives as long as the app: for work that must finish even when the screen that started it is gone. */
    val appScope: CoroutineScope get() = scope

    /** Sets the kept About again when a day has passed since the last time (called on connect and every hour). */
    suspend fun keepAbout() {
        val text = settings.profileAbout.value // the About set in the profile is kept up to date automatically
        if (text.isBlank() || System.currentTimeMillis() - settings.aboutKeepLastSet < 23L * 3600 * 1000) return
        runCatching { repo.setAbout(text) }.onSuccess { settings.aboutKeepLastSet = System.currentTimeMillis() }
    }

    /** Calls: state, audio/video streaming and ringing. */
    val calls: com.classic.whatsapp.calls.CallManager by lazy { com.classic.whatsapp.calls.CallManager(this) }
    private val _status = MutableStateFlow("Not connected")
    val status: StateFlow<String> = _status.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        session = SessionStore(this)
        messaging = RustMessagingClient(File(filesDir, "wa"))
        db = AppDatabase.create(this)
        settings = AppSettings(this)
        voice = VoiceRecorder(this)
        player = AudioPlayer(CoroutineScope(SupervisorJob() + Dispatchers.Main))
        avatars = AvatarStore(this, messaging)
        stickers = StickerStore(this)
        repo = ChatRepository(this, db, messaging, settings)
        repo.onChannelPicture = { id, url -> avatars.offerUrl(id, url) }
        repo.lidPhone = { avatars.phoneOf(it) }
        messaging.chatAlias = { repo.resolveChat(it) }
        Notifier.ensureChannels(this)

        // Status updates expire after 24 hours.
        scope.launch { repo.purgeExpiredStatuses() }
        scope.launch { kotlinx.coroutines.delay(5_000); repo.mergeDuplicatePersonChats(avatars::personKey) }
        scope.launch { while (true) { kotlinx.coroutines.delay(3_600_000L); keepAbout() } }

        scope.launch {
            messaging.events.collect { e ->
                when (e) {
                    is MessagingEvent.Paired -> {
                        session.setLinked(true)
                        _status.value = "Linked, connecting…"
                        ensureService() // app is in the foreground here, so this is allowed
                    }
                    is MessagingEvent.Connected -> { _status.value = "Connected"; launch { keepAbout() } }
                    is MessagingEvent.Disconnected -> _status.value = "Disconnected, retrying…"
                    is MessagingEvent.CallIncoming, is MessagingEvent.CallEnded, is MessagingEvent.CallPeerVideo, is MessagingEvent.CallStatus -> calls.onEvent(e)
                    is MessagingEvent.MessagePinned -> repo.onPinned(e)
                    is MessagingEvent.LoggedOut -> {
                        session.setLinked(false)
                        stopService(Intent(this@ClassicApp, MessagingService::class.java))
                        _status.value = "Logged out from phone"
                    }
                    is MessagingEvent.Fatal -> _status.value = "Error: ${e.reason}"
                    is MessagingEvent.MessageReceived -> {
                        if (e.chatId == STATUS_CHAT) {
                            val isNewStatus = repo.onStatus(e)
                            if (isNewStatus && !e.fromMe && !e.historical && settings.notifyStatuses.value) {
                                Notifier.status(this@ClassicApp, avatars.personKey(e.senderId), e.pushName.ifBlank { e.senderId.substringBefore('@') })
                            }
                            return@collect
                        }
                        val isNew = repo.onIncoming(e)
                        if (!isNew || e.historical) return@collect // history never notifies
                        if (e.isGroup) launch { repo.ensureGroupTitle(e.chatId) }
                        if (!e.fromMe && (e.media?.kind == "image" || e.media?.kind == "sticker") && settings.autoDownloadImages.value &&
                            e.media.fileLength in 1..AUTO_DOWNLOAD_MAX_BYTES
                        ) {
                            launch { repo.downloadMedia(e.chatId, e.messageId) }
                        }
                        // Voice notes are small: fetch them so they play instantly.
                        if (!e.fromMe && e.media?.kind == "audio" && e.media.voice && e.media.fileLength in 1..VOICE_AUTO_MAX_BYTES) {
                            launch { repo.downloadMedia(e.chatId, e.messageId) }
                        }
                        // Being mentioned (by me or by @all) notifies even in a muted chat.
                        val ownId = runCatching { messaging.ownJid() }.getOrDefault("")
                        val mentionedMe = !e.fromMe && (
                            e.mentionsAll || e.mentions.any {
                                avatars.personKey(it) == avatars.personKey(ownId) ||
                                    it.substringBefore('@').substringBefore(':') == ownId.substringBefore('@').substringBefore(':')
                            }
                            )
                        if (!e.fromMe && !repo.viewing(e.chatId) && (!repo.isMuted(e.chatId) || mentionedMe)) {
                            val who = if (e.isGroup) "${e.pushName.ifBlank { e.senderId.substringBefore('@') }}: " else ""
                            val body = if (e.media?.kind == "contact") {
                                "Contact: " + com.classic.whatsapp.data.contactsOf(e.text).joinToString { it.first }
                            } else e.text.ifBlank {
                                when (e.media?.kind) {
                                    "image" -> "Photo"
                                    "video" -> "Video"
                                    "document" -> e.media.fileName.ifBlank { "File" }
                                    "audio" -> if (e.media.voice) "Voice message" else "Audio"
                                    "viewonce" -> "View once message"
                                    else -> ""
                                }
                            }
                            val tag = if (!mentionedMe) "" else if (e.mentionsAll) "@all: " else "Mentioned you: "
                            Notifier.message(this@ClassicApp, e.chatId, repo.title(e.chatId), tag + who + body, e.timestampMs)
                        }
                    }
                    is MessagingEvent.ReceiptReceived -> repo.onReceipt(e)
                    is MessagingEvent.MessageRevoked -> repo.onRevoked(e)
                    is MessagingEvent.MessageEdited -> repo.onEdited(e)
                    is MessagingEvent.ReactionReceived -> repo.onReaction(e)
                    is MessagingEvent.LinkPreview -> repo.onLinkPreview(e)
                    is MessagingEvent.Typing -> repo.onTyping(e)
                    is MessagingEvent.PollInfo -> repo.onPollInfo(e)
                    is MessagingEvent.PollVote -> repo.onPollVote(e)
                    is MessagingEvent.ServerId -> repo.onServerId(e)
                    is MessagingEvent.LiveReactions -> repo.onLiveReactions(e)
                    is MessagingEvent.ChatInfo -> repo.applyChatName(e.chatId, e.name)
                    is MessagingEvent.ContactNames -> repo.applyContactNames(e.names)
                    else -> Unit
                }
            }
        }
        if (session.linked.value) _status.value = "Connecting…"
    }

    /** Pull-to-refresh: make sure the connection service runs and re-read the channel list. */
    suspend fun refreshNow() {
        ensureService()
        try {
            repo.syncChannels()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // offline: the status line shows it
        }
    }

    /** Starts the foreground service (which starts the engine) if this device is linked. */
    fun ensureService() {
        if (session.linked.value) {
            ContextCompat.startForegroundService(this, Intent(this, MessagingService::class.java))
        }
    }

    /** Disconnect, delete the Rust session and all local chats. */
    suspend fun clearEverything() {
        stopService(Intent(this, MessagingService::class.java))
        messaging.clearSession()
        withContext(Dispatchers.IO) { db.clearAllTables() }
        repo.clearCommunityData()
        repo.clearProfile()
        avatars.clear()
        session.setLinked(false)
        _status.value = "Not connected"
    }
}
