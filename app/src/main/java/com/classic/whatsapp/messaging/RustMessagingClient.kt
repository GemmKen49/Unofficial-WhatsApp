package com.classic.whatsapp.messaging

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import com.classic.whatsapp.data.DiagLog
import uniffi.whatsapp_classic_engine.Engine
import uniffi.whatsapp_classic_engine.EngineEvent
import uniffi.whatsapp_classic_engine.EngineListener
import uniffi.whatsapp_classic_engine.ChannelOrigin
import uniffi.whatsapp_classic_engine.MediaInfo
import uniffi.whatsapp_classic_engine.PollVoteInput
import uniffi.whatsapp_classic_engine.OutgoingMedia
import uniffi.whatsapp_classic_engine.OutgoingStatus

/** Adapter between the UniFFI-generated Rust engine and the app's stable API. */
class RustMessagingClient(private val dataDir: File) : MessagingClient {

    private val _events = MutableSharedFlow<MessagingEvent>(extraBufferCapacity = 20000)
    override val events: SharedFlow<MessagingEvent> = _events.asSharedFlow()

    @Volatile
    override var chatAlias: (String) -> String = { it }

    private val listener = object : EngineListener {
        override fun onEvent(event: EngineEvent) {
            _events.tryEmit(event.toDomain().aliased(chatAlias))
        }
    }

    private val engine: Engine by lazy {
        dataDir.mkdirs()
        Engine(dataDir.absolutePath, listener)
    }

    override val isRunning: Boolean get() = engine.isRunning()

    override fun start() = engine.start(null)

    override fun stop() = engine.stop()

    override suspend fun requestPairingCode(phoneNumber: String): MessagingEvent.PairingCode =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val result = CompletableDeferred<MessagingEvent.PairingCode>()
                // UNDISPATCHED: subscribe before the engine can emit anything.
                val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                    events.collect { e ->
                        when (e) {
                            is MessagingEvent.PairingCode -> result.complete(e)
                            is MessagingEvent.PairFailed -> result.completeExceptionally(PairingException(e.reason))
                            is MessagingEvent.Fatal -> result.completeExceptionally(PairingException(e.reason))
                            else -> Unit
                        }
                    }
                }
                try {
                    engine.stop()
                    engine.start(phoneNumber)
                    withTimeout(90_000) { result.await() }
                } finally {
                    collector.cancel()
                }
            }
        }

    override suspend fun sendText(
        chatId: String,
        text: String,
        replyToId: String,
        replyToSender: String,
        replyToText: String,
        replyToChat: String,
        forwarded: Boolean,
        forwardOrigin: String,
    ): String = withContext(Dispatchers.IO) {
        DiagLog.track("sendText ${chatId.substringBefore('@').takeLast(6)}") {
            if (forwarded) engine.forwardText(chatId, text, parseOrigin(forwardOrigin))
            else if (replyToId.isBlank()) engine.sendText(chatId, text)
            else engine.sendReply(chatId, text, replyToId, replyToSender, replyToText, replyToChat)
        }
    }

    override suspend fun revokeMessage(chatId: String, messageId: String) =
        withContext(Dispatchers.IO) { engine.revokeMessage(chatId, messageId) }

    override suspend fun groupSubject(chatId: String): String =
        withContext(Dispatchers.IO) { engine.groupSubject(chatId) }

    override suspend fun editMessage(chatId: String, messageId: String, newText: String) =
        withContext(Dispatchers.IO) { engine.editMessage(chatId, messageId, newText) }

    override suspend fun sendReaction(chatId: String, messageId: String, targetSender: String, targetFromMe: Boolean, emoji: String) =
        withContext(Dispatchers.IO) { engine.sendReaction(chatId, messageId, targetSender, targetFromMe, emoji) }

    override suspend fun sendTyping(chatId: String, state: String) =
        withContext(Dispatchers.IO) { engine.sendTyping(chatId, state) }

    override suspend fun sendContact(chatId: String, name: String, phone: String): String =
        withContext(Dispatchers.IO) { engine.sendContact(chatId, name, phone) }

    override suspend fun isBlocked(jid: String): Boolean = withContext(Dispatchers.IO) { engine.isBlocked(jid) }

    override suspend fun setBlocked(jid: String, blocked: Boolean) = withContext(Dispatchers.IO) { engine.setBlocked(jid, blocked) }

    override suspend fun commonGroups(ids: List<String>): List<Pair<String, String>> =
        withContext(Dispatchers.IO) { engine.commonGroups(ids).map { it.jid to it.name } }

    override suspend fun sendTextWithPreview(chatId: String, text: String, url: String, title: String, description: String): String =
        withContext(Dispatchers.IO) { engine.sendTextWithPreview(chatId, text, url, title, description) }

    override suspend fun channelReact(chatId: String, messageId: String, timestampSecs: Long, emoji: String) =
        withContext(Dispatchers.IO) { engine.channelReact(chatId, messageId, timestampSecs, emoji) }

    override suspend fun channelPostServerId(chatId: String, messageId: String, timestampSecs: Long): Long =
        withContext(Dispatchers.IO) { engine.channelPostServerId(chatId, messageId, timestampSecs).toLong() }

    override suspend fun subscribeChannelLive(chatId: String): Long =
        withContext(Dispatchers.IO) { engine.subscribeChannelLive(chatId).toLong() }

    override suspend fun createPoll(chatId: String, question: String, options: List<String>, selectable: Int): PollCreatedInfo =
        withContext(Dispatchers.IO) {
            val r = engine.createPoll(chatId, question, options, selectable.toUInt())
            PollCreatedInfo(r.messageId, r.secret)
        }

    override suspend fun pollVote(chatId: String, pollId: String, creatorId: String, secret: ByteArray, options: List<String>) =
        withContext(Dispatchers.IO) { DiagLog.track("pollVote ${chatId.substringBefore('@').takeLast(6)}") { engine.votePoll(chatId, pollId, creatorId, secret, options) } }

    override suspend fun pollTally(
        pollId: String,
        creatorId: String,
        secret: ByteArray,
        options: List<String>,
        votes: List<PollVoteInfo>,
    ): List<List<String>> =
        withContext(Dispatchers.IO) {
            engine.tallyPoll(pollId, creatorId, secret, options, votes.map { PollVoteInput(it.voterId, it.payload, it.iv) }).map { it.voters }
        }

    override suspend fun channelReactions(chatId: String, count: Int): List<PostReactionsInfo> =
        withContext(Dispatchers.IO) {
            engine.channelReactions(chatId, count.toUInt()).map { p ->
                PostReactionsInfo(p.messageId, p.timestampSecs.toLong(), p.serverId.toLong(), p.reactions.map { it.emoji to it.count.toLong() }, p.deleted)
            }
        }

    override suspend fun groupDetails(groupId: String): GroupDetailsInfo =
        withContext(Dispatchers.IO) {
            val d = engine.groupDetails(groupId)
            GroupDetailsInfo(
                d.id, d.subject, d.description, d.creationSecs, d.announce, d.locked,
                d.members.map { GroupMemberInfo(it.jid, it.phone, it.username, it.isAdmin, it.isSuperAdmin) },
                d.membersAdd, d.membersLink, d.membersHistory, d.approval, d.adminReports, d.ephemeralSecs.toLong(),
            )
        }

    override suspend fun pingMs(): Int = withContext(Dispatchers.IO) { engine.pingMs().toInt() }

    override suspend fun groupSetPermission(groupId: String, key: String, value: Long) =
        withContext(Dispatchers.IO) { engine.groupSetPermission(groupId, key, value.toUInt()) }

    override suspend fun inviteInfo(code: String, channel: Boolean): InviteTarget =
        withContext(Dispatchers.IO) { engine.inviteInfo(code, channel).let { InviteTarget(it.jid, it.name, it.members.toLong()) } }

    override suspend fun acceptInvite(code: String, jid: String, channel: Boolean): Boolean =
        withContext(Dispatchers.IO) { engine.acceptInvite(code, jid, channel) }

    override suspend fun groupSetSubject(groupId: String, subject: String) =
        withContext(Dispatchers.IO) { engine.groupSetSubject(groupId, subject) }

    override suspend fun groupSetDescription(groupId: String, description: String) =
        withContext(Dispatchers.IO) { engine.groupSetDescription(groupId, description) }

    override suspend fun groupChangeMembers(groupId: String, action: String, members: List<String>): List<String> =
        withContext(Dispatchers.IO) { engine.groupChangeMembers(groupId, action, members) }

    override suspend fun groupLeave(groupId: String) = withContext(Dispatchers.IO) { engine.groupLeave(groupId) }

    override suspend fun groupInviteLink(groupId: String, reset: Boolean): String =
        withContext(Dispatchers.IO) { engine.groupInviteLink(groupId, reset) }

    override suspend fun groupSetRestrictions(groupId: String, announce: Boolean, locked: Boolean) =
        withContext(Dispatchers.IO) { engine.groupSetRestrictions(groupId, announce, locked) }

    override suspend fun ownJid(): String = withContext(Dispatchers.IO) { engine.ownJid() }

    override suspend fun profilePicture(jid: String, preview: Boolean): ProfilePictureRef? =
        withContext(Dispatchers.IO) { engine.profilePicture(jid, preview)?.let { ProfilePictureRef(it.id, it.url) } }

    override suspend fun userAbout(jid: String): String? = withContext(Dispatchers.IO) { engine.userAbout(jid) }

    override suspend fun privacySettings(): Map<String, String> =
        withContext(Dispatchers.IO) { engine.privacySettings().associate { it.category to it.value } }

    override suspend fun setPrivacy(category: String, value: String) = withContext(Dispatchers.IO) { engine.setPrivacy(category, value) }

    override suspend fun callStart(peer: String, video: Boolean): String = withContext(Dispatchers.IO) { DiagLog.track("callStart video=$video") { engine.callStart(peer, video) } }
    override suspend fun callGroup(groupJid: String, video: Boolean): String = withContext(Dispatchers.IO) { DiagLog.track("callGroup video=$video") { engine.callGroup(groupJid, video) } }
    override suspend fun callAccept(callId: String, video: Boolean) = withContext(Dispatchers.IO) { engine.callAccept(callId, video) }
    override suspend fun callReject(callId: String) = withContext(Dispatchers.IO) { engine.callReject(callId) }
    override suspend fun callHangup(callId: String) = withContext(Dispatchers.IO) { engine.callHangup(callId) }
    override suspend fun callSetMuted(callId: String, muted: Boolean) = withContext(Dispatchers.IO) { engine.callSetMuted(callId, muted) }
    override suspend fun callStartVideo(callId: String) = withContext(Dispatchers.IO) { engine.callStartVideo(callId) }
    override fun callPushMic(callId: String, pcm: ShortArray) = engine.callPushMic(callId, pcm.toList())
    override fun callPullAudio(callId: String, timeoutMs: Int): ShortArray = engine.callPullAudio(callId, timeoutMs.toUInt()).toShortArray()
    override fun callPullVideo(callId: String, timeoutMs: Int): ByteArray? = engine.callPullVideo(callId, timeoutMs.toUInt())?.data

    override suspend fun postStatus(
        kind: String, text: String, path: String, mimetype: String, caption: String,
        thumbnail: ByteArray, durationSecs: Int, backgroundArgb: Long, recipients: List<String>,
    ): String = withContext(Dispatchers.IO) {
        DiagLog.track("postStatus $kind to ${recipients.size}") {
            engine.postStatus(OutgoingStatus(kind, text, path, mimetype, caption, thumbnail, durationSecs.toUInt(), backgroundArgb.toUInt(), recipients))
        }
    }

    override suspend fun sendTextMentioning(chatId: String, text: String, mentioned: List<String>, mentionAll: Boolean, replyToId: String, replyToSender: String, replyToText: String): String =
        withContext(Dispatchers.IO) { engine.sendTextMentioning(chatId, text, mentioned, mentionAll, replyToId, replyToSender, replyToText) }

    override suspend fun pinMessage(chatId: String, targetId: String, targetFromMe: Boolean, targetSender: String, pin: Boolean, durationSecs: Int) =
        withContext(Dispatchers.IO) { engine.pinMessage(chatId, targetId, targetFromMe, targetSender, pin, durationSecs.toUInt()) }

    override suspend fun phoneForLid(jid: String): String = withContext(Dispatchers.IO) { engine.phoneForLid(jid) }

    override suspend fun createGroup(subject: String, participants: List<String>): String =
        withContext(Dispatchers.IO) { engine.createGroup(subject, participants) }

    override suspend fun businessProfile(jid: String): BusinessProfileInfo? = withContext(Dispatchers.IO) {
        engine.businessProfile(jid)?.let {
            BusinessProfileInfo(it.description, it.email, it.address, it.websites, it.categories, it.hours, it.timezone)
        }
    }

    override suspend fun setDisplayName(name: String) = withContext(Dispatchers.IO) { engine.setDisplayName(name) }

    override suspend fun setAbout(text: String) = withContext(Dispatchers.IO) { engine.setAbout(text) }

    override suspend fun setProfilePicture(jpeg: ByteArray?) = withContext(Dispatchers.IO) {
        if (jpeg == null) engine.removeProfilePicture() else engine.setProfilePicture(jpeg)
    }

    override suspend fun channels(): List<Channel> =
        withContext(Dispatchers.IO) {
            engine.listChannels().map { Channel(it.jid, it.name, it.description, it.subscribers.toLong(), it.verified, it.pictureUrl) }
        }

    override suspend fun communities(): List<Community> =
        withContext(Dispatchers.IO) { engine.listCommunities().map { Community(it.jid, it.name) } }

    override suspend fun communityGroups(communityId: String): List<CommunityGroup> =
        withContext(Dispatchers.IO) {
            engine.communityGroups(communityId).map {
                CommunityGroup(it.jid, it.name, it.announcement, it.general, it.members.toInt())
            }
        }

    override suspend fun sendMedia(
        chatId: String,
        kind: String,
        path: String,
        mimeType: String,
        fileName: String,
        caption: String,
        thumbnail: ByteArray,
        durationSecs: Int,
        voice: Boolean,
        forwarded: Boolean,
        waveform: ByteArray,
        forwardOrigin: String,
    ): String = withContext(Dispatchers.IO) {
        DiagLog.track("sendMedia $kind ${chatId.substringBefore('@').takeLast(6)} ${java.io.File(path).length() / 1024} KB") { engine.sendMedia(
            OutgoingMedia(
                chatId = chatId,
                kind = kind,
                path = path,
                mimetype = mimeType,
                fileName = fileName,
                caption = caption,
                thumbnail = thumbnail,
                durationSecs = durationSecs.coerceAtLeast(0).toUInt(),
                voice = voice,
                forwarded = forwarded,
                waveform = waveform,
                origin = parseOrigin(forwardOrigin),
            ),
        ) }
    }

    override suspend fun downloadMedia(media: MediaDescriptor, destPath: String) =
        withContext(Dispatchers.IO) { engine.downloadMedia(media.toEngine(), destPath) }

    override suspend fun markRead(chatId: String, senderId: String, messageIds: List<String>) =
        withContext(Dispatchers.IO) { engine.markRead(chatId, senderId, messageIds) }

    override suspend fun clearSession() = withContext(Dispatchers.IO) {
        engine.stop()
        delay(500) // let the aborted task release the database
        engine.clearSession()
    }
}

private fun EngineEvent.toDomain(): MessagingEvent = when (this) {
    is EngineEvent.PairingCode -> MessagingEvent.PairingCode(code, timeoutSecs.toLong())
    is EngineEvent.CallIncoming -> MessagingEvent.CallIncoming(callId, from, isVideo, groupJid, username)
    is EngineEvent.CallEnded -> MessagingEvent.CallEnded(callId, reason)
    is EngineEvent.CallPeerVideo -> MessagingEvent.CallPeerVideo(callId, enabled)
    is EngineEvent.CallStatus -> MessagingEvent.CallStatus(callId, text)
    is EngineEvent.MessagePinned -> MessagingEvent.MessagePinned(chatId, targetId, pin, durationSecs.toInt(), by)
    is EngineEvent.PairingQr -> MessagingEvent.PairingQr(code)
    is EngineEvent.Paired -> MessagingEvent.Paired
    is EngineEvent.PairFailed -> MessagingEvent.PairFailed(reason)
    is EngineEvent.Connected -> MessagingEvent.Connected
    is EngineEvent.Disconnected -> MessagingEvent.Disconnected
    is EngineEvent.LoggedOut -> MessagingEvent.LoggedOut
    is EngineEvent.Fatal -> MessagingEvent.Fatal(reason)
    is EngineEvent.ReceiptReceived -> MessagingEvent.ReceiptReceived(messageIds, kind, participant)
    is EngineEvent.MessageRevoked -> MessagingEvent.MessageRevoked(chatId, messageId)
    is EngineEvent.MessageEdited -> MessagingEvent.MessageEdited(chatId, messageId, newText)
    is EngineEvent.ReactionReceived -> MessagingEvent.ReactionReceived(chatId, messageId, senderId, emoji, fromMe)
    is EngineEvent.LinkPreview -> MessagingEvent.LinkPreview(chatId, messageId, url, title, description)
    is EngineEvent.Typing -> MessagingEvent.Typing(chatId, senderId, state)
    is EngineEvent.PollInfo -> MessagingEvent.PollInfo(chatId, messageId, options, selectable.toInt(), secret, hideNames, endTimeMs)
    is EngineEvent.PollVote -> MessagingEvent.PollVote(chatId, pollId, voterId, encPayload, encIv, timestampMs)
    is EngineEvent.ServerId -> MessagingEvent.ServerId(chatId, messageId, serverId.toLong())
    is EngineEvent.LiveReactions -> MessagingEvent.LiveReactions(
        chatId,
        posts.map { p -> (p.messageId.toLongOrNull() ?: 0L) to p.reactions.map { it.emoji to it.count.toLong() } },
    )
    is EngineEvent.MessageReceived -> MessagingEvent.MessageReceived(
        chatId = chatId,
        senderId = senderId,
        messageId = messageId,
        text = text,
        timestampMs = timestampMs,
        fromMe = fromMe,
        isGroup = isGroup,
        pushName = pushName,
        media = media?.toDomain(),
        replyToId = replyToId,
        replyToSender = replyToSender,
        replyToText = replyToText,
        forwarded = forwarded,
        mentions = mentions,
        reshared = reshared,
        backgroundArgb = backgroundArgb.toLong(),
        replyToChat = replyToChat,
        albumParentId = albumParentId,
        mentionsAll = mentionsAll,
        historical = historical,
    )
    is EngineEvent.ChatInfo -> MessagingEvent.ChatInfo(chatId, name)
    is EngineEvent.ContactNames -> MessagingEvent.ContactNames(names.map { it.jid to it.name })
}

private fun MediaInfo.toDomain() = MediaDescriptor(
    kind = kind,
    mimeType = mimetype,
    fileName = fileName,
    caption = caption,
    fileLength = fileLength.toLong(),
    directPath = directPath,
    mediaKey = mediaKey,
    fileSha256 = fileSha256,
    fileEncSha256 = fileEncSha256,
    thumbnail = thumbnail,
    durationSecs = durationSecs.toInt(),
    voice = voice,
)

private fun MediaDescriptor.toEngine() = MediaInfo(
    kind = kind,
    mimetype = mimeType,
    fileName = fileName,
    caption = caption,
    fileLength = fileLength.toULong(),
    directPath = directPath,
    mediaKey = mediaKey,
    fileSha256 = fileSha256,
    fileEncSha256 = fileEncSha256,
    thumbnail = ByteArray(0),
    durationSecs = durationSecs.toUInt(),
    voice = voice,
)

/** Re-addresses an event to the chat its original chat was merged into (see [MessagingClient.chatAlias]). */
private fun MessagingEvent.aliased(f: (String) -> String): MessagingEvent = when (this) {
    is MessagingEvent.MessageReceived -> f(chatId).let { c ->
        if (c == chatId) this else copy(chatId = c, senderId = if (!isGroup && !fromMe) c else senderId)
    }
    is MessagingEvent.MessageRevoked -> f(chatId).let { if (it == chatId) this else copy(chatId = it) }
    is MessagingEvent.MessageEdited -> f(chatId).let { if (it == chatId) this else copy(chatId = it) }
    is MessagingEvent.ReactionReceived -> f(chatId).let { if (it == chatId) this else copy(chatId = it) }
    is MessagingEvent.LinkPreview -> f(chatId).let { if (it == chatId) this else copy(chatId = it) }
    is MessagingEvent.Typing -> f(chatId).let { if (it == chatId) this else copy(chatId = it, senderId = it) }
    is MessagingEvent.PollInfo -> f(chatId).let { if (it == chatId) this else copy(chatId = it) }
    is MessagingEvent.PollVote -> f(chatId).let { if (it == chatId) this else copy(chatId = it) }
    is MessagingEvent.MessagePinned -> f(chatId).let { if (it == chatId) this else copy(chatId = it) }
    else -> this
}

/** "jid\u0001name\u0001serverId" as stored on forwarded channel posts. */
private fun parseOrigin(s: String): ChannelOrigin? {
    if (s.isBlank()) return null
    val p = s.split('\u0001')
    if (p.size < 3) return null
    return ChannelOrigin(p[0], p[1], p[2].toULongOrNull() ?: 0uL)
}
