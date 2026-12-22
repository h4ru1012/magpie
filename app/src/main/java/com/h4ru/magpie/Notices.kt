package com.h4ru.magpie

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.h4ru.magpie.ui.Item

/** Tells about finished downloads while the app is not on the screen. */
object Notices {
    private const val CHANNEL = "done"

    fun allowed(context: Context) = Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun done(phone: Phone, context: Context, item: Item) {
        if (!allowed(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "다 받음", NotificationManager.IMPORTANCE_DEFAULT))
        val id = item.key.hashCode()
        fun go(code: Int, intent: Intent) = PendingIntent.getActivity(context, id * 3 + code, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val app = Intent(context, MainActivity::class.java)
        // Behind a lock nothing is told that the lock keeps.
        val secret = phone.lib.prefs.lock || item.want.hidden
        val file = item.media.firstOrNull()
        val n = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_tile).setAutoCancel(true)
            .setContentTitle(if (item.error != null) "받지 못했습니다" else "${item.media.size}개를 저장했습니다")
        if (secret) n.setContentIntent(go(0, app))
        else {
            n.setContentText(item.error ?: item.shown)
            if (item.error == null && file != null) {
                n.setContentIntent(go(1, phone.viewing(file)))
                n.addAction(0, "열기", go(1, phone.viewing(file)))
                n.addAction(0, "공유", go(2, phone.sharing(item.media)))
            } else n.setContentIntent(go(0, app))
        }
        manager.notify(id, n.build())
    }
}
