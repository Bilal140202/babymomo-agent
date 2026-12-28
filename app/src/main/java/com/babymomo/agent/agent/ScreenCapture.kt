package com.babymomo.agent.agent

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.babymomo.agent.service.AgentAccessibilityService

data class UiElement(
    val index: Int,
    val text: String,
    val contentDesc: String,
    val className: String,
    val resourceId: String,
    val bounds: Rect,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checked: Boolean?
) {
    fun centerX(): Int = bounds.centerX()
    fun centerY(): Int = bounds.centerY()

    fun summaryLine(): String {
        val label = when {
            text.isNotBlank() -> "\"$text\""
            contentDesc.isNotBlank() -> "d:\"$contentDesc\""
            resourceId.isNotBlank() -> "id:${resourceId.substringAfterLast('/')}"
            else -> className.substringAfterLast('.')
        }
        val flags = buildList {
            if (clickable) add("tap")
            if (editable) add("in")
            if (scrollable) add("scr")
            if (checked != null) add(if (checked) "on" else "off")
        }.joinToString(",")
        return if (flags.isNotEmpty()) {
            "[$index]$label(${centerX()},${centerY()})[$flags]"
        } else {
            "[$index]$label(${centerX()},${centerY()})"
        }
    }
}

data class ScreenSnapshot(
    val packageName: String,
    val width: Int,
    val height: Int,
    val elements: List<UiElement>
) {
    fun isSparse(): Boolean = elements.size < 3

    fun signature(): String = "$packageName:${elements.size}:${elements.take(6).joinToString("|") { it.text.ifBlank { it.contentDesc } }}"

    fun toPromptText(maxElements: Int = 50): String {
        val sb = StringBuilder()
        sb.appendLine("App:$packageName ${width}x${height} (${elements.size} els)")
        elements.take(maxElements).forEach { sb.appendLine(it.summaryLine()) }
        return sb.toString()
    }
}

object ScreenCapture {

    fun capture(service: AgentAccessibilityService): ScreenSnapshot {
        val (w, h) = service.getScreenMetrics()
        // Pick active window, skipping Babymomo's own floating overlay if it took focus
        var root = service.rootInActiveWindow
        if (root?.packageName?.toString() == "com.babymomo.agent") {
            val alt = service.windows
                ?.sortedByDescending { it.layer }
                ?.firstOrNull {
                    val r = it.root
                    r != null && r.packageName?.toString() != "com.babymomo.agent" && r.packageName?.toString() != "com.android.systemui"
                }
                ?.root
            if (alt != null) root = alt
        }

        if (root == null) return ScreenSnapshot("unknown", w, h, emptyList())

        val pkg = root.packageName?.toString() ?: "unknown"
        val elements = mutableListOf<UiElement>()
        walk(root, elements, w, h)
        return ScreenSnapshot(pkg, w, h, elements)
    }

    private fun walk(
        node: AccessibilityNodeInfo,
        out: MutableList<UiElement>,
        screenW: Int,
        screenH: Int
    ) {
        if (!node.isVisibleToUser || out.size >= 70) return

        val rect = Rect()
        node.getBoundsInScreen(rect)
        val inBounds = rect.width() > 0 && rect.height() > 0 &&
            rect.right > 0 && rect.bottom > 0 && rect.left < screenW && rect.top < screenH

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val resId = node.viewIdResourceName.orEmpty()
        val cls = node.className?.toString().orEmpty()
        val interactive = node.isClickable || node.isEditable || node.isScrollable || node.isCheckable

        if (inBounds && (interactive || text.isNotBlank() || desc.isNotBlank())) {
            out.add(
                UiElement(
                    index = out.size,
                    text = text.take(60),
                    contentDesc = desc.take(60),
                    className = cls,
                    resourceId = resId,
                    bounds = rect,
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    checked = if (node.isCheckable) node.isChecked else null
                )
            )
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            walk(child, out, screenW, screenH)
        }
    }

    fun findEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.isEditable && root.isFocused) return root
        for (i in 0 until root.childCount) {
            val found = findEditableNode(root.getChild(i))
            if (found != null) return found
        }
        if (root.isEditable) return root
        return null
    }
}
