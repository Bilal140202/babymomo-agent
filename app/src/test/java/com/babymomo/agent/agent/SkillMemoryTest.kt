package com.babymomo.agent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SkillMemoryTest {

    @Test
    fun `records and matches normalized goals`() {
        var store = "[]"
        val mem = SkillMemory(loadJson = { store }, saveJson = { store = it })

        assertNull(mem.findMatch("Open Settings and turn on Dark Mode"))

        mem.recordSuccess(
            "Open Settings and turn on Dark Mode",
            listOf(
                AgentStepAction("open_app", mapOf("app_name" to "Settings")),
                AgentStepAction("click_text", mapOf("text" to "Display"))
            )
        )

        val found = mem.findMatch("  open   settings and turn on dark mode ")
        assertNotNull(found)
        assertEquals(2, found!!.steps.size)
        assertEquals("open_app", found.steps[0].action)
    }
}
