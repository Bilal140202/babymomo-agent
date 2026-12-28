package com.babymomo.agent.automation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.babymomo.agent.BabymomoApp
import com.babymomo.agent.BabymomoEngine
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.data.Prefs

class AutomationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_RULE_ID = "rule_id"
        const val KEY_RULE_NAME = "rule_name"
        const val KEY_GOAL = "goal"
    }

    override suspend fun doWork(): Result {
        Prefs.init(applicationContext)
        BabymomoEngine.init(applicationContext)

        val ruleId = inputData.getString(KEY_RULE_ID).orEmpty()
        val ruleName = inputData.getString(KEY_RULE_NAME).orEmpty().ifBlank { "Automation" }
        val goal = inputData.getString(KEY_GOAL).orEmpty().trim()

        if (goal.isBlank()) {
            return Result.failure()
        }

        BabymomoEngine.emitLog(AgentLog("Automation '$ruleName': $goal", AgentLog.LogType.INFO))

        val outcome = try {
            BabymomoEngine.taskRouter.executeGoal(
                goal = goal,
                onLog = { log -> BabymomoEngine.emitLog(log) },
                onConfirmRequired = { reason ->
                    BabymomoEngine.emitLog(
                        AgentLog("Automation '$ruleName' blocked by SafetyGate: $reason", AgentLog.LogType.WARNING)
                    )
                    false
                }
            )
        } catch (e: Exception) {
            "Error: ${e.message ?: "Execution failed"}"
        }

        if (ruleId.isNotBlank()) {
            AutomationScheduler.recordRunResult(ruleId, outcome)
        }

        postCompletionNotification(ruleName, outcome)
        return Result.success()
    }

    private fun postCompletionNotification(title: String, summary: String) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        try {
            val notification = NotificationCompat.Builder(applicationContext, BabymomoApp.CHANNEL_AUTOMATION)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle("Babymomo: $title")
                .setContentText(summary.take(160))
                .setAutoCancel(true)
                .build()

            NotificationManagerCompat.from(applicationContext)
                .notify((System.currentTimeMillis() and 0x7FFFFFFF).toInt(), notification)
        } catch (_: SecurityException) {
        }
    }
}
