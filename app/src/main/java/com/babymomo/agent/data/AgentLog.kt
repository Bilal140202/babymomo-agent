package com.babymomo.agent.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AgentLog(
    val message: String,
    val type: LogType = LogType.INFO,
    val timestamp: Long = System.currentTimeMillis()
) {
    enum class LogType {
        INFO, ACTION, SUCCESS, WARNING, ERROR, THINKING
    }

    fun formattedTime(): String {
        val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        return sdf.format(Date(timestamp))
    }
}
