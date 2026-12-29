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
    private var inTargetApp: Boolean = false

    private val ignoredPackages = setOf(
        "com.babymomo.agent",
        "com.android.systemui",
        "com.google.android.googlequicksearchbox",
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher",
        "com.android.launcher3",
        "com.sec.android.app.launcher",
        "com.miui.home",
        "com.oneplus.launcher",
        "com.oppo.launcher",
        "com.android.permissioncontroller",
        "com.google.android.inputmethod.latin"
    )

    internal fun isIgnoredPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return pkg.isBlank() ||
            lower in ignoredPackages ||
            lower.contains("launcher") ||
            lower.contains("inputmethod") ||
            lower.contains("keyboard")
    }

    fun startRecording(context: Context): Boolean {
        val a11y = AgentAccessibilityService.instance ?: return false
        _steps.value = emptyList()
        lastPackage = ""
        lastEventMs = 0L
        lastTypedText = ""
        inTargetApp = false
        _isRecording.value = true

        if (Settings.canDrawOverlays(context) && !OverlayService.isRunning) {
            OverlayService.start(context)
        }
        BabymomoEngine.emitLog(
            AgentLog("Recording started — open an app and perform your actions, then tap Stop on Momo.", AgentLog.LogType.INFO)
        )
        a11y.pressHome()
        return true
    }

    fun onAccessibilityEvent(event: AccessibilityEvent?, screenW: Int, screenH: Int) {
        if (!_isRecording.value || event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (isIgnoredPackage(pkg)) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg.contains("launcher", ignoreCase = true)) {
                inTargetApp = false
            }
            return
        }

        val now = System.currentTimeMillis()
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                inTargetApp = true
                if (pkg != lastPackage) {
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
                if (!inTargetApp) return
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
                if (!inTargetApp) return
                if (event.isPassword || (event.addedCount == 0 && event.removedCount == 0)) return
                val typed = event.text?.firstOrNull()?.toString().orEmpty()
                if (typed.isNotBlank() && typed != lastTypedText) {
                    lastTypedText = typed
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
                if (!inTargetApp) return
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

    /**
     * Smartly organizes recorded steps by stripping extra/redundant noise:
     * - Drops steps before the first real target app open
     * - Collapses consecutive identical steps and consecutive scrolls
     * - Drops an accidental tap immediately followed by press_back
     */
    fun optimizeSteps(raw: List<AgentStepAction>): List<AgentStepAction> {
        if (raw.isEmpty()) return emptyList()

        val firstAppIdx = raw.indexOfFirst { it.action == "open_app" }
        val trimmed = if (firstAppIdx > 0) raw.subList(firstAppIdx, raw.size) else raw

        val out = mutableListOf<AgentStepAction>()
        for (step in trimmed) {
            val prev = out.lastOrNull()
            if (prev != null && prev.action == step.action && prev.params == step.params) {
                continue
            }
            if (step.action == "scroll" && prev?.action == "scroll") {
                continue
            }
            if (step.action == "press_back" && prev != null && prev.action in setOf("click_text", "click_at")) {
                out.removeAt(out.lastIndex)
                continue
            }
            if (step.action == "type_text" && prev?.action == "type_text") {
                out[out.lastIndex] = step
                continue
            }
            out.add(step)
        }
        return out
    }

    fun stopAndSave(skillMemory: SkillMemory, customName: String? = null): LearnedSkill? {
        _isRecording.value = false
        inTargetApp = false
        val raw = _steps.value
        val optimized = optimizeSteps(raw)
        if (optimized.isEmpty()) return null

        val name = customName?.trim()?.takeIf { it.isNotBlank() } ?: buildAutoName(optimized)
        skillMemory.recordSuccess(name, optimized)
        return skillMemory.findMatch(name)
    }

    fun cancelRecording() {
        _isRecording.value = false
        inTargetApp = false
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
