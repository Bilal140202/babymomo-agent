package com.babymomo.agent.llm

import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

class HybridLlmRouter(
    private val cloudClient: CloudLlmClient = CloudLlmClient(),
    private val localEngines: List<LocalLlmEngine> = emptyList(),
    private val providerSupplier: () -> List<ProviderConfig>,
    private val localModelPathSupplier: () -> String = { "" },
    private val preferLocalSupplier: () -> Boolean = { false },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onStatusMessage: (String) -> Unit = {},
    private val maxAutoWaitSeconds: Int = 50
) {
    private val cooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val cooldownDurationMs = 60_000L

    var lastUsedProvider: String = "None"
        private set

    fun hasVisionProvider(): Boolean =
        providerSupplier().any { it.isConfigured() && it.supportsVision }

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

        val firstPass = tryCloudPass(candidates, messages, errors)
        if (firstPass.result != null) return firstPass.result

        // Try local on-device fallback before sleeping on cloud rate limits
        if (!preferLocalSupplier() && !requireVision) {
            tryLocal(messages, errors)?.let { return it }
        }

        // If cloud failed due to a short rate-limit window (e.g. Pollinations 45s limit), wait & retry once
        val waitSec = firstPass.shortestRetrySeconds
        if (waitSec != null && waitSec in 1..maxAutoWaitSeconds) {
            val sleepSec = waitSec + 1
            onStatusMessage(
                "Free AI rate limit (${waitSec}s) — waiting ${sleepSec}s automatically... " +
                    "(Add a free Gemini/Groq key in Setup or download Qwen in Local AI for instant steps)"
            )
            delay(sleepSec * 1000L)
            val retryErrors = mutableListOf<String>()
            val secondPass = tryCloudPass(candidates, messages, retryErrors)
            if (secondPass.result != null) return secondPass.result
            errors.addAll(retryErrors)
        }

        if (errors.isEmpty()) {
            errors.add("No AI providers or local models configured")
        }
        return LlmResult.Failure(errors)
    }

    private data class CloudPassOutcome(
        val result: LlmResult.Success? = null,
        val shortestRetrySeconds: Int? = null
    )

    private suspend fun tryCloudPass(
        candidates: List<ProviderConfig>,
        messages: List<ChatMessage>,
        errors: MutableList<String>
    ): CloudPassOutcome {
        val now = clockMs()
        val ordered = candidates.sortedBy { p ->
            val cool = cooldownUntilMs[p.id] ?: 0L
            if (cool > now) 1 else 0
        }

        var shortestWait: Int? = null

        for (provider in ordered) {
            val res = cloudClient.chat(provider, messages)
            if (res.ok && !res.content.isNullOrBlank()) {
                cooldownUntilMs.remove(provider.id)
                lastUsedProvider = provider.name
                return CloudPassOutcome(
                    result = LlmResult.Success(
                        text = res.content,
                        providerId = provider.id,
                        providerName = provider.name,
                        model = provider.model
                    )
                )
            }
            if (res.isRateLimit || res.statusCode >= 500) {
                val waitMs = (res.retryAfterSeconds?.times(1000L)) ?: cooldownDurationMs
                cooldownUntilMs[provider.id] = clockMs() + waitMs
                if (res.isRateLimit) {
                    val sec = res.retryAfterSeconds ?: 15
                    if (shortestWait == null || sec < shortestWait) {
                        shortestWait = sec
                    }
                }
            }
            errors.add("${provider.name}: ${res.error ?: "unknown error"}")
        }

        return CloudPassOutcome(result = null, shortestRetrySeconds = shortestWait)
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
