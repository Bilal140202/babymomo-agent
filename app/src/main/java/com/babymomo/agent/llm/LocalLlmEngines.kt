package com.babymomo.agent.llm

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.llamatik.library.platform.LlamaBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class LlamaCppEngine : LocalLlmEngine {
    override val engineName: String = "llama.cpp (Llamatik GGUF)"
    private var loadedPath: String? = null

    override fun supportsFile(path: String): Boolean =
        path.lowercase().endsWith(".gguf")

    override suspend fun isReady(): Boolean = loadedPath != null

    override suspend fun loadModel(modelPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val file = File(modelPath)
            if (!file.exists() || !file.isFile || file.length() < 1024L) {
                return@withContext Result.failure(IllegalArgumentException("Invalid GGUF file: $modelPath"))
            }
            if (loadedPath == modelPath) return@withContext Result.success(Unit)

            LlamaBridge.updateGenerateParams(
                temperature = 0.2f,
                maxTokens = 512,
                topP = 0.9f,
                topK = 40,
                repeatPenalty = 1.1f
            )
            LlamaBridge.initGenerateModel(modelPath)
            loadedPath = modelPath
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.e("LlamaCppEngine", "Failed to load GGUF model", t)
            loadedPath = null
            Result.failure(t)
        }
    }

    override suspend fun generate(systemPrompt: String, userPrompt: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                if (loadedPath == null) {
                    return@withContext Result.failure(IllegalStateException("No GGUF model loaded"))
                }
                val prompt = buildString {
                    append("<|im_start|>system\n")
                    append(systemPrompt)
                    append("<|im_end|>\n<|im_start|>user\n")
                    append(userPrompt)
                    append("<|im_end|>\n<|im_start|>assistant\n")
                }
                val out = LlamaBridge.generate(prompt)
                if (out.isBlank()) {
                    Result.failure(IllegalStateException("Empty local GGUF generation"))
                } else {
                    Result.success(out)
                }
            } catch (t: Throwable) {
                Log.e("LlamaCppEngine", "GGUF generation error", t)
                Result.failure(t)
            }
        }

    override fun unload() {
        loadedPath = null
    }
}

class MediaPipeLlmEngine(private val context: Context) : LocalLlmEngine {
    override val engineName: String = "MediaPipe LiteRT-LM"
    private var inference: LlmInference? = null
    private var loadedPath: String? = null

    override fun supportsFile(path: String): Boolean {
        val lower = path.lowercase()
        return lower.endsWith(".task") || lower.endsWith(".litertlm") || lower.endsWith(".bin")
    }

    override suspend fun isReady(): Boolean = inference != null

    override suspend fun loadModel(modelPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val file = File(modelPath)
            if (!file.exists() || !file.isFile || file.length() < 1024L) {
                return@withContext Result.failure(IllegalArgumentException("Invalid MediaPipe model file: $modelPath"))
            }
            if (loadedPath == modelPath && inference != null) return@withContext Result.success(Unit)

            inference?.close()
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelPath)
                .setMaxTokens(1024)
                .setMaxTopK(40)
                .build()
            inference = LlmInference.createFromOptions(context, options)
            loadedPath = modelPath
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.e("MediaPipeLlmEngine", "Failed to load MediaPipe model", t)
            inference = null
            loadedPath = null
            Result.failure(t)
        }
    }

    override suspend fun generate(systemPrompt: String, userPrompt: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val engine = inference
                    ?: return@withContext Result.failure(IllegalStateException("No MediaPipe model loaded"))
                val prompt = "$systemPrompt\n\nUser: $userPrompt\nAssistant:"
                val out = engine.generateResponse(prompt)
                if (out.isNullOrBlank()) {
                    Result.failure(IllegalStateException("Empty MediaPipe generation"))
                } else {
                    Result.success(out)
                }
            } catch (t: Throwable) {
                Log.e("MediaPipeLlmEngine", "MediaPipe generation error", t)
                Result.failure(t)
            }
        }

    override fun unload() {
        try {
            inference?.close()
        } catch (_: Throwable) {
        }
        inference = null
        loadedPath = null
    }
}
