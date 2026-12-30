package com.classic.whatsapp.data

import android.media.MediaPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlayerState(
    val messageId: String? = null,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val playing: Boolean = false,
    /** Chosen speed (1x, 1.5x, 2x...); it applies to every voice message until changed. */
    val speed: Float = 1f,
    /** True while the speed chip is held: plays at 2x until it is released. */
    val boosted: Boolean = false,
)

/** One message plays at a time. Call from the main thread. */
class AudioPlayer(private val scope: CoroutineScope) {
    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private var baseSpeed = 1f
    private var boost = false
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    fun toggle(messageId: String, path: String) {
        val cur = _state.value
        if (cur.messageId == messageId && player != null) {
            if (cur.playing) pause() else resume()
            return
        }
        stop()
        val p = MediaPlayer()
        try {
            p.setDataSource(path)
            p.setOnCompletionListener { stop() }
            p.prepare()
            p.start()
            applySpeed(p)
        } catch (e: Exception) {
            runCatching { p.release() }
            return
        }
        player = p
        _state.value = PlayerState(messageId, 0, p.duration, true, baseSpeed, boost)
        startTicker()
    }

    private fun pause() {
        player?.pause()
        ticker?.cancel()
        _state.value = _state.value.copy(playing = false)
    }

    private fun resume() {
        player?.start()
        player?.let { applySpeed(it) }
        _state.value = _state.value.copy(playing = true)
        startTicker()
    }

    fun stop() {
        ticker?.cancel()
        runCatching { player?.release() }
        player = null
        _state.value = PlayerState(speed = baseSpeed)
    }

    /** Sets the playback speed for this and the following voice messages. */
    fun setSpeed(speed: Float) {
        baseSpeed = speed
        player?.takeIf { it.isPlaying }?.let { applySpeed(it) }
        _state.value = _state.value.copy(speed = speed)
    }

    /** Hold-to-boost: plays at 2x while true, returns to the chosen speed when released. */
    fun hold(on: Boolean) {
        if (boost == on) return
        boost = on
        player?.takeIf { it.isPlaying }?.let { applySpeed(it) }
        _state.value = _state.value.copy(boosted = on)
    }

    private fun applySpeed(p: MediaPlayer) {
        // Only while playing: on some versions setPlaybackParams on a paused player starts it.
        runCatching { if (p.isPlaying) p.playbackParams = p.playbackParams.setSpeed(if (boost) 2f else baseSpeed) }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                player?.let { _state.value = _state.value.copy(positionMs = it.currentPosition, playing = it.isPlaying) }
                delay(200)
            }
        }
    }
}
