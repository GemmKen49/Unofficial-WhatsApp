package com.classic.whatsapp.calls

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.*
import android.media.AudioAttributes
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.PowerManager
import android.util.Log
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.Surface
import com.classic.whatsapp.ClassicApp
import com.classic.whatsapp.MainActivity
import com.classic.whatsapp.R
import com.classic.whatsapp.data.CallLogEntity
import com.classic.whatsapp.messaging.MessagingEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CallPhase { RINGING, CONNECTING, ACTIVE }

data class CallUi(
    val callId: String,
    val peerId: String,
    val peerName: String,
    val incoming: Boolean,
    val isGroup: Boolean,
    val video: Boolean,
    val phase: CallPhase,
    val muted: Boolean = false,
    val speaker: Boolean = false,
    val connectedAt: Long = 0L,
    val error: String = "",
    /** Latest raw engine event, shown small on the call screen to see what the call is doing. */
    val status: String = "",
    /** "+<number>" of the other person (empty for groups / unknown). */
    val peerNumber: String = "",
    /** "@username" when known. */
    val peerUsername: String = "",
    /** Latest server round trip while connected, in ms (0: not measured yet). */
    val pingMs: Int = 0,
)

const val CALL_CHANNEL = "calls"
const val CALL_ONGOING_CHANNEL = "call_ongoing"
const val CALL_NOTIFICATION_ID = 7001
const val EXTRA_CALL_ANSWER = "call_answer"
const val EXTRA_CALL_OPEN = "call_open"
private const val SAMPLE_RATE = 16_000
private const val FRAME_SAMPLES = 960 // 60 ms

/**
 * One call at a time. Owns the call state, the microphone/speaker streaming to the Rust engine, the
 * H.264 decoder for the peer's video (the camera is never opened) and the ringing/ongoing notifications.
 * A call is "connected" when the first peer audio frame arrives: the engine gives no ringing signal.
 */
class CallManager(private val app: ClassicApp) {
    // Any unexpected error ends the call instead of crashing the app.
    private val errorHandler = CoroutineExceptionHandler { _, e ->
        Log.e("CallManager", "call error", e)
        emergencyEnd(e.message ?: "The call failed")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + errorHandler)
    private val _state = MutableStateFlow<CallUi?>(null)
    val state: StateFlow<CallUi?> = _state.asStateFlow()

    /** The engine's raw events for the current call, oldest first (kept short); added to the error text. */
    private val eventLog = ArrayDeque<String>()

    /** Why the last call failed or ended early; shown on the Calls tab until dismissed. */
    val lastError = MutableStateFlow("")

    /** Set by the "Answer" notification button; the call screen then asks for permissions and answers. */
    val answerRequested = MutableStateFlow(false)

    @Volatile private var mediaJob: Job? = null
    @Volatile private var surface: Surface? = null
    @Volatile private var videoJob: Job? = null
    private var startedAt = 0L
    private var ringtone: Ringtone? = null
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val audio get() = app.getSystemService(AudioManager::class.java)

    /** True once the user answered / the call connected, for logging. */
    private var everAnswered = false
    private var rejectedByUs = false

    /** Blanks the screen while the phone is at the ear. */
    private val earLock by lazy {
        app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "classic:call-ear")
            .apply { setReferenceCounted(false) }
    }

    private fun updateEarSensor(s: CallUi?) {
        runCatching {
            // Only when the sound is meant for the ear: not ringing, speaker or video, nor on a headset.
            val headset = audio.communicationDevice?.type?.let {
                it != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE && it != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            } == true
            val atEar = s != null && s.phase != CallPhase.RINGING && !s.speaker && !s.video && !headset
            if (atEar && !earLock.isHeld) earLock.acquire(4 * 60 * 60 * 1000L)
            else if (!atEar && earLock.isHeld) earLock.release()
        }
    }

    /** One short, strong buzz: the other side is there. */
    private fun buzzConnected() {
        runCatching {
            app.getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(VibrationEffect.createOneShot(120, 255))
        }
    }

    private fun measurePing(callId: String) {
        scope.launch {
            while (_state.value?.callId == callId) {
                try {
                    val ms = app.messaging.pingMs()
                    _state.value = _state.value?.takeIf { it.callId == callId }?.copy(pingMs = ms) ?: _state.value
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // offline for a moment: keep the last figure
                }
                delay(3_000)
            }
        }
    }

    init {
        scope.launch { state.collect { updateEarSensor(it) } }
        nm.createNotificationChannel(
            NotificationChannel(CALL_CHANNEL, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        nm.createNotificationChannel(NotificationChannel(CALL_ONGOING_CHANNEL, "Ongoing call", NotificationManager.IMPORTANCE_LOW))
    }

    // ------------------------------------------------------------------ engine events
    fun onEvent(e: MessagingEvent) {
        when (e) {
            is MessagingEvent.CallIncoming -> scope.launch { onIncoming(e) }
            is MessagingEvent.CallEnded -> scope.launch { onEnded(e.callId, e.reason) }
            is MessagingEvent.CallStatus -> {
                val s = _state.value
                if (s != null && (s.callId == e.callId || s.callId.isEmpty())) _state.value = s.copy(status = e.text)
                eventLog.addLast(e.text)
                while (eventLog.size > 12) eventLog.removeFirst()
            }
            is MessagingEvent.CallPeerVideo -> {
                // The peer switched video on (e.g. upgraded an audio call) or off; show or hide the video surface.
                val s = _state.value
                if (s != null && s.callId == e.callId && s.video != e.enabled) {
                    _state.value = s.copy(video = e.enabled)
                    restartVideo()
                }
            }
            else -> Unit
        }
    }

    /** Ids of incoming calls already handled: the same call is offered to several of our devices / ids (group calls especially). */
    private val seenIncoming = LinkedHashSet<String>()

    private suspend fun onIncoming(e: MessagingEvent.CallIncoming) {
        if (!seenIncoming.add(e.callId)) return
        while (seenIncoming.size > 60) seenIncoming.remove(seenIncoming.first())
        if (_state.value != null) { // busy: decline the second call and log it as missed
            runCatching { app.messaging.callReject(e.callId) }
            log(e.callId, e.from, e.isVideo, true, e.groupJid.isNotEmpty(), 0, "missed")
            return
        }
        val peer = e.groupJid.ifEmpty { e.from }
        val name = app.repo.callPeerName(peer)
        everAnswered = false
        rejectedByUs = false
        startedAt = System.currentTimeMillis()
        _state.value = CallUi(e.callId, peer, name, true, e.groupJid.isNotEmpty(), e.isVideo, CallPhase.RINGING).withIds(e.from).let {
            if (it.peerUsername.isBlank() && e.username.isNotBlank()) it.copy(peerUsername = "@" + e.username.removePrefix("@")) else it
        }
        scope.launch { resolveNumber(e.from) }
        ring()
        // A heads-up banner folds away after a few seconds: post it again while it rings.
        scope.launch {
            while (_state.value?.callId == e.callId && _state.value?.phase == CallPhase.RINGING && !rejectedByUs) {
                showIncomingNotification(e.callId, name, e.isVideo)
                delay(6_000)
            }
        }
    }

    // ------------------------------------------------------------------ user actions
    fun start(peer: String, name: String, video: Boolean, group: Boolean) {
        com.classic.whatsapp.data.DiagLog.add("CallManager.start requested (busy=${_state.value != null})")
        if (_state.value != null) return
        everAnswered = false
        rejectedByUs = false
        startedAt = System.currentTimeMillis()
        eventLog.clear()
        _state.value = CallUi("", peer, name, false, group, video, CallPhase.CONNECTING).withIds(peer)
        scope.launch { resolveNumber(peer) }
        CallService.start(app)
        scope.launch {
            try {
                val id = if (group) app.messaging.callGroup(peer, video) else app.messaging.callStart(peer, video)
                _state.value = _state.value?.copy(callId = id)
                startMedia(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "Could not place the call")
            }
        }
    }

    fun answer() {
        val s = _state.value ?: return
        if (s.phase != CallPhase.RINGING) return
        stopRing()
        nm.cancel(CALL_NOTIFICATION_ID)
        everAnswered = true
        _state.value = s.copy(phase = CallPhase.CONNECTING)
        CallService.start(app)
        scope.launch {
            try {
                app.messaging.callAccept(s.callId, s.video) // joins with the camera off
                startMedia(s.callId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "Could not answer the call")
            }
        }
    }

    fun decline() {
        val s = _state.value ?: return
        if (s.phase != CallPhase.RINGING) return // a late swipe of the banner must not touch an answered call
        rejectedByUs = true
        scope.launch {
            runCatching { app.messaging.callReject(s.callId) }
            onEnded(s.callId)
        }
    }

    fun hangUp() {
        val s = _state.value ?: return
        scope.launch {
            if (s.callId.isNotEmpty()) runCatching { app.messaging.callHangup(s.callId) }
            onEnded(s.callId)
        }
    }

    fun toggleMute() {
        val s = _state.value ?: return
        val muted = !s.muted
        _state.value = s.copy(muted = muted)
        scope.launch { runCatching { app.messaging.callSetMuted(s.callId, muted) } }
    }

    fun toggleSpeaker() {
        val s = _state.value ?: return
        val on = !s.speaker
        _state.value = s.copy(speaker = on)
        routeAudio(on)
    }

    /** Audio -> video. Only the peer's video is received; the camera stays off. */
    fun upgradeToVideo() {
        val s = _state.value ?: return
        if (s.video) return
        _state.value = s.copy(video = true)
        scope.launch {
            try {
                app.messaging.callStartVideo(s.callId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value?.copy(video = false, error = e.message ?: "Video is not available")
            }
        }
    }

    fun clearError() { _state.value = _state.value?.copy(error = "") }

    /** Called by the call screen's video surface. */
    fun attachSurface(s: Surface?) {
        surface = s
        restartVideo()
    }

    // ------------------------------------------------------------------ media
    @SuppressLint("MissingPermission")
    private fun startMedia(callId: String) {
        mediaJob?.cancel()
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        routeAudio(_state.value?.speaker == true)
        mediaJob = scope.launch(Dispatchers.IO) {
            val minRec = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minRec, FRAME_SAMPLES * 4),
            )
            val minPlay = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(SAMPLE_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                )
                .setBufferSizeInBytes(maxOf(minPlay, FRAME_SAMPLES * 8))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            try {
                rec.startRecording()
                track.play()
                launch(Dispatchers.IO) { // microphone -> engine
                    val buf = ShortArray(FRAME_SAMPLES)
                    while (isActive) {
                        var got = 0
                        while (got < FRAME_SAMPLES && isActive) {
                            val n = rec.read(buf, got, FRAME_SAMPLES - got)
                            if (n <= 0) break
                            got += n
                        }
                        if (got == FRAME_SAMPLES && _state.value?.muted != true) app.messaging.callPushMic(callId, buf.copyOf())
                        else if (got < FRAME_SAMPLES) delay(20)
                    }
                }
                while (isActive) { // engine -> speaker
                    val frame = app.messaging.callPullAudio(callId, 100)
                    if (frame.isEmpty()) {
                        delay(10) // returns at once when the call no longer exists; do not spin
                        continue
                    }
                    if (_state.value?.phase != CallPhase.ACTIVE) {
                        _state.value = _state.value?.copy(phase = CallPhase.ACTIVE, connectedAt = System.currentTimeMillis())
                        everAnswered = true
                        updateOngoingNotification()
                        buzzConnected()
                        measurePing(callId)
                    }
                    track.write(frame, 0, frame.size)
                }
            } finally {
                runCatching { rec.stop() }
                rec.release()
                runCatching { track.stop() }
                track.release()
            }
        }
        restartVideo()
    }

    private fun restartVideo() {
        videoJob?.cancel()
        val s = _state.value ?: return
        val sf = surface ?: return
        if (!s.video || s.callId.isEmpty()) return
        val callId = s.callId
        videoJob = scope.launch(Dispatchers.IO) {
            val codec = MediaCodec.createDecoderByType("video/avc")
            try {
                val fmt = MediaFormat.createVideoFormat("video/avc", 1280, 720)
                codec.configure(fmt, sf, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var pts = 0L
                var needKey = true
                while (isActive) {
                    val data = app.messaging.callPullVideo(callId, 100)
                    if (data != null && data.isNotEmpty()) {
                        val isKey = hasIdr(data)
                        if (needKey && !isKey) { /* wait for the first keyframe */ } else {
                            needKey = false
                            val idx = codec.dequeueInputBuffer(20_000)
                            if (idx >= 0) {
                                val b = codec.getInputBuffer(idx)!!
                                b.clear()
                                b.put(data, 0, minOf(data.size, b.capacity()))
                                codec.queueInputBuffer(idx, 0, minOf(data.size, b.capacity()), pts, 0)
                                pts += 66_666
                            }
                        }
                    }
                    var out = codec.dequeueOutputBuffer(info, 0)
                    while (out >= 0) {
                        codec.releaseOutputBuffer(out, true)
                        out = codec.dequeueOutputBuffer(info, 0)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value?.copy(error = "Video could not be shown")
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        }
    }

    /** Annex-B scan for an IDR slice (NAL type 5) or SPS (7). */
    private fun hasIdr(d: ByteArray): Boolean {
        var i = 0
        while (i + 4 < d.size) {
            if (d[i] == 0.toByte() && d[i + 1] == 0.toByte() && (d[i + 2] == 1.toByte() || (d[i + 2] == 0.toByte() && d[i + 3] == 1.toByte()))) {
                val nal = d[i + (if (d[i + 2] == 1.toByte()) 3 else 4)].toInt() and 0x1F
                if (nal == 5 || nal == 7) return true
            }
            i++
        }
        return false
    }

    private fun routeAudio(speaker: Boolean) {
        val wanted = if (speaker) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        audio.availableCommunicationDevices.firstOrNull { it.type == wanted }?.let { audio.setCommunicationDevice(it) }
    }

    // ------------------------------------------------------------------ end of call
    private suspend fun onEnded(callId: String, reason: String = "") {
        val s = _state.value ?: return
        if (callId.isNotEmpty() && s.callId.isNotEmpty() && s.callId != callId) return
        _state.value = null // claim the end first: two end signals (hang up + the engine's event) used to both log the call
        mediaJob?.cancel(); mediaJob = null
        videoJob?.cancel(); videoJob = null
        stopRing()
        nm.cancel(CALL_NOTIFICATION_ID)
        runCatching { audio.clearCommunicationDevice() }
        audio.mode = AudioManager.MODE_NORMAL
        CallService.stop(app)
        val secs = if (s.connectedAt > 0) ((System.currentTimeMillis() - s.connectedAt) / 1000).toInt() else 0
        val outcome = when {
            s.incoming && !everAnswered && rejectedByUs -> "declined"
            s.incoming && !everAnswered -> "missed"
            !s.incoming && s.connectedAt == 0L -> "unanswered"
            else -> "answered"
        }
        if (!s.incoming && s.connectedAt == 0L && !rejectedByUs) {
            lastError.value = "The call ended before it connected.\nEnd reason: ${reason.ifBlank { "none" }}\n" +
                "Engine events (oldest first):\n" + eventLog.joinToString("\n").ifBlank { "none received" }
        }
        log(s.callId, s.peerId, s.video, s.incoming, s.isGroup, secs, outcome, s.peerName)
    }

    private suspend fun fail(message: String) {
        val s = _state.value ?: return
        _state.value = null
        lastError.value = message
        if (s.callId.isNotEmpty()) runCatching { app.messaging.callHangup(s.callId) } // do not leave the call ringing / reconnecting
        mediaJob?.cancel(); videoJob?.cancel()
        stopRing()
        nm.cancel(CALL_NOTIFICATION_ID)
        runCatching { audio.clearCommunicationDevice() }
        audio.mode = AudioManager.MODE_NORMAL
        CallService.stop(app)
        log(s.callId, s.peerId, s.video, s.incoming, s.isGroup, 0, "failed", s.peerName)
        android.widget.Toast.makeText(app, message, android.widget.Toast.LENGTH_LONG).show()
    }

    private suspend fun log(callId: String, peer: String, video: Boolean, incoming: Boolean, group: Boolean, secs: Int, outcome: String, name: String? = null) {
        val n = name ?: app.repo.callPeerName(peer)
        app.repo.logCall(CallLogEntity(callId = callId, peerId = peer, peerName = n, isVideo = video, incoming = incoming, isGroup = group, startedAt = startedAt.takeIf { it > 0 } ?: System.currentTimeMillis(), durationSec = secs, outcome = outcome))
    }

    /** Adds "+number" and "@username" of the person (not for groups) so the call screen can show them above the name. */
    private fun CallUi.withIds(jid: String): CallUi {
        if (isGroup) return this
        val phone = app.avatars.phoneOf(jid) ?: jid.takeIf { it.endsWith("@s.whatsapp.net") }?.substringBefore('@')?.substringBefore(':')
        return copy(peerNumber = phone?.let { "+$it" }.orEmpty(), peerUsername = app.avatars.usernameOf(jid)?.let { "@$it" }.orEmpty())
    }

    /** An anonymous-id person has no number yet: ask the engine's id map and show it (instead of the long anonymous id). */
    private suspend fun resolveNumber(jid: String) {
        val s = _state.value ?: return
        if (s.isGroup || s.peerNumber.isNotBlank() || !jid.endsWith("@lid")) return
        val digits = runCatching { app.messaging.phoneForLid(jid) }.getOrDefault("")
        if (digits.isBlank()) return
        _state.value = _state.value?.copy(
            peerNumber = "+$digits",
            peerName = if (s.peerName.all { it.isDigit() } ) "+$digits" else s.peerName, // the long id was shown as the name
        )
    }

    private fun emergencyEnd(message: String) {
        lastError.value = message
        _state.value?.callId?.takeIf { it.isNotEmpty() }?.let { id ->
            scope.launch { runCatching { app.messaging.callHangup(id) } }
        }
        mediaJob?.cancel(); mediaJob = null
        videoJob?.cancel(); videoJob = null
        stopRing()
        runCatching { nm.cancel(CALL_NOTIFICATION_ID) }
        runCatching { audio.clearCommunicationDevice() }
        runCatching { audio.mode = AudioManager.MODE_NORMAL }
        runCatching { CallService.stop(app) }
        _state.value = null
        runCatching { android.widget.Toast.makeText(app, message, android.widget.Toast.LENGTH_LONG).show() }
    }

    private fun action(title: String, intent: PendingIntent) =
        Notification.Action.Builder(Icon.createWithResource(app, R.drawable.ic_notif), title, intent).build()

    // ------------------------------------------------------------------ ringing + notifications
    private fun ring() {
        runCatching {
            val uri: Uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(app, uri)?.apply { isLooping = true; play() }
            val vib = app.getSystemService(VibratorManager::class.java).defaultVibrator
            vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 800), 0))
        }
    }

    private fun stopRing() {
        runCatching { ringtone?.stop() }
        ringtone = null
        runCatching { app.getSystemService(VibratorManager::class.java).defaultVibrator.cancel() }
    }

    private fun activityIntent(answer: Boolean): PendingIntent {
        val i = Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_CALL_OPEN, true).putExtra(EXTRA_CALL_ANSWER, answer)
        return PendingIntent.getActivity(app, if (answer) 1 else 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun showIncomingNotification(callId: String, name: String, video: Boolean) {
        val decline = PendingIntent.getBroadcast(
            app, 2, Intent(app, CallActionReceiver::class.java).setAction("decline"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(app, CALL_CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(name)
            .setContentText(if (video) "Incoming video call" else "Incoming voice call")
            .setCategory(Notification.CATEGORY_CALL)
            // Tap answers, swiping it away declines.
            .setContentIntent(activityIntent(true))
            .setDeleteIntent(decline)
            .addAction(action("Decline", decline))
            .addAction(action("Answer", activityIntent(true)))
            .build()
        nm.notify(CALL_NOTIFICATION_ID, n)
    }

    fun ongoingNotification(): Notification {
        val s = _state.value
        val hang = PendingIntent.getBroadcast(
            app, 3, Intent(app, CallActionReceiver::class.java).setAction("hangup"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(app, CALL_ONGOING_CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(s?.peerName ?: "Call")
            .setContentText(if (s?.phase == CallPhase.ACTIVE) "Call in progress" else "Calling…")
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setContentIntent(activityIntent(false))
            .addAction(action("Hang up", hang))
            .build()
    }

    private fun updateOngoingNotification() = nm.notify(CALL_ONGOING_ID, ongoingNotification())
}

const val CALL_ONGOING_ID = 7002
