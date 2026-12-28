package com.babymomo.agent.automation

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class AutomationRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val goal: String,
    val triggerType: TriggerType = TriggerType.SCHEDULED_PERIODIC,
    val intervalMinutes: Long = 60L,
    val delayMinutes: Long = 5L,
    val packageFilter: String = "",
    val keywordFilter: String = "",
    val enabled: Boolean = true,
    val lastRunAt: Long = 0L,
    val lastResult: String = ""
) {
    @Serializable
    enum class TriggerType {
        SCHEDULED_PERIODIC,
        SCHEDULED_ONCE,
        NOTIFICATION
    }
}
