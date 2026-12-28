package com.babymomo.agent.agent

object SafetyGate {

    private val destructiveKeywords = listOf(
        "pay", "purchase", "buy", "checkout", "order", "transfer", "upi", "send money",
        "delete", "remove", "uninstall", "erase", "factory reset", "format",
        "clear data", "rm -rf", "pm clear", "reboot", "shutdown"
    )

    private val confirmationActions = setOf(
        "send_sms", "make_call", "termux_run", "shizuku_shell"
    )

    data class GateDecision(
        val requiresConfirmation: Boolean,
        val reason: String = ""
    )

    fun evaluate(action: AgentStepAction, autopilot: Boolean): GateDecision {
        if (autopilot) return GateDecision(false)

        val act = action.action.lowercase()
        if (act in confirmationActions) {
            val detail = action.params.entries.joinToString(", ") { "${it.key}=${it.value}" }
            return GateDecision(true, "Confirm $act ($detail)?")
        }

        val haystack = buildString {
            append(act).append(' ')
            append(action.reasoning).append(' ')
            action.params.values.forEach { append(it).append(' ') }
        }.lowercase()

        val hit = destructiveKeywords.firstOrNull { haystack.contains(it) }
        if (hit != null) {
            return GateDecision(true, "Sensitive action detected ('$hit'): ${action.action}")
        }

        return GateDecision(false)
    }
}
