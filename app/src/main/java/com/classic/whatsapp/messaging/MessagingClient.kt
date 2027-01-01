package com.classic.whatsapp.messaging

import kotlinx.coroutines.flow.SharedFlow

class PairingException(message: String) : Exception(message)

/** A channel (newsletter) the account follows. */
data class Channel(
    val id: String,
    val name: String,
    val description: String,
    val subscribers: Long,
    val verified: Boolean,
    val pictureUrl: String = "",
)

data class PollCreatedInfo(val messageId: String, val secret: ByteArray)

class PollVoteInfo(val voterId: String, val payload: ByteArray, val iv: ByteArray)

data class PostReactionsInfo(val messageId: String, val timestampSecs: Long, val serverId: Long, val counts: List<Pair<String, Long>>, val deleted: Boolean = false)

data class BusinessProfileInfo(
    val description: String,
    val email: String,
    val address: String,
    val websites: List<String>,
    val categories: List<String>,
    val hours: List<String>,
    val timezone: String,
)
data class GroupMemberInfo(val jid: String, val phone: String, val username: String, val isAdmin: Boolean, val isSuperAdmin: Boolean)

data class GroupDetailsInfo(
    val id: String,
    val subject: String,
    val description: String,
    val creationSecs: Long,
    val announce: Boolean,
    val locked: Boolean,
    val members: List<GroupMemberInfo>,
    val membersAdd: Boolean = false,
    val membersLink: Boolean = false,
    val membersHistory: Boolean = false,
    val approval: Boolean = false,
    val adminReports: Boolean = false,
    val ephemeralSecs: Long = 0,
)

/** What a group or channel invite link points to. */
data class InviteTarget(val jid: String, val name: String, val members: Long)

/** Where a profile picture can be downloaded; [id] changes when the picture changes. */
data class ProfilePictureRef(val id: String, val url: String)

/** A community the account belongs to (the parent group, not a chat). */
data class Community(val id: String, val name: String)

/** A group linked to a community. [members] is 0 when unknown. */
data class CommunityGroup(val id: String, val name: String, val announcement: Boolean, val general: Boolean, val members: Int)

/** App-level messaging surface. Media/groups are added in later milestones. */
interface MessagingClient {
    val events: SharedFlow<MessagingEvent>
    val isRunning: Boolean

    /** Resume an existing linked-device session. */
    fun start()
    fun stop()

    /** Starts a fresh pairing attempt; returns when the code arrives. */
    suspend fun requestPairingCode(phoneNumber: String): MessagingEvent.PairingCode

    /** Sends a text message; returns the server-side message id. */
    suspend fun sendText(
        chatId: String,
        text: String,
        replyToId: String = "",
        replyToSender: String = "",
        replyToText: String = "",
        replyToChat: String = "",
        forwarded: Boolean = false,
        forwardOrigin: String = "",
    ): String

    /** Deletes one of our own messages for everyone. */
    suspend fun revokeMessage(chatId: String, messageId: String)

    /** Current name of a group chat. */
    suspend fun groupSubject(chatId: String): String

    suspend fun editMessage(chatId: String, messageId: String, newText: String)

    /** Empty [emoji] removes our reaction. [targetSender] is the author of the target message in groups. */
    suspend fun sendReaction(chatId: String, messageId: String, targetSender: String, targetFromMe: Boolean, emoji: String)

    /** [state]: "composing", "recording" or "paused". */
    suspend fun sendTyping(chatId: String, state: String)

    suspend fun sendContact(chatId: String, name: String, phone: String): String
    suspend fun isBlocked(jid: String): Boolean
    suspend fun setBlocked(jid: String, blocked: Boolean)
    /** Groups any of [ids] (one person) is a member of, as jid to name. */
    suspend fun commonGroups(ids: List<String>): List<Pair<String, String>>

    suspend fun sendTextWithPreview(chatId: String, text: String, url: String, title: String, description: String): String

    /** Reaction counts (emoji, count) per post of a channel, newest [count] posts. */
    suspend fun channelReactions(chatId: String, count: Int): List<PostReactionsInfo>

    /** Asks the server to push reaction counts of a channel; returns for how many seconds. */
    suspend fun subscribeChannelLive(chatId: String): Long

    /** Creates a poll; returns its message id and the secret that decrypts its votes. */
    suspend fun createPoll(chatId: String, question: String, options: List<String>, selectable: Int): PollCreatedInfo

    suspend fun pollVote(chatId: String, pollId: String, creatorId: String, secret: ByteArray, options: List<String>)

    /** Voters per option (same order as [options]) from all collected votes. */
    suspend fun pollTally(pollId: String, creatorId: String, secret: ByteArray, options: List<String>, votes: List<PollVoteInfo>): List<List<String>>

    /** React to a channel post; empty [emoji] removes our reaction. */
    suspend fun channelReact(chatId: String, messageId: String, timestampSecs: Long, emoji: String)

    /** Server id of a channel post (0 = unknown). */
    suspend fun channelPostServerId(chatId: String, messageId: String, timestampSecs: Long): Long

    suspend fun groupDetails(groupId: String): GroupDetailsInfo
    /** Round trip to the server in milliseconds. */
    suspend fun pingMs(): Int
    suspend fun groupSetPermission(groupId: String, key: String, value: Long)
    suspend fun inviteInfo(code: String, channel: Boolean): InviteTarget
    /** False: an admin still has to approve the request. */
    suspend fun acceptInvite(code: String, jid: String, channel: Boolean): Boolean
    suspend fun groupSetSubject(groupId: String, subject: String)
    suspend fun groupSetDescription(groupId: String, description: String)

    /** [action]: add, remove, promote or demote. Returns the ids the server refused. */
    suspend fun groupChangeMembers(groupId: String, action: String, members: List<String>): List<String>
    suspend fun groupLeave(groupId: String)
    suspend fun groupInviteLink(groupId: String, reset: Boolean): String
    suspend fun groupSetRestrictions(groupId: String, announce: Boolean, locked: Boolean)

    /** Maps the chat id of incoming events (e.g. an anonymous id) to the chat it was merged into. */
    var chatAlias: (String) -> String

    /** Own phone-number id as reported by the engine (may carry a device suffix). */
    suspend fun ownJid(): String

    /** CDN reference of a profile picture, or null when none / hidden. */
    suspend fun profilePicture(jid: String, preview: Boolean): ProfilePictureRef?

    /** About text of a user, or null when hidden / not set. */
    suspend fun userAbout(jid: String): String?

    /** Server-side privacy settings as (wire category, wire value) pairs. */
    suspend fun privacySettings(): Map<String, String>

    /** Changes one privacy setting (wire names, e.g. "last" to "contacts"). */
    suspend fun setPrivacy(category: String, value: String)

    /** Business profile of an account, or null when it is not a business account. */
    suspend fun businessProfile(jid: String): BusinessProfileInfo?

    /** Posts a status (kind "text", "image" or "video") to the given contacts; returns its message id. */
    suspend fun postStatus(
        kind: String, text: String, path: String, mimetype: String, caption: String,
        thumbnail: ByteArray, durationSecs: Int, backgroundArgb: Long, recipients: List<String>,
    ): String

    /** Text that @mentions people (jids); a non-empty [replyToId] quotes that message. Returns the message id. */
    suspend fun sendTextMentioning(chatId: String, text: String, mentioned: List<String>, mentionAll: Boolean, replyToId: String, replyToSender: String, replyToText: String): String

    /** Pins (duration in seconds: 24 h, 7 d or 30 d) or unpins a message for everyone. */
    suspend fun pinMessage(chatId: String, targetId: String, targetFromMe: Boolean, targetSender: String, pin: Boolean, durationSecs: Int)

    /** Phone number (digits) behind an anonymous id, or empty when unknown. */
    suspend fun phoneForLid(jid: String): String

    /** Creates a group and returns its id. */
    suspend fun createGroup(subject: String, participants: List<String>): String

    // --- calls (audio is 16 kHz mono PCM16 in 960-sample frames; the camera is never used)
    suspend fun callStart(peer: String, video: Boolean): String
    suspend fun callGroup(groupJid: String, video: Boolean): String
    suspend fun callAccept(callId: String, video: Boolean)
    suspend fun callReject(callId: String)
    suspend fun callHangup(callId: String)
    suspend fun callSetMuted(callId: String, muted: Boolean)
    suspend fun callStartVideo(callId: String)
    fun callPushMic(callId: String, pcm: ShortArray)
    fun callPullAudio(callId: String, timeoutMs: Int): ShortArray
    fun callPullVideo(callId: String, timeoutMs: Int): ByteArray?

    suspend fun setDisplayName(name: String)

    suspend fun setAbout(text: String)

    /** JPEG bytes (square) to set, or null to remove the profile picture. */
    suspend fun setProfilePicture(jpeg: ByteArray?)

    /** Channels this account follows. */
    suspend fun channels(): List<Channel>

    /** Communities this account participates in. */
    suspend fun communities(): List<Community>

    /** Groups linked to a community (announcement group first). */
    suspend fun communityGroups(communityId: String): List<CommunityGroup>

    /** Uploads a local file and sends it (kind: image | video | document); returns the message id. */
    suspend fun sendMedia(
        chatId: String,
        kind: String,
        path: String,
        mimeType: String,
        fileName: String,
        caption: String,
        thumbnail: ByteArray,
        durationSecs: Int,
        voice: Boolean = false,
        forwarded: Boolean = false,
        waveform: ByteArray = ByteArray(0),
        forwardOrigin: String = "",
    ): String

    /** Downloads and decrypts an attachment to [destPath]. */
    suspend fun downloadMedia(media: MediaDescriptor, destPath: String)

    /** Sends a read receipt. [senderId] is the author for groups, empty for 1:1 chats. */
    suspend fun markRead(chatId: String, senderId: String, messageIds: List<String>)

    /** Stops the engine and deletes the local session database. */
    suspend fun clearSession()
}
