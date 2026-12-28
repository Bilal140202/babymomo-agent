package com.babymomo.agent.llm

import android.content.Context
import kotlinx.coroutines.Dispatchers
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

object ModelCatalog {
    val recommendedModels = listOf(
        RecommendedModel(
            id = "qwen25-1.5b-q4",
            name = "Qwen 2.5 1.5B Instruct (Q4_K_M)",
            sizeLabel = "~1.1 GB • Fast & smart JSON",
            url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            filename = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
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

    fun modelsDir(): File = File(context.filesDir, "models").apply { mkdirs() }

    fun listDownloadedModels(): List<File> =
        modelsDir().listFiles()?.filter { it.isFile && it.length() > 1024 }?.sortedBy { it.name } ?: emptyList()

    suspend fun download(
        url: String,
        filename: String,
        onProgress: (percent: Int, downloadedMb: Long, totalMb: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val target = File(modelsDir(), filename)
        val tmp = File(modelsDir(), "$filename.part")
        try {
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}"))
                }
                val body = resp.body ?: return@withContext Result.failure(IllegalStateException("Empty body"))
                val total = body.contentLength()
                var downloaded = 0L
                val buf = ByteArray(64 * 1024)

                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val pct = if (total > 0) ((downloaded * 100) / total).toInt() else -1
                            onProgress(pct, downloaded / (1024 * 1024), total / (1024 * 1024))
                        }
                    }
                }
            }
            if (target.exists()) target.delete()
            tmp.renameTo(target)
            Result.success(target)
        } catch (e: Exception) {
            tmp.delete()
            Result.failure(e)
        }
    }
}
