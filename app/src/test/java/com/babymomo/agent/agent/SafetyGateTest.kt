package com.babymomo.agent.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyGateTest {

    @Test
    fun `blocks destructive or external actions when autopilot is off`() {
        val sms = AgentStepAction("send_sms", mapOf("contact_name" to "Mom", "message" to "Hi"))
        assertTrue(SafetyGate.evaluate(sms, autopilot = false).requiresConfirmation)

        val pay = AgentStepAction("click_text", mapOf("text" to "Pay Now ₹500"), reasoning = "Proceed to checkout")
        assertTrue(SafetyGate.evaluate(pay, autopilot = false).requiresConfirmation)

        val shell = AgentStepAction("termux_run", mapOf("command" to "ls -la"))
        assertTrue(SafetyGate.evaluate(shell, autopilot = false).requiresConfirmation)
    }

    @Test
    fun `allows safe navigation and allows all actions in autopilot mode`() {
        val open = AgentStepAction("open_app", mapOf("app_name" to "YouTube"))
        assertFalse(SafetyGate.evaluate(open, autopilot = false).requiresConfirmation)

        val sms = AgentStepAction("send_sms", mapOf("contact_name" to "Mom", "message" to "Hi"))
        assertFalse(SafetyGate.evaluate(sms, autopilot = true).requiresConfirmation)
    }
}
