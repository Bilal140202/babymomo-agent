package com.babymomo.agent.llm

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HybridLlmRouterTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `falls back from rate-limited cloud provider to second free provider`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":"rate_limit"}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"content":"{\"action\":\"open_app\"}"}}]}"""
            )
        )

        val baseUrl = server.url("/v1").toString()
        val providers = listOf(
            ProviderConfig("p1", "Provider 1", baseUrl, "", "m1", requiresKey = false),
            ProviderConfig("p2", "Provider 2", baseUrl, "k2", "m2", requiresKey = true)
        )

        val router = HybridLlmRouter(
            providerSupplier = { providers }
        )

        val result = router.chat(listOf(ChatMessage("user", "open youtube")))
        assertTrue(result is LlmResult.Success)
        val ok = result as LlmResult.Success
        assertEquals("p2", ok.providerId)
        assertEquals("""{"action":"open_app"}""", ok.text)
    }

    @Test
    fun `falls back to local on-device engine when all cloud providers fail`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503).setBody("unavailable"))

        val fakeLocal = object : LocalLlmEngine {
            override val engineName: String = "FakeLocal"
            override fun supportsFile(path: String): Boolean = path.endsWith(".gguf")
            override suspend fun isReady(): Boolean = true
            override suspend fun loadModel(modelPath: String): Result<Unit> = Result.success(Unit)
            override suspend fun generate(systemPrompt: String, userPrompt: String): Result<String> =
                Result.success("""{"action":"done"}""")
            override fun unload() {}
        }

        val baseUrl = server.url("/v1").toString()
        val router = HybridLlmRouter(
            localEngines = listOf(fakeLocal),
            providerSupplier = {
                listOf(ProviderConfig("p1", "Provider 1", baseUrl, "", "m1", requiresKey = false))
            },
            localModelPathSupplier = { "/tmp/qwen.gguf" }
        )

        val result = router.chat(listOf(ChatMessage("user", "hi")))
        assertTrue(result is LlmResult.Success)
        assertEquals(FreeProviderPresets.LOCAL_ID, (result as LlmResult.Success).providerId)
    }

    @Test
    fun `returns failure gracefully when local model file is missing and cloud fails`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setBody("limit"))

        val failingLocal = object : LocalLlmEngine {
            override val engineName: String = "MissingLocal"
            override fun supportsFile(path: String): Boolean = path.endsWith(".gguf")
            override suspend fun isReady(): Boolean = false
            override suspend fun loadModel(modelPath: String): Result<Unit> =
                Result.failure(IllegalArgumentException("Invalid GGUF file: $modelPath"))
            override suspend fun generate(systemPrompt: String, userPrompt: String): Result<String> =
                Result.failure(IllegalStateException("Not loaded"))
            override fun unload() {}
        }

        val baseUrl = server.url("/v1").toString()
        val router = HybridLlmRouter(
            localEngines = listOf(failingLocal),
            providerSupplier = {
                listOf(ProviderConfig("p1", "Provider 1", baseUrl, "", "m1", requiresKey = false))
            },
            localModelPathSupplier = { "/nonexistent/model.gguf" }
        )

        val result = router.chat(listOf(ChatMessage("user", "hi")))
        assertTrue(result is LlmResult.Failure)
    }

    @Test
    fun `auto-waits and retries on HTTP 402 with Retry after Xs`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(402)
                .setBody("""{"status":402,"error":{"code":"FREE_LIMIT","message":"Retry after 1s"}}""")
        )
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"choices":[{"message":{"content":"{\"action\":\"done\"}"}}]}""")
        )

        val baseUrl = server.url("/v1").toString()
        val statuses = mutableListOf<String>()
        val router = HybridLlmRouter(
            providerSupplier = {
                listOf(ProviderConfig("pollinations", "Pollinations", baseUrl, "", "openai", requiresKey = false))
            },
            onStatusMessage = { statuses.add(it) }
        )

        val result = router.chat(listOf(ChatMessage("user", "hi")))
        assertTrue(result is LlmResult.Success)
        assertEquals(1, statuses.size)
        assertTrue(statuses[0].contains("waiting"))
    }
}
