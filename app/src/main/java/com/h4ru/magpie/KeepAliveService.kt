package com.h4ru.magpie

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/** Does no work itself. It keeps the process running while the user goes back to X. */
class KeepAliveService : Service() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ cycle() }, CYCLE_MS)
        return START_NOT_STICKY
    }

    private fun goForeground() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "받는 중", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("사진·영상을 받는 중")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, 1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private fun cycle() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        goForeground()
        handler.postDelayed({ cycle() }, CYCLE_MS)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handler.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        goForeground()
        handler.postDelayed({ cycle() }, CYCLE_MS)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "work"
        private const val CYCLE_MS = 5 * 3600_000L + 50 * 60_000L // 5시간 50분

        fun start(context: Context) {
            try { context.startService(Intent(context, KeepAliveService::class.java)) } catch (_: IllegalStateException) { }
        }

        fun stop(context: Context) { context.stopService(Intent(context, KeepAliveService::class.java)) }
    }
}
