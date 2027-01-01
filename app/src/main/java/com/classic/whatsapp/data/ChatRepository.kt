package com.classic.whatsapp.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.classic.whatsapp.messaging.Community
import com.classic.whatsapp.messaging.GroupDetailsInfo
import com.classic.whatsapp.messaging.CommunityGroup
import com.classic.whatsapp.messaging.MediaDescriptor
import com.classic.whatsapp.messaging.MessagingClient
import com.classic.whatsapp.messaging.MessagingEvent
import com.classic.whatsapp.messaging.PollVoteInfo
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

private const val STATUS_CHAT_ID = "status@broadcast"
private const val STATUS_TTL_MS = 24L * 60 * 60 * 1000

class ChatRepository(
    private val ctx: Context,
    private val db: AppDatabase,
    private val client: MessagingClient,
    private val settings: AppSettings,
) {
    private val dao = db.dao()

    val chats: Flow<List<ChatEntity>> = dao.observeChats()
    val hiddenChats: Flow<List<ChatEntity>> = dao.observeHiddenChats()
    fun chat(chatId: String): Flow<ChatEntity?> = dao.observeChat(chatId)
    fun messages(chatId: String): Flow<List<MessageEntity>> = dao.observeMessages(chatId)

    /** Chat whose screen is currently composed. */
    val openChatId = MutableStateFlow<String?>(null)

    /** True while the activity is visible (read receipts/notifications depend on it). */
    val foreground = MutableStateFlow(false)

    /** Message ids being downloaded right now. */
    val downloading = MutableStateFlow<Set<String>>(emptySet())
    val lastError = MutableStateFlow<String?>(null)

    fun viewing(chatId: String) = foreground.value && openChatId.value == chatId

    suspend fun openChat(chatId: String) {
        openChatId.value = chatId
    }

    fun closeChat() {
        openChatId.value = null
    }

    suspend fun title(chatId: String): String = dao.getChat(chatId)?.displayTitle ?: chatId.substringBefore('@')

    /** Creates (or un-hides) a 1:1 chat for a phone number given as digits with country code. */
    suspend fun createChat(digits: String): String {
        val chatId = "$digits@s.whatsapp.net"
        val existing = dao.getChat(chatId)
        if (existing == null) {
            dao.upsertChat(
                ChatEntity(chatId, digits, false, "", System.currentTimeMillis(), 0, customName = dao.savedContactName(chatId).orEmpty()),
            )
        } else if (existing.hidden) {
            dao.setHidden(chatId, false)
        }
        return chatId
    }

    // ---- saved contacts (own address book) ----

    val savedContacts: Flow<List<SavedContactEntity>> = dao.observeSavedContacts()

    /** Saves (or edits) a contact; an existing chat with that number is shown under the contact's name. Returns its jid. */
    suspend fun saveContact(name: String, digits: String, oldJid: String? = null, fromChat: String? = null): String {
        val jid = "$digits@s.whatsapp.net"
        db.withTransaction {
            if (oldJid != null && oldJid != jid) removeContactName(oldJid)
            dao.upsertSavedContact(SavedContactEntity(jid, name))
            // Chats of the same person under another id (anonymous @lid) move into the number's chat.
            val sources = LinkedHashSet<String>()
            if (fromChat != null && fromChat != jid && fromChat.endsWith("@lid")) sources.add(fromChat)
            dao.lidChatIds().filter { lidPhone(it) == digits }.forEach { sources.add(it) }
            sources.forEach { mergeChat(it, jid) }
            if (dao.getChat(jid) != null) dao.setCustomName(jid, name)
        }
        return jid
    }

    // ---- chat aliases (anonymous id -> number chat) ----

    private val aliasPrefs = ctx.getSharedPreferences("chat_alias", Context.MODE_PRIVATE)
    private val aliases = HashMap<String, String>().apply {
        aliasPrefs.all.forEach { (k, v) -> if (v is String) put(k, v) }
    }

    /** Phone number (digits) of an anonymous id, when known from group member lists. Set by the app. */
    var lidPhone: (String) -> String? = { null }

    /** The chat id messages of [chatId] are stored under (itself unless it was merged into a number's chat). */
    @Synchronized
    fun resolveChat(chatId: String): String = aliases[chatId] ?: chatId

    /** Merges 1:1 chats that belong to the same person (e.g. one under the number, one under the anonymous id) into the most recent one. */
    suspend fun mergeDuplicatePersonChats(personKey: (String) -> String) {
        val people = dao.allChats().filter { !it.isGroup && (it.chatId.endsWith("@s.whatsapp.net") || it.chatId.endsWith("@lid")) }
        people.groupBy { personKey(it.chatId) }.values.filter { it.size > 1 }.forEach { group ->
            val target = group.maxByOrNull { it.lastTimestamp }!!.chatId
            group.filter { it.chatId != target }.forEach { mergeChat(it.chatId, target) }
        }
    }

    /** Moves all messages of chat [from] into chat [to] and routes future messages of [from] there. */
    suspend fun mergeChat(from: String, to: String) {
        if (from == to) return
        db.withTransaction {
            val src = dao.getChat(from)
            if (src != null) {
                val dst = dao.getChat(to)
                dao.moveMessages(from, to)
                dao.deleteMessagesOf(from)
                dao.retargetSender(from, to)
                val merged = if (dst == null) {
                    src.copy(chatId = to, isGroup = false)
                } else {
                    dst.copy(
                        lastText = if (src.lastTimestamp > dst.lastTimestamp) src.lastText else dst.lastText,
                        lastTimestamp = maxOf(src.lastTimestamp, dst.lastTimestamp),
                        unread = dst.unread + src.unread,
                        hidden = dst.hidden && src.hidden,
                        mutedUntil = maxOf(dst.mutedUntil, src.mutedUntil),
                    )
                }
                dao.upsertChat(merged)
                dao.deleteChat(from)
            }
        }
        synchronized(this) { aliases[from] = to }
        aliasPrefs.edit().putString(from, to).apply()
    }

    suspend fun deleteContact(jid: String) = db.withTransaction { removeContactName(jid) }

    /** Deletes the contact and takes its name off the chat (a rename done by hand is left alone). */
    private suspend fun removeContactName(jid: String) {
        val saved = dao.savedContactName(jid)
        dao.deleteSavedContact(jid)
        val chat = dao.getChat(jid)
        if (saved != null && chat != null && chat.customName == saved) dao.setCustomName(jid, "")
    }

    // ---- own profile ----

    val profilePhotoFile: File get() = File(ctx.filesDir, "profile.jpg")

    suspend fun setDisplayName(name: String) {
        client.setDisplayName(name)
        settings.setProfileName(name)
    }

    suspend fun setAbout(text: String) {
        client.setAbout(text)
        settings.setProfileAbout(text)
        settings.aboutKeepLastSet = System.currentTimeMillis()
    }

    suspend fun setProfilePicture(jpeg: ByteArray) {
        client.setProfilePicture(jpeg)
        withContext(Dispatchers.IO) { profilePhotoFile.writeBytes(jpeg) }
    }

    suspend fun removeProfilePicture() {
        client.setProfilePicture(null)
        withContext(Dispatchers.IO) { profilePhotoFile.delete() }
    }

    fun clearProfile() {
        settings.clearProfile()
        profilePhotoFile.delete()
    }

    // ---- local contact editing ----

    /** Renames a chat; for a saved contact the contact is renamed too, so both lists agree. */
    suspend fun rename(chatId: String, name: String) {
        val n = name.trim()
        db.withTransaction {
            if (n.isNotEmpty() && dao.savedContactName(chatId) != null) dao.upsertSavedContact(SavedContactEntity(chatId, n))
            dao.setCustomName(chatId, n)
        }
    }

    suspend fun hide(chatId: String) = dao.setHidden(chatId, true)

    suspend fun unhide(chatId: String) = dao.setHidden(chatId, false)

    suspend fun delete(chatId: String) {
        for (m in dao.getMessages(chatId)) {
            if (m.mediaPath.isNotBlank()) File(m.mediaPath).delete()
            if (m.thumbPath.isNotBlank()) File(m.thumbPath).delete()
        }
        db.withTransaction {
            dao.deleteMessagesOf(chatId)
            dao.deleteChat(chatId)
        }
    }

    // ---- incoming ----

    /** Returns true if the message was new. Historical messages never notify or send receipts. */
    suspend fun onIncoming(m: MessagingEvent.MessageReceived): Boolean {
        val media = m.media
        val thumbPath = if (media != null && media.thumbnail.isNotEmpty()) {
            MediaFiles.saveThumb(ctx, m.messageId, media.thumbnail)
        } else ""
        val known = dao.contactName(m.chatId)
        val senderName = if (m.fromMe) "" else m.pushName.ifBlank {
            dao.contactName(m.senderId) ?: m.senderId.substringBefore('@')
        }
        return db.withTransaction {
            val msg = buildEntity(m, media, thumbPath, senderName)
            if (dao.insertMessage(msg) == -1L) {
                if (thumbPath.isNotEmpty()) File(thumbPath).delete()
                return@withTransaction false
            }
            val defaultTitle = when {
                m.chatId.endsWith("@newsletter") -> "Channel"
                m.isGroup -> "Group"
                else -> m.chatId.substringBefore('@')
            }
            val existing = dao.getChat(m.chatId)
            val base = existing ?: ChatEntity(
                chatId = m.chatId, title = defaultTitle, isGroup = m.isGroup,
                lastText = "", lastTimestamp = 0, unread = 0,
                customName = dao.savedContactName(m.chatId).orEmpty(),
            )
            val title = when {
                !m.isGroup && !m.fromMe && m.pushName.isNotBlank() -> m.pushName
                existing == null -> known ?: defaultTitle
                (existing.title == defaultTitle || existing.title == m.chatId.substringBefore('@')) && known != null -> known
                else -> existing.title
            }
            val countsUnread = !m.fromMe && !m.historical && !viewing(m.chatId)
            val isNewest = m.timestampMs >= base.lastTimestamp
            dao.upsertChat(
                base.copy(
                    title = title,
                    isGroup = m.isGroup,
                    lastText = if (isNewest) previewWithPrefix(msg) else base.lastText,
                    lastTimestamp = if (isNewest) m.timestampMs else base.lastTimestamp,
                    unread = base.unread + if (countsUnread) 1 else 0,
                    hidden = if (m.historical) base.hidden else false, // live message brings a hidden chat back
                ),
            )
            true
        }
    }

    /** Status updates (status@broadcast): stored like messages but never shown as a chat. */
    suspend fun onStatus(m: MessagingEvent.MessageReceived): Boolean {
        val media = m.media
        val thumbPath = if (media != null && media.thumbnail.isNotEmpty()) {
            MediaFiles.saveThumb(ctx, m.messageId, media.thumbnail)
        } else ""
        val name = if (m.fromMe) "You" else m.pushName.ifBlank { dao.contactName(m.senderId) ?: m.senderId.substringBefore('@') }
        val msg = buildEntity(m, media, thumbPath, name).copy(incomingRead = m.fromMe)
        val inserted = dao.insertMessage(msg) != -1L
        if (!inserted && thumbPath.isNotEmpty()) File(thumbPath).delete()
        return inserted
    }

    private fun buildEntity(m: MessagingEvent.MessageReceived, media: MediaDescriptor?, thumbPath: String, senderName: String) =
        MessageEntity(
            chatId = m.chatId,
            messageId = m.messageId,
            senderId = m.senderId,
            senderName = senderName,
            text = m.text.ifBlank { media?.caption.orEmpty() },
            timestamp = m.timestampMs,
            fromMe = m.fromMe,
            status = STATUS_SENT,
            kind = media?.kind ?: "text",
            thumbPath = thumbPath,
            mimeType = media?.mimeType.orEmpty(),
            fileName = media?.fileName.orEmpty(),
            fileLength = media?.fileLength ?: 0,
            mediaRef = if (media != null && media.kind != "viewonce" && media.kind != "poll" && media.kind != "masked" && media.kind != "contact") media.toJson() else "",
            // history, and messages sent from our other devices, count as already read
            incomingRead = m.fromMe || m.historical,
            replyToId = m.replyToId,
            replyToSender = m.replyToSender,
            replyToText = m.replyToText,
            forwarded = m.forwarded,
            // "*all" marks an @all mention (it counts as mentioning me in the search filter and in notifications).
            mentions = (m.mentions + if (m.mentionsAll) listOf("*all") else emptyList()).joinToString(","),
            replyToChat = m.replyToChat,
            albumId = m.albumParentId,
            reshared = m.reshared,
            statusBg = m.backgroundArgb,
            durationSecs = media?.durationSecs ?: 0,
            voice = media?.voice ?: false,
        )

    // ---- history sync results ----

    suspend fun applyContactNames(names: List<Pair<String, String>>) {
        if (names.isEmpty()) return
        db.withTransaction {
            dao.upsertContacts(names.map { ContactEntity(it.first, it.second) })
            names.forEach { (jid, name) -> dao.renameIfDefault(jid, name, jid.substringBefore('@')) }
        }
    }

    suspend fun applyChatName(chatId: String, name: String) {
        dao.upsertContacts(listOf(ContactEntity(chatId, name)))
        dao.renameIfDefault(chatId, name, chatId.substringBefore('@'))
    }

    // ---- statuses ----

    /** Status updates from the last 24 hours, oldest first. */
    fun statuses(): Flow<List<MessageEntity>> = dao.observeStatuses(System.currentTimeMillis() - STATUS_TTL_MS) // own statuses older than 24 h only live in the history

    /** Everything I posted, newest first; it stays until [clearStatusHistory]. */
    fun statusHistory(): Flow<List<MessageEntity>> = dao.observeOwnStatusHistory()

    /** Deletes my old statuses with their files and the record of who viewed them. */
    suspend fun clearStatusHistory() {
        val own = dao.ownStatuses()
        for (m in own) {
            if (m.mediaPath.isNotBlank()) File(m.mediaPath).delete()
            if (m.thumbPath.isNotBlank()) File(m.thumbPath).delete()
        }
        own.map { it.messageId }.chunked(500).forEach { dao.deleteReceipts(it) }
        dao.deleteOwnStatuses()
    }

    /** True while a status with this id can still be opened (it lives 24 hours). */
    suspend fun statusAvailable(messageId: String): Boolean =
        dao.statusCount(messageId, System.currentTimeMillis() - STATUS_TTL_MS) > 0

    suspend fun purgeExpiredStatuses() {
        val before = System.currentTimeMillis() - STATUS_TTL_MS
        for (m in dao.expiredStatuses(before)) {
            if (m.mediaPath.isNotBlank()) File(m.mediaPath).delete()
            if (m.thumbPath.isNotBlank()) File(m.thumbPath).delete()
        }
        dao.deleteExpiredStatuses(before)
    }

    /** Sends the "viewed" receipt for a status (respects the read-receipts setting). */
    suspend fun markStatusViewed(m: MessageEntity) {
        if (m.fromMe || m.incomingRead) return
        if (settings.sendReadReceipts.value) {
            try {
                client.markRead(STATUS_CHAT_ID, m.senderId, listOf(m.messageId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return // retried the next time it is viewed
            }
        }
        dao.markIncomingRead(STATUS_CHAT_ID, listOf(m.messageId))
    }

    suspend fun mediaPath(chatId: String, messageId: String): String? =
        dao.getMessage(chatId, messageId)?.mediaPath?.takeIf { it.isNotBlank() && File(it).exists() }

    suspend fun onReceipt(e: MessagingEvent.ReceiptReceived) {
        if (e.messageIds.isEmpty()) return
        val now = System.currentTimeMillis()
        if (e.kind == "read") dao.markReadByPeer(e.messageIds, now) else dao.markDelivered(e.messageIds, now)
        // Groups: remember who delivered / read each message (the main status above only tracks the first one).
        if (e.participant.isNotBlank() && e.messageIds.isNotEmpty() && e.participant.substringBefore('@').substringBefore(':') != "status") {
            val who = e.participant
            for (id in e.messageIds) {
                val old = dao.receipt(id, who)
                dao.putReceipt(
                    ReceiptEntity(
                        id, who,
                        deliveredAt = old?.deliveredAt?.takeIf { it > 0 } ?: now,
                        readAt = if (e.kind == "read") (old?.readAt?.takeIf { it > 0 } ?: now) else (old?.readAt ?: 0L),
                    ),
                )
            }
        }
    }

    /** Group members who read our messages in this chat, oldest read first. */
    fun readReceipts(chatId: String): Flow<List<ReceiptEntity>> = dao.observeReadReceipts(chatId)

    suspend fun receiptsOf(messageId: String): List<ReceiptEntity> = dao.receiptsFor(messageId)

    /**
     * Marks the chat read: sends read receipts (if enabled) for incoming messages not yet
     * acknowledged and clears the unread counter. Only call while the chat is on screen.
     */
    suspend fun markConversationRead(chatId: String) {
        val pending = dao.unreadIncoming(chatId)
        if (pending.isNotEmpty()) {
            val done = mutableListOf<String>()
            if (settings.sendReadReceipts.value) {
                pending.groupBy { it.senderId }.forEach { (sender, msgs) ->
                    val ids = msgs.map { it.messageId }
                    try {
                        client.markRead(chatId, if (chatId.endsWith("@g.us")) sender else "", ids)
                        done += ids
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // not connected right now; retried the next time the chat is viewed
                    }
                }
            } else {
                done += pending.map { it.messageId }
            }
            if (done.isNotEmpty()) dao.markIncomingRead(chatId, done)
        }
        dao.markRead(chatId)
    }

    // ---- outgoing ----

    suspend fun sendText(chatId: String, text: String, replyTo: MessageEntity? = null, quotedChat: String = "", forwarded: Boolean = false, forwardOrigin: String = "", mentions: List<String> = emptyList()) {
        val tempId = "local-" + UUID.randomUUID()
        val now = System.currentTimeMillis()
        val msg = MessageEntity(
            chatId, tempId, "", "", text, now, true, STATUS_SENDING,
            replyToId = replyTo?.messageId.orEmpty(),
            replyToSender = if (replyTo == null || replyTo.fromMe) "" else replyTo.senderId,
            replyToText = replyTo?.let { quoteText(it) }.orEmpty(),
            replyToChat = quotedChat,
            forwarded = forwarded,
            forwardOrigin = forwardOrigin,
            mentions = mentions.joinToString(","),
        )
        db.withTransaction {
            dao.insertMessage(msg)
            touchChat(chatId, "You: $text", now)
        }
        deliver(msg)
    }

    /** Shares a contact card, shown in the chat like a received one. */
    suspend fun sendContact(chatId: String, name: String, number: String) {
        val now = System.currentTimeMillis()
        val card = "${name.replace('\t', ' ').replace('\n', ' ')}\t$number"
        val msg = MessageEntity(chatId, "local-" + UUID.randomUUID(), "", "", card, now, true, STATUS_SENDING, kind = "contact")
        db.withTransaction {
            dao.insertMessage(msg)
            touchChat(chatId, "You: [Contact] $name", now)
        }
        deliver(msg)
    }

    suspend fun blocked(jid: String): Boolean = client.isBlocked(jid)

    suspend fun setBlocked(jid: String, blocked: Boolean) = client.setBlocked(jid, blocked)

    suspend fun commonGroups(ids: List<String>): List<Pair<String, String>> = client.commonGroups(ids)

    /** Removes every message of a chat (and its downloaded files) on this device; the chat stays in the list. */
    suspend fun clearChat(chatId: String) {
        for (m in dao.getMessages(chatId)) {
            if (m.mediaPath.isNotBlank()) { File(m.mediaPath).delete(); File(m.mediaPath + ".wf").delete() }
            if (m.thumbPath.isNotBlank()) File(m.thumbPath).delete()
        }
        db.withTransaction {
            dao.deleteMessagesOf(chatId)
            refreshPreview(chatId)
        }
    }

    /** Sends a recorded voice note (ogg/opus) that lives in [path]. */
    suspend fun sendVoice(chatId: String, path: String, secs: Int, waveform: ByteArray = ByteArray(0)) {
        val f = PendingFile(path, "voice.ogg", "audio/ogg; codecs=opus", File(path).length())
        sendMedia(chatId, f, "", voice = true, durationOverride = secs, waveform = waveform)
    }

    suspend fun sendMedia(chatId: String, f: PendingFile, caption: String, voice: Boolean = false, durationOverride: Int = 0, forwarded: Boolean = false, waveform: ByteArray = ByteArray(0), forwardOrigin: String = "") {
        val src = File(f.path)
        val mime = MediaFiles.normalizeMime(f.mime, f.name)
        val kind = MediaFiles.kindOf(mime)
        val tempId = "local-" + UUID.randomUUID()
        val now = System.currentTimeMillis()
        val dest = File(MediaFiles.dir(ctx, "out"), MediaFiles.safe(tempId) + "." + MediaFiles.extension(mime, f.name))
        val file = try {
            src.copyTo(dest, overwrite = true)
            src.delete()
            dest
        } catch (e: Exception) {
            lastError.value = "Cannot read the file"
            return
        }
        // Kept beside the file so a retry can still send the waveform.
        if (voice && waveform.isNotEmpty()) runCatching { File(file.path + ".wf").writeBytes(waveform) }
        val thumb = MediaFiles.thumbnail(file, kind)
        val thumbPath = if (thumb.isNotEmpty()) MediaFiles.saveThumb(ctx, tempId, thumb) else ""
        val msg = MessageEntity(
            chatId = chatId, messageId = tempId, senderId = "", senderName = "",
            text = caption, timestamp = now, fromMe = true, status = STATUS_SENDING,
            kind = kind, mediaPath = file.path, thumbPath = thumbPath, mimeType = mime,
            fileName = f.name, fileLength = file.length(),
            durationSecs = when {
                durationOverride > 0 -> durationOverride
                kind == "video" || kind == "audio" -> MediaFiles.videoDurationSecs(file)
                else -> 0
            },
            voice = voice,
            forwarded = forwarded,
            forwardOrigin = forwardOrigin,
        )
        db.withTransaction {
            dao.insertMessage(msg)
            touchChat(chatId, "You: " + preview(msg), now)
        }
        deliver(msg)
    }

    /** Tap on a "failed to send" message. */
    suspend fun retry(chatId: String, messageId: String) {
        val m = dao.getMessage(chatId, messageId) ?: return
        if (m.status != STATUS_FAILED) return
        lastError.value = null
        dao.setStatus(chatId, messageId, STATUS_SENDING)
        deliver(m.copy(status = STATUS_SENDING))
    }

    private suspend fun deliver(m: MessageEntity) {
        try {
            val realId = if (m.kind == "contact") {
                val (name, number) = contactsOf(m.text).first()
                client.sendContact(m.chatId, name, number)
            } else if (m.kind == "text") {
                // Links are never previewed: nothing is fetched and no preview data is sent.
if (m.mentions.isNotBlank() && !m.forwarded) {
                    val ids = m.mentions.split(',').filter { it.isNotBlank() }
                    client.sendTextMentioning(m.chatId, m.text, ids.filter { it != "*all" }, "*all" in ids, m.replyToId, m.replyToSender, m.replyToText)
                } else {
                    client.sendText(m.chatId, m.text, m.replyToId, m.replyToSender, m.replyToText, m.replyToChat, m.forwarded, m.forwardOrigin)
                }
            } else {
                val file = File(m.mediaPath)
                if (!file.exists()) throw IllegalStateException("File is gone")
                if (file.length() > MediaFiles.MAX_UPLOAD_BYTES) throw IllegalStateException("File too large (limit 256 MB)")
                val thumb = if (m.thumbPath.isNotBlank() && File(m.thumbPath).exists()) File(m.thumbPath).readBytes() else ByteArray(0)
                val wf = if (m.voice) runCatching { File(m.mediaPath + ".wf").readBytes() }.getOrDefault(ByteArray(0)) else ByteArray(0)
                client.sendMedia(
                    m.chatId, m.kind, m.mediaPath, m.mimeType, m.fileName, m.text, thumb,
                    m.durationSecs, m.voice, m.forwarded, wf, m.forwardOrigin,
                )
            }
            rekey(m.chatId, m.messageId, realId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError.value = e.message ?: "Sending failed"
            dao.setStatus(m.chatId, m.messageId, STATUS_FAILED)
        }
    }

    // ---- delete / group names ----

    /** Removes the message on this device only. */
    suspend fun deleteForMe(chatId: String, messageId: String) {
        dao.getMessage(chatId, messageId)?.let {
            if (it.mediaPath.isNotBlank()) { File(it.mediaPath).delete(); File(it.mediaPath + ".wf").delete() }
            if (it.thumbPath.isNotBlank()) File(it.thumbPath).delete()
        }
        dao.deleteMessage(chatId, messageId)
        refreshPreview(chatId)
    }

    /** Incoming messages not yet acknowledged, read before [markConversationRead] clears them (for the "N unread" divider). */
    suspend fun unreadSnapshot(chatId: String): List<MessageEntity> = dao.unreadIncoming(chatId)

    /** Forwards each item to [chatId] as its own message, in order, with the "Forwarded" label. */
    suspend fun forwardAll(chatId: String, items: List<ForwardItem>) {
        for (it in items) {
            val f = it.file
            if (f == null) sendText(chatId, it.text, forwarded = true, forwardOrigin = it.origin)
            else sendMedia(chatId, f, it.text, voice = it.voice, durationOverride = it.durationSecs, forwarded = true, forwardOrigin = it.origin)
        }
    }

    // ---- M9: edits, reactions, link previews, typing, mute, search ----

    /** Who is typing / recording right now: chatId -> (senderId -> state), in the order they started. */
    val typing = MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())
    private val typingTokens = HashMap<String, Any>()
    private val typingScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lastTypingSent = HashMap<String, Long>()

    fun onTyping(e: MessagingEvent.Typing) {
        val sender = e.senderId.replace(Regex(":\\d+@"), "@") // one person, whichever device
        val key = "${e.chatId}|$sender"
        if (e.state == "paused") {
            stopTyping(e.chatId, sender)
            return
        }
        val token = Any()
        synchronized(typingTokens) { typingTokens[key] = token }
        typing.update { it + (e.chatId to (it[e.chatId].orEmpty() + (sender to e.state))) }
        typingScope.launch {
            delay(10_000) // no "stopped" arrived
            if (synchronized(typingTokens) { typingTokens[key] === token }) stopTyping(e.chatId, sender)
        }
    }

    private fun stopTyping(chatId: String, sender: String) {
        typing.update { all ->
            val left = all[chatId].orEmpty() - sender
            if (left.isEmpty()) all - chatId else all + (chatId to left)
        }
    }

    /** Tells the other side that we are typing (at most every 5 s) or stopped. */
    fun notifyTyping(chatId: String, composing: Boolean) {
        if (chatId.endsWith("@newsletter") || chatId == STATUS_CHAT_ID) return
        val now = System.currentTimeMillis()
        if (composing) {
            if (now - (lastTypingSent[chatId] ?: 0L) < 5_000) return
            lastTypingSent[chatId] = now
        } else {
            if (lastTypingSent.remove(chatId) == null) return
        }
        typingScope.launch {
            try {
                client.sendTyping(chatId, if (composing) "composing" else "paused")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // best effort
            }
        }
    }

    suspend fun onEdited(e: MessagingEvent.MessageEdited) {
        dao.setEdited(e.chatId, e.messageId, e.newText)
        refreshPreview(e.chatId)
    }

    suspend fun onReaction(e: MessagingEvent.ReactionReceived) {
        val m = dao.getMessage(e.chatId, e.messageId) ?: return
        val who = if (e.fromMe) Reactions.ME else e.senderId
        dao.setReactions(e.chatId, e.messageId, Reactions.with(m.reactions, who, e.emoji))
    }

    suspend fun onLinkPreview(e: MessagingEvent.LinkPreview) {
        dao.setLink(e.chatId, e.messageId, e.url, e.title, e.description)
    }

    /** Sets our reaction on a message; reacting with the same emoji again removes it. */
    suspend fun react(chatId: String, messageId: String, emoji: String) {
        val m = dao.getMessage(chatId, messageId) ?: return
        val newEmoji = if (Reactions.mine(m.reactions) == emoji) "" else emoji
        try {
            client.sendReaction(chatId, messageId, if (m.fromMe) "" else m.senderId, m.fromMe, newEmoji)
            dao.setReactions(chatId, messageId, Reactions.with(m.reactions, Reactions.ME, newEmoji))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError.value = "Reaction failed: ${e.message ?: "unknown error"}"
        }
    }

    /** Edits one of our own text messages (WhatsApp allows this for 15 minutes). */
    suspend fun editMessage(chatId: String, messageId: String, newText: String) {
        try {
            client.editMessage(chatId, messageId, newText)
            dao.setEdited(chatId, messageId, newText)
            refreshPreview(chatId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError.value = "Edit failed: ${e.message ?: "unknown error"}"
        }
    }

    /** Mutes notifications for [chatId] until [untilMs] (0 = unmute, Long.MAX_VALUE = always). Local to this device. */
    suspend fun setMuted(chatId: String, untilMs: Long) = dao.setMutedUntil(chatId, untilMs)

    suspend fun isMuted(chatId: String): Boolean = (dao.getChat(chatId)?.mutedUntil ?: 0L) > System.currentTimeMillis()

    suspend fun searchMessages(chatId: String, query: String): List<MessageEntity> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return dao.searchMessages(chatId, escaped)
    }

    /** Someone deleted a message for everyone: drop its content and files, keep the "deleted" placeholder. */
    suspend fun onRevoked(e: MessagingEvent.MessageRevoked) {
        val m = dao.getMessage(e.chatId, e.messageId) ?: return
        if (m.kind == "deleted") return
        if (m.mediaPath.isNotBlank()) { File(m.mediaPath).delete(); File(m.mediaPath + ".wf").delete() }
        if (m.thumbPath.isNotBlank()) File(m.thumbPath).delete()
        dao.markDeleted(e.chatId, e.messageId)
        refreshPreview(e.chatId)
    }

    /** Deletes one of our own sent messages for everyone, then marks it deleted locally. */
    suspend fun deleteForEveryone(chatId: String, messageId: String) {
        try {
            client.revokeMessage(chatId, messageId)
            dao.getMessage(chatId, messageId)?.let {
                if (it.mediaPath.isNotBlank()) File(it.mediaPath).delete()
                if (it.thumbPath.isNotBlank()) File(it.thumbPath).delete()
            }
            dao.markDeleted(chatId, messageId)
            refreshPreview(chatId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError.value = "Delete failed: ${e.message ?: "unknown error"}"
        }
    }

    /** Looks up the real name of a group whose title is still the placeholder. */
    suspend fun ensureGroupTitle(chatId: String) {
        val chat = dao.getChat(chatId) ?: return
        if (!chat.isGroup || chat.title != "Group") return
        try {
            val subject = client.groupSubject(chatId)
            if (subject.isNotBlank()) dao.setTitle(chatId, subject)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // not connected / not available; tried again on the next incoming group message
        }
    }

    private suspend fun refreshPreview(chatId: String) {
        val last = dao.lastMessage(chatId)
        if (last == null) dao.setLast(chatId, "", dao.getChat(chatId)?.lastTimestamp ?: 0)
        else dao.setLast(chatId, (if (last.fromMe) "You: " else "") + preview(last), last.timestamp)
    }

    fun quoteText(m: MessageEntity): String = when {
        m.kind == "contact" -> preview(m)
        m.text.isNotBlank() -> m.text
        m.kind == "image" -> "[Photo]"
        m.kind == "sticker" -> "[Sticker]"
        m.kind == "video" -> "[Video]"
        m.kind == "document" -> m.fileName.ifBlank { "[File]" }
        m.kind == "audio" -> if (m.voice) "[Voice message]" else "[Audio]"
        else -> ""
    }

    // ---- communities / channels ----

    val communityCache = CommunityCache(File(ctx.filesDir, "communities-cache.json"))

    /** Channels are stored like chats (their posts arrive as incoming messages) but listed in the Communities tab. */
    val channelChats: Flow<List<ChatEntity>> = dao.observeChannels()

    /**
     * Posts a status to every saved contact and 1:1 chat partner, and keeps a local copy so it shows up as "My status".
     * [file] is null for a text status.
     */
    suspend fun postStatus(text: String, file: PendingFile?, caption: String, backgroundArgb: Long) {
        val recipients = (savedContacts.first().map { it.jid } + dao.allChats().map { it.chatId })
            .filter { it.endsWith("@s.whatsapp.net") }.distinct()
        val now = System.currentTimeMillis()
        var kind = "text"
        var mime = ""
        var local: File? = null
        var thumb = ByteArray(0)
        var secs = 0
        if (file != null) {
            mime = MediaFiles.normalizeMime(file.mime, file.name)
            kind = MediaFiles.kindOf(mime)
            if (kind != "image" && kind != "video") throw IllegalArgumentException("Pick a photo or a video")
            val dest = File(MediaFiles.dir(ctx, "out"), MediaFiles.safe("status-$now") + "." + MediaFiles.extension(mime, file.name))
            File(file.path).copyTo(dest, overwrite = true)
            local = dest
            thumb = MediaFiles.thumbnail(dest, kind)
            if (kind == "video") secs = MediaFiles.videoDurationSecs(dest)
        }
        val id = client.postStatus(kind, text, local?.path.orEmpty(), mime, caption, thumb, secs, backgroundArgb, recipients)
        val thumbPath = if (thumb.isNotEmpty()) MediaFiles.saveThumb(ctx, id, thumb) else ""
        val own = runCatching { client.ownJid() }.getOrDefault("")
        dao.insertMessage(
            MessageEntity(
                chatId = STATUS_CHAT_ID, messageId = id, senderId = own, senderName = "", text = if (kind == "text") text else caption,
                timestamp = now, fromMe = true, status = STATUS_SENT, kind = kind, mediaPath = local?.path.orEmpty(),
                thumbPath = thumbPath, mimeType = mime, fileName = file?.name.orEmpty(), fileLength = local?.length() ?: 0L, durationSecs = secs,
                statusBg = if (kind == "text") backgroundArgb else 0L,
            ),
        )
    }

    /** Pinned messages of a chat that have not expired yet. */
    fun pinned(chatId: String): Flow<List<MessageEntity>> = dao.observePinnedAll(chatId)

    /** A pin / unpin from us or someone else; [durationSecs] > 0 pins for that long. */
    suspend fun onPinned(e: MessagingEvent.MessagePinned) {
        // A pin without a duration (not sent by some clients) lasts 7 days instead of expiring at once.
        val secs = if (e.durationSecs > 0) e.durationSecs else 7 * 24 * 3600
        dao.setPinned(e.chatId, e.targetId, if (e.pin) System.currentTimeMillis() + secs * 1000L else 0L)
    }

    /** Pins `m` for everyone (WhatsApp: 24 hours, 7 days or 30 days) or unpins it (`durationSecs` 0). */
    suspend fun pinMessage(chatId: String, m: MessageEntity, durationSecs: Int) {
        val pin = durationSecs > 0
        client.pinMessage(chatId, m.messageId, m.fromMe, if (m.fromMe) "" else m.senderId, pin, durationSecs)
        dao.setPinned(chatId, m.messageId, if (pin) System.currentTimeMillis() + durationSecs * 1000L else 0L)
    }

    val callLog: Flow<List<CallLogEntity>> = dao.observeCallLog()

    suspend fun logCall(row: CallLogEntity) {
        if (row.callId.isNotBlank() && dao.callLogCount(row.callId) > 0) return // one row per call
        dao.insertCallLog(row)
    }

    suspend fun clearCallLog() = dao.clearCallLog()

    /** Saved name, chat title or the bare number for a call peer. */
    suspend fun callPeerName(jid: String): String {
        val id = jid.replace(Regex(":\\d+@"), "@")
        val phone = when {
            id.endsWith("@s.whatsapp.net") -> id.substringBefore('@')
            id.endsWith("@lid") -> runCatching { client.phoneForLid(id) }.getOrDefault("").filter { it.isDigit() }
            else -> ""
        }
        val ids = listOfNotNull(if (phone.isBlank()) null else "$phone@s.whatsapp.net", id)
        return ids.firstNotNullOfOrNull { dao.contactName(it)?.takeIf { n -> n.isNotBlank() } }
            ?: ids.firstNotNullOfOrNull { realName(dao.getChat(it)?.displayTitle) }
            ?: if (phone.isNotBlank()) "+$phone" else id.substringBefore('@')
    }

    fun clearCommunityData() = communityCache.clear()

    /**
     * Name and "+number" (blank when hidden or already the name) of someone who reacted. [known] maps a user id or number
     * to the names seen in the chat.
     */
    suspend fun reactor(jid: String, known: Map<String, String>): Pair<String, String> {
        val user = jid.substringBefore('@')
        val phone = if (jid.endsWith("@s.whatsapp.net")) user
        else runCatching { client.phoneForLid(jid) }.getOrDefault("").filter { it.isDigit() }
        val ids = listOfNotNull(if (phone.isBlank()) null else "$phone@s.whatsapp.net", jid)
        fun String?.real() = realName(this)
        val name = ids.firstNotNullOfOrNull { dao.contactName(it)?.takeIf { n -> n.isNotBlank() } }
            ?: ids.firstNotNullOfOrNull { dao.getChat(it)?.displayTitle.real() }
            ?: known[user].real()
            ?: known[phone].real()
        val number = if (phone.isBlank()) "" else "+$phone"
        return if (name != null) name to number else number.ifBlank { "Unknown member" } to ""
    }

    /** Message counts and media size per chat, grouped as the Storage screen shows them. */
    suspend fun storageStats(): StorageStats = withContext(Dispatchers.IO) {
        val titles = dao.allChats().associate { it.chatId to it.displayTitle.ifBlank { it.chatId.substringBefore('@') } }
        val counts = dao.messageCounts().associate { it.chatId to it.n }
        val bytes = HashMap<String, Long>()
        val seen = HashSet<String>()
        dao.mediaFiles().forEach { r ->
            for (path in listOf(r.mediaPath, r.thumbPath)) {
                if (path.isBlank() || !seen.add(path)) continue
                val len = File(path).length()
                if (len > 0) bytes[r.chatId] = (bytes[r.chatId] ?: 0L) + len
            }
        }
        val communityGroupIds = communityCache.load().groups.values.flatten().map { it.id }.toSet()
        val rows = (counts.keys + bytes.keys).map { id ->
            val title = if (id == STATUS_CHAT_ID) "Status updates" else titles[id] ?: id.substringBefore('@')
            StorageRow(id, title, counts[id] ?: 0, bytes[id] ?: 0L)
        }.sortedWith(compareByDescending<StorageRow> { it.mediaBytes }.thenByDescending { it.messages })
        StorageStats(
            chats = rows.filter { it.chatId.endsWith("@s.whatsapp.net") || it.chatId.endsWith("@lid") || it.chatId == STATUS_CHAT_ID },
            groups = rows.filter { it.chatId.endsWith("@g.us") && it.chatId !in communityGroupIds },
            communityGroups = rows.filter { it.chatId.endsWith("@g.us") && it.chatId in communityGroupIds },
            channels = rows.filter { it.chatId.endsWith("@newsletter") },
        )
    }


    /** Reading a channel only clears the local unread state: no read receipts are sent for channel posts. */
    suspend fun markChannelRead(chatId: String) {
        val ids = dao.unreadIncoming(chatId).map { it.messageId }
        if (ids.isNotEmpty()) dao.markIncomingRead(chatId, ids)
        dao.markRead(chatId)
    }

    /**
     * Names the followed channels (and adds those without posts yet) from the server's list. The posts themselves come
     * from incoming messages, so a failure here only leaves default names.
     */
    /** Short result of the last channel reaction refresh, shown on the channel screen while this is being tested. */
    val channelReactionStatus = MutableStateFlow("")

    /** Fetches the reaction counts of the latest channel posts and stores them on the matching posts. */
    /** Returns false when the request failed (the caller then waits longer before asking again). */
    suspend fun refreshChannelReactions(chatId: String): Boolean {
        val started = System.currentTimeMillis()
        try {
            val posts = client.channelReactions(chatId, 30)
            var withCounts = 0
            var matched = 0
            for (p in posts) {
                if (p.counts.any { it.second > 0 }) withCounts++
                val m = dao.getMessage(chatId, p.messageId)
                    ?: dao.findByTime(chatId, p.timestampSecs * 1000, p.timestampSecs * 1000 + 999)
                    ?: continue
                if (p.deleted) {
                    onRevoked(MessagingEvent.MessageRevoked(chatId, m.messageId))
                    continue
                }
                matched++
                // Remember the server's id of the post: pushed (live) reaction counts refer to it.
                if (p.serverId != 0L && m.serverId != p.serverId) dao.setServerId(chatId, m.messageId, p.serverId)
                val encoded = Reactions.with(Reactions.encodeCounts(p.counts), Reactions.ME, Reactions.mine(m.reactions))
                if (encoded != m.reactions) dao.setReactions(chatId, m.messageId, encoded)
            }
            channelReactionStatus.value = "Reactions (${(System.currentTimeMillis() - started) / 1000}s): ${posts.size} posts from server, $withCounts with counts, $matched matched " +
                "(server id ${posts.firstOrNull()?.messageId?.take(8)}, stored id ${dao.lastMessageId(chatId)?.take(8)})"
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            channelReactionStatus.value = "Reactions failed after ${(System.currentTimeMillis() - started) / 1000}s: ${e.message?.removePrefix("v1=") ?: "unknown error"}"
            return false
        }
    }

    /** Reacts to a channel post (same emoji again removes it), then refreshes the counts. */
    suspend fun reactChannel(chatId: String, m: MessageEntity, emoji: String) {
        val newEmoji = if (Reactions.mine(m.reactions) == emoji) "" else emoji
        try {
            client.channelReact(chatId, m.messageId, m.timestamp / 1000, newEmoji)
            dao.setReactions(chatId, m.messageId, Reactions.with(m.reactions, Reactions.ME, newEmoji))
            refreshChannelReactions(chatId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError.value = "Reaction failed: ${e.message ?: "unknown error"}"
        }
    }

    /** Origin string for forwarding a channel post (channel name + server id when it can be found). */
    suspend fun channelOrigin(m: MessageEntity): String {
        val name = dao.getChat(m.chatId)?.displayTitle.orEmpty()
        val serverId = try {
            client.channelPostServerId(m.chatId, m.messageId, m.timestamp / 1000)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            0L
        }
        return "${m.chatId}\u0001$name\u0001$serverId"
    }

    /** The newest post of a chat (used for the channel cards). */
    fun latestPost(chatId: String): Flow<MessageEntity?> = dao.observeLatestMessage(chatId)

    /** Sends one of "My stickers" (a 512x512 WebP file). */
    suspend fun sendSticker(chatId: String, sticker: File) {
        val tempId = "local-" + UUID.randomUUID()
        val now = System.currentTimeMillis()
        val dest = File(MediaFiles.dir(ctx, "out"), MediaFiles.safe(tempId) + ".webp")
        try {
            sticker.copyTo(dest, overwrite = true)
        } catch (e: Exception) {
            lastError.value = "Cannot read the sticker"
            return
        }
        val msg = MessageEntity(
            chatId = chatId, messageId = tempId, senderId = "", senderName = "",
            text = "", timestamp = now, fromMe = true, status = STATUS_SENDING,
            kind = "sticker", mediaPath = dest.path, thumbPath = dest.path, mimeType = "image/webp",
            fileName = dest.name, fileLength = dest.length(),
        )
        db.withTransaction {
            dao.insertMessage(msg)
            touchChat(chatId, "You: [Sticker]", now)
        }
        deliver(msg)
    }

    // ---- polls ----

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private fun unhex(s: String): ByteArray =
        if (s.length % 2 != 0) ByteArray(0) else ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    suspend fun createPoll(chatId: String, question: String, options: List<String>, selectable: Int) {
        try {
            val r = client.createPoll(chatId, question, options, selectable)
            val now = System.currentTimeMillis()
            val msg = MessageEntity(
                chatId, r.messageId, "", "", question, now, true, STATUS_SENT,
                kind = "poll",
                pollOptions = options.joinToString("\n"),
                pollSelectable = selectable,
                pollSecret = hex(r.secret),
                pollResults = options.joinToString("\n") { "0" },
            )
            db.withTransaction {
                dao.insertMessage(msg)
                touchChat(chatId, "You: [Poll] $question", now)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError.value = "Poll failed: ${e.message?.removePrefix("v1=") ?: "unknown error"}"
        }
    }

    suspend fun onPollInfo(e: MessagingEvent.PollInfo) {
        dao.setPoll(e.chatId, e.messageId, e.options.joinToString("\n"), e.selectable, hex(e.secret), e.hideNames, e.endsAtMs)
        retally(e.chatId, e.messageId)
    }

    suspend fun onPollVote(e: MessagingEvent.PollVote) {
        val old = dao.pollVoteTime(e.chatId, e.pollId, e.voterId)
        if (old == null || e.timestampMs >= old) dao.upsertPollVote(PollVoteEntity(e.chatId, e.pollId, e.voterId, e.payload, e.iv, e.timestampMs))
        retally(e.chatId, e.pollId)
    }

    /** Decrypts all stored votes of a poll and stores how many other people chose each option. */
    private suspend fun retally(chatId: String, pollId: String) {
        val m = dao.getMessage(chatId, pollId) ?: return
        if (m.pollOptions.isBlank() || m.pollSecret.isBlank()) return
        val options = m.pollOptions.split('\n').filter { it.isNotEmpty() }
        val votes = dao.pollVotes(chatId, pollId).map { PollVoteInfo(it.voterId, it.payload, it.iv) }
        if (votes.isEmpty()) return
        try {
            val creator = if (m.fromMe) client.ownJid() else m.senderId
            val voters = client.pollTally(pollId, creator, unhex(m.pollSecret), options, votes)
            dao.setPollState(chatId, pollId, m.pollMine, voters.joinToString("\n") { it.size.toString() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // not connected yet, or the votes cannot be decrypted: keep the old numbers
        }
    }

    /** Who chose each option of a poll (other people's votes, in option order; our own vote is in `pollMine`). */
    suspend fun pollVoters(m: MessageEntity): List<List<String>> {
        val options = m.pollOptions.split('\n').filter { it.isNotEmpty() }
        val votes = dao.pollVotes(m.chatId, m.messageId).map { PollVoteInfo(it.voterId, it.payload, it.iv) }
        if (votes.isEmpty() || m.pollSecret.isBlank()) return options.map { emptyList() }
        val creator = if (m.fromMe) client.ownJid() else m.senderId
        return client.pollTally(m.messageId, creator, unhex(m.pollSecret), options, votes)
    }

    /** Votes for [selected] options (empty = remove our vote) and shows the choice right away. */
    suspend fun votePoll(chatId: String, m: MessageEntity, selected: List<String>) {
        // WhatsApp closes a poll at its end time; no vote is sent after it.
        if (m.pollEndsAt in 1..System.currentTimeMillis()) throw IllegalStateException("This poll has ended")
        try {
            val creator = if (m.fromMe) client.ownJid() else m.senderId
            client.pollVote(chatId, m.messageId, creator, unhex(m.pollSecret), selected)
            dao.setPollState(chatId, m.messageId, selected.joinToString("\n"), m.pollResults)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError.value = "Vote failed: ${e.message?.removePrefix("v1=") ?: "unknown error"}"
        }
    }

    // ---- live channel updates ----

    val channelLiveStatus = MutableStateFlow("")

    /** Asks the server to push reaction counts of a channel; returns the seconds until we must ask again. */
    suspend fun subscribeChannelLive(chatId: String): Long =
        try {
            val secs = client.subscribeChannelLive(chatId)
            channelLiveStatus.value = "Live updates: on for ${secs}s"
            secs
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            channelLiveStatus.value = "Live updates failed: ${e.message?.removePrefix("v1=") ?: "unknown error"}"
            0L
        }

    suspend fun onServerId(e: MessagingEvent.ServerId) = dao.setServerId(e.chatId, e.messageId, e.serverId)

    suspend fun onLiveReactions(e: MessagingEvent.LiveReactions) {
        var matched = 0
        for ((serverId, counts) in e.posts) {
            val m = dao.findByServerId(e.chatId, serverId) ?: continue
            matched++
            val encoded = Reactions.with(Reactions.encodeCounts(counts), Reactions.ME, Reactions.mine(m.reactions))
            if (encoded != m.reactions) dao.setReactions(e.chatId, m.messageId, encoded)
        }
        channelLiveStatus.value = "Live update: ${e.posts.size} posts, $matched matched"
    }

    // ---- group admin ----

    suspend fun groupDetails(groupId: String): GroupDetailsInfo = client.groupDetails(groupId)

    suspend fun groupSetPermission(groupId: String, key: String, value: Long) = client.groupSetPermission(groupId, key, value)

    suspend fun inviteInfo(code: String, channel: Boolean) = client.inviteInfo(code, channel)

    /** Joins or follows and makes sure there is a row to open. False: waiting for an admin. */
    suspend fun acceptInvite(code: String, target: com.classic.whatsapp.messaging.InviteTarget, channel: Boolean): Boolean {
        val joined = client.acceptInvite(code, target.jid, channel)
        if (joined) {
            if (channel) syncChannels()
            if (dao.getChat(target.jid) == null) {
                dao.upsertChat(ChatEntity(target.jid, target.name.ifBlank { if (channel) "Channel" else "Group" }, true, "", System.currentTimeMillis(), 0))
            }
        }
        return joined
    }

    /** The name to show for an "@<digits>" mention outside its chat: contact, chat, last seen push name, number. */
    suspend fun mentionName(user: String): String {
        for (jid in listOf("$user@s.whatsapp.net", "$user@lid")) {
            val found = reactor(jid, emptyMap()).first
            if (realName(found) != null && found != "Unknown member") return found
        }
        return dao.pushName(user)?.takeIf { it.isNotBlank() } ?: user
    }

    suspend fun groupSetSubject(groupId: String, subject: String) {
        client.groupSetSubject(groupId, subject)
        dao.setTitle(groupId, subject)
    }

    suspend fun groupSetDescription(groupId: String, description: String) = client.groupSetDescription(groupId, description)

    suspend fun groupChangeMembers(groupId: String, action: String, members: List<String>): List<String> =
        client.groupChangeMembers(groupId, action, members)

    suspend fun groupInviteLink(groupId: String, reset: Boolean): String = client.groupInviteLink(groupId, reset)

    suspend fun groupSetRestrictions(groupId: String, announce: Boolean, locked: Boolean) =
        client.groupSetRestrictions(groupId, announce, locked)

    /** Leaves the group on the server and removes the chat from this device. */
    suspend fun groupLeave(groupId: String) {
        client.groupLeave(groupId)
        delete(groupId)
    }

    private val channelMetaPrefs = ctx.getSharedPreferences("channel_meta", Context.MODE_PRIVATE)

    /** What the channel list told us about a channel (name, description, followers, verified), or null. */
    fun channelMeta(chatId: String): ChannelMeta? {
        val p = channelMetaPrefs.getString(chatId, null)?.split('\u0001') ?: return null
        if (p.size < 4) return null
        return ChannelMeta(p[0], p[1], p[2].toLongOrNull() ?: 0L, p[3].toBoolean())
    }

    /** Called with (channel id, picture url) for channels whose list entry carried a picture. */
    var onChannelPicture: (String, String) -> Unit = { _, _ -> }

    suspend fun syncChannels() {
        val list = try {
            client.channels()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        for (ch in list) {
            val name = ch.name.ifBlank { "Channel" }
            if (dao.getChat(ch.id) == null) dao.upsertChat(ChatEntity(ch.id, name, true, "", 0L, 0))
            else dao.renameIfDefault(ch.id, name, "Channel")
            if (ch.pictureUrl.isNotBlank()) onChannelPicture(ch.id, ch.pictureUrl)
            channelMetaPrefs.edit()
                .putString(ch.id, listOf(ch.name, ch.description, ch.subscribers.toString(), ch.verified.toString()).joinToString("\u0001"))
                .apply()
        }
    }

    // ---- communities ----

    suspend fun communities(): List<Community> = client.communities()

    suspend fun communityGroups(communityId: String): List<CommunityGroup> = client.communityGroups(communityId)

    /**
     * Makes sure a local chat exists for a community group so its conversation can be opened.
     * A newly created row stays hidden (no empty entry in Chats) until a message arrives or is sent.
     */
    suspend fun openCommunityGroup(g: CommunityGroup): String {
        val existing = dao.getChat(g.id)
        if (existing == null) {
            dao.upsertChat(ChatEntity(g.id, g.name.ifBlank { "Group" }, true, "", System.currentTimeMillis(), 0, hidden = true))
        } else if (existing.title == "Group" && g.name.isNotBlank()) {
            dao.setTitle(g.id, g.name)
        }
        return g.id
    }

    // ---- received media ----

    suspend fun downloadMedia(chatId: String, messageId: String) {
        if (messageId in downloading.value) return
        val m = dao.getMessage(chatId, messageId) ?: return
        val ref = MediaDescriptor.fromJson(m.mediaRef) ?: return
        val dest = File(MediaFiles.dir(ctx, "in"), MediaFiles.safe(messageId) + "." + MediaFiles.extension(m.mimeType, m.fileName))
        downloading.value = downloading.value + messageId
        lastError.value = null
        try {
            client.downloadMedia(ref, dest.path)
            dao.setMediaPath(chatId, messageId, dest.path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError.value = "Download failed: ${e.message ?: "unknown error"}"
        } finally {
            downloading.value = downloading.value - messageId
        }
    }

    // ---- helpers ----

    private suspend fun rekey(chatId: String, tempId: String, realId: String) {
        try {
            dao.rekeyMessage(chatId, tempId, realId, STATUS_SENT)
        } catch (e: SQLiteConstraintException) {
            dao.deleteMessage(chatId, tempId) // the echo of our own message was stored first
        }
    }

    private suspend fun touchChat(chatId: String, lastText: String, ts: Long) {
        val existing = dao.getChat(chatId)
            ?: ChatEntity(chatId, chatId.substringBefore('@'), chatId.endsWith("@g.us"), "", 0, 0)
        dao.upsertChat(existing.copy(lastText = lastText, lastTimestamp = ts, hidden = false))
    }

    private fun previewWithPrefix(m: MessageEntity) = (if (m.fromMe) "You: " else "") + preview(m)

    private fun preview(m: MessageEntity): String = when (m.kind) {
        "image" -> "[Photo]" + if (m.text.isNotBlank()) " ${m.text}" else ""
        "video" -> "[Video]" + if (m.text.isNotBlank()) " ${m.text}" else ""
        "document" -> "[File] " + m.fileName.ifBlank { m.text }
        "viewonce" -> "[View once message]"
        "poll" -> "[Poll] ${m.text}"
        "contact" -> "[Contact] " + contactsOf(m.text).joinToString { it.first }
        "masked" -> "[Hidden message]"
        "sticker" -> "[Sticker]"
        "audio" -> if (m.voice) "[Voice message]" else "[Audio] " + m.fileName
        "deleted" -> "This message was deleted"
        else -> m.text
    }
}

/** The people in a "contact" message: one "name<TAB>digits" line each. */
fun contactsOf(text: String): List<Pair<String, String>> =
    text.split('\n').map { it.substringBefore('\t') to it.substringAfter('\t', "") }

class ChannelMeta(val name: String, val description: String, val subscribers: Long, val verified: Boolean)

class StorageRow(val chatId: String, val title: String, val messages: Int, val mediaBytes: Long)

class StorageStats(
    val chats: List<StorageRow>,
    val groups: List<StorageRow>,
    val communityGroups: List<StorageRow>,
    val channels: List<StorageRow>,
)
