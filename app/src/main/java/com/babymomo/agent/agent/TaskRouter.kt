package com.babymomo.agent.agent

import android.content.Context
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.llm.ChatMessage
import com.babymomo.agent.llm.HybridLlmRouter
import com.babymomo.agent.llm.LlmJsonParser
import com.babymomo.agent.llm.LlmResult
import com.babymomo.agent.service.AgentAccessibilityService
import kotlinx.coroutines.delay

class TaskRouter(
    private val context: Context,
    private val llmRouter: HybridLlmRouter,
    private val executor: ActionExecutor,
    private val agentLoop: AgentLoop,
    private val skillMemory: SkillMemory
) {
    private val routeSystemPrompt = """
        You are Babymomo, an Android AI phone controller.
        Prefer instant CLI/Intent JSON fast-paths whenever possible!
        Available fast-path actions:
        1. open_app: {"app_name": "YouTube"}
        2. open_url: {"url": "https://example.com"}
        3. search_web: {"query": "..."}
        4. make_call: {"contact_name": "Mom"} or {"phone_number": "+91..."}
        5. send_sms: {"contact_name": "Mom", "message": "..."}
        6. set_alarm: {"hour": 7, "minute": 30, "label": "..."}
        7. set_timer: {"minutes": 10}
        8. set_volume: {"level": 50}
        9. set_brightness: {"level": 70}
        10. media_control: {"command": "play_pause|next|previous|stop"}
        11. toggle_wifi: {"enable": true}
        12. toggle_bluetooth: {"enable": false}
        13. force_stop: {"package": "com.example.app"}
        14. shizuku_shell: {"command": "dumpsys battery"}
        15. termux_run: {"command": "termux-battery-status"}
        16. read_notifications: {}
        17. clipboard_set: {"text": "..."}
        18. clipboard_get: {}
        19. general_query: {"answer": "..."}
        20. execute_task: {"goal": "..."} (ONLY for multi-step UI navigation inside apps)
        Return ONLY JSON:
        {"action":"...", "params":{...}, "response":"..."}
    """.trimIndent()

    /**
     * Zero-LLM deterministic fast-path for explicit CLI prefixes or ultra-common commands.
     */
    fun tryDeterministicFastPath(input: String): AgentStepAction? {
        val trimmed = input.trim()
        val lower = trimmed.lowercase()

        return when {
            lower.startsWith("termux:") -> AgentStepAction(
                "termux_run",
                mapOf("command" to trimmed.substringAfter(":").trim()),
                "Running Termux command"
            )
            lower.startsWith("shizuku:") || lower.startsWith("adb:") || lower.startsWith("shell:") -> AgentStepAction(
                "shizuku_shell",
                mapOf("command" to trimmed.substringAfter(":").trim()),
                "Running Shizuku shell command"
            )
            lower.startsWith("open ") && !lower.contains(" and ") -> AgentStepAction(
                "open_app",
                mapOf("app_name" to trimmed.substring(5).trim()),
                "Opening app"
            )
            lower == "wifi on" || lower == "turn on wifi" -> AgentStepAction(
                "toggle_wifi", mapOf("enable" to "true"), "Enabling Wi-Fi"
            )
            lower == "wifi off" || lower == "turn off wifi" -> AgentStepAction(
                "toggle_wifi", mapOf("enable" to "false"), "Disabling Wi-Fi"
            )
            lower == "read notifications" || lower == "notifications" -> AgentStepAction(
                "read_notifications", emptyMap(), "Reading notifications"
            )
            else -> null
        }
    }

    suspend fun executeGoal(
        goal: String,
        onLog: (AgentLog) -> Unit,
        onConfirmRequired: suspend (String) -> Boolean
    ): String {
        // Layer 1a: Zero-LLM deterministic CLI / Intent fast-path
        val direct = tryDeterministicFastPath(goal)
        if (direct != null) {
            return runRoutedAction(direct, onLog, onConfirmRequired)
        }

        // Layer 1b: LLM Fast-Path JSON Router
        onLog(AgentLog("Routing request...", AgentLog.LogType.THINKING))
        val routeRes = llmRouter.chat(
            listOf(
                ChatMessage("system", routeSystemPrompt),
                ChatMessage("user", goal)
            )
        )

        if (routeRes is LlmResult.Success) {
            val json = LlmJsonParser.extractJson(routeRes.text)
            val routed = json?.let { AgentActionParser.parse(it) }
            if (routed != null && routed.action != "execute_task") {
                onLog(AgentLog("Fast-path (${routeRes.providerName}): ${routed.action}", AgentLog.LogType.INFO))
                return runRoutedAction(routed, onLog, onConfirmRequired)
            }
        } else if (routeRes is LlmResult.Failure) {
            onLog(AgentLog("Router AI error: ${routeRes.summary()}", AgentLog.LogType.ERROR))
            return "AI failed: ${routeRes.summary()}"
        }

        // Layer 2: SkillMemory replay if a learned multi-step sequence exists
        val learned = skillMemory.findMatch(goal)
        if (learned != null && AgentAccessibilityService.isRunning()) {
            onLog(AgentLog("Replaying learned skill (${learned.steps.size} steps)...", AgentLog.LogType.INFO))
            var allOk = true
            for (step in learned.steps) {
                val gate = SafetyGate.evaluate(step, Prefs.autopilotMode)
                if (gate.requiresConfirmation && !onConfirmRequired(gate.reason)) {
                    return "Cancelled by user."
                }
                val snap = AgentAccessibilityService.instance?.let { ScreenCapture.capture(it) }
                val out = executor.execute(step, snap)
                onLog(AgentLog("Skill step ${step.action} -> ${out.message}", AgentLog.LogType.ACTION))
                if (!out.ok) {
                    allOk = false
                    break
                }
                delay(600)
            }
            if (allOk) {
                onLog(AgentLog("Skill replay succeeded!", AgentLog.LogType.SUCCESS))
                return "Completed via learned skill."
            }
            onLog(AgentLog("Skill replay diverged, falling back to live AgentLoop", AgentLog.LogType.WARNING))
        }

        // Layer 3: Full Accessibility + VLM Multi-step AgentLoop
        return agentLoop.run(goal, onLog, onConfirmRequired)
    }

    private suspend fun runRoutedAction(
        action: AgentStepAction,
        onLog: (AgentLog) -> Unit,
        onConfirmRequired: suspend (String) -> Boolean
    ): String {
        val gate = SafetyGate.evaluate(action, Prefs.autopilotMode)
        if (gate.requiresConfirmation) {
            onLog(AgentLog("Safety gate: ${gate.reason}", AgentLog.LogType.WARNING))
            if (!onConfirmRequired(gate.reason)) {
                return "Cancelled by user."
            }
        }
        val outcome = executor.execute(action, null)
        onLog(
            AgentLog(
                outcome.message,
                if (outcome.ok) AgentLog.LogType.SUCCESS else AgentLog.LogType.ERROR
            )
        )
        return outcome.message
    }

    fun cancelCurrent() {
        agentLoop.isCancelled = true
    }
}
