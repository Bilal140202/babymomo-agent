package com.babymomo.agent.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.babymomo.agent.BabymomoApp
import com.babymomo.agent.ui.MainActivity

class AgentForegroundService : Service() {

    companion object {
        const val NOTIF_ID = 1001
        const val ACTION_STATUS = "com.babymomo.agent.STATUS_UPDATE"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val status = intent?.getStringExtra("status") ?: "Babymomo Agent ready"
        startForeground(NOTIF_ID, buildNotification(status))
        return START_STICKY
    }

    private fun buildNotification(status: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, BabymomoApp.CHANNEL_AGENT)
            .setContentTitle("Babymomo")
            .setContentText(status)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }
}
