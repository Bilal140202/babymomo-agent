package com.babymomo.agent.agent

import android.content.Context
import android.graphics.Rect
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.babymomo.agent.BabymomoEngine
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.service.AgentAccessibilityService
import com.babymomo.agent.service.OverlayService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object MacroRecorder {

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _steps = MutableStateFlow<List<AgentStepAction>>(emptyList())
    val steps: StateFlow<List<AgentStepAction>> = _steps.asStateFlow()

    private var lastPackage: String = ""
    private var lastEventMs: Long = 0L
    private var lastTypedText: String = ""

    fun startRecording(context: Context): Boolean {
        val a11y = AgentAccessibilityService.instance ?: return false
        _steps.value = emptyList()
        lastPackage = ""
        lastEventMs = 0L
        lastTypedText = ""
        _isRecording.value = true

        if (Settings.canDrawOverlays(context) && !OverlayService.isRunning) {
            OverlayService.start(context)
        }
        BabymomoEngine.emitLog(
            AgentLog("Recording started — perform your actions on the phone, then tap Stop on Momo.", AgentLog.LogType.INFO)
        )
        a11y.pressHome()
        return true
    }

    fun onAccessibilityEvent(event: AccessibilityEvent?, screenW: Int, screenH: Int) {
        if (!_isRecording.value || event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == "com.babymomo.agent" || pkg == "com.android.systemui") return

        val now = System.currentTimeMillis()
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg != lastPackage && !pkg.contains("launcher", ignoreCase = true)) {
                    lastPackage = pkg
                    appendStep(
                        AgentStepAction(
                            action = "open_app",
                            params = mapOf("package" to pkg),
                            reasoning = "Open $pkg"
                        )
                    )
                }
            }

            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> {
                if (now - lastEventMs < 250L) return
                lastEventMs = now

                val source = event.source
                val text = source?.text?.toString()?.trim().orEmpty()
                    .ifBlank { event.text?.firstOrNull()?.toString()?.trim().orEmpty() }
                val desc = source?.contentDescription?.toString()?.trim().orEmpty()
                    .ifBlank { event.contentDescription?.toString()?.trim().orEmpty() }

                val label = text.ifBlank { desc }
                if (label.isNotBlank() && event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                    appendStep(
                        AgentStepAction(
                            action = "click_text",
                            params = mapOf("text" to label.take(60)),
                            reasoning = "Tap \"$label\""
                        )
                    )
                } else if (source != null && screenW > 0 && screenH > 0) {
                    val rect = Rect()
                    source.getBoundsInScreen(rect)
                    if (rect.width() > 0 && rect.height() > 0) {
                        val xPct = ((rect.centerX() * 100f) / screenW).toInt().coerceIn(1, 99)
                        val yPct = ((rect.centerY() * 100f) / screenH).toInt().coerceIn(1, 99)
                        val act = if (event.eventType == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED) "long_press" else "click_at"
                        appendStep(
                            AgentStepAction(
                                action = act,
                                params = mapOf("x" to xPct.toString(), "y" to yPct.toString()),
                                reasoning = "$act at ($xPct%, $yPct%)"
                            )
                        )
                    }
                }
            }

            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val typed = event.text?.firstOrNull()?.toString().orEmpty()
                if (typed.isNotBlank() && typed != lastTypedText) {
                    lastTypedText = typed
                    // Coalesce consecutive typing in the same field into one type_text step
                    val current = _steps.value.toMutableList()
                    if (current.lastOrNull()?.action == "type_text") {
                        current[current.lastIndex] = AgentStepAction(
                            action = "type_text",
                            params = mapOf("text" to typed),
                            reasoning = "Type \"$typed\""
                        )
                        _steps.value = current
                    } else {
                        appendStep(
                            AgentStepAction(
                                action = "type_text",
                                params = mapOf("text" to typed),
                                reasoning = "Type \"$typed\""
                            )
                        )
                    }
                }
            }

            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                if (now - lastEventMs < 700L) return
                lastEventMs = now
                if (_steps.value.lastOrNull()?.action != "scroll") {
                    appendStep(
                        AgentStepAction(
                            action = "scroll",
                            params = mapOf("direction" to "down"),
                            reasoning = "Scroll down"
                        )
                    )
                }
            }
        }
    }

    internal fun appendStep(step: AgentStepAction) {
        val current = _steps.value.toMutableList()
        val prev = current.lastOrNull()
        if (prev != null && prev.action == step.action && prev.params == step.params) return
        current.add(step)
        _steps.value = current
    }

    fun stopAndSave(skillMemory: SkillMemory, customName: String? = null): LearnedSkill? {
        _isRecording.value = false
        val captured = _steps.value
        if (captured.isEmpty()) return null

        val name = customName?.trim()?.takeIf { it.isNotBlank() } ?: buildAutoName(captured)
        skillMemory.recordSuccess(name, captured)
        return skillMemory.findMatch(name)
    }

    fun cancelRecording() {
        _isRecording.value = false
        _steps.value = emptyList()
    }

    fun buildAutoName(steps: List<AgentStepAction>): String {
        val summary = steps.take(3).joinToString(" -> ") { s ->
            when (s.action) {
                "open_app" -> s.params["package"]?.substringAfterLast('.') ?: "App"
                "click_text" -> s.params["text"] ?: "Tap"
                "type_text" -> "Type ${s.params["text"]?.take(12)}"
                else -> s.action
            }
        }
        return "Macro: $summary"
    }
}
