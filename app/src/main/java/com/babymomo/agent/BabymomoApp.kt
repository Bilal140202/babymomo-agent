package com.babymomo.agent

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.babymomo.agent.data.Prefs

class BabymomoApp : Application() {

    companion object {
        const val CHANNEL_AGENT = "babymomo_agent"
        const val CHANNEL_AUTOMATION = "babymomo_automation"

        lateinit var instance: BabymomoApp
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        Prefs.init(this)
        createNotificationChannels()
        installCrashRecorder()
    }

    private fun installCrashRecorder() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val trace = android.util.Log.getStackTraceString(throwable).take(3500)
                getSharedPreferences("babymomo_crash", MODE_PRIVATE)
                    .edit()
                    .putString("last_crash", trace)
                    .commit()
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_AGENT,
                    "Babymomo Agent",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Active phone automation status and floating overlay"
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_AUTOMATION,
                    "Babymomo Automations",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Scheduled and notification-triggered task updates"
                }
            )
        }
    }
}
