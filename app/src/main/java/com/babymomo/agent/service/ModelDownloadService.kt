package com.babymomo.agent.service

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
import androidx.core.app.NotificationCompat
import com.babymomo.agent.BabymomoEngine
import com.babymomo.agent.R
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.llm.DownloadState
import com.babymomo.agent.ui.LocalModelsActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Background foreground service for downloading on-device AI models with
 * live notification bar progress and .part resume (inspired by Momo Subtitle).
 */
class ModelDownloadService : Service() {

    companion object {
        const val CHANNEL_ID = "babymomo_model_downloads"
        const val NOTIF_ID = 1003
        const val ACTION_START = "com.babymomo.agent.MODEL_DL_START"
        const val ACTION_CANCEL = "com.babymomo.agent.MODEL_DL_CANCEL"
        const val EXTRA_URL = "url"
        const val EXTRA_FILENAME = "filename"
        private const val NOTIFY_INTERVAL_MS = 400L

        fun startDownload(context: Context, url: String, filename: String) {
            val intent = Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_FILENAME, filename)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var downloadJob: Job? = null
    private var observerJob: Job? = null
    private var lastNotifyAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        BabymomoEngine.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "On-device AI model download progress"
                    setShowBadge(false)
                }
            )
        }
        observerJob = scope.launch {
            BabymomoEngine.modelDownloader.state.collect { st ->
                if (st != null && st.active) {
                    notifyProgress(st)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_START -> {
                val url = intent?.getStringExtra(EXTRA_URL)
                val filename = intent?.getStringExtra(EXTRA_FILENAME)
                if (url.isNullOrBlank() || filename.isNullOrBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                promote(filename)
                startJob(url, filename)
            }
            ACTION_CANCEL -> {
                downloadJob?.cancel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_REDELIVER_INTENT
    }

    private fun promote(filename: String) {
        val notif = buildNotification("Downloading $filename", "Preparing...", 0, cancellable = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun startJob(url: String, filename: String) {
        downloadJob?.cancel()
        downloadJob = scope.launch {
            val res = BabymomoEngine.modelDownloader.download(url, filename)
            if (res.isSuccess) {
                val file = res.getOrThrow()
                Prefs.localModelPath = file.absolutePath
                notifyFinal("$filename ready", "Saved (${file.length() / (1024 * 1024)} MB) and set as active local AI.")
            } else {
                notifyFinal("Download failed", res.exceptionOrNull()?.message ?: "Could not complete download.")
            }
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf()
        }
    }

    private fun notifyProgress(st: DownloadState) {
        val now = System.currentTimeMillis()
        if (now - lastNotifyAt < NOTIFY_INTERVAL_MS) return
        lastNotifyAt = now
        val text = if (st.totalMb > 0) "${st.downloadedMb} / ${st.totalMb} MB (${st.percent}%)" else "${st.downloadedMb} MB"
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification("Downloading ${st.filename}", text, st.percent, cancellable = true))
    }

    private fun notifyFinal(title: String, text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID + 1, buildNotification(title, text, -1, cancellable = false))
    }

    private fun buildNotification(title: String, text: String, percent: Int, cancellable: Boolean): Notification {
        val openPi = PendingIntent.getActivity(
            this, 0, Intent(this, LocalModelsActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentIntent(openPi)
            .setOnlyAlertOnce(true)
            .setOngoing(cancellable)

        if (percent in 0..100) {
            b.setProgress(100, percent, false)
        }
        if (cancellable) {
            val cancelPi = PendingIntent.getService(
                this, 2, Intent(this, ModelDownloadService::class.java).apply { action = ACTION_CANCEL },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPi)
        }
        return b.build()
    }

    override fun onDestroy() {
        super.onDestroy()
        observerJob?.cancel()
        downloadJob?.cancel()
        scope.cancel()
    }
}
