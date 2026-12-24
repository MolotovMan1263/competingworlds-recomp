// SPDX-License-Identifier: GPL-3.0-or-later

package org.dolphinemu.dolphinemu.recomp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import org.dolphinemu.dolphinemu.R

/**
 * Keeps Android from pausing or ending the app during [DeviceBuild] while the player does something else or the
 * screen is off. It does no work itself, and the build also goes on without it as long as the app is in front.
 */
class BuildService : Service() {
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID, notification())
        } catch (e: Exception) {
            Log.w("BuildService", "not allowed now", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (awake == null) awake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "symphonia:build").apply { acquire(LONGEST) }
        shown = true
        // The build may have ended before this started.
        if (!DeviceBuild.get(this).progress.value.running) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        shown = false
        awake?.let { if (it.isHeld) it.release() }
        awake = null
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Building the game", NotificationManager.IMPORTANCE_LOW))
        val open = packageManager.getLaunchIntentForPackage(packageName)
            ?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE) }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_play)
            .setContentTitle("Building the game")
            .setContentText("This goes on while you use other apps.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val ID = 71
        private const val CHANNEL = "build"
        private const val LONGEST = 3 * 60 * 60 * 1000L

        /** Stopping it before it has shown its notification would count as a crash. It then stops by itself. */
        @Volatile private var shown = false

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, BuildService::class.java))
            } catch (e: Exception) {
                Log.w("BuildService", "not started", e)  // only allowed while the app is in front
            }
        }

        fun stop(context: Context) {
            if (shown) context.stopService(Intent(context, BuildService::class.java))
        }
    }
}
