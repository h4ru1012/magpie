package com.h4ru.magpie

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import android.app.Notification
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Does no work itself. It keeps the process running while the user goes back to X. */
class KeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private var showing: Job? = null

    override fun onDestroy() { showing?.cancel(); super.onDestroy() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == PAUSE) Phone.get(this).pauseAll()
        // Android 15 refuses once the day's six hours in the background are used up. Downloads go on without it.
        try { goForeground() } catch (_: IllegalStateException) { stopSelf() }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "받는 중", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(this, 1, notification(now()), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (showing?.isActive == true) return
        showing = Phone.get(this).scope.launch {
            var shown: Now? = null
            while (true) {
                val now = now()
                // Android drops what comes more often.
                if (now != shown && Notices.allowed(this@KeepAliveService)) { getSystemService(NotificationManager::class.java).notify(1, notification(now)); shown = now }
                delay(1000)
            }
        }
    }

    private data class Now(val title: String, val text: String?, val percent: Int?)

    private fun now(): Now {
        val lib = Phone.get(this).lib
        val all = lib.items.filter { it.running && !it.asleep }
        val known = all.mapNotNull { it.progress }
        val percent = if (known.isEmpty()) null else (all.sumOf { (it.progress ?: 0f).toDouble() } / all.size * 100).toInt()
        // Behind a lock nothing is told that the lock keeps.
        val one = all.singleOrNull()?.takeIf { !lib.prefs.lock && !it.want.hidden }
        return Now((if (all.isEmpty()) "사진·영상을 받는 중" else "${all.size}개 받는 중") + percent?.let { " · $it%" }.orEmpty(), one?.shown, percent)
    }

    private fun notification(now: Now): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val pause = PendingIntent.getService(this, 1, Intent(this, KeepAliveService::class.java).setAction(PAUSE), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(now.title)
            .setContentText(now.text)
            .setProgress(100, now.percent ?: 0, now.percent == null)
            .setContentIntent(open)
            .addAction(0, "멈추기", pause)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    /** The six hours are over: Android kills the app if the service does not stop now. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    companion object {
        private const val CHANNEL = "work"
        private const val PAUSE = "com.h4ru.magpie.PAUSE"

        fun start(context: Context) {
            try { context.startService(Intent(context, KeepAliveService::class.java)) } catch (_: IllegalStateException) { }
        }

        fun stop(context: Context) { context.stopService(Intent(context, KeepAliveService::class.java)) }
    }
}
