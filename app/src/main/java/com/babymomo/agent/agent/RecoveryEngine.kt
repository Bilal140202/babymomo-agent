package com.babymomo.agent.agent

class RecoveryEngine {
    private val recentSignatures = ArrayDeque<String>()
    private var consecutiveFailures = 0

    fun reset() {
        recentSignatures.clear()
        consecutiveFailures = 0
    }

    fun recordScreen(snapshot: ScreenSnapshot, action: AgentStepAction, succeeded: Boolean): RecoveryHint {
        if (!succeeded) {
            consecutiveFailures++
        } else {
            consecutiveFailures = 0
        }

        val sig = "${snapshot.packageName}:${snapshot.elements.size}:${action.action}:${action.params}"
        recentSignatures.addLast(sig)
        if (recentSignatures.size > 6) recentSignatures.removeFirst()

        val repeatedCount = recentSignatures.count { it == sig }
        return when {
            consecutiveFailures >= 3 -> RecoveryHint.PRESS_BACK
            repeatedCount >= 3 -> RecoveryHint.SCROLL_OR_BACK
            snapshot.isSparse() -> RecoveryHint.USE_VLM
            else -> RecoveryHint.NONE
        }
    }

    enum class RecoveryHint {
        NONE,
        USE_VLM,
        SCROLL_OR_BACK,
        PRESS_BACK
    }
}
