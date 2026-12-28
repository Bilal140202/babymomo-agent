package com.babymomo.agent.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LlmJsonParserTest {

    @Test
    fun `strips think tags and markdown fences`() {
        val raw = """
            <think>Let me analyze the screen carefully...</think>
            Here is the action:
            ```json
            {"action": "open_app", "params": {"app_name": "YouTube"}}
            ```
        """.trimIndent()

        assertEquals(
            """{"action": "open_app", "params": {"app_name": "YouTube"}}""",
            LlmJsonParser.extractJson(raw)
        )
    }

    @Test
    fun `ignores braces inside quoted strings`() {
        val raw = """Result: {"action": "type_text", "params": {"text": "hello {world}"}} trailing"""
        assertEquals(
            """{"action": "type_text", "params": {"text": "hello {world}"}}""",
            LlmJsonParser.extractJson(raw)
        )
    }

    @Test
    fun `repairs truncated json object`() {
        val raw = """{"action": "press_back", "params": {"reason": "stuck"""
        assertEquals(
            """{"action": "press_back", "params": {"reason": "stuck"}}""",
            LlmJsonParser.extractJson(raw)
        )
    }

    @Test
    fun `returns null when no json object exists`() {
        assertNull(LlmJsonParser.extractJson("Sorry, I cannot do that."))
    }
}
