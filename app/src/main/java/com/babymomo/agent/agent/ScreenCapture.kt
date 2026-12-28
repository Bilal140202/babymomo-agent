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
            contentDesc.isNotBlank() -> "desc:\"$contentDesc\""
            resourceId.isNotBlank() -> "id:${resourceId.substringAfterLast('/')}"
            else -> className.substringAfterLast('.')
        }
        val flags = buildList {
            if (clickable) add("tap")
            if (editable) add("input")
            if (scrollable) add("scroll")
            if (checked != null) add(if (checked) "checked" else "unchecked")
        }.joinToString(",")
        return "[$index] $label (${centerX()},${centerY()}) [$flags]"
    }
}

data class ScreenSnapshot(
    val packageName: String,
    val width: Int,
    val height: Int,
    val elements: List<UiElement>
) {
    fun isSparse(): Boolean = elements.size < 3

    fun toPromptText(maxElements: Int = 80): String {
        val sb = StringBuilder()
        sb.appendLine("App: $packageName | Screen: ${width}x${height} | Elements: ${elements.size}")
        elements.take(maxElements).forEach { sb.appendLine(it.summaryLine()) }
        return sb.toString()
    }
}

object ScreenCapture {

    fun capture(service: AgentAccessibilityService): ScreenSnapshot {
        val (w, h) = service.getScreenMetrics()
        val root = service.rootInActiveWindow
            ?: return ScreenSnapshot("unknown", w, h, emptyList())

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
        if (!node.isVisibleToUser) return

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
                    text = text.take(80),
                    contentDesc = desc.take(80),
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
