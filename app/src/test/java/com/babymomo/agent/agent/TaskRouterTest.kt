package com.babymomo.agent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TaskRouterTest {

    @Test
    fun `parses fast-path JSON action with top-level or nested params`() {
        val raw = """{"action":"termux_run","params":{"command":"termux-battery-status"},"response":"Checking battery"}"""
        val parsed = AgentActionParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("termux_run", parsed!!.action)
        assertEquals("termux-battery-status", parsed.params["command"])
    }

    @Test
    fun `handles missing params gracefully`() {
        val raw = """{"action":"read_notifications"}"""
        val parsed = AgentActionParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("read_notifications", parsed!!.action)
        assertEquals(0, parsed.params.size)
    }

    @Test
    fun `returns null on non-action json`() {
        assertNull(AgentActionParser.parse("""{"hello":"world"}"""))
    }

    @Test
    fun `parses batched actions array in one LLM response`() {
        val raw = """{"actions":[{"action":"click_index","params":{"index":2}},{"action":"type_text","params":{"text":"moto e32"}},{"action":"press_enter"}],"reasoning":"Search","is_complete":false}"""
        val batch = AgentActionParser.parseBatch(raw)
        assertEquals(3, batch.size)
        assertEquals("click_index", batch[0].action)
        assertEquals("type_text", batch[1].action)
        assertEquals("moto e32", batch[1].params["text"])
        assertEquals("press_enter", batch[2].action)
    }
}
