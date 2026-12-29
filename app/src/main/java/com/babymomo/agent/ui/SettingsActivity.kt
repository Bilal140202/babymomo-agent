package com.babymomo.agent.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.databinding.ActivitySettingsBinding
import com.babymomo.agent.telegram.TelegramBotManager
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyScreenInsets(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }
        loadSettings()

        binding.chipPresetCerebras.setOnClickListener {
            binding.etCustomBaseUrl.setText("https://api.cerebras.ai/v1")
            binding.etCustomModel.setText("llama-3.3-70b")
        }
        binding.chipPresetNvidia.setOnClickListener {
            binding.etCustomBaseUrl.setText("https://integrate.api.nvidia.com/v1")
            binding.etCustomModel.setText("meta/llama-3.3-70b-instruct")
        }
        binding.chipPresetOpenAi.setOnClickListener {
            binding.etCustomBaseUrl.setText("https://api.openai.com/v1")
            binding.etCustomModel.setText("gpt-4o-mini")
        }
        binding.chipPresetOllama.setOnClickListener {
            binding.etCustomBaseUrl.setText("http://127.0.0.1:11434/v1")
            binding.etCustomModel.setText("qwen2.5:1.5b")
        }

        binding.btnTestCustomApi.setOnClickListener {
            testAndSaveCustomApi()
        }

        binding.btnSaveSettings.setOnClickListener {
            saveSettings()
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun testAndSaveCustomApi() {
        val url = binding.etCustomBaseUrl.text?.toString()?.trim().orEmpty()
        val key = binding.etCustomApiKey.text?.toString()?.trim().orEmpty()
        val model = binding.etCustomModel.text?.toString()?.trim().orEmpty()
        if (url.isBlank() || model.isBlank()) {
            Toast.makeText(this, "Enter both Base URL and Model Name.", Toast.LENGTH_SHORT).show()
            return
        }
        Prefs.customBaseUrl = url
        Prefs.customApiKey = key
        Prefs.customModel = model

        binding.btnTestCustomApi.isEnabled = false
        binding.tvCustomApiStatus.visibility = android.view.View.VISIBLE
        binding.tvCustomApiStatus.text = "Testing $url..."

        lifecycleScope.launch {
            val client = com.babymomo.agent.llm.CloudLlmClient()
            val cfg = com.babymomo.agent.llm.ProviderConfig(
                id = com.babymomo.agent.llm.FreeProviderPresets.CUSTOM_ID,
                name = "Custom ($model)",
                baseUrl = url,
                apiKey = key,
                model = model,
                requiresKey = false
            )
            val res = client.chat(
                cfg,
                listOf(com.babymomo.agent.llm.ChatMessage("user", "Reply with OK")),
                maxTokens = 16
            )
            binding.btnTestCustomApi.isEnabled = true
            if (res.ok) {
                binding.tvCustomApiStatus.text = "✓ Connected & Saved! Reply: ${res.content?.take(40)}"
            } else {
                binding.tvCustomApiStatus.text = "✗ Saved, but test failed: ${res.error}"
            }
        }
    }

    private fun loadSettings() {
        binding.switchPollinations.isChecked = Prefs.pollinationsEnabled
        binding.etGeminiKey.setText(Prefs.geminiApiKey)
        binding.etGroqKey.setText(Prefs.groqApiKey)
        binding.etOpenRouterKey.setText(Prefs.openRouterApiKey)
        binding.etCfAccountId.setText(Prefs.cloudflareAccountId)
        binding.etCfApiKey.setText(Prefs.cloudflareApiKey)
        binding.etCustomBaseUrl.setText(Prefs.customBaseUrl)
        binding.etCustomApiKey.setText(Prefs.customApiKey)
        binding.etCustomModel.setText(Prefs.customModel)

        binding.switchAutopilot.isChecked = Prefs.autopilotMode
        binding.switchVlm.isChecked = Prefs.vlmEnabled
        binding.switchTts.isChecked = Prefs.ttsEnabled
        binding.switchShizuku.isChecked = Prefs.shizukuEnabled
        binding.switchTermux.isChecked = Prefs.termuxEnabled
        binding.switchPreferLocal.isChecked = Prefs.preferOfflineLocal
        binding.switchAutoOverlay.isChecked = Prefs.autoOverlay
        binding.etMaxSteps.setText(Prefs.maxSteps.toString())

        binding.etTelegramToken.setText(Prefs.telegramToken)
        binding.switchTelegramEnabled.isChecked = Prefs.telegramEnabled
    }

    private fun saveSettings() {
        Prefs.pollinationsEnabled = binding.switchPollinations.isChecked
        Prefs.geminiApiKey = binding.etGeminiKey.text?.toString().orEmpty()
        Prefs.groqApiKey = binding.etGroqKey.text?.toString().orEmpty()
        Prefs.openRouterApiKey = binding.etOpenRouterKey.text?.toString().orEmpty()
        Prefs.cloudflareAccountId = binding.etCfAccountId.text?.toString().orEmpty()
        Prefs.cloudflareApiKey = binding.etCfApiKey.text?.toString().orEmpty()
        Prefs.customBaseUrl = binding.etCustomBaseUrl.text?.toString().orEmpty()
        Prefs.customApiKey = binding.etCustomApiKey.text?.toString().orEmpty()
        Prefs.customModel = binding.etCustomModel.text?.toString().orEmpty()

        Prefs.autopilotMode = binding.switchAutopilot.isChecked
        Prefs.vlmEnabled = binding.switchVlm.isChecked
        Prefs.ttsEnabled = binding.switchTts.isChecked
        Prefs.shizukuEnabled = binding.switchShizuku.isChecked
        Prefs.termuxEnabled = binding.switchTermux.isChecked
        Prefs.preferOfflineLocal = binding.switchPreferLocal.isChecked
        Prefs.autoOverlay = binding.switchAutoOverlay.isChecked

        val steps = binding.etMaxSteps.text?.toString()?.toIntOrNull() ?: 20
        Prefs.maxSteps = steps.coerceIn(5, 50)

        Prefs.telegramToken = binding.etTelegramToken.text?.toString().orEmpty()
        Prefs.telegramEnabled = binding.switchTelegramEnabled.isChecked

        if (Prefs.telegramEnabled && Prefs.telegramToken.isNotBlank()) {
            TelegramBotManager.start(this)
        } else {
            TelegramBotManager.stop()
        }
    }
}
