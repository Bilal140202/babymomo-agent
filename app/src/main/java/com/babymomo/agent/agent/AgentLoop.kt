package com.babymomo.agent.agent

import android.content.Context
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.llm.ChatMessage
import com.babymomo.agent.llm.HybridLlmRouter
import com.babymomo.agent.llm.LlmJsonParser
import com.babymomo.agent.llm.LlmResult
import com.babymomo.agent.service.AgentAccessibilityService
import com.babymomo.agent.service.AgentForegroundService
import com.babymomo.agent.service.VlmService
import kotlinx.coroutines.delay

class AgentLoop(
    private val context: Context,
    private val llmRouter: HybridLlmRouter,
    private val executor: ActionExecutor,
    private val vlmService: VlmService,
    private val skillMemory: SkillMemory,
    private val recoveryEngine: RecoveryEngine = RecoveryEngine()
) {
    @Volatile
    var isCancelled: Boolean = false

    private val systemPrompt = """
        You are Babymomo, a fast autonomous Android phone agent.
        Decide the next action (or a short batch of obvious sequential actions) to achieve the goal.
        Actions:
        - click_index: {"index": 3}
        - click_text: {"text": "Search"}
        - click_at: {"x": 50, "y": 30} (0-100%)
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
        Return ONLY valid JSON. For 1 step:
        {"action":"...", "params":{...}, "reasoning":"...", "is_complete":false}
        Or for obvious multi-step sequences on the same screen (e.g. tap search box + type text + press enter):
        {"actions":[{"action":"click_index","params":{"index":2}},{"action":"type_text","params":{"text":"hello"}},{"action":"press_enter","params":{}}],"reasoning":"Search hello","is_complete":false}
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
            var screenDesc = snapshot.toPromptText(maxElements = if (Prefs.preferOfflineLocal) 25 else 50)

            if (snapshot.isSparse() && Prefs.vlmEnabled && llmRouter.hasVisionProvider()) {
                val statusMsg = "Step $stepIdx/$maxSteps: Reading screen via Vision AI..."
                onLog(AgentLog(statusMsg, AgentLog.LogType.THINKING))
                AgentForegroundService.updateStatus(context, "Babymomo Thinking", statusMsg, stepIdx, maxSteps)
                val bmp = a11y.captureBitmap()
                if (bmp != null) {
                    val vlmDesc = vlmService.analyzeScreenshot(bmp, goal)
                    bmp.recycle()
                    if (!vlmDesc.isNullOrBlank()) {
                        screenDesc += "\n[Vision AI]\n$vlmDesc"
                    }
                }
            }

            val userMsg = buildString {
                appendLine("Goal: $goal")
                appendLine("Step: $stepIdx/$maxSteps")
                if (history.isNotEmpty()) {
                    appendLine("Recent:")
                    history.takeLast(4).forEach { appendLine("- $it") }
                }
                appendLine("\nScreen:")
                appendLine(screenDesc)
            }

            val thinkMsg = "Step $stepIdx/$maxSteps: Thinking..."
            onLog(AgentLog(thinkMsg, AgentLog.LogType.THINKING))
            AgentForegroundService.updateStatus(context, "Babymomo Thinking", thinkMsg, stepIdx, maxSteps)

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
            val actions = jsonStr?.let { AgentActionParser.parseBatch(it) }.orEmpty()
            if (actions.isEmpty()) {
                onLog(AgentLog("Could not parse AI step, retrying...", AgentLog.LogType.WARNING))
                delay(300)
                continue
            }

            for ((idx, action) in actions.withIndex()) {
                if (isCancelled) return "Stopped by user."

                val gate = SafetyGate.evaluate(action, Prefs.autopilotMode)
                if (gate.requiresConfirmation) {
                    onLog(AgentLog("Safety gate: ${gate.reason}", AgentLog.LogType.WARNING))
                    AgentForegroundService.updateStatus(context, "Babymomo Waiting", gate.reason, stepIdx, maxSteps)
                    if (!onConfirmRequired(gate.reason)) {
                        return "Action cancelled by user at safety gate."
                    }
                }

                val liveSnap = if (idx == 0) snapshot else ScreenCapture.capture(a11y)
                AgentForegroundService.updateStatus(
                    context,
                    "Babymomo Acting",
                    "Step $stepIdx/$maxSteps: ${action.action} ${action.params.values.firstOrNull().orEmpty()}",
                    stepIdx,
                    maxSteps
                )

                val outcome = executor.execute(action, liveSnap)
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
                } else {
                    when (recoveryEngine.recordScreen(liveSnap, action, false)) {
                        RecoveryEngine.RecoveryHint.PRESS_BACK -> {
                            onLog(AgentLog("Recovery: pressing Back after repeated failures", AgentLog.LogType.WARNING))
                            a11y.pressBack()
                        }
                        RecoveryEngine.RecoveryHint.SCROLL_OR_BACK -> {
                            onLog(AgentLog("Recovery: loop detected, scrolling down", AgentLog.LogType.WARNING))
                            executor.execute(AgentStepAction("scroll", mapOf("direction" to "down")), liveSnap)
                        }
                        else -> Unit
                    }
                    break
                }

                if (idx < actions.lastIndex) {
                    delay(250)
                }
            }

            waitForScreenSettle(a11y, snapshot.signature())
        }

        return "Reached max steps ($maxSteps) without finishing."
    }

    /**
     * Polls Accessibility UI tree briefly instead of a fixed 700ms+ sleep,
     * proceeding as soon as the UI changes and stabilizes.
     */
    private suspend fun waitForScreenSettle(a11y: AgentAccessibilityService, previousSig: String) {
        delay(180)
        var lastSig = ScreenCapture.capture(a11y).signature()
        for (i in 0 until 4) {
            delay(140)
            val cur = ScreenCapture.capture(a11y).signature()
            if (cur != previousSig && cur == lastSig) {
                return
            }
            lastSig = cur
        }
    }
}
