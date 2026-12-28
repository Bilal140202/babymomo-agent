package com.babymomo.agent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class MacroRecorderTest {

    @Test
    fun `deduplicates identical consecutive steps and builds readable auto name`() {
        MacroRecorder.cancelRecording()
        MacroRecorder.appendStep(AgentStepAction("open_app", mapOf("package" to "com.whatsapp")))
        MacroRecorder.appendStep(AgentStepAction("open_app", mapOf("package" to "com.whatsapp")))
        MacroRecorder.appendStep(AgentStepAction("click_text", mapOf("text" to "Search")))
        MacroRecorder.appendStep(AgentStepAction("type_text", mapOf("text" to "Mom")))

        val steps = MacroRecorder.steps.value
        assertEquals(3, steps.size)
        val name = MacroRecorder.buildAutoName(steps)
        assertEquals("Macro: whatsapp -> Search -> Type Mom", name)

        var store = "[]"
        val mem = SkillMemory(loadJson = { store }, saveJson = { store = it })
        val saved = MacroRecorder.stopAndSave(mem, "Message Mom")
        assertNotNull(saved)
        assertEquals(3, mem.findMatch("Message Mom")?.steps?.size)
        org.junit.Assert.assertTrue(MacroRecorder.isIgnoredPackage("com.google.android.googlequicksearchbox"))
        org.junit.Assert.assertTrue(MacroRecorder.isIgnoredPackage("com.google.android.apps.nexuslauncher"))
        org.junit.Assert.assertFalse(MacroRecorder.isIgnoredPackage("com.instagram.android"))
    }
}
