package com.babymomo.agent.llm

import kotlinx.serialization.Serializable

@Serializable
data class ProviderConfig(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String = "",
    val model: String,
    val supportsVision: Boolean = false,
    val requiresKey: Boolean = true,
    val extraHeaders: Map<String, String> = emptyMap()
) {
    fun isConfigured(): Boolean = !requiresKey || apiKey.isNotBlank()
}

data class ChatMessage(
    val role: String,
    val content: String,
    val imageBase64: String? = null
)

sealed class LlmResult {
    data class Success(
        val text: String,
        val providerId: String,
        val providerName: String,
        val model: String
    ) : LlmResult()

    data class Failure(
        val errors: List<String>
    ) : LlmResult() {
        fun summary(): String = errors.joinToString(" | ")
    }
}

object FreeProviderPresets {
    const val POLLINATIONS_ID = "pollinations"
    const val GEMINI_ID = "gemini"
    const val GROQ_ID = "groq"
    const val OPENROUTER_ID = "openrouter"
    const val CLOUDFLARE_ID = "cloudflare"
    const val CUSTOM_ID = "custom"
    const val LOCAL_ID = "local_on_device"

    fun pollinations(): ProviderConfig = ProviderConfig(
        id = POLLINATIONS_ID,
        name = "Pollinations (Zero-Key Free)",
        baseUrl = "https://text.pollinations.ai/openai",
        apiKey = "",
        model = "openai",
        supportsVision = false,
        requiresKey = false
    )

    fun gemini(apiKey: String): ProviderConfig = ProviderConfig(
        id = GEMINI_ID,
        name = "Google Gemini Free",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        apiKey = apiKey,
        model = "gemini-2.5-flash",
        supportsVision = true,
        requiresKey = true
    )

    fun groq(apiKey: String): ProviderConfig = ProviderConfig(
        id = GROQ_ID,
        name = "Groq Free",
        baseUrl = "https://api.groq.com/openai/v1",
        apiKey = apiKey,
        model = "llama-3.3-70b-versatile",
        supportsVision = false,
        requiresKey = true
    )

    fun openRouter(apiKey: String): ProviderConfig = ProviderConfig(
        id = OPENROUTER_ID,
        name = "OpenRouter :free",
        baseUrl = "https://openrouter.ai/api/v1",
        apiKey = apiKey,
        model = "google/gemma-3-27b-it:free",
        supportsVision = true,
        requiresKey = true,
        extraHeaders = mapOf(
            "HTTP-Referer" to "https://github.com/Bilal140202/babymomo-agent",
            "X-Title" to "Babymomo Agent"
        )
    )

    fun cloudflare(accountId: String, apiKey: String): ProviderConfig = ProviderConfig(
        id = CLOUDFLARE_ID,
        name = "Cloudflare Workers AI",
        baseUrl = "https://api.cloudflare.com/client/v4/accounts/$accountId/ai/v1",
        apiKey = apiKey,
        model = "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
        supportsVision = false,
        requiresKey = true
    )
}
