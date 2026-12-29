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
    private val openAppAndRegex = Regex(
        "^(?:open|launch|start)\\s+([a-zA-Z0-9 _.-]{2,30}?)\\s+(?:and|then|to)\\s+.+$",
        RegexOption.IGNORE_CASE
    )

    private fun buildRouteSystemPrompt(): String {
        val compact = Prefs.preferOfflineLocal
        val appsSection = if (!compact) {
            val installedApps = intentControl.listInstalledAppNames(35)
            if (installedApps.isNotEmpty()) "\nInstalled apps: ${installedApps.joinToString(", ")}\n" else ""
        } else ""

        return """
            You are Babymomo, an Android AI phone controller. Return ONLY JSON: {"action":"...", "params":{...}, "response":"..."}.
            $appsSection
            Rules:
            - Never use search_web for phone/app tasks; use open_app or execute_task.
            - Actions: open_app{"app_name"}, open_url{"url"}, search_web{"query"}, make_call{"contact_name"}, send_sms{"contact_name","message"}, set_alarm{"hour","minute"}, set_timer{"minutes"}, set_volume{"level"}, set_brightness{"level"}, media_control{"command"}, toggle_wifi{"enable"}, toggle_bluetooth{"enable"}, shizuku_shell{"command"}, termux_run{"command"}, read_notifications{}, general_query{"answer"}, execute_task{"goal"}.
        """.trimIndent()
    }

    /**
     * Zero-LLM deterministic fast-path for greetings, explicit CLI prefixes, and ultra-common commands.
     */
    fun tryDeterministicFastPath(input: String): AgentStepAction? {
        val trimmed = input.trim()
        val lower = trimmed.lowercase().trimEnd('!', '.', '?')

        return when {
            lower in setOf("hi", "hello", "hey", "yo", "hii", "helo", "good morning", "good evening") -> AgentStepAction(
                "general_query",
                mapOf("answer" to "Hi! Tell me what you want to do on your phone."),
                "Hi! Tell me what you want to do on your phone."
            )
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
            lower.startsWith("open ") && !lower.contains(" and ") && !lower.contains(" to ") && !lower.contains(" then ") -> AgentStepAction(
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
     * Extracts target app name from phrases like:
     * - "Find moto e32 location using find hub app"
     * - "Open Instagram and play ahyeon"
     * so we can open the app immediately with 0 LLM calls and skip the router LLM step.
     */
    fun extractPreLaunchApp(input: String): String? {
        val trimmed = input.trim()
        val openMatch = openAppAndRegex.find(trimmed)
        if (openMatch != null) {
            val app = openMatch.groupValues[1].trim()
            if (app.length >= 2) return app
        }

        val m = usingAppRegex.find(trimmed) ?: return null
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
        // Layer 1a: Zero-LLM deterministic CLI / Greeting / Intent fast-path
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

        // Layer 1c: Pre-launch app if user explicitly named "Open <App> and ..." or "... using <App>" (saves 1 LLM call!)
        val preApp = extractPreLaunchApp(goal)
        if (preApp != null) {
            val (opened, openMsg) = intentControl.openApp(preApp)
            if (opened) {
                onLog(AgentLog("$openMsg (instant pre-launch)", AgentLog.LogType.ACTION))
                delay(1100)
                return agentLoop.run(goal, onLog, onConfirmRequired)
            }
        }

        // Layer 1d: LLM Fast-Path JSON Router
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
            if (routed == null && !goal.contains("open ", ignoreCase = true) && !goal.contains("tap ", ignoreCase = true)) {
                val plain = routeRes.text.trim().take(400)
                onLog(AgentLog(plain, AgentLog.LogType.SUCCESS))
                return plain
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
