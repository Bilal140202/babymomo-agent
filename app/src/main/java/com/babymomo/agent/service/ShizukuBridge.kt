package com.babymomo.agent.service

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import com.babymomo.agent.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ShellResult(
    val ok: Boolean,
    val output: String,
    val via: String
)

object ShizukuBridge {
    private const val TAG = "ShizukuBridge"
    private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun isAvailable(): Boolean {
        if (!Prefs.shizukuEnabled) return false
        return try {
            val clazz = Class.forName("rikka.shizuku.Shizuku")
            val ping = clazz.getMethod("pingBinder").invoke(null) as? Boolean ?: false
            if (!ping) return false
            val perm = clazz.getMethod("checkSelfPermission").invoke(null) as? Int
            perm == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            try {
                val clazz = Class.forName("moe.shizuku.api.ShizukuService")
                clazz.getMethod("pingBinder").invoke(null) as? Boolean ?: false
            } catch (_: Throwable) {
                false
            }
        }
    }

    suspend fun runCommand(command: String): ShellResult = withContext(Dispatchers.IO) {
        if (!Prefs.shizukuEnabled) {
            return@withContext ShellResult(false, "Shizuku disabled in settings", "none")
        }
        try {
            val clazz = Class.forName("rikka.shizuku.Shizuku")
            val method = clazz.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            val out = process.inputStream.bufferedReader().readText().trim()
            val err = process.errorStream.bufferedReader().readText().trim()
            val code = process.waitFor()
            val combined = if (err.isNotBlank() && out.isBlank()) err else out
            ShellResult(code == 0, combined, "shizuku")
        } catch (e: Throwable) {
            Log.d(TAG, "Shizuku command unavailable: ${e.message}")
            ShellResult(false, "Shizuku unavailable: ${e.message}", "none")
        }
    }

    suspend fun toggleWifi(enable: Boolean): ShellResult =
        runCommand("svc wifi ${if (enable) "enable" else "disable"}")

    suspend fun toggleMobileData(enable: Boolean): ShellResult =
        runCommand("svc data ${if (enable) "enable" else "disable"}")

    suspend fun toggleBluetooth(enable: Boolean): ShellResult =
        runCommand("cmd bluetooth_manager ${if (enable) "enable" else "disable"}")

    suspend fun forceStop(packageName: String): ShellResult =
        runCommand("am force-stop $packageName")

    suspend fun inputKey(keyCode: Int): ShellResult =
        runCommand("input keyevent $keyCode")

    suspend fun inputTap(x: Int, y: Int): ShellResult =
        runCommand("input tap $x $y")

    suspend fun inputText(text: String): ShellResult {
        val escaped = text.replace("\"", "\\\"").replace(" ", "%s")
        return runCommand("input text \"$escaped\"")
    }
}
