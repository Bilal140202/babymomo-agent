package com.babymomo.agent.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class AgentStepAction(
    val action: String,
    val params: Map<String, String> = emptyMap(),
    val reasoning: String = "",
    val isComplete: Boolean = false
)

object AgentActionParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(rawJson: String): AgentStepAction? {
        return try {
            val obj = json.parseToJsonElement(rawJson) as? JsonObject ?: return null
            val action = obj["action"]?.jsonPrimitive?.contentOrNull?.trim() ?: return null
            val reasoning = obj["reasoning"]?.jsonPrimitive?.contentOrNull
                ?: obj["response"]?.jsonPrimitive?.contentOrNull
                ?: ""
            val isComplete = obj["is_complete"]?.jsonPrimitive?.booleanOrNull ?: (action == "done")

            val paramsMap = mutableMapOf<String, String>()
            val paramsObj = obj["params"] as? JsonObject
            paramsObj?.forEach { (k, v) ->
                val str = v.jsonPrimitive.contentOrNull
                    ?: v.jsonPrimitive.intOrNull?.toString()
                    ?: v.jsonPrimitive.doubleOrNull?.toString()
                    ?: v.jsonPrimitive.booleanOrNull?.toString()
                    ?: v.toString()
                paramsMap[k] = str
            }

            // Also lift top-level keys if LLM omitted "params" wrapper
            for ((k, v) in obj) {
                if (k !in setOf("action", "params", "reasoning", "response", "is_complete") && v !is JsonObject) {
                    paramsMap[k] = v.jsonPrimitive.contentOrNull ?: v.toString()
                }
            }

            AgentStepAction(
                action = action,
                params = paramsMap,
                reasoning = reasoning,
                isComplete = isComplete
            )
        } catch (_: Exception) {
            null
        }
    }
}
