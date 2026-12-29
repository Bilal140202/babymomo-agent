package com.babymomo.agent.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.babymomo.agent.BabymomoApp
import com.babymomo.agent.BabymomoEngine
import com.babymomo.agent.data.AgentLog
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.ui.MainActivity
import com.babymomo.agent.voice.VoiceService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

class OverlayService : Service() {

    companion object {
        const val NOTIF_ID = 1002
        const val ACTION_START = "com.babymomo.agent.overlay.START"
        const val ACTION_STOP = "com.babymomo.agent.overlay.STOP"
        const val EXTRA_AUTO_SHOW = "auto_show"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context, autoShow: Boolean = false) {
            if (!Settings.canDrawOverlays(context)) return
            try {
                val intent = Intent(context, OverlayService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_AUTO_SHOW, autoShow)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var rootContainer: LinearLayout
    private lateinit var bubbleView: android.widget.FrameLayout
    private lateinit var mascotIcon: com.babymomo.agent.ui.MascotFaceView
    private lateinit var pillDrawer: LinearLayout
    private lateinit var bubbleStatusText: TextView
    private lateinit var bubbleStopBtn: TextView
    private lateinit var bubbleCloseBtn: TextView
    private lateinit var panelView: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var promptInput: EditText
    private lateinit var runButton: Button
    private lateinit var stopButton: Button
    private lateinit var voiceButton: Button
    private lateinit var confirmContainer: LinearLayout
    private lateinit var confirmReasonText: TextView

    private var voiceService: VoiceService? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeTaskJob: Job? = null
    private var typewriterJob: Job? = null
    private var autoDismissJob: Job? = null
    private var pendingConfirm: CompletableDeferred<Boolean>? = null
    private var isExpanded = false
    private var isAutoShown = false
    private var hasPlayedIntro = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        BabymomoEngine.init(this)

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        isRunning = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        voiceService = VoiceService(this)

        try {
            val notif = buildNotification("Floating assistant active")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notif, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (t: Throwable) {
            BabymomoEngine.emitLog(AgentLog("Overlay FGS warning: ${t.message}", AgentLog.LogType.WARNING))
        }
        try {
            setupOverlayViews()
            observeLogs()
        } catch (t: Throwable) {
            BabymomoEngine.emitLog(AgentLog("Overlay init error: ${t.message}", AgentLog.LogType.WARNING))
            isRunning = false
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val auto = intent?.getBooleanExtra(EXTRA_AUTO_SHOW, false) ?: false
        if (!auto) {
            isAutoShown = false
            autoDismissJob?.cancel()
        } else if (!hasPlayedIntro) {
            isAutoShown = true
        }
        return START_STICKY
    }

    private fun observeLogs() {
        serviceScope.launch {
            BabymomoEngine.logs.collect { logs ->
                if (com.babymomo.agent.agent.MacroRecorder.isRecording.value) return@collect
                val log = logs.lastOrNull() ?: return@collect
                if (::statusText.isInitialized) {
                    statusText.text = "[${log.type.name}] ${log.message}"
                }
                if (::bubbleStatusText.isInitialized && hasPlayedIntro) {
                    val shortMsg = log.message.replace("\n", " ").take(28)
                    typewriteStatus(shortMsg)
                    val isDoneOrErr = log.type == AgentLog.LogType.SUCCESS || log.type == AgentLog.LogType.ERROR
                    bubbleStopBtn.visibility = if (isDoneOrErr) View.GONE else View.VISIBLE
                }
            }
        }
        serviceScope.launch {
            BabymomoEngine.isRunning.collect { running ->
                if (running) {
                    autoDismissJob?.cancel()
                    if (::bubbleStopBtn.isInitialized) bubbleStopBtn.visibility = View.VISIBLE
                } else if (isAutoShown && !com.babymomo.agent.agent.MacroRecorder.isRecording.value && !isExpanded) {
                    autoDismissJob?.cancel()
                    autoDismissJob = serviceScope.launch {
                        kotlinx.coroutines.delay(1800)
                        if (!BabymomoEngine.isRunning.value && !com.babymomo.agent.agent.MacroRecorder.isRecording.value && !isExpanded) {
                            dismissWithByeAnimation()
                        }
                    }
                }
            }
        }
        serviceScope.launch {
            com.babymomo.agent.agent.MacroRecorder.isRecording.collect { rec ->
                if (::bubbleStatusText.isInitialized && rec) {
                    autoDismissJob?.cancel()
                    val count = com.babymomo.agent.agent.MacroRecorder.steps.value.size
                    bubbleStatusText.text = "● Rec ($count steps)"
                    bubbleStopBtn.visibility = View.VISIBLE
                }
            }
        }
        serviceScope.launch {
            com.babymomo.agent.agent.MacroRecorder.steps.collect { steps ->
                if (::bubbleStatusText.isInitialized && com.babymomo.agent.agent.MacroRecorder.isRecording.value) {
                    bubbleStatusText.text = "● Rec (${steps.size} steps)"
                    bubbleStopBtn.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun typewriteStatus(fullText: String, charDelayMs: Long = 22L) {
        typewriterJob?.cancel()
        typewriterJob = serviceScope.launch {
            if (bubbleStatusText.text.toString() == fullText) return@launch
            val sb = StringBuilder()
            for (ch in fullText) {
                sb.append(ch)
                bubbleStatusText.text = sb.toString()
                kotlinx.coroutines.delay(charDelayMs)
            }
        }
    }

    private fun playMascotIntroAndReveal(initialStatus: String) {
        hasPlayedIntro = false
        pillDrawer.visibility = View.INVISIBLE
        pillDrawer.alpha = 0f
        pillDrawer.scaleX = 0.2f
        pillDrawer.translationX = -dp(24).toFloat()

        mascotIcon.scaleX = 0.35f
        mascotIcon.scaleY = 0.35f
        mascotIcon.rotation = 0f

        serviceScope.launch {
            // Phase 1 (Slow & expressive): Mascot pops in, tilts/glances, and blinks real eyes
            mascotIcon.animate().scaleX(1.08f).scaleY(1.08f).setDuration(240).start()
            kotlinx.coroutines.delay(250)
            mascotIcon.animateLook(-0.8f, 0f, 180L)
            mascotIcon.animate().scaleX(1f).scaleY(1f).rotation(-10f).setDuration(180).start()
            kotlinx.coroutines.delay(210)
            mascotIcon.animateLook(0.8f, 0f, 180L)
            mascotIcon.animate().rotation(10f).setDuration(180).start()
            kotlinx.coroutines.delay(210)
            mascotIcon.animateLook(0f, 0f, 150L)
            mascotIcon.animate().rotation(0f).setDuration(150).start()
            kotlinx.coroutines.delay(180)

            // Real human-like blink with eyes only
            mascotIcon.blinkOnce(340L)
            kotlinx.coroutines.delay(380)

            // Phase 2: Pill drawer slowly slides out from behind the mascot & types status
            pillDrawer.visibility = View.VISIBLE
            pillDrawer.pivotX = 0f
            pillDrawer.animate()
                .alpha(1f)
                .scaleX(1f)
                .translationX(0f)
                .setDuration(420)
                .start()

            kotlinx.coroutines.delay(180)
            hasPlayedIntro = true
            typewriteStatus(initialStatus, charDelayMs = 24L)
            startIdleBlinkLoop()
        }
    }

    private fun startIdleBlinkLoop() {
        serviceScope.launch {
            var tick = 0
            while (isRunning) {
                val waitMs = if (tick % 3 == 2) 4200L else 3000L
                kotlinx.coroutines.delay(waitMs)
                if (!::mascotIcon.isInitialized || !hasPlayedIntro) continue
                mascotIcon.blinkOnce(260L)
                if (tick % 4 == 3) {
                    kotlinx.coroutines.delay(320)
                    mascotIcon.blinkOnce(220L)
                }
                tick++
            }
        }
    }

    private fun dismissWithByeAnimation() {
        autoDismissJob?.cancel()
        typewriterJob?.cancel()
        serviceScope.launch {
            if (::bubbleStatusText.isInitialized && ::pillDrawer.isInitialized && ::mascotIcon.isInitialized) {
                bubbleStopBtn.visibility = View.GONE
                bubbleCloseBtn.visibility = View.GONE

                // 1. Type "Bye!" and do a cute one-eye flirting wink
                val bye = "Bye! 😉"
                val sb = StringBuilder()
                for (ch in bye) {
                    sb.append(ch)
                    bubbleStatusText.text = sb.toString()
                    kotlinx.coroutines.delay(45)
                }
                mascotIcon.winkOnce(520L)
                kotlinx.coroutines.delay(560)

                // 2. Slowly slide writing area back inside behind the mascot
                pillDrawer.pivotX = 0f
                pillDrawer.animate()
                    .alpha(0f)
                    .scaleX(0.15f)
                    .translationX(-dp(24).toFloat())
                    .setDuration(420)
                    .start()
                kotlinx.coroutines.delay(440)

                // 3. Mascot pops up slightly and slowly fades out
                mascotIcon.animate()
                    .translationY(-dp(18).toFloat())
                    .scaleX(1.12f)
                    .scaleY(1.12f)
                    .setDuration(220)
                    .start()
                kotlinx.coroutines.delay(230)
                mascotIcon.animate()
                    .translationY(dp(6).toFloat())
                    .scaleX(0.55f)
                    .scaleY(0.55f)
                    .alpha(0f)
                    .setDuration(360)
                    .start()
                kotlinx.coroutines.delay(370)
            }
            stopSelf()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupOverlayViews() {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(120)
        }

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Collapsed floating Momo pill: [Mascot Icon (front)] + [Drawer sliding from behind]
        bubbleView = android.widget.FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        pillDrawer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#F3EDF7"))
                setStroke(dp(2), Color.parseColor("#6750A4"))
            }
            elevation = dp(4).toFloat()
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                dp(44)
            ).apply {
                marginStart = dp(22)
                gravity = Gravity.CENTER_VERTICAL
            }
        }

        bubbleStatusText = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#1D1B20"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(4), 0, dp(6), 0)
            maxLines = 1
        }

        bubbleStopBtn = TextView(this).apply {
            text = "■"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#B3261E"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                marginEnd = dp(4)
            }
            setOnClickListener {
                if (com.babymomo.agent.agent.MacroRecorder.isRecording.value) {
                    val saved = com.babymomo.agent.agent.MacroRecorder.stopAndSave(BabymomoEngine.skillMemory)
                    val msg = if (saved != null) {
                        "Saved ${saved.goalNormalized} (${saved.steps.size} steps)"
                    } else {
                        "Recording stopped (no steps captured)."
                    }
                    BabymomoEngine.emitLog(AgentLog(msg, AgentLog.LogType.SUCCESS))
                    bubbleStatusText.text = if (saved != null) "Saved!" else "Ready"
                    android.widget.Toast.makeText(this@OverlayService, msg, android.widget.Toast.LENGTH_LONG).show()
                    visibility = View.GONE
                    val openApp = Intent(this@OverlayService, com.babymomo.agent.ui.AutomationsActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(openApp)
                } else {
                    BabymomoEngine.requestCancel()
                    activeTaskJob?.cancel()
                    AgentForegroundService.stop(this@OverlayService)
                    BabymomoEngine.emitLog(AgentLog("Stopped from overlay.", AgentLog.LogType.WARNING))
                    bubbleStatusText.text = "Stopped"
                    visibility = View.GONE
                }
            }
        }

        bubbleCloseBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#49454F"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            setOnClickListener {
                dismissWithByeAnimation()
            }
        }

        pillDrawer.addView(bubbleStatusText)
        pillDrawer.addView(bubbleStopBtn)
        pillDrawer.addView(bubbleCloseBtn)

        mascotIcon = com.babymomo.agent.ui.MascotFaceView(this).apply {
            elevation = dp(10).toFloat()
            layoutParams = android.widget.FrameLayout.LayoutParams(dp(50), dp(50)).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
            }
        }

        bubbleView.addView(pillDrawer)
        bubbleView.addView(mascotIcon)

        val initialText = BabymomoEngine.logs.value.lastOrNull()?.message?.replace("\n", " ")?.take(28)
            ?: "Babymomo Ready"
        playMascotIntroAndReveal(initialText)

        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var moved = false

        bubbleView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        moved = true
                    }
                    if (moved) {
                        val dm = resources.displayMetrics
                        val maxX = (dm.widthPixels - rootContainer.width.coerceAtLeast(dp(120))).coerceAtLeast(0)
                        val maxY = (dm.heightPixels - rootContainer.height.coerceAtLeast(dp(60))).coerceAtLeast(dp(40))
                        params.x = (initialX + dx).coerceIn(0, maxX)
                        params.y = (initialY + dy).coerceIn(dp(32), maxY)
                        updateWindowLayoutSafe()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        setExpanded(true)
                    }
                    true
                }
                else -> false
            }
        }

        // Expanded floating panel
        panelView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#F7F2FA"))
                setStroke(dp(1), Color.parseColor("#CAC4D0"))
            }
            elevation = dp(8).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(300), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(this).apply {
            text = "Babymomo"
            setTextColor(Color.parseColor("#1D1B20"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val collapseBtn = Button(this).apply {
            text = "—"
            setOnClickListener { setExpanded(false) }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(38))
        }
        val closeBtn = Button(this).apply {
            text = "✕"
            setOnClickListener { stopSelf() }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(38))
        }
        headerRow.addView(titleView)
        headerRow.addView(collapseBtn)
        headerRow.addView(closeBtn)

        statusText = TextView(this).apply {
            text = "Ready"
            setTextColor(Color.parseColor("#49454F"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 3
            setPadding(0, dp(6), 0, dp(6))
        }

        promptInput = EditText(this).apply {
            hint = "Ask Babymomo..."
            setTextColor(Color.parseColor("#1D1B20"))
            setHintTextColor(Color.parseColor("#79747E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 3
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.WHITE)
                setStroke(dp(1), Color.parseColor("#79747E"))
            }
        }

        // Inline SafetyGate confirmation row
        confirmContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#FFF3E0"))
            }
        }
        confirmReasonText = TextView(this).apply {
            setTextColor(Color.parseColor("#E65100"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val confirmBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        val approveBtn = Button(this).apply {
            text = "Allow"
            setOnClickListener {
                confirmContainer.visibility = View.GONE
                pendingConfirm?.complete(true)
                pendingConfirm = null
            }
        }
        val denyBtn = Button(this).apply {
            text = "Deny"
            setOnClickListener {
                confirmContainer.visibility = View.GONE
                pendingConfirm?.complete(false)
                pendingConfirm = null
            }
        }
        confirmBtnRow.addView(approveBtn)
        confirmBtnRow.addView(denyBtn)
        confirmContainer.addView(confirmReasonText)
        confirmContainer.addView(confirmBtnRow)

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        runButton = Button(this).apply {
            text = "Run"
            setOnClickListener {
                val goal = promptInput.text.toString().trim()
                if (goal.isNotEmpty()) {
                    promptInput.setText("")
                    executeGoal(goal)
                }
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        voiceButton = Button(this).apply {
            text = "Mic"
            setOnClickListener { triggerVoiceInput() }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        stopButton = Button(this).apply {
            text = "Stop"
            isEnabled = false
            setOnClickListener { cancelActiveTask() }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        buttonRow.addView(runButton)
        buttonRow.addView(voiceButton)
        buttonRow.addView(stopButton)

        panelView.addView(headerRow)
        panelView.addView(statusText)
        panelView.addView(promptInput)
        panelView.addView(confirmContainer)
        panelView.addView(buttonRow)

        rootContainer.addView(bubbleView)
        rootContainer.addView(panelView)

        windowManager.addView(rootContainer, params)
    }

    private fun setExpanded(expand: Boolean) {
        isExpanded = expand
        bubbleView.visibility = if (expand) View.GONE else View.VISIBLE
        panelView.visibility = if (expand) View.VISIBLE else View.GONE
        params.flags = if (expand) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        updateWindowLayoutSafe()
    }

    private fun triggerVoiceInput() {
        val hasAudio = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudio) {
            statusText.text = "Grant Microphone permission in Babymomo app first."
            return
        }
        statusText.text = "Listening..."
        voiceService?.startListening(
            onResult = { text ->
                promptInput.setText(text)
                executeGoal(text)
            },
            onError = { err ->
                statusText.text = err
            },
            onPartial = { partial ->
                statusText.text = "Heard: $partial"
            }
        )
    }

    private fun executeGoal(goal: String) {
        activeTaskJob?.cancel()
        runButton.isEnabled = false
        stopButton.isEnabled = true
        statusText.text = "Running: $goal"
        BabymomoEngine.emitLog(AgentLog("Overlay goal: $goal", AgentLog.LogType.INFO))

        activeTaskJob = serviceScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    BabymomoEngine.taskRouter.executeGoal(
                        goal = goal,
                        onLog = { log -> BabymomoEngine.emitLog(log) },
                        onConfirmRequired = { reason -> requestInlineConfirmation(reason) }
                    )
                }
                statusText.text = result
                voiceService?.speak(result)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                val msg = "${t.javaClass.simpleName}: ${t.message ?: "Failed"}"
                statusText.text = "Error: $msg"
                BabymomoEngine.emitLog(AgentLog("Overlay error: $msg", AgentLog.LogType.ERROR))
            } finally {
                runButton.isEnabled = true
                stopButton.isEnabled = false
                confirmContainer.visibility = View.GONE
                pendingConfirm?.cancel()
                pendingConfirm = null
            }
        }
    }

    private suspend fun requestInlineConfirmation(reason: String): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        pendingConfirm = deferred
        withContext(Dispatchers.Main.immediate) {
            if (!isExpanded) setExpanded(true)
            confirmReasonText.text = reason
            confirmContainer.visibility = View.VISIBLE
        }
        return try {
            deferred.await()
        } catch (_: Exception) {
            false
        }
    }

    private fun cancelActiveTask() {
        BabymomoEngine.taskRouter.cancelCurrent()
        activeTaskJob?.cancel()
        pendingConfirm?.complete(false)
        pendingConfirm = null
        confirmContainer.visibility = View.GONE
        runButton.isEnabled = true
        stopButton.isEnabled = false
        statusText.text = "Stopped by user."
        BabymomoEngine.emitLog(AgentLog("Overlay task stopped by user.", AgentLog.LogType.WARNING))
    }

    private fun updateWindowLayoutSafe() {
        try {
            if (::rootContainer.isInitialized && rootContainer.isAttachedToWindow) {
                windowManager.updateViewLayout(rootContainer, params)
            }
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(status: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, BabymomoApp.CHANNEL_AGENT)
            .setContentTitle("Babymomo Overlay")
            .setContentText(status)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    override fun onDestroy() {
        isRunning = false
        pendingConfirm?.cancel()
        activeTaskJob?.cancel()
        serviceScope.cancel()
        voiceService?.destroy()
        voiceService = null
        try {
            if (::rootContainer.isInitialized && rootContainer.isAttachedToWindow) {
                windowManager.removeViewImmediate(rootContainer)
            }
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
