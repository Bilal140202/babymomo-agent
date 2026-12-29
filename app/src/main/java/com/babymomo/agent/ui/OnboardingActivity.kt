package com.babymomo.agent.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.databinding.ActivityOnboardingBinding
import com.babymomo.agent.service.AgentAccessibilityService
import com.babymomo.agent.service.NotificationAgentService
import com.babymomo.agent.service.ShizukuBridge
import com.babymomo.agent.service.TermuxBridge

class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding

    private val runtimePerms = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.CALL_PHONE)
        add(Manifest.permission.SEND_SMS)
        add(Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissionStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyScreenInsets(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        loadSavedKeys()
        setupListeners()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatus()
    }

    private fun loadSavedKeys() {
        binding.switchPollinations.isChecked = Prefs.pollinationsEnabled
        binding.etGeminiKey.setText(Prefs.geminiApiKey)
        binding.etGroqKey.setText(Prefs.groqApiKey)
        binding.etOpenRouterKey.setText(Prefs.openRouterApiKey)
        binding.etCfAccountId.setText(Prefs.cloudflareAccountId)
        binding.etCfApiKey.setText(Prefs.cloudflareApiKey)
    }

    private fun setupListeners() {
        binding.btnGrantAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnGrantOverlay.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }
        binding.btnGrantNotifications.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        binding.btnGrantRuntimePerms.setOnClickListener {
            permLauncher.launch(runtimePerms)
        }

        binding.btnGetGeminiKey.setOnClickListener {
            openUrl("https://aistudio.google.com/apikey")
        }
        binding.btnGetGroqKey.setOnClickListener {
            openUrl("https://console.groq.com/keys")
        }
        binding.btnGetOpenRouterKey.setOnClickListener {
            openUrl("https://openrouter.ai/keys")
        }
        binding.btnGetCfKey.setOnClickListener {
            openUrl("https://dash.cloudflare.com/profile/api-tokens")
        }

        binding.btnFinishOnboarding.setOnClickListener {
            saveKeys()
            Prefs.onboardingComplete = true
            Toast.makeText(this, "Setup saved!", Toast.LENGTH_SHORT).show()
            finish()
        }

        binding.btnSkipOnboarding.setOnClickListener {
            Prefs.pollinationsEnabled = true
            Prefs.onboardingComplete = true
            finish()
        }
    }

    private fun saveKeys() {
        Prefs.pollinationsEnabled = binding.switchPollinations.isChecked
        Prefs.geminiApiKey = binding.etGeminiKey.text?.toString().orEmpty()
        Prefs.groqApiKey = binding.etGroqKey.text?.toString().orEmpty()
        Prefs.openRouterApiKey = binding.etOpenRouterKey.text?.toString().orEmpty()
        Prefs.cloudflareAccountId = binding.etCfAccountId.text?.toString().orEmpty()
        Prefs.cloudflareApiKey = binding.etCfApiKey.text?.toString().orEmpty()
    }

    private fun openUrl(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    private fun refreshPermissionStatus() {
        val a11yOk = AgentAccessibilityService.isRunning()
        binding.tvStatusAccessibility.text = "Accessibility Service: ${if (a11yOk) "Enabled" else "Disabled"}"
        binding.btnGrantAccessibility.isEnabled = !a11yOk

        val overlayOk = Settings.canDrawOverlays(this)
        binding.tvStatusOverlay.text = "Floating Overlay: ${if (overlayOk) "Allowed" else "Disabled"}"
        binding.btnGrantOverlay.isEnabled = !overlayOk

        val notifOk = NotificationAgentService.instance != null
        binding.tvStatusNotifications.text = "Notification Listener: ${if (notifOk) "Enabled" else "Disabled"}"

        val grantedCount = runtimePerms.count {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        binding.tvStatusRuntimePerms.text = "Runtime Permissions: $grantedCount / ${runtimePerms.size} granted"

        val termuxStatus = if (TermuxBridge.isAvailable(this)) "Ready" else if (TermuxBridge.isInstalled(this)) "Installed (needs RUN_COMMAND)" else "Not installed"
        val shizukuStatus = if (ShizukuBridge.isAvailable()) "Ready" else if (ShizukuBridge.isInstalled(this)) "Installed (grant in Shizuku)" else "Not installed"
        binding.tvStatusBridges.text = "Termux: $termuxStatus • Shizuku: $shizukuStatus"
    }
}
