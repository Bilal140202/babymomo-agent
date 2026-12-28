package com.babymomo.agent.automation

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.babymomo.agent.BabymomoEngine
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.service.CapturedNotification
import com.babymomo.agent.service.NotificationAgentService
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object AutomationScheduler {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val lock = Any()
    private val listenerRegistered = AtomicBoolean(false)
    private val lastNotifTriggerMs = ConcurrentHashMap<String, Long>()
    private const val NOTIF_COOLDOWN_MS = 10_000L

    fun loadRules(): List<AutomationRule> = synchronized(lock) {
        val raw = Prefs.automationsJson
        if (raw.isBlank()) return emptyList()
        return try {
            json.decodeFromString<List<AutomationRule>>(raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveRules(rules: List<AutomationRule>) = synchronized(lock) {
        Prefs.automationsJson = json.encodeToString(rules)
    }

    fun addOrUpdateRule(context: Context, rule: AutomationRule) {
        Prefs.init(context)
        val updated = loadRules().toMutableList()
        val idx = updated.indexOfFirst { it.id == rule.id }
        if (idx >= 0) {
            updated[idx] = rule
        } else {
            updated.add(rule)
        }
        saveRules(updated)
        scheduleRule(context, rule)
        initNotificationListener(context)
    }

    fun deleteRule(context: Context, ruleId: String) {
        Prefs.init(context)
        val updated = loadRules().filterNot { it.id == ruleId }
        saveRules(updated)
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(workName(ruleId))
    }

    fun toggleRule(context: Context, ruleId: String, enabled: Boolean) {
        Prefs.init(context)
        val rules = loadRules().map { if (it.id == ruleId) it.copy(enabled = enabled) else it }
        saveRules(rules)
        rules.firstOrNull { it.id == ruleId }?.let { scheduleRule(context, it) }
    }

    fun scheduleRule(context: Context, rule: AutomationRule) {
        val wm = WorkManager.getInstance(context.applicationContext)
        val uniqueName = workName(rule.id)

        if (!rule.enabled) {
            wm.cancelUniqueWork(uniqueName)
            return
        }

        val input = workDataOf(
            AutomationWorker.KEY_RULE_ID to rule.id,
            AutomationWorker.KEY_RULE_NAME to rule.name,
            AutomationWorker.KEY_GOAL to rule.goal
        )

        when (rule.triggerType) {
            AutomationRule.TriggerType.SCHEDULED_PERIODIC -> {
                val interval = rule.intervalMinutes.coerceAtLeast(15L)
                val req = PeriodicWorkRequestBuilder<AutomationWorker>(interval, TimeUnit.MINUTES)
                    .setInputData(input)
                    .build()
                wm.enqueueUniquePeriodicWork(
                    uniqueName,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    req
                )
            }
            AutomationRule.TriggerType.SCHEDULED_ONCE -> {
                val delay = rule.delayMinutes.coerceAtLeast(0L)
                val req = OneTimeWorkRequestBuilder<AutomationWorker>()
                    .setInitialDelay(delay, TimeUnit.MINUTES)
                    .setInputData(input)
                    .build()
                wm.enqueueUniqueWork(
                    uniqueName,
                    ExistingWorkPolicy.REPLACE,
                    req
                )
            }
            AutomationRule.TriggerType.NOTIFICATION -> {
                // Handled dynamically via NotificationAgentService listener
                wm.cancelUniqueWork(uniqueName)
            }
        }
    }

    fun syncAll(context: Context) {
        Prefs.init(context)
        initNotificationListener(context)
        for (rule in loadRules()) {
            scheduleRule(context, rule)
        }
    }

    fun initNotificationListener(context: Context) {
        if (!listenerRegistered.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        NotificationAgentService.addListener { notif ->
            onNotificationCaptured(appCtx, notif)
        }
    }

    fun recordRunResult(ruleId: String, result: String) = synchronized(lock) {
        val now = System.currentTimeMillis()
        val updated = loadRules().map { rule ->
            if (rule.id == ruleId) {
                rule.copy(lastRunAt = now, lastResult = result.take(300))
            } else {
                rule
            }
        }
        saveRules(updated)
    }

    private fun onNotificationCaptured(context: Context, notif: CapturedNotification) {
        if (notif.packageName == context.packageName) return

        val rules = loadRules().filter {
            it.enabled && it.triggerType == AutomationRule.TriggerType.NOTIFICATION
        }
        if (rules.isEmpty()) return

        val now = System.currentTimeMillis()
        val wm = WorkManager.getInstance(context)

        for (rule in rules) {
            val pkgFilter = rule.packageFilter.trim()
            if (pkgFilter.isNotEmpty() && !notif.packageName.contains(pkgFilter, ignoreCase = true)) {
                continue
            }
            val kwFilter = rule.keywordFilter.trim()
            if (kwFilter.isNotEmpty()) {
                val matched = notif.title.contains(kwFilter, ignoreCase = true) ||
                    notif.text.contains(kwFilter, ignoreCase = true)
                if (!matched) continue
            }

            val last = lastNotifTriggerMs[rule.id] ?: 0L
            if (now - last < NOTIF_COOLDOWN_MS) continue
            lastNotifTriggerMs[rule.id] = now

            val enrichedGoal = "${rule.goal} (Triggered by notification from ${notif.packageName}: ${notif.title} - ${notif.text})"
            BabymomoEngine.emitLog(
                AgentLog("Notification rule '${rule.name}' triggered", AgentLog.LogType.INFO)
            )

            val req = OneTimeWorkRequestBuilder<AutomationWorker>()
                .setInputData(
                    workDataOf(
                        AutomationWorker.KEY_RULE_ID to rule.id,
                        AutomationWorker.KEY_RULE_NAME to rule.name,
                        AutomationWorker.KEY_GOAL to enrichedGoal
                    )
                )
                .build()
            wm.enqueueUniqueWork(
                "notif_${rule.id}",
                ExistingWorkPolicy.KEEP,
                req
            )
        }
    }

    private fun workName(ruleId: String): String = "babymomo_auto_$ruleId"
}
