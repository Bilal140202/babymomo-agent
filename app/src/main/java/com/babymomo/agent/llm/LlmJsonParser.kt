package com.babymomo.agent.llm

object LlmJsonParser {

    private val thinkRegex = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
    private val fenceRegex = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)

    /**
     * Strips reasoning tags (<think>), markdown code fences, and extracts the first
     * balanced JSON object from an LLM response, repairing missing closing braces if truncated.
     */
    fun extractJson(raw: String): String? {
        if (raw.isBlank()) return null

        var cleaned = thinkRegex.replace(raw, "").trim()

        // If inside markdown fence, unwrap first
        val fenceMatch = fenceRegex.find(cleaned)
        if (fenceMatch != null) {
            cleaned = fenceMatch.groupValues[1].trim()
        }

        val startIdx = cleaned.indexOf('{')
        if (startIdx == -1) return null

        var depth = 0
        var inString = false
        var escaped = false

        for (i in startIdx until cleaned.length) {
            val c = cleaned[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inString) {
                escaped = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) {
                        return cleaned.substring(startIdx, i + 1)
                    }
                }
            }
        }

        // Auto-repair truncated JSON object if braces were left open
        if (depth > 0) {
            val sb = StringBuilder(cleaned.substring(startIdx))
            if (inString) sb.append('"')
            repeat(depth) { sb.append('}') }
            return sb.toString()
        }

        return null
    }
}
