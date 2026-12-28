package com.babymomo.agent.service

import android.graphics.Bitmap
import android.util.Base64
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.llm.ChatMessage
import com.babymomo.agent.llm.HybridLlmRouter
import com.babymomo.agent.llm.LlmResult
import java.io.ByteArrayOutputStream

class VlmService(private val llmRouter: HybridLlmRouter) {

    suspend fun analyzeScreenshot(bitmap: Bitmap, goal: String): String? {
        if (!Prefs.vlmEnabled) return null
        val base64 = compressToBase64(bitmap)
        val prompt = """
            Analyze this Android screenshot for the goal: "$goal".
            List visible clickable buttons, text fields, icons, and their approximate screen percentage coordinates (x: 0-100, y: 0-100) concisely.
        """.trimIndent()

        val result = llmRouter.chat(
            messages = listOf(ChatMessage(role = "user", content = prompt, imageBase64 = base64)),
            requireVision = true
        )
        return (result as? LlmResult.Success)?.text
    }

    private fun compressToBase64(bitmap: Bitmap): String {
        val maxDim = 1024
        val scaled = if (bitmap.width > maxDim || bitmap.height > maxDim) {
            val scale = maxDim.toFloat() / maxOf(bitmap.width, bitmap.height)
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 60, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
