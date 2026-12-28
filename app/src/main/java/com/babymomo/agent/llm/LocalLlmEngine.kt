package com.babymomo.agent.llm

interface LocalLlmEngine {
    val engineName: String
    fun supportsFile(path: String): Boolean
    suspend fun isReady(): Boolean
    suspend fun loadModel(modelPath: String): Result<Unit>
    suspend fun generate(systemPrompt: String, userPrompt: String): Result<String>
    fun unload()
}
