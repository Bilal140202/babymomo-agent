package com.babymomo.agent.llm

import java.util.concurrent.ConcurrentHashMap

class HybridLlmRouter(
    private val cloudClient: CloudLlmClient = CloudLlmClient(),
    private val localEngines: List<LocalLlmEngine> = emptyList(),
    private val providerSupplier: () -> List<ProviderConfig>,
    private val localModelPathSupplier: () -> String = { "" },
    private val preferLocalSupplier: () -> Boolean = { false },
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val cooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val cooldownDurationMs = 60_000L

    var lastUsedProvider: String = "None"
        private set

    suspend fun chat(
        messages: List<ChatMessage>,
        requireVision: Boolean = false
    ): LlmResult {
        val errors = mutableListOf<String>()

        if (preferLocalSupplier() && !requireVision) {
            tryLocal(messages)?.let { return it }
        }

        val candidates = providerSupplier()
            .filter { it.isConfigured() }
            .filter { !requireVision || it.supportsVision }

        val now = clockMs()
        val ordered = candidates.sortedBy { p ->
            val cool = cooldownUntilMs[p.id] ?: 0L
            if (cool > now) 1 else 0
        }

        for (provider in ordered) {
            val res = cloudClient.chat(provider, messages)
            if (res.ok && !res.content.isNullOrBlank()) {
                cooldownUntilMs.remove(provider.id)
                lastUsedProvider = provider.name
                return LlmResult.Success(
                    text = res.content,
                    providerId = provider.id,
                    providerName = provider.name,
                    model = provider.model
                )
            }
            if (res.isRateLimit || res.statusCode >= 500) {
                cooldownUntilMs[provider.id] = clockMs() + cooldownDurationMs
            }
            errors.add("${provider.name}: ${res.error ?: "unknown error"}")
        }

        if (!preferLocalSupplier() && !requireVision) {
            tryLocal(messages, errors)?.let { return it }
        }

        if (errors.isEmpty()) {
            errors.add("No AI providers or local models configured")
        }
        return LlmResult.Failure(errors)
    }

    private suspend fun tryLocal(
        messages: List<ChatMessage>,
        errors: MutableList<String> = mutableListOf()
    ): LlmResult.Success? {
        val path = localModelPathSupplier()
        if (path.isBlank()) return null

        val engine = localEngines.firstOrNull { it.supportsFile(path) } ?: return null
        val loadRes = engine.loadModel(path)
        if (loadRes.isFailure) {
            errors.add("${engine.engineName}: ${loadRes.exceptionOrNull()?.message}")
            return null
        }
        val sys = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val usr = messages.filter { it.role != "system" }.joinToString("\n") { "${it.role}: ${it.content}" }
        val genRes = engine.generate(sys, usr)
        return if (genRes.isSuccess) {
            lastUsedProvider = engine.engineName
            LlmResult.Success(
                text = genRes.getOrThrow(),
                providerId = FreeProviderPresets.LOCAL_ID,
                providerName = engine.engineName,
                model = path.substringAfterLast('/')
            )
        } else {
            errors.add("${engine.engineName}: ${genRes.exceptionOrNull()?.message}")
            null
        }
    }
}
