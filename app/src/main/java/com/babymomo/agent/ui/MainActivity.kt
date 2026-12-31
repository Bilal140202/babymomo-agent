package com.babymomo.agent.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.babymomo.agent.BabymomoEngine
import com.babymomo.agent.UpdateChecker
import com.babymomo.agent.R
import com.babymomo.agent.automation.AutomationScheduler
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.databinding.ActivityMainBinding
import com.babymomo.agent.service.AgentAccessibilityService
import com.babymomo.agent.service.OverlayService
import com.babymomo.agent.service.ShizukuBridge
import com.babymomo.agent.service.TermuxBridge
import com.babymomo.agent.telegram.TelegramBotManager
import com.babymomo.agent.voice.VoiceService
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var logAdapter: LogAdapter
    private lateinit var voiceService: VoiceService
    private var activeGoalJob: Job? = null

    private val audioPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceInput()
        } else {
            Toast.makeText(this, "Microphone permission is required for voice commands.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        BabymomoEngine.init(this)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UpdateChecker.check(this)

        applyScreenInsets(binding.root, includeIme = true) { imeVisible ->
            if (imeVisible && ::logAdapter.isInitialized) {
                val count = logAdapter.itemCount
                if (count > 0) binding.rvLogs.post { binding.rvLogs.scrollToPosition(count - 1) }
            }
        }

        voiceService = VoiceService(this)
        setupRecyclerView()
        setupListeners()
        observeLogs()

        getSharedPreferences("babymomo_crash", MODE_PRIVATE).let { sp ->
            val trace = sp.getString("last_crash", null)
            if (!trace.isNullOrBlank()) {
                BabymomoEngine.emitLog(AgentLog("Previous crash:\n${trace.take(600)}", AgentLog.LogType.ERROR))
                sp.edit().remove("last_crash").apply()
            }
        }

        AutomationScheduler.syncAll(this)
        if (Prefs.telegramEnabled && Prefs.telegramToken.isNotBlank()) {
            TelegramBotManager.start(this)
        }

        if (!Prefs.onboardingComplete) {
            startActivity(Intent(this, OnboardingActivity::class.java))
        }

        intent?.getStringExtra("run_goal")?.takeIf { it.isNotBlank() }?.let { g ->
            submitGoal(g)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("run_goal")?.takeIf { it.isNotBlank() }?.let { g ->
            submitGoal(g)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatusBadges()
    }

    override fun onDestroy() {
        super.onDestroy()
        voiceService.destroy()
    }

    private fun setupRecyclerView() {
        logAdapter = LogAdapter()
        binding.rvLogs.apply {
            layoutManager = LinearLayoutManager(this@MainActivity).apply {
                stackFromEnd = true
            }
            adapter = logAdapter
        }
    }

    private fun setupListeners() {
        binding.btnOnboarding.setOnClickListener {
            startActivity(Intent(this, OnboardingActivity::class.java))
        }
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.btnLocalModels.setOnClickListener {
            startActivity(Intent(this, LocalModelsActivity::class.java))
        }
        binding.btnAutomations.setOnClickListener {
            startActivity(Intent(this, AutomationsActivity::class.java))
        }
        binding.btnRecord.setOnClickListener {
            if (!AgentAccessibilityService.isRunning()) {
                Toast.makeText(this, "Enable Babymomo Accessibility Service first.", Toast.LENGTH_SHORT).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@setOnClickListener
            }
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Grant Overlay permission so Momo can watch & stop recording.", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                return@setOnClickListener
            }
            com.babymomo.agent.agent.MacroRecorder.startRecording(this)
        }
        binding.btnOverlay.setOnClickListener {
            toggleOverlay()
        }

        binding.pillAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.chipTermux.setOnClickListener {
            submitGoal("termux: termux-battery-status")
        }
        binding.chipShizuku.setOnClickListener {
            submitGoal("shizuku: dumpsys battery")
        }
        binding.chipApps.setOnClickListener {
            submitGoal("open YouTube")
        }
        binding.chipNotifications.setOnClickListener {
            submitGoal("read notifications")
        }

        binding.btnRun.setOnClickListener {
            val goal = binding.etGoal.text?.toString()?.trim().orEmpty()
            if (goal.isNotEmpty()) {
                binding.etGoal.setText("")
                submitGoal(goal)
            }
        }

        binding.etGoal.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                binding.btnRun.performClick()
                true
            } else {
                false
            }
        }

        binding.btnStop.setOnClickListener {
            BabymomoEngine.requestCancel()
            activeGoalJob?.cancel()
            com.babymomo.agent.service.AgentForegroundService.stop(this)
            setRunningState(false)
            BabymomoEngine.emitLog(AgentLog("Task stopped by user.", AgentLog.LogType.WARNING))
        }

        binding.btnMic.setOnClickListener {
            if (voiceService.isListening.value) {
                voiceService.stopListening()
                binding.btnMic.text = "Mic"
            } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startVoiceInput()
            } else {
                audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    private fun startVoiceInput() {
        binding.btnMic.text = "Listening..."
        voiceService.startListening(
            onResult = { text ->
                binding.btnMic.text = "Mic"
                if (text.isNotBlank()) {
                    binding.etGoal.setText(text)
                    submitGoal(text)
                }
            },
            onError = { err ->
                binding.btnMic.text = "Mic"
                BabymomoEngine.emitLog(AgentLog("Voice: $err", AgentLog.LogType.WARNING))
            },
            onPartial = { partial ->
                binding.etGoal.setText(partial)
            }
        )
    }

    private fun observeLogs() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    BabymomoEngine.logs.collect { logs ->
                        logAdapter.setLogs(logs)
                        binding.tvEmptyLogs.visibility = if (logs.isEmpty()) View.VISIBLE else View.GONE
                        if (logs.isNotEmpty()) {
                            binding.rvLogs.scrollToPosition(logs.size - 1)
                        }
                    }
                }
                launch {
                    BabymomoEngine.cancelEvents.collect {
                        activeGoalJob?.cancel()
                        setRunningState(false)
                    }
                }
                launch {
                    BabymomoEngine.isRunning.collect { running ->
                        setRunningState(running)
                    }
                }
            }
        }
    }

    private fun submitGoal(rawGoal: String) {
        if (activeGoalJob?.isActive == true) {
            Toast.makeText(this, "A task is already running. Tap Stop first.", Toast.LENGTH_SHORT).show()
            return
        }

        val lower = rawGoal.trim().lowercase()
        val goal = if (lower in setOf("try again", "retry", "again", "repeat")) {
            val prev = BabymomoEngine.lastGoal
            if (prev.isNullOrBlank()) {
                Toast.makeText(this, "No previous goal to retry.", Toast.LENGTH_SHORT).show()
                return
            }
            BabymomoEngine.emitLog(AgentLog("Retrying previous goal: $prev", AgentLog.LogType.INFO))
            prev
        } else {
            BabymomoEngine.lastGoal = rawGoal
            BabymomoEngine.emitLog(AgentLog("Goal: $rawGoal", AgentLog.LogType.INFO))
            rawGoal
        }

        BabymomoEngine.setRunning(true)
        setRunningState(true)
        if (Prefs.autoOverlay && Settings.canDrawOverlays(this)) {
            OverlayService.start(this, autoShow = true)
        }
        com.babymomo.agent.service.AgentForegroundService.updateStatus(
            context = this,
            title = "Babymomo Running",
            status = "Starting: $goal",
            step = 0,
            maxSteps = Prefs.maxSteps
        )

        activeGoalJob = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    BabymomoEngine.taskRouter.executeGoal(
                        goal = goal,
                        onLog = { log -> BabymomoEngine.emitLog(log) },
                        onConfirmRequired = { reason -> showSafetyConfirmDialog(reason) }
                    )
                }
                com.babymomo.agent.service.AgentForegroundService.updateStatus(
                    context = this@MainActivity,
                    title = "Babymomo",
                    status = result.take(120),
                    step = 0,
                    maxSteps = 0
                )
                if (Prefs.ttsEnabled && result.isNotBlank()) {
                    try {
                        voiceService.speak(result)
                    } catch (_: Throwable) {
                    }
                }
                refreshStatusBadges()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = "${t.javaClass.simpleName}: ${t.message ?: "Unknown error"}"
                BabymomoEngine.emitLog(AgentLog("Task error: $errMsg", AgentLog.LogType.ERROR))
                com.babymomo.agent.service.AgentForegroundService.updateStatus(
                    context = this@MainActivity,
                    title = "Babymomo Error",
                    status = errMsg.take(120),
                    step = 0,
                    maxSteps = 0
                )
            } finally {
                BabymomoEngine.setRunning(false)
                setRunningState(false)
            }
        }
    }

    private suspend fun showSafetyConfirmDialog(reason: String): Boolean =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val dialog = MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle("Safety Confirmation")
                    .setMessage(reason)
                    .setPositiveButton("Allow") { _, _ ->
                        if (cont.isActive) cont.resume(true)
                    }
                    .setNegativeButton("Deny") { _, _ ->
                        if (cont.isActive) cont.resume(false)
                    }
                    .setOnCancelListener {
                        if (cont.isActive) cont.resume(false)
                    }
                    .create()
                dialog.show()
                cont.invokeOnCancellation { dialog.dismiss() }
            }
        }

    private fun setRunningState(running: Boolean) {
        binding.btnRun.isEnabled = !running
        binding.btnStop.visibility = if (running) View.VISIBLE else View.GONE
    }

    private fun toggleOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return
        }
        if (OverlayService.isRunning) {
            OverlayService.stop(this)
            binding.btnOverlay.text = "Overlay"
        } else {
            OverlayService.start(this)
            binding.btnOverlay.text = "Stop Overlay"
        }
    }

    private fun refreshStatusBadges() {
        val a11yOn = AgentAccessibilityService.isRunning()
        binding.pillAccessibility.text = if (a11yOn) "A11y: ON" else "A11y: OFF"
        binding.pillAccessibility.setBackgroundColor(
            ContextCompat.getColor(this, if (a11yOn) R.color.primary_container else R.color.surface_variant)
        )
        binding.pillAccessibility.setTextColor(
            ContextCompat.getColor(this, if (a11yOn) R.color.success else R.color.on_surface_variant)
        )

        val shizukuOn = ShizukuBridge.isAvailable()
        val shizukuText = when {
            shizukuOn -> "Shizuku: ON"
            ShizukuBridge.isInstalled(this) -> "Shizuku: Perm"
            else -> "Shizuku: OFF"
        }
        binding.pillShizuku.text = shizukuText
        binding.pillShizuku.setBackgroundColor(
            ContextCompat.getColor(this, if (shizukuOn) R.color.primary_container else R.color.surface_variant)
        )
        binding.pillShizuku.setTextColor(
            ContextCompat.getColor(this, if (shizukuOn) R.color.success else R.color.on_surface_variant)
        )

        val termuxOn = TermuxBridge.isAvailable(this)
        val termuxText = when {
            termuxOn -> "Termux: ON"
            TermuxBridge.isInstalled(this) -> "Termux: Perm"
            else -> "Termux: OFF"
        }
        binding.pillTermux.text = termuxText
        binding.pillTermux.setBackgroundColor(
            ContextCompat.getColor(this, if (termuxOn) R.color.primary_container else R.color.surface_variant)
        )
        binding.pillTermux.setTextColor(
            ContextCompat.getColor(this, if (termuxOn) R.color.success else R.color.on_surface_variant)
        )

        val providers = BabymomoEngine.buildProviderChain()
        val tierLabel = when {
            Prefs.preferOfflineLocal && Prefs.localModelPath.isNotBlank() ->
                "AI: Offline Local (${Prefs.localModelPath.substringAfterLast('/')})"
            providers.any { it.requiresKey } ->
                "AI: Cloud Free (${providers.size} active)"
            Prefs.pollinationsEnabled ->
                "AI: Pollinations (Zero-Key)"
            Prefs.localModelPath.isNotBlank() ->
                "AI: Local Fallback"
            else -> "AI: None Configured"
        }
        binding.tvAiTierBadge.text = tierLabel
        binding.btnOverlay.text = if (OverlayService.isRunning) "Stop Overlay" else "Overlay"
    }
}
