package com.babymomo.agent.data

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val PREF_NAME = "babymomo_prefs"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    private fun isInit(): Boolean = ::prefs.isInitialized

    var onboardingComplete: Boolean
        get() = if (isInit()) prefs.getBoolean("onboarding_complete", false) else false
        set(v) { if (isInit()) prefs.edit().putBoolean("onboarding_complete", v).apply() }

    // Free Cloud API Keys (all optional; Pollinations works with zero keys)
    var pollinationsEnabled: Boolean
        get() = if (isInit()) prefs.getBoolean("pollinations_enabled", true) else true
        set(v) { if (isInit()) prefs.edit().putBoolean("pollinations_enabled", v).apply() }

    var geminiApiKey: String
        get() = if (isInit()) prefs.getString("gemini_api_key", "") ?: "" else ""
        set(v) { if (isInit()) prefs.edit().putString("gemini_api_key", v.trim()).apply() }

    var groqApiKey: String
        get() = if (isInit()) prefs.getString("groq_api_key", "") ?: "" else ""
        set(v) { if (isInit()) prefs.edit().putString("groq_api_key", v.trim()).apply() }

    var openRouterApiKey: String
        get() = if (isInit()) prefs.getString("openrouter_api_key", "") ?: "" else ""
        set(v) { if (isInit()) prefs.edit().putString("openrouter_api_key", v.trim()).apply() }

    var cloudflareAccountId: String
        get() = if (isInit()) prefs.getString("cf_account_id", "") ?: "" else ""
        set(v) { if (isInit()) prefs.edit().putString("cf_account_id", v.trim()).apply() }

    var cloudflareApiKey: String
        get() = if (isInit()) prefs.getString("cf_api_key", "") ?: "" else ""
        set(v) { if (isInit()) prefs.edit().putString("cf_api_key", v.trim()).apply() }

    var customBaseUrl: String
        get() = if (isInit()) prefs.getString("custom_base_url", "") ?: "" else ""
        set(v) { if (isInit()) prefs.edit().putString("custom_base_url", v.trim()).apply() }

    var customApiKey: String
        get() = if (isInit()) prefs.getString("custom_api_key", "") ?: "" else ""
        set(v) { if (isInit()) prefs.edit().putString("custom_api_key", v.trim()).apply() }

    var customModel: String
        get() = if (isInit()) prefs.getString("custom_model", "") ?: "" else ""
        set(v) { if (isInit()) prefs.edit().putString("custom_model", v.trim()).apply() }

    // On-device local model settings
    var localModelPath: String
        get() = if (isInit()) prefs.getString("local_model_path", "") ?: "" else ""
        set(v) { if (isInit()) prefs.edit().putString("local_model_path", v.trim()).apply() }

    var preferOfflineLocal: Boolean
        get() = if (isInit()) prefs.getBoolean("prefer_offline_local", false) else false
        set(v) { if (isInit()) prefs.edit().putBoolean("prefer_offline_local", v).apply() }

    // Safety, VLM, Shizuku, Termux, Voice, Overlay, Telegram
    var autopilotMode: Boolean
        get() = if (isInit()) prefs.getBoolean("autopilot_mode", false) else false
        set(v) { if (isInit()) prefs.edit().putBoolean("autopilot_mode", v).apply() }

    var vlmEnabled: Boolean
        get() = if (isInit()) prefs.getBoolean("vlm_enabled", true) else true
        set(v) { if (isInit()) prefs.edit().putBoolean("vlm_enabled", v).apply() }

    var ttsEnabled: Boolean
        get() = if (isInit()) prefs.getBoolean("tts_enabled", true) else true
        set(v) { if (isInit()) prefs.edit().putBoolean("tts_enabled", v).apply() }

    var termuxEnabled: Boolean
        get() = if (isInit()) prefs.getBoolean("termux_enabled", true) else true
        set(v) { if (isInit()) prefs.edit().putBoolean("termux_enabled", v).apply() }

    var autoOverlay: Boolean
        get() = if (isInit()) prefs.getBoolean("auto_overlay", true) else true
        set(v) { if (isInit()) prefs.edit().putBoolean("auto_overlay", v).apply() }

    var shizukuEnabled: Boolean
        get() = if (isInit()) prefs.getBoolean("shizuku_enabled", true) else true
        set(v) { if (isInit()) prefs.edit().putBoolean("shizuku_enabled", v).apply() }

    var maxSteps: Int
        get() = if (isInit()) prefs.getInt("max_steps", 20) else 20
        set(v) { if (isInit()) prefs.edit().putInt("max_steps", v.coerceIn(5, 50)).apply() }

    var telegramToken: String
        get() = if (isInit()) prefs.getString("telegram_token", "") ?: "" else ""
        set(v) { if (isInit()) prefs.edit().putString("telegram_token", v.trim()).apply() }

    var telegramEnabled: Boolean
        get() = if (isInit()) prefs.getBoolean("telegram_enabled", false) else false
        set(v) { if (isInit()) prefs.edit().putBoolean("telegram_enabled", v).apply() }

    var skillMemoryJson: String
        get() = if (isInit()) prefs.getString("skill_memory_json", "[]") ?: "[]" else "[]"
        set(v) { if (isInit()) prefs.edit().putString("skill_memory_json", v).apply() }

    var automationsJson: String
        get() = if (isInit()) prefs.getString("automations_json", "[]") ?: "[]" else "[]"
        set(v) { if (isInit()) prefs.edit().putString("automations_json", v).apply() }
}
