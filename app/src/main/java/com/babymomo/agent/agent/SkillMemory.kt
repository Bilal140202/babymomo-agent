package com.babymomo.agent.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class LearnedSkill(
    val goalNormalized: String,
    val steps: List<AgentStepAction>,
    val successCount: Int = 1,
    val lastUsedMs: Long = System.currentTimeMillis()
)

class SkillMemory(
    private val loadJson: () -> String,
    private val saveJson: (String) -> Unit
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun listSkills(): List<LearnedSkill> {
        return try {
            val raw = loadJson()
            if (raw.isBlank()) emptyList() else json.decodeFromString(raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun findMatch(goal: String): LearnedSkill? {
        val norm = normalize(goal)
        if (norm.isBlank()) return null
        val skills = listSkills()
        return skills.firstOrNull { it.goalNormalized == norm }
    }

    fun recordSuccess(goal: String, steps: List<AgentStepAction>) {
        if (steps.isEmpty()) return
        val norm = normalize(goal)
        if (norm.isBlank()) return

        val current = listSkills().toMutableList()
        val existingIdx = current.indexOfFirst { it.goalNormalized == norm }
        if (existingIdx >= 0) {
            val old = current[existingIdx]
            current[existingIdx] = old.copy(
                steps = steps,
                successCount = old.successCount + 1,
                lastUsedMs = System.currentTimeMillis()
            )
        } else {
            current.add(LearnedSkill(norm, steps))
        }

        val trimmed = current.sortedByDescending { it.lastUsedMs }.take(40)
        saveJson(json.encodeToString(trimmed))
    }

    fun clear() {
        saveJson("[]")
    }

    private fun normalize(goal: String): String =
        goal.trim().lowercase().replace(Regex("\\s+"), " ")
}
