package com.babymomo.agent.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

data class CloudCallResult(
    val ok: Boolean,
    val content: String? = null,
    val statusCode: Int = 0,
    val error: String? = null,
    val isRateLimit: Boolean = false,
    val retryAfterSeconds: Int? = null
)

class CloudLlmClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val retryRegex = Regex("retry\\s+after\\s+(\\d+)\\s*s", RegexOption.IGNORE_CASE)

    suspend fun chat(
        provider: ProviderConfig,
        messages: List<ChatMessage>,
        temperature: Double = 0.2,
        maxTokens: Int = 1024
    ): CloudCallResult = withContext(Dispatchers.IO) {
        try {
            val rawBase = provider.baseUrl.trim().trimEnd('/')
            if (rawBase.isBlank()) {
                return@withContext CloudCallResult(ok = false, error = "Provider base URL is empty")
            }
            val normalizedBase = if (rawBase.startsWith("http://") || rawBase.startsWith("https://")) {
                rawBase
            } else {
                "https://$rawBase"
            }
            val url = if (normalizedBase.endsWith("/chat/completions")) {
                normalizedBase
            } else {
                "$normalizedBase/chat/completions"
            }

            val payload = buildJsonObject {
                put("model", provider.model.trim())
                put("temperature", temperature)
                put("max_tokens", maxTokens)
                put("messages", buildJsonArray {
                    for (msg in messages) {
                        addJsonObject {
                            put("role", msg.role)
                            if (msg.imageBase64 != null && provider.supportsVision) {
                                put("content", buildJsonArray {
                                    addJsonObject {
                                        put("type", "text")
                                        put("text", msg.content)
                                    }
                                    addJsonObject {
                                        put("type", "image_url")
                                        put("image_url", buildJsonObject {
                                            put("url", "data:image/jpeg;base64,${msg.imageBase64}")
                                        })
                                    }
                                })
                            } else {
                                put("content", msg.content)
                            }
                        }
                    }
                })
            }

            val reqBuilder = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(jsonMedia))
                .header("Content-Type", "application/json")

            val cleanKey = provider.apiKey.trim().replace("\n", "").replace("\r", "")
            if (cleanKey.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $cleanKey")
            }
            for ((k, v) in provider.extraHeaders) {
                reqBuilder.header(k.trim(), v.trim())
            }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val isRate = resp.code == 429 || resp.code == 503 || resp.code == 402
                    val headerRetry = resp.header("Retry-After")?.toIntOrNull()
                    val bodyRetry = retryRegex.find(bodyStr)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    return@withContext CloudCallResult(
                        ok = false,
                        statusCode = resp.code,
                        error = "HTTP ${resp.code}: ${bodyStr.take(200)}",
                        isRateLimit = isRate,
                        retryAfterSeconds = headerRetry ?: bodyRetry
                    )
                }

                val root = json.parseToJsonElement(bodyStr).jsonObject
                val content = root["choices"]
                    ?.jsonArray
                    ?.firstOrNull()
                    ?.jsonObject
                    ?.get("message")
                    ?.jsonObject
                    ?.get("content")
                    ?.jsonPrimitive
                    ?.contentOrNull

                if (content.isNullOrBlank()) {
                    return@withContext CloudCallResult(
                        ok = false,
                        statusCode = resp.code,
                        error = "Empty response content"
                    )
                }

                CloudCallResult(ok = true, content = content, statusCode = resp.code)
            }
        } catch (e: IOException) {
            CloudCallResult(ok = false, error = "Network error: ${e.message}")
        } catch (e: Exception) {
            CloudCallResult(ok = false, error = "Parse error: ${e.message}")
        }
    }
}
