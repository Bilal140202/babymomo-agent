package com.babymomo.agent.agent

import android.content.Context
import android.view.KeyEvent
import com.babymomo.agent.service.AgentAccessibilityService
import com.babymomo.agent.service.IntentControlService
import com.babymomo.agent.service.NotificationAgentService
import com.babymomo.agent.service.ShizukuBridge
import com.babymomo.agent.service.TermuxBridge
import kotlinx.coroutines.delay

data class ExecutionOutcome(
    val ok: Boolean,
    val message: String,
    val isDone: Boolean = false
)

class ActionExecutor(
    private val context: Context,
    private val intentControl: IntentControlService = IntentControlService(context)
) {

    suspend fun execute(
        step: AgentStepAction,
        snapshot: ScreenSnapshot? = null
    ): ExecutionOutcome {
        val a11y = AgentAccessibilityService.instance
        val p = step.params

        return when (step.action.lowercase()) {
            "done" -> ExecutionOutcome(true, step.reasoning.ifBlank { "Task completed" }, isDone = true)
            "general_query" -> ExecutionOutcome(true, step.reasoning.ifBlank { p["answer"] ?: "Done" }, isDone = true)

            "open_app" -> {
                val app = p["app_name"] ?: p["package"] ?: return ExecutionOutcome(false, "Missing app_name")
                val (ok, msg) = intentControl.openApp(app)
                ExecutionOutcome(ok, msg)
            }
            "open_url" -> {
                val url = p["url"] ?: return ExecutionOutcome(false, "Missing url")
                val (ok, msg) = intentControl.openUrl(url)
                ExecutionOutcome(ok, msg)
            }
            "search_web" -> {
                val q = p["query"] ?: return ExecutionOutcome(false, "Missing query")
                val (ok, msg) = intentControl.searchWeb(q)
                ExecutionOutcome(ok, msg)
            }
            "make_call" -> {
                val target = p["phone_number"] ?: p["contact_name"] ?: return ExecutionOutcome(false, "Missing contact")
                val (ok, msg) = intentControl.makeCall(target)
                ExecutionOutcome(ok, msg)
            }
            "send_sms" -> {
                val target = p["phone_number"] ?: p["contact_name"] ?: return ExecutionOutcome(false, "Missing contact")
                val body = p["message"] ?: return ExecutionOutcome(false, "Missing message")
                val (ok, msg) = intentControl.sendSms(target, body)
                ExecutionOutcome(ok, msg)
            }
            "set_alarm" -> {
                val h = p["hour"]?.toIntOrNull() ?: 7
                val m = p["minute"]?.toIntOrNull() ?: 0
                val label = p["label"] ?: "Babymomo Alarm"
                val (ok, msg) = intentControl.setAlarm(h, m, label)
                ExecutionOutcome(ok, msg)
            }
            "set_timer" -> {
                val mins = p["minutes"]?.toIntOrNull() ?: p["timer_minutes"]?.toIntOrNull() ?: 5
                val (ok, msg) = intentControl.setTimer(mins, p["label"] ?: "Babymomo Timer")
                ExecutionOutcome(ok, msg)
            }
            "set_volume" -> {
                val lvl = p["level"]?.toIntOrNull() ?: 50
                val (ok, msg) = intentControl.setVolume(lvl)
                ExecutionOutcome(ok, msg)
            }
            "set_brightness" -> {
                val lvl = p["level"]?.toIntOrNull() ?: 60
                val (ok, msg) = intentControl.setBrightness(lvl)
                ExecutionOutcome(ok, msg)
            }
            "media_control" -> {
                val cmd = p["command"] ?: "play_pause"
                val (ok, msg) = intentControl.mediaControl(cmd)
                ExecutionOutcome(ok, msg)
            }
            "clipboard_set" -> {
                val txt = p["text"] ?: return ExecutionOutcome(false, "Missing text")
                val (ok, msg) = intentControl.setClipboard(txt)
                ExecutionOutcome(ok, msg)
            }
            "clipboard_get" -> {
                val txt = intentControl.getClipboard()
                ExecutionOutcome(true, "Clipboard: ${txt.ifBlank { "(empty)" }}", isDone = true)
            }
            "read_notifications" -> {
                val notifs = NotificationAgentService.getRecentNotifications(10)
                val summary = if (notifs.isEmpty()) {
                    "No recent notifications captured."
                } else {
                    notifs.joinToString("\n") { "• [${it.packageName.substringAfterLast('.')}] ${it.title}: ${it.text}" }
                }
                ExecutionOutcome(true, summary, isDone = true)
            }

            // Shizuku CLI fast-paths
            "toggle_wifi" -> {
                val en = p["enable"]?.toBooleanStrictOrNull() ?: true
                val res = ShizukuBridge.toggleWifi(en)
                ExecutionOutcome(res.ok, if (res.ok) "Wi-Fi ${if (en) "enabled" else "disabled"}" else res.output)
            }
            "toggle_bluetooth" -> {
                val en = p["enable"]?.toBooleanStrictOrNull() ?: true
                val res = ShizukuBridge.toggleBluetooth(en)
                ExecutionOutcome(res.ok, if (res.ok) "Bluetooth ${if (en) "enabled" else "disabled"}" else res.output)
            }
            "force_stop" -> {
                val pkg = p["package"] ?: return ExecutionOutcome(false, "Missing package")
                val res = ShizukuBridge.forceStop(pkg)
                ExecutionOutcome(res.ok, if (res.ok) "Force-stopped $pkg" else res.output)
            }
            "shizuku_shell" -> {
                val cmd = p["command"] ?: return ExecutionOutcome(false, "Missing command")
                val res = ShizukuBridge.runCommand(cmd)
                ExecutionOutcome(res.ok, res.output.ifBlank { if (res.ok) "OK" else "Failed" })
            }

            // Termux CLI backend
            "termux_run" -> {
                val cmd = p["command"] ?: return ExecutionOutcome(false, "Missing command")
                val res = TermuxBridge.runShell(context, cmd)
                val msg = if (res.ok) res.stdout.ifBlank { "Termux OK (exit 0)" }
                else "Termux error (${res.exitCode}): ${res.stderr.ifBlank { res.stdout }}"
                ExecutionOutcome(res.ok, msg)
            }

            // Accessibility UI actions
            "click_index" -> {
                if (a11y == null) return ExecutionOutcome(false, "AccessibilityService not enabled")
                val idx = p["index"]?.toIntOrNull() ?: return ExecutionOutcome(false, "Missing index")
                val el = snapshot?.elements?.getOrNull(idx) ?: return ExecutionOutcome(false, "Element [$idx] not found")
                val ok = a11y.tap(el.centerX().toFloat(), el.centerY().toFloat())
                ExecutionOutcome(ok, "Tapped [$idx] ${el.text.ifBlank { el.contentDesc }}")
            }
            "click_text" -> {
                if (a11y == null) return ExecutionOutcome(false, "AccessibilityService not enabled")
                val target = p["text"] ?: return ExecutionOutcome(false, "Missing text")
                val el = snapshot?.elements?.firstOrNull {
                    it.text.equals(target, ignoreCase = true) ||
                        it.contentDesc.equals(target, ignoreCase = true)
                } ?: snapshot?.elements?.firstOrNull {
                    it.text.contains(target, ignoreCase = true) ||
                        it.contentDesc.contains(target, ignoreCase = true)
                }
                if (el == null) return ExecutionOutcome(false, "Text '$target' not found on screen")
                val ok = a11y.tap(el.centerX().toFloat(), el.centerY().toFloat())
                ExecutionOutcome(ok, "Tapped '$target'")
            }
            "click_at" -> {
                if (a11y == null) return ExecutionOutcome(false, "AccessibilityService not enabled")
                val (w, h) = a11y.getScreenMetrics()
                val rawX = p["x"]?.toFloatOrNull() ?: 50f
                val rawY = p["y"]?.toFloatOrNull() ?: 50f
                val isPixels = rawX > 100f || rawY > 100f
                val px = if (isPixels) rawX.coerceIn(0f, w.toFloat()) else (rawX.coerceIn(0f, 100f) / 100f) * w
                val py = if (isPixels) rawY.coerceIn(0f, h.toFloat()) else (rawY.coerceIn(0f, 100f) / 100f) * h
                val ok = a11y.tap(px, py)
                ExecutionOutcome(ok, "Tapped (${px.toInt()}, ${py.toInt()})")
            }
            "long_press" -> {
                if (a11y == null) return ExecutionOutcome(false, "AccessibilityService not enabled")
                val (w, h) = a11y.getScreenMetrics()
                val rawX = p["x"]?.toFloatOrNull() ?: 50f
                val rawY = p["y"]?.toFloatOrNull() ?: 50f
                val isPixels = rawX > 100f || rawY > 100f
                val px = if (isPixels) rawX.coerceIn(0f, w.toFloat()) else (rawX.coerceIn(0f, 100f) / 100f) * w
                val py = if (isPixels) rawY.coerceIn(0f, h.toFloat()) else (rawY.coerceIn(0f, 100f) / 100f) * h
                val ok = a11y.longPress(px, py)
                ExecutionOutcome(ok, "Long-pressed (${px.toInt()}, ${py.toInt()})")
            }
            "type_text" -> {
                if (a11y == null) return ExecutionOutcome(false, "AccessibilityService not enabled")
                val text = p["text"] ?: return ExecutionOutcome(false, "Missing text")
                val editable = ScreenCapture.findEditableNode(a11y.rootInActiveWindow)
                if (editable != null && a11y.setNodeText(editable, text)) {
                    ExecutionOutcome(true, "Typed \"$text\"")
                } else if (ShizukuBridge.isAvailable()) {
                    val res = ShizukuBridge.inputText(text)
                    ExecutionOutcome(res.ok, if (res.ok) "Typed via Shizuku" else res.output)
                } else {
                    ExecutionOutcome(false, "No focused editable field found")
                }
            }
            "press_enter" -> {
                if (ShizukuBridge.isAvailable()) {
                    val res = ShizukuBridge.inputKey(KeyEvent.KEYCODE_ENTER)
                    ExecutionOutcome(res.ok, "Pressed Enter")
                } else {
                    ExecutionOutcome(false, "Enter requires Shizuku or tapping keyboard Go/Search")
                }
            }
            "scroll" -> {
                if (a11y == null) return ExecutionOutcome(false, "AccessibilityService not enabled")
                val (w, h) = a11y.getScreenMetrics()
                val dir = p["direction"]?.lowercase() ?: "down"
                val ok = when (dir) {
                    "up" -> a11y.swipe(w * 0.5f, h * 0.30f, w * 0.5f, h * 0.75f)
                    "left" -> a11y.swipe(w * 0.80f, h * 0.5f, w * 0.20f, h * 0.5f)
                    "right" -> a11y.swipe(w * 0.20f, h * 0.5f, w * 0.80f, h * 0.5f)
                    else -> a11y.swipe(w * 0.5f, h * 0.75f, w * 0.5f, h * 0.30f)
                }
                ExecutionOutcome(ok, "Scrolled $dir")
            }
            "swipe" -> {
                if (a11y == null) return ExecutionOutcome(false, "AccessibilityService not enabled")
                val (w, h) = a11y.getScreenMetrics()
                val sx = (p["start_x"]?.toFloatOrNull() ?: 50f) / 100f * w
                val sy = (p["start_y"]?.toFloatOrNull() ?: 70f) / 100f * h
                val ex = (p["end_x"]?.toFloatOrNull() ?: 50f) / 100f * w
                val ey = (p["end_y"]?.toFloatOrNull() ?: 30f) / 100f * h
                val ok = a11y.swipe(sx, sy, ex, ey)
                ExecutionOutcome(ok, "Swiped")
            }
            "press_back" -> ExecutionOutcome(a11y?.pressBack() == true, "Pressed Back")
            "press_home" -> ExecutionOutcome(a11y?.pressHome() == true, "Pressed Home")
            "press_recents" -> ExecutionOutcome(a11y?.pressRecents() == true, "Opened Recents")
            "wait" -> {
                delay(1200)
                ExecutionOutcome(true, "Waited 1.2s")
            }
            else -> ExecutionOutcome(false, "Unknown action: ${step.action}")
        }
    }
}
