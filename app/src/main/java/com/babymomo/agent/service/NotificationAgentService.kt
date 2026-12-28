package com.babymomo.agent.service

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArrayList

data class CapturedNotification(
    val packageName: String,
    val title: String,
    val text: String,
    val timestamp: Long
)

class NotificationAgentService : NotificationListenerService() {

    companion object {
        @Volatile
        var instance: NotificationAgentService? = null
            private set

        private val recent = CopyOnWriteArrayList<CapturedNotification>()
        private val listeners = CopyOnWriteArrayList<(CapturedNotification) -> Unit>()

        fun getRecentNotifications(limit: Int = 15): List<CapturedNotification> =
            recent.takeLast(limit).reversed()

        fun addListener(listener: (CapturedNotification) -> Unit) {
            listeners.add(listener)
        }

        fun removeListener(listener: (CapturedNotification) -> Unit) {
            listeners.remove(listener)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (instance == this) instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras.getCharSequence("android.text")?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        val item = CapturedNotification(
            packageName = sbn.packageName,
            title = title,
            text = text,
            timestamp = sbn.postTime
        )
        recent.add(item)
        while (recent.size > 50) {
            recent.removeAt(0)
        }
        listeners.forEach { it(item) }
    }
}
