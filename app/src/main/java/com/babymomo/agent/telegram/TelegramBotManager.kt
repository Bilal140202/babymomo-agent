package com.babymomo.agent.telegram

import android.content.Context
import com.babymomo.agent.BabymomoEngine
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.service.AgentAccessibilityService
import com.babymomo.agent.service.ShizukuBridge
import com.babymomo.agent.service.TermuxBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object TelegramBotManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private var pollingJob: Job? = null
    private val pendingConfirmations = ConcurrentHashMap<Long, CompletableDeferred<Boolean>>()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _status = MutableStateFlow("Stopped")
    val status: StateFlow<String> = _status.asStateFlow()

    fun start(context: Context) {
        val appCtx = context.applicationContext
        Prefs.init(appCtx)
        BabymomoEngine.init(appCtx)

        val token = Prefs.telegramToken.trim()
        if (token.isBlank()) {
            _isRunning.value = false
            _status.value = "Missing Telegram bot token"
            return
        }

        if (pollingJob?.isActive == true) return

        _isRunning.value = true
        _status.value = "Connecting..."
        BabymomoEngine.emitLog(AgentLog("Telegram bot starting...", AgentLog.LogType.INFO))

        pollingJob = scope.launch {
            var offset = 0L
            var backoffMs = 3000L

            while (isActive && Prefs.telegramEnabled && Prefs.telegramToken.isNotBlank()) {
                val activeToken = Prefs.telegramToken.trim()
                try {
                    val url = "https://api.telegram.org/bot$activeToken/getUpdates?offset=$offset&timeout=30"
                    val request = Request.Builder().url(url).get().build()

                    httpClient.newCall(request).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            _status.value = "HTTP ${resp.code}"
                            delay(backoffMs)
                            backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                            return@use
                        }

                        backoffMs = 3000L
                        _status.value = "Polling active"

                        val root = json.parseToJsonElement(body).jsonObject
                        val ok = root["ok"]?.jsonPrimitive?.booleanOrNull ?: false
                        if (!ok) {
                            delay(3000)
                            return@use
                        }

                        val updates = root["result"]?.jsonArray ?: return@use
                        for (elem in updates) {
                            val update = elem.jsonObject
                            val updateId = update["update_id"]?.jsonPrimitive?.longOrNull ?: continue
                            if (updateId >= offset) {
                                offset = updateId + 1
                            }

                            val message = update["message"]?.jsonObject ?: continue
                            val chatId = message["chat"]?.jsonObject?.get("id")?.jsonPrimitive?.longOrNull ?: continue
                            val text = message["text"]?.jsonPrimitive?.contentOrNull?.trim() ?: continue
                            if (text.isEmpty()) continue

                            // Resolve pending confirmation if user replied yes/no
                            val waiting = pendingConfirmations[chatId]
                            if (waiting != null) {
                                val lower = text.lowercase()
                                if (lower in setOf("yes", "y", "ok", "allow", "confirm")) {
                                    pendingConfirmations.remove(chatId)
                                    waiting.complete(true)
                                    continue
                                } else if (lower in setOf("no", "n", "cancel", "deny", "stop")) {
                                    pendingConfirmations.remove(chatId)
                                    waiting.complete(false)
                                    continue
                                }
                            }

                            launch {
                                handleIncomingText(appCtx, activeToken, chatId, text)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (!isActive) break
                    _status.value = "Reconnecting (${e.message?.take(40) ?: "network"})"
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                }
            }

            _isRunning.value = false
            _status.value = "Stopped"
        }
    }

    fun stop() {
        pollingJob?.cancel()
        pollingJob = null
        pendingConfirmations.values.forEach { it.cancel() }
        pendingConfirmations.clear()
        _isRunning.value = false
        _status.value = "Stopped"
    }

    suspend fun testConnection(token: String): Result<String> = withContext(Dispatchers.IO) {
        val trimmed = token.trim()
        if (trimmed.isBlank()) return@withContext Result.failure(IllegalArgumentException("Token is blank"))
        try {
            val req = Request.Builder()
                .url("https://api.telegram.org/bot$trimmed/getMe")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}: $body"))
                }
                val root = json.parseToJsonElement(body).jsonObject
                val username = root["result"]?.jsonObject?.get("username")?.jsonPrimitive?.contentOrNull
                    ?: "unknown"
                Result.success("@$username")
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun handleIncomingText(
        context: Context,
        token: String,
        chatId: Long,
        text: String
    ) {
        when (text.lowercase()) {
            "/start", "/help" -> {
                sendMessage(
                    token,
                    chatId,
                    "Babymomo Remote Agent ready.\n" +
                        "Send any phone command or goal (e.g. 'open YouTube', 'shizuku: dumpsys battery').\n" +
                        "Commands: /status, /stop, /help"
                )
                return
            }
            "/stop" -> {
                BabymomoEngine.taskRouter.cancelCurrent()
                sendMessage(token, chatId, "Cancelled current task.")
                return
            }
            "/status" -> {
                val a11y = if (AgentAccessibilityService.isRunning()) "ON" else "OFF"
                val shizuku = if (ShizukuBridge.isAvailable()) "ON" else "OFF"
                val termux = if (TermuxBridge.isInstalled(context)) "Installed" else "Not installed"
                sendMessage(
                    token,
                    chatId,
                    "Babymomo Status:\n• Accessibility: $a11y\n• Shizuku: $shizuku\n• Termux: $termux\n• Autopilot: ${Prefs.autopilotMode}"
                )
                return
            }
        }

        BabymomoEngine.emitLog(AgentLog("Telegram [$chatId]: $text", AgentLog.LogType.INFO))
        sendMessage(token, chatId, "Running: $text")

        val result = try {
            BabymomoEngine.taskRouter.executeGoal(
                goal = text,
                onLog = { log -> BabymomoEngine.emitLog(log) },
                onConfirmRequired = { reason ->
                    val deferred = CompletableDeferred<Boolean>()
                    pendingConfirmations[chatId] = deferred
                    sendMessage(token, chatId, "Confirmation required: $reason\nReply YES to allow or NO to cancel (60s).")
                    val approved = withTimeoutOrNull(60_000L) { deferred.await() } ?: false
                    pendingConfirmations.remove(chatId)
                    approved
                }
            )
        } catch (e: Exception) {
            "Error: ${e.message ?: "Unknown error"}"
        }

        sendMessage(token, chatId, result.ifBlank { "Done." })
    }

    private fun sendMessage(token: String, chatId: Long, text: String) {
        val chunks = text.chunked(4000)
        for (chunk in chunks) {
            try {
                val payload = buildJsonObject {
                    put("chat_id", chatId)
                    put("text", chunk)
                }
                val req = Request.Builder()
                    .url("https://api.telegram.org/bot$token/sendMessage")
                    .post(payload.toString().toRequestBody(jsonMedia))
                    .build()
                httpClient.newCall(req).execute().close()
            } catch (_: Exception) {
            }
        }
    }
}
