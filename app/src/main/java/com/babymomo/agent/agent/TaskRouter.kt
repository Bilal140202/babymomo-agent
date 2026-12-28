package com.babymomo.agent.agent

import android.content.Context
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.llm.ChatMessage
import com.babymomo.agent.llm.HybridLlmRouter
import com.babymomo.agent.llm.LlmJsonParser
import com.babymomo.agent.llm.LlmResult
import com.babymomo.agent.service.AgentAccessibilityService
import com.babymomo.agent.service.IntentControlService
import kotlinx.coroutines.delay

class TaskRouter(
    private val context: Context,
    private val llmRouter: HybridLlmRouter,
    private val executor: ActionExecutor,
    private val agentLoop: AgentLoop,
    private val skillMemory: SkillMemory,
    private val intentControl: IntentControlService = IntentControlService(context)
) {
    private val usingAppRegex = Regex(
        "\\b(?:using|with|in|via|on)\\s+([a-zA-Z0-9 _.-]{2,30}?)(?:\\s+app)?$",
        RegexOption.IGNORE_CASE
    )

    private fun buildRouteSystemPrompt(): String {
        val installedApps = intentControl.listInstalledAppNames(50)
        val appsSection = if (installedApps.isNotEmpty()) {
            "\nInstalled apps on this phone: ${installedApps.joinToString(", ")}\n"
        } else {
            ""
        }

        return """
            You are Babymomo, an intelligent Android AI phone controller.
            Prefer instant CLI/Intent JSON fast-paths whenever possible!
            $appsSection
            CRITICAL ROUTING RULES:
            - If the user wants to find a phone/device, control a setting, or do something inside an app (e.g. "find my phone", "using find hub", "check whatsapp", "play music"), NEVER use search_web! Use open_app or execute_task.
            - Only use search_web when the user explicitly asks to search the web/Google or look up general internet info.
            - If a task requires multiple UI steps inside an app (opening + tapping/searching/reading), return execute_task.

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
            20. execute_task: {"goal": "..."} (for multi-step UI navigation inside apps)
            Return ONLY JSON:
            {"action":"...", "params":{...}, "response":"..."}
        """.trimIndent()
    }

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
            lower.startsWith("open ") && !lower.contains(" and ") && !lower.contains(" to ") -> AgentStepAction(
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

    /**
     * Extracts target app name from phrases like "Find moto e32 location using find hub app"
     * so we can open the app immediately with 0 LLM calls and skip the router LLM step.
     */
    fun extractPreLaunchApp(input: String): String? {
        val m = usingAppRegex.find(input.trim()) ?: return null
        val candidate = m.groupValues[1].trim()
        if (candidate.length < 2) return null
        val ignore = setOf("google", "internet", "web", "browser", "ai", "phone", "voice")
        return if (candidate.lowercase() in ignore) null else candidate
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

        // Layer 1b: Recorded Macro / SkillMemory replay (0 LLM calls!)
        val learned = skillMemory.findMatch(goal)
        if (learned != null && AgentAccessibilityService.isRunning()) {
            onLog(AgentLog("Replaying macro '${learned.goalNormalized}' (${learned.steps.size} steps)...", AgentLog.LogType.INFO))
            var allOk = true
            for (step in learned.steps) {
                val gate = SafetyGate.evaluate(step, Prefs.autopilotMode)
                if (gate.requiresConfirmation && !onConfirmRequired(gate.reason)) {
                    return "Cancelled by user."
                }
                val snap = AgentAccessibilityService.instance?.let { ScreenCapture.capture(it) }
                val out = executor.execute(step, snap)
                onLog(AgentLog("Macro step ${step.action} -> ${out.message}", AgentLog.LogType.ACTION))
                if (!out.ok) {
                    allOk = false
                    break
                }
                delay(if (step.action == "open_app") 1200 else 550)
            }
            if (allOk) {
                onLog(AgentLog("Macro replay succeeded!", AgentLog.LogType.SUCCESS))
                return "Completed via recorded macro."
            }
            onLog(AgentLog("Macro diverged, falling back to live AI AgentLoop", AgentLog.LogType.WARNING))
            return agentLoop.run(goal, onLog, onConfirmRequired)
        }

        // Layer 1c: Pre-launch app if user explicitly named "... using <App>" (saves 1 LLM call!)
        val preApp = extractPreLaunchApp(goal)
        if (preApp != null) {
            val (opened, openMsg) = intentControl.openApp(preApp)
            if (opened) {
                onLog(AgentLog("$openMsg (instant pre-launch)", AgentLog.LogType.ACTION))
                delay(1000)
                return agentLoop.run(goal, onLog, onConfirmRequired)
            }
        }

        // Layer 1d: LLM Fast-Path JSON Router (with installed apps context)
        onLog(AgentLog("Routing request...", AgentLog.LogType.THINKING))
        val routeRes = llmRouter.chat(
            listOf(
                ChatMessage("system", buildRouteSystemPrompt()),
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

        // Layer 2: Full Accessibility + VLM Multi-step AgentLoop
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
