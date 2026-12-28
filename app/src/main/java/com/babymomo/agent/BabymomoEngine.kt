package com.babymomo.agent

import android.content.Context
import com.babymomo.agent.agent.ActionExecutor
import com.babymomo.agent.agent.AgentLoop
import com.babymomo.agent.agent.SkillMemory
import com.babymomo.agent.agent.TaskRouter
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.llm.FreeProviderPresets
import com.babymomo.agent.llm.HybridLlmRouter
import com.babymomo.agent.llm.LlamaCppEngine
import com.babymomo.agent.llm.MediaPipeLlmEngine
import com.babymomo.agent.llm.ModelDownloader
import com.babymomo.agent.llm.ProviderConfig
import com.babymomo.agent.service.VlmService
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object BabymomoEngine {

    private val _logs = MutableSharedFlow<AgentLog>(replay = 50, extraBufferCapacity = 64)
    val logs = _logs.asSharedFlow()

    @Volatile
    private var initialized = false

    lateinit var llmRouter: HybridLlmRouter
        private set
    lateinit var skillMemory: SkillMemory
        private set
    lateinit var taskRouter: TaskRouter
        private set
    lateinit var modelDownloader: ModelDownloader
        private set

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            val llamaEngine = LlamaCppEngine()
            val mediaPipeEngine = MediaPipeLlmEngine(appCtx)

            llmRouter = HybridLlmRouter(
                localEngines = listOf(llamaEngine, mediaPipeEngine),
                providerSupplier = { buildProviderChain() },
                localModelPathSupplier = { Prefs.localModelPath },
                preferLocalSupplier = { Prefs.preferOfflineLocal }
            )

            skillMemory = SkillMemory(
                loadJson = { Prefs.skillMemoryJson },
                saveJson = { Prefs.skillMemoryJson = it }
            )

            val executor = ActionExecutor(appCtx)
            val vlmService = VlmService(llmRouter)
            val agentLoop = AgentLoop(llmRouter, executor, vlmService, skillMemory)
            taskRouter = TaskRouter(appCtx, llmRouter, executor, agentLoop, skillMemory)
            modelDownloader = ModelDownloader(appCtx)
            initialized = true
        }
    }

    fun emitLog(log: AgentLog) {
        _logs.tryEmit(log)
    }

    fun buildProviderChain(): List<ProviderConfig> {
        val list = mutableListOf<ProviderConfig>()
        if (Prefs.pollinationsEnabled) {
            list.add(FreeProviderPresets.pollinations())
        }
        if (Prefs.geminiApiKey.isNotBlank()) {
            list.add(FreeProviderPresets.gemini(Prefs.geminiApiKey))
        }
        if (Prefs.groqApiKey.isNotBlank()) {
            list.add(FreeProviderPresets.groq(Prefs.groqApiKey))
        }
        if (Prefs.openRouterApiKey.isNotBlank()) {
            list.add(FreeProviderPresets.openRouter(Prefs.openRouterApiKey))
        }
        if (Prefs.cloudflareAccountId.isNotBlank() && Prefs.cloudflareApiKey.isNotBlank()) {
            list.add(FreeProviderPresets.cloudflare(Prefs.cloudflareAccountId, Prefs.cloudflareApiKey))
        }
        if (Prefs.customBaseUrl.isNotBlank() && Prefs.customModel.isNotBlank()) {
            list.add(
                ProviderConfig(
                    id = FreeProviderPresets.CUSTOM_ID,
                    name = "Custom OpenAI",
                    baseUrl = Prefs.customBaseUrl,
                    apiKey = Prefs.customApiKey,
                    model = Prefs.customModel,
                    requiresKey = false
                )
            )
        }
        return list
    }
}
