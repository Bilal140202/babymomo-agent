package com.babymomo.agent.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
        return parseBatch(rawJson).firstOrNull()
    }

    /**
     * Parses either a single action JSON object OR a batched {"actions": [...]} object
     * so the LLM can chain obvious steps (e.g. tap Search -> type -> enter) in 1 call.
     */
    fun parseBatch(rawJson: String): List<AgentStepAction> {
        return try {
            val obj = json.parseToJsonElement(rawJson) as? JsonObject ?: return emptyList()
            val topReasoning = obj["reasoning"]?.jsonPrimitive?.contentOrNull
                ?: obj["response"]?.jsonPrimitive?.contentOrNull
                ?: ""
            val topComplete = obj["is_complete"]?.jsonPrimitive?.booleanOrNull ?: false

            val batchArr = obj["actions"] as? JsonArray
            if (batchArr != null && batchArr.isNotEmpty()) {
                return batchArr.mapIndexedNotNull { idx, elem ->
                    val item = elem as? JsonObject ?: return@mapIndexedNotNull null
                    parseSingleObject(
                        item,
                        fallbackReasoning = topReasoning,
                        fallbackComplete = topComplete && idx == batchArr.lastIndex
                    )
                }
            }

            listOfNotNull(parseSingleObject(obj))
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseSingleObject(
        obj: JsonObject,
        fallbackReasoning: String = "",
        fallbackComplete: Boolean = false
    ): AgentStepAction? {
        val action = obj["action"]?.jsonPrimitive?.contentOrNull?.trim() ?: return null
        val reasoning = obj["reasoning"]?.jsonPrimitive?.contentOrNull
            ?: obj["response"]?.jsonPrimitive?.contentOrNull
            ?: fallbackReasoning
        val isComplete = obj["is_complete"]?.jsonPrimitive?.booleanOrNull
            ?: (fallbackComplete || action == "done")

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

        for ((k, v) in obj) {
            if (k !in setOf("action", "params", "reasoning", "response", "is_complete", "actions") &&
                v !is JsonObject && v !is JsonArray
            ) {
                paramsMap[k] = v.jsonPrimitive.contentOrNull ?: v.toString()
            }
        }

        return AgentStepAction(
            action = action,
            params = paramsMap,
            reasoning = reasoning,
            isComplete = isComplete
        )
    }
}
