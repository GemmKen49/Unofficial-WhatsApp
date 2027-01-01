package com.classic.whatsapp.calls

import android.Manifest
import android.content.pm.PackageManager
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.classic.whatsapp.ClassicApp
import kotlinx.coroutines.delay

/**
 * Returns a function that asks for the microphone (and, for video, the camera permission; the camera
 * itself is never opened) and then places the call. A denied camera permission does not stop the call.
 */
@Composable
fun rememberCallStarter(): (peer: String, name: String, video: Boolean, group: Boolean) -> Unit {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val mic = result[Manifest.permission.RECORD_AUDIO] == true ||
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val go = pending
        pending = null
        if (mic) go?.invoke() else Toast.makeText(ctx, "The microphone permission is needed for calls", Toast.LENGTH_LONG).show()
    }
    return { peer, name, video, group ->
        val go = { app.calls.start(peer, name, video, group) }
        val needed = buildList {
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
            if (video && ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.CAMERA)
        }
        if (needed.isEmpty()) go() else { pending = go; launcher.launch(needed.toTypedArray()) }
    }
}

/** Full-screen call UI drawn over the whole app while a call exists. */
@Composable
fun CallScreen() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as ClassicApp
    val call by app.calls.state.collectAsState()
    val c = call ?: return
    val answerRequested by app.calls.answerRequested.collectAsState()

    var pendingAnswer by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val mic = result[Manifest.permission.RECORD_AUDIO] == true ||
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (pendingAnswer && mic) app.calls.answer()
        else if (pendingAnswer) Toast.makeText(ctx, "The microphone permission is needed for calls", Toast.LENGTH_LONG).show()
        pendingAnswer = false
    }
    val tryAnswer = {
        val needed = buildList {
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
            if (c.video && ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.CAMERA)
        }
        if (needed.isEmpty()) app.calls.answer() else { pendingAnswer = true; launcher.launch(needed.toTypedArray()) }
    }
    LaunchedEffect(answerRequested, c.phase) {
        if (answerRequested && c.phase == CallPhase.RINGING) tryAnswer()
        app.calls.answerRequested.value = false
    }

    // Ringing is shown by the notification alone; this screen takes over once it was tapped. (It is also the fallback
    // when notifications are switched off, as the call would otherwise be invisible.)
    var accepted by remember(c.callId) { mutableStateOf(false) }
    if (answerRequested) accepted = true
    val notified = remember(c.callId) { ctx.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled() }
    if (c.incoming && c.phase == CallPhase.RINGING && !accepted && notified) return

    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(c.connectedAt) {
        while (c.connectedAt > 0) {
            seconds = ((System.currentTimeMillis() - c.connectedAt) / 1000).toInt()
            delay(1000)
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize()) {
            if (c.video && c.phase == CallPhase.ACTIVE) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        SurfaceView(context).apply {
                            holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(h: SurfaceHolder) = app.calls.attachSurface(h.surface)
                                override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) = Unit
                                override fun surfaceDestroyed(h: SurfaceHolder) = app.calls.attachSurface(null)
                            })
                        }
                    },
                )
            }
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(48.dp))
                // Number first, the username below it when known, the saved / profile name below that.
                val nameIsNumber = c.peerName.filter { it.isDigit() } == c.peerNumber.filter { it.isDigit() } && c.peerNumber.isNotBlank()
                Text(c.peerNumber.ifBlank { c.peerName }, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                if (c.isGroup) Text("Group call", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                if (c.peerUsername.isNotBlank()) Text(c.peerUsername, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                if (c.peerNumber.isNotBlank() && c.peerName.isNotBlank() && !nameIsNumber) {
                    Text(c.peerName, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                }
                val status = when (c.phase) {
                    CallPhase.RINGING -> if (c.video) "Incoming video call" else "Incoming voice call"
                    CallPhase.CONNECTING -> if (c.incoming) "Connecting…" else "Calling…"
                    CallPhase.ACTIVE -> "%d:%02d".format(seconds / 60, seconds % 60)
                }
                Text(status, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                if (c.phase == CallPhase.ACTIVE && c.pingMs > 0) {
                    Text("Latency to server: ${c.pingMs} ms", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                }
                if (c.status.isNotEmpty()) {
                    Text(c.status, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                }
                if (c.video) {
                    Text("Your camera is off", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
                if (c.error.isNotEmpty()) {
                    Text(c.error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
                Spacer(Modifier.weight(1f))
                if (c.phase == CallPhase.RINGING) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Button(
                            onClick = { app.calls.decline() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                        ) { Text("Decline") }
                        Button(onClick = { tryAnswer() }) { Text("Answer") }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        FilledTonalButton(onClick = { app.calls.toggleMute() }) { Text(if (c.muted) "Unmute" else "Mute") }
                        FilledTonalButton(onClick = { app.calls.toggleSpeaker() }) { Text(if (c.speaker) "Earpiece" else "Speaker") }
                        if (!c.video && c.phase == CallPhase.ACTIVE && !c.isGroup) {
                            FilledTonalButton(onClick = { app.calls.upgradeToVideo() }) { Text("Video") }
                        }
                    }
                    Button(
                        onClick = { app.calls.hangUp() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Hang up") }
                }
            }
        }
    }
}
