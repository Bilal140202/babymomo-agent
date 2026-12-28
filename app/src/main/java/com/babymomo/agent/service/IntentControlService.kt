package com.babymomo.agent.service

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.SmsManager
import android.util.Log
import android.view.KeyEvent

class IntentControlService(private val context: Context) {

    companion object {
        private const val TAG = "IntentControl"
    }

    fun openApp(appName: String): Pair<Boolean, String> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        val target = appName.trim().lowercase()

        val exact = apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase() == target ||
                it.activityInfo.packageName.lowercase() == target
        }
        val partial = exact ?: apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase().contains(target) ||
                it.activityInfo.packageName.lowercase().contains(target)
        }

        if (partial == null) {
            return false to "App '$appName' not found"
        }

        val launch = pm.getLaunchIntentForPackage(partial.activityInfo.packageName)
            ?: return false to "No launch intent for ${partial.activityInfo.packageName}"
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        val label = partial.loadLabel(pm).toString()
        return true to "Opened $label"
    }

    fun listInstalledAppNames(limit: Int = 60): List<String> {
        return try {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                .map { it.loadLabel(pm).toString().trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
                .take(limit)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun openUrl(url: String): Pair<Boolean, String> {
        return try {
            val fixed = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(fixed)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true to "Opened URL $fixed"
        } catch (e: Exception) {
            false to "Failed to open URL: ${e.message}"
        }
    }

    fun searchWeb(query: String): Pair<Boolean, String> {
        val encoded = Uri.encode(query)
        return openUrl("https://www.google.com/search?q=$encoded")
    }

    fun findContactNumber(name: String): String? {
        if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        context.contentResolver.query(
            uri,
            projection,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$name%"),
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(1)
            }
        }
        return null
    }

    fun makeCall(phoneOrName: String): Pair<Boolean, String> {
        val number = if (phoneOrName.any { it.isDigit() }) phoneOrName else findContactNumber(phoneOrName)
        if (number.isNullOrBlank()) {
            return false to "Contact '$phoneOrName' not found or missing READ_CONTACTS permission"
        }
        return try {
            val hasCallPerm = context.checkSelfPermission(android.Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            val action = if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
            val intent = Intent(action, Uri.parse("tel:${Uri.encode(number)}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true to if (hasCallPerm) "Calling $number" else "Opened dialer for $number"
        } catch (e: Exception) {
            false to "Call failed: ${e.message}"
        }
    }

    @Suppress("DEPRECATION")
    fun sendSms(phoneOrName: String, message: String): Pair<Boolean, String> {
        val number = if (phoneOrName.any { it.isDigit() }) phoneOrName else findContactNumber(phoneOrName)
        if (number.isNullOrBlank()) {
            return false to "Contact '$phoneOrName' not found"
        }
        return try {
            if (context.checkSelfPermission(android.Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
                val sms = context.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
                val parts = sms.divideMessage(message)
                sms.sendMultipartTextMessage(number, null, parts, null, null)
                true to "SMS sent to $number"
            } else {
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}")).apply {
                    putExtra("sms_body", message)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true to "Opened SMS composer for $number"
            }
        } catch (e: Exception) {
            false to "SMS failed: ${e.message}"
        }
    }

    fun setAlarm(hour: Int, minute: Int, label: String = "Babymomo Alarm"): Pair<Boolean, String> {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
                putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to String.format("Alarm set for %02d:%02d", hour, minute)
        } catch (e: Exception) {
            false to "Set alarm failed: ${e.message}"
        }
    }

    fun setTimer(minutes: Int, label: String = "Babymomo Timer"): Pair<Boolean, String> {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, (minutes * 60).coerceAtLeast(1))
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "Timer set for $minutes minute(s)"
        } catch (e: Exception) {
            false to "Set timer failed: ${e.message}"
        }
    }

    fun setVolume(percent: Int): Pair<Boolean, String> {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val target = (max * percent.coerceIn(0, 100)) / 100
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            true to "Media volume set to ${percent.coerceIn(0, 100)}%"
        } catch (e: Exception) {
            false to "Volume error: ${e.message}"
        }
    }

    fun setBrightness(percent: Int): Pair<Boolean, String> {
        return try {
            if (!Settings.System.canWrite(context)) {
                return false to "Missing WRITE_SETTINGS permission for brightness"
            }
            val value = (percent.coerceIn(0, 100) * 255) / 100
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            true to "Brightness set to ${percent.coerceIn(0, 100)}%"
        } catch (e: Exception) {
            false to "Brightness error: ${e.message}"
        }
    }

    fun mediaControl(command: String): Pair<Boolean, String> {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val keyCode = when (command.lowercase()) {
            "play_pause", "toggle", "pause", "play" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return false to "Unknown media command: $command"
        }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return true to "Media $command dispatched"
    }

    fun setClipboard(text: String): Pair<Boolean, String> {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Babymomo", text))
            true to "Copied to clipboard"
        } catch (e: Exception) {
            Log.e(TAG, "Clipboard error", e)
            false to "Clipboard error: ${e.message}"
        }
    }

    fun getClipboard(): String {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
}
