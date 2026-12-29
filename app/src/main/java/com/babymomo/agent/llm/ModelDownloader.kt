package com.babymomo.agent.llm

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class RecommendedModel(
    val id: String,
    val name: String,
    val sizeLabel: String,
    val url: String,
    val filename: String,
    val format: String
)

data class DownloadState(
    val filename: String,
    val percent: Int = 0,
    val downloadedMb: Long = 0L,
    val totalMb: Long = 0L,
    val active: Boolean = false,
    val done: Boolean = false,
    val error: String? = null
)

object ModelCatalog {
    val recommendedModels = listOf(
        RecommendedModel(
            id = "qwen25-0.5b-litert",
            name = "Qwen 2.5 0.5B Instruct (LiteRT .task)",
            sizeLabel = "~521 MB • Recommended: Fast MediaPipe GPU/CPU",
            url = "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/resolve/6c237a59eedeb06a821b21f0a59b03d346ac8bc3/Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            filename = "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            format = "LiteRT .task"
        ),
        RecommendedModel(
            id = "qwen25-0.5b-q4",
            name = "Qwen 2.5 0.5B Instruct (Q4_K_M)",
            sizeLabel = "~490 MB • Lightweight GGUF",
            url = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            filename = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            format = "GGUF"
        ),
        RecommendedModel(
            id = "qwen25-0.5b-q4",
            name = "Qwen 2.5 0.5B Instruct (Q4_K_M)",
            sizeLabel = "~490 MB • Ultra-lightweight",
            url = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            filename = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            format = "GGUF"
        ),
        RecommendedModel(
            id = "llama32-1b-q4",
            name = "Llama 3.2 1B Instruct (Q4_K_M)",
            sizeLabel = "~800 MB • Balanced mobile",
            url = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            filename = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            format = "GGUF"
        )
    )
}

class ModelDownloader(private val context: Context) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _state = MutableStateFlow<DownloadState?>(null)
    val state: StateFlow<DownloadState?> = _state.asStateFlow()

    fun modelsDir(): File = File(context.filesDir, "models").apply { mkdirs() }

    fun listDownloadedModels(): List<File> =
        modelsDir().listFiles()?.filter {
            it.isFile && !it.name.endsWith(".part") && it.length() > 1024
        }?.sortedBy { it.name } ?: emptyList()

    /**
     * Downloads a model with .part Range-resume support (learned from Momo Subtitle).
     */
    suspend fun download(
        url: String,
        filename: String,
        onProgress: (percent: Int, downloadedMb: Long, totalMb: Long) -> Unit = { _, _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        val target = File(modelsDir(), filename)
        val tmp = File(modelsDir(), "$filename.part")
        val existingBytes = if (tmp.exists()) tmp.length() else 0L

        _state.value = DownloadState(filename = filename, active = true)

        try {
            val reqBuilder = Request.Builder().url(url)
            if (existingBytes > 0L) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    val err = "HTTP ${resp.code}"
                    _state.value = DownloadState(filename = filename, error = err)
                    return@withContext Result.failure(IllegalStateException(err))
                }

                val isResume = resp.code == 206 && existingBytes > 0L
                val body = resp.body ?: return@withContext Result.failure(IllegalStateException("Empty body"))
                val remaining = body.contentLength()
                val total = if (remaining > 0) (if (isResume) existingBytes + remaining else remaining) else -1L
                var downloaded = if (isResume) existingBytes else 0L
                val buf = ByteArray(64 * 1024)

                body.byteStream().use { input ->
                    FileOutputStream(tmp, isResume).use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val pct = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else -1
                            val dlMb = downloaded / (1024 * 1024)
                            val totMb = if (total > 0) total / (1024 * 1024) else 0L
                            _state.value = DownloadState(filename, pct, dlMb, totMb, active = true)
                            onProgress(pct, dlMb, totMb)
                        }
                    }
                }
            }
            if (target.exists()) target.delete()
            tmp.renameTo(target)
            val finalMb = target.length() / (1024 * 1024)
            _state.value = DownloadState(filename, 100, finalMb, finalMb, active = false, done = true)
            Result.success(target)
        } catch (e: Exception) {
            // Keep .part file for resume unless cancelled or corrupted
            _state.value = DownloadState(filename = filename, active = false, error = e.message ?: "Download failed")
            Result.failure(e)
        }
    }
}
