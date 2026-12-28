package com.babymomo.agent.service

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.babymomo.agent.data.Prefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class TermuxResult(
    val ok: Boolean,
    val exitCode: Int,
    val stdout: String,
    val stderr: String
)

object TermuxBridge {
    private const val TAG = "TermuxBridge"
    private const val TERMUX_PKG = "com.termux"
    private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
    private const val SERVICE_RUN_COMMAND = "com.termux.app.RunCommandService"
    private const val ACTION_CALLBACK = "com.babymomo.agent.TERMUX_RESULT"

    private const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"

    private val reqCounter = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<TermuxResult>>()
    @Volatile
    private var receiverRegistered = false

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(TERMUX_PKG, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission("com.termux.permission.RUN_COMMAND") == PackageManager.PERMISSION_GRANTED

    fun isAvailable(context: Context): Boolean =
        Prefs.termuxEnabled && isInstalled(context) && hasPermission(context)

    private fun ensureReceiver(context: Context) {
        if (receiverRegistered) return
        synchronized(this) {
            if (receiverRegistered) return
            val filter = IntentFilter(ACTION_CALLBACK)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent == null) return
                    val id = intent.getIntExtra("req_id", -1)
                    val bundle = intent.getBundleExtra("result")
                    val stdout = bundle?.getString("stdout") ?: intent.getStringExtra("stdout").orEmpty()
                    val stderr = bundle?.getString("stderr") ?: intent.getStringExtra("stderr").orEmpty()
                    val exitCode = bundle?.getInt("exitCode", 0) ?: intent.getIntExtra("exitCode", 0)
                    pending.remove(id)?.complete(
                        TermuxResult(exitCode == 0, exitCode, stdout.trim(), stderr.trim())
                    )
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.applicationContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.applicationContext.registerReceiver(receiver, filter)
            }
            receiverRegistered = true
        }
    }

    suspend fun runShell(
        context: Context,
        shellCommand: String,
        timeoutMs: Long = 15_000L
    ): TermuxResult {
        if (!Prefs.termuxEnabled) {
            return TermuxResult(false, -1, "", "Termux integration disabled in settings")
        }
        if (!isInstalled(context)) {
            return TermuxResult(false, -1, "", "Termux is not installed")
        }
        if (!hasPermission(context)) {
            return TermuxResult(false, -1, "", "Missing com.termux.permission.RUN_COMMAND permission")
        }

        ensureReceiver(context)
        val reqId = reqCounter.getAndIncrement()
        val deferred = CompletableDeferred<TermuxResult>()
        pending[reqId] = deferred

        val callbackIntent = Intent(ACTION_CALLBACK).apply {
            setPackage(context.packageName)
            putExtra("req_id", reqId)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        val pendingIntent = PendingIntent.getBroadcast(context, reqId, callbackIntent, piFlags)

        val intent = Intent(ACTION_RUN_COMMAND).apply {
            setClassName(TERMUX_PKG, SERVICE_RUN_COMMAND)
            putExtra(EXTRA_COMMAND_PATH, "/data/data/com.termux/files/usr/bin/bash")
            putExtra(EXTRA_ARGUMENTS, arrayOf("-lc", shellCommand))
            putExtra(EXTRA_WORKDIR, "/data/data/com.termux/files/home")
            putExtra(EXTRA_BACKGROUND, true)
            putExtra(EXTRA_PENDING_INTENT, pendingIntent)
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (e: Exception) {
            pending.remove(reqId)
            Log.e(TAG, "Failed to dispatch Termux command", e)
            return TermuxResult(false, -1, "", "Termux launch failed: ${e.message}")
        }

        return withTimeoutOrNull(timeoutMs) { deferred.await() } ?: run {
            pending.remove(reqId)
            TermuxResult(false, -1, "", "Termux command timed out after ${timeoutMs}ms")
        }
    }
}
