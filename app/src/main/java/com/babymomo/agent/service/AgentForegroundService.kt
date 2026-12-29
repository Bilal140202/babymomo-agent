package com.babymomo.agent.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.babymomo.agent.BabymomoApp
import com.babymomo.agent.BabymomoEngine
import com.babymomo.agent.R
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.ui.MainActivity

class AgentForegroundService : Service() {

    companion object {
        const val NOTIF_ID = 1001
        const val ACTION_UPDATE = "com.babymomo.agent.ACTION_UPDATE"
        const val ACTION_STOP_TASK = "com.babymomo.agent.ACTION_STOP_TASK"
        const val EXTRA_TITLE = "title"
        const val EXTRA_STATUS = "status"
        const val EXTRA_STEP = "step"
        const val EXTRA_MAX = "max"

        fun updateStatus(
            context: Context,
            title: String = "Babymomo Running",
            status: String,
            step: Int = 0,
            maxSteps: Int = 0
        ) {
            try {
                val intent = Intent(context, AgentForegroundService::class.java).apply {
                    action = ACTION_UPDATE
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_STATUS, status)
                    putExtra(EXTRA_STEP, step)
                    putExtra(EXTRA_MAX, maxSteps)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, AgentForegroundService::class.java))
            } catch (_: Exception) {
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_TASK) {
            BabymomoEngine.requestCancel()
            BabymomoEngine.emitLog(AgentLog("Task stopped from notification.", AgentLog.LogType.WARNING))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Babymomo Agent"
        val status = intent?.getStringExtra(EXTRA_STATUS) ?: "Ready"
        val step = intent?.getIntExtra(EXTRA_STEP, 0) ?: 0
        val max = intent?.getIntExtra(EXTRA_MAX, 0) ?: 0

        try {
            val notif = buildNotification(title, status, step, max)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }

            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIF_ID, notif)
        } catch (_: Throwable) {
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(title: String, status: String, step: Int, max: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, AgentForegroundService::class.java).apply {
            action = ACTION_STOP_TASK
        }
        val stopPi = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, BabymomoApp.CHANNEL_AGENT)
            .setContentTitle(title)
            .setContentText(status)
            .setStyle(NotificationCompat.BigTextStyle().bigText(status))
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi)

        if (max > 0) {
            builder.setProgress(max, step.coerceIn(0, max), false)
        }
        return builder.build()
    }
}
