package com.babymomo.agent.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.databinding.ActivitySettingsBinding
import com.babymomo.agent.telegram.TelegramBotManager

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }
        loadSettings()

        binding.btnSaveSettings.setOnClickListener {
            saveSettings()
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
            finish()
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
