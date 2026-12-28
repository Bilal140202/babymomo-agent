package com.babymomo.agent.agent

import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.llm.ChatMessage
import com.babymomo.agent.llm.HybridLlmRouter
import com.babymomo.agent.llm.LlmJsonParser
import com.babymomo.agent.llm.LlmResult
import com.babymomo.agent.service.AgentAccessibilityService
import com.babymomo.agent.service.VlmService
import kotlinx.coroutines.delay

class AgentLoop(
    private val llmRouter: HybridLlmRouter,
    private val executor: ActionExecutor,
    private val vlmService: VlmService,
    private val skillMemory: SkillMemory,
    private val recoveryEngine: RecoveryEngine = RecoveryEngine()
) {
    @Volatile
    var isCancelled: Boolean = false

    private val systemPrompt = """
        You are Babymomo, an autonomous Android phone automation agent.
        Decide the single next JSON action to achieve the user's goal.
        Available actions:
        - click_index: {"index": 3}
        - click_text: {"text": "Search"}
        - click_at: {"x": 50, "y": 30}  (percentage 0-100)
        - long_press: {"x": 50, "y": 50}
        - type_text: {"text": "hello"}
        - press_enter: {}
        - scroll: {"direction": "down|up|left|right"}
        - swipe: {"start_x": 50, "start_y": 70, "end_x": 50, "end_y": 30}
        - open_app: {"app_name": "YouTube"}
        - press_back: {}
        - press_home: {}
        - wait: {}
        - done: {"reasoning": "summary"}
        Return ONLY valid JSON:
        {"action":"...", "params":{...}, "reasoning":"...", "is_complete":false}
    """.trimIndent()

    suspend fun run(
        goal: String,
        onLog: (AgentLog) -> Unit,
        onConfirmRequired: suspend (String) -> Boolean
    ): String {
        isCancelled = false
        recoveryEngine.reset()

        val a11y = AgentAccessibilityService.instance
            ?: return "AccessibilityService is not enabled. Enable 'Babymomo Phone Control' in Settings."

        val history = mutableListOf<String>()
        val executedSteps = mutableListOf<AgentStepAction>()
        val maxSteps = Prefs.maxSteps

        for (stepIdx in 1..maxSteps) {
            if (isCancelled) return "Stopped by user."

            val snapshot = ScreenCapture.capture(a11y)
            var screenDesc = snapshot.toPromptText()

            if (snapshot.isSparse() && Prefs.vlmEnabled) {
                onLog(AgentLog("Sparse UI tree — capturing screenshot for Vision AI...", AgentLog.LogType.THINKING))
                val bmp = a11y.captureBitmap()
                if (bmp != null) {
                    val vlmDesc = vlmService.analyzeScreenshot(bmp, goal)
                    bmp.recycle()
                    if (!vlmDesc.isNullOrBlank()) {
                        screenDesc += "\n[Vision AI Screen Analysis]\n$vlmDesc"
                    }
                }
            }

            val userMsg = buildString {
                appendLine("Goal: $goal")
                appendLine("Step: $stepIdx / $maxSteps")
                if (history.isNotEmpty()) {
                    appendLine("Recent steps:")
                    history.takeLast(5).forEach { appendLine("- $it") }
                }
                appendLine("\nCurrent Screen:")
                appendLine(screenDesc)
            }

            onLog(AgentLog("Step $stepIdx: Thinking...", AgentLog.LogType.THINKING))
            val llmRes = llmRouter.chat(
                listOf(
                    ChatMessage("system", systemPrompt),
                    ChatMessage("user", userMsg)
                )
            )

            if (llmRes is LlmResult.Failure) {
                val err = "AI failed: ${llmRes.summary()}"
                onLog(AgentLog(err, AgentLog.LogType.ERROR))
                return err
            }

            val raw = (llmRes as LlmResult.Success).text
            val jsonStr = LlmJsonParser.extractJson(raw)
            val action = jsonStr?.let { AgentActionParser.parse(it) }
            if (action == null) {
                onLog(AgentLog("Could not parse AI step, retrying...", AgentLog.LogType.WARNING))
                delay(500)
                continue
            }

            val gate = SafetyGate.evaluate(action, Prefs.autopilotMode)
            if (gate.requiresConfirmation) {
                onLog(AgentLog("Safety gate: ${gate.reason}", AgentLog.LogType.WARNING))
                if (!onConfirmRequired(gate.reason)) {
                    return "Action cancelled by user at safety gate."
                }
            }

            val outcome = executor.execute(action, snapshot)
            onLog(
                AgentLog(
                    "[${llmRes.providerName}] ${action.action} -> ${outcome.message}",
                    if (outcome.ok) AgentLog.LogType.ACTION else AgentLog.LogType.WARNING
                )
            )
            history.add("${action.action}(${action.params}) -> ${outcome.message}")

            if (outcome.isDone || action.isComplete) {
                skillMemory.recordSuccess(goal, executedSteps)
                onLog(AgentLog("Completed: ${outcome.message}", AgentLog.LogType.SUCCESS))
                return outcome.message
            }
            if (outcome.ok) {
                executedSteps.add(action)
            }

            when (recoveryEngine.recordScreen(snapshot, action, outcome.ok)) {
                RecoveryEngine.RecoveryHint.PRESS_BACK -> {
                    onLog(AgentLog("Recovery: pressing Back after repeated failures", AgentLog.LogType.WARNING))
                    a11y.pressBack()
                }
                RecoveryEngine.RecoveryHint.SCROLL_OR_BACK -> {
                    onLog(AgentLog("Recovery: loop detected, scrolling down", AgentLog.LogType.WARNING))
                    executor.execute(AgentStepAction("scroll", mapOf("direction" to "down")), snapshot)
                }
                else -> Unit
            }

            delay(700)
        }

        return "Reached max steps ($maxSteps) without finishing."
    }
}
