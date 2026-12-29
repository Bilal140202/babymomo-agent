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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object BabymomoEngine {

    private val _logs = MutableStateFlow<List<AgentLog>>(emptyList())
    val logs: StateFlow<List<AgentLog>> = _logs.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _cancelEvents = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val cancelEvents: kotlinx.coroutines.flow.SharedFlow<Unit> = _cancelEvents

    @Volatile
    var lastGoal: String? = null

    fun setRunning(running: Boolean) {
        _isRunning.value = running
    }

    fun requestCancel() {
        if (::taskRouter.isInitialized) {
            taskRouter.cancelCurrent()
        }
        _isRunning.value = false
        _cancelEvents.tryEmit(Unit)
    }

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
                preferLocalSupplier = { Prefs.preferOfflineLocal },
                onStatusMessage = { msg -> emitLog(AgentLog(msg, AgentLog.LogType.WARNING)) }
            )

            skillMemory = SkillMemory(
                loadJson = { Prefs.skillMemoryJson },
                saveJson = { Prefs.skillMemoryJson = it }
            )

            val executor = ActionExecutor(appCtx)
            val vlmService = VlmService(llmRouter)
            val agentLoop = AgentLoop(appCtx, llmRouter, executor, vlmService, skillMemory)
            taskRouter = TaskRouter(appCtx, llmRouter, executor, agentLoop, skillMemory)
            modelDownloader = ModelDownloader(appCtx)
            initialized = true
        }
    }

    fun emitLog(log: AgentLog) {
        synchronized(_logs) {
            val updated = (_logs.value + log).takeLast(200)
            _logs.value = updated
        }
    }

    fun clearLogs() {
        synchronized(_logs) {
            _logs.value = emptyList()
        }
    }

    fun buildProviderChain(): List<ProviderConfig> {
        val list = mutableListOf<ProviderConfig>()
        if (Prefs.customBaseUrl.isNotBlank() && Prefs.customModel.isNotBlank()) {
            list.add(
                ProviderConfig(
                    id = FreeProviderPresets.CUSTOM_ID,
                    name = "Custom (${Prefs.customModel})",
                    baseUrl = Prefs.customBaseUrl,
                    apiKey = Prefs.customApiKey,
                    model = Prefs.customModel,
                    requiresKey = false
                )
            )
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
        if (Prefs.pollinationsEnabled) {
            list.add(FreeProviderPresets.pollinations())
        }
        return list
    }
}
