package com.classic.whatsapp.calls

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import com.classic.whatsapp.ClassicApp

/** Keeps the process (and microphone access) alive while a call is running. */
class CallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext as ClassicApp
        // startForegroundService() obliges the service to call startForeground() every time, even when it is about to
        // stop; skipping it (or stopping the service before it ran) makes Android kill the whole app.
        try {
            startForeground(CALL_ONGOING_ID, app.calls.ongoingNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            Log.w("CallService", "startForeground failed", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val ACTION_STOP = "stop"

        fun start(ctx: Context) {
            runCatching { ctx.startForegroundService(Intent(ctx, CallService::class.java)) }
        }

        /** Stops through the service itself (a plain stopService() right after start() crashes the app). */
        fun stop(ctx: Context) {
            runCatching { ctx.startForegroundService(Intent(ctx, CallService::class.java).setAction(ACTION_STOP)) }
        }
    }
}

/** Notification buttons that do not need the UI: decline a ringing call, hang up a running one. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val calls = (context.applicationContext as ClassicApp).calls
        when (intent.action) {
            "decline" -> calls.decline()
            "hangup" -> calls.hangUp()
        }
    }
}
