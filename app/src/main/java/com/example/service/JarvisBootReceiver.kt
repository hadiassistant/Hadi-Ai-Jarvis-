package com.example.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity

/**
 * Handles post-reboot Always Listening readiness honestly within Android 14+ OS rules:
 * - On Android 14+ (API 34+), the OS prohibits starting `FOREGROUND_SERVICE_TYPE_MICROPHONE`
 *   directly from `BOOT_COMPLETED`. In that case we record a pending resume flag and show a
 *   tap-to-resume notification so opening JARVIS restores listening cleanly.
 * - On Android 13 and below, attempts to start the service directly when authorized.
 */
class JarvisBootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context?, intent: Intent?) {
    if (context == null || intent?.action != Intent.ACTION_BOOT_COMPLETED) return
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val bgEnabled = prefs.getBoolean(KEY_BG_SERVICE_ENABLED, false)
    val startOnBoot = prefs.getBoolean(KEY_START_ON_BOOT, false)
    if (!bgEnabled || !startOnBoot) return

    val hasMic =
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    if (!hasMic) return

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      prefs.edit().putBoolean(KEY_PENDING_RESUME_AFTER_BOOT, true).apply()
      postResumePromptNotification(context)
    } else {
      try {
        val restoredMode = getPersistedOperatingMode(context)
        JarvisForegroundService.start(
          context = context,
          continuousCommandMode = restoredMode == ListeningOperatingMode.CONTINUOUS_COMMAND,
          operatingMode = restoredMode,
        )
      } catch (_: Throwable) {
        prefs.edit().putBoolean(KEY_PENDING_RESUME_AFTER_BOOT, true).apply()
        postResumePromptNotification(context)
      }
    }
  }

  private fun postResumePromptNotification(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) {
      return
    }
    try {
      val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        nm.createNotificationChannel(
          NotificationChannel(
            JarvisForegroundService.CHANNEL_ID,
            "JARVIS Always Listening Microphone",
            NotificationManager.IMPORTANCE_LOW,
          )
        )
      }
      val openIntent =
        Intent(context, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
      val openPending =
        PendingIntent.getActivity(
          context,
          109,
          openIntent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      val notif =
        NotificationCompat.Builder(context, JarvisForegroundService.CHANNEL_ID)
          .setSmallIcon(android.R.drawable.ic_btn_speak_now)
          .setContentTitle("JARVIS Ready After Reboot")
          .setContentText("Tap to resume Always Listening (Android 14+ requires tap after boot)")
          .setAutoCancel(true)
          .setContentIntent(openPending)
          .build()
      nm.notify(7043, notif)
    } catch (_: Throwable) {
    }
  }

  companion object {
    const val PREFS_NAME = "jarvis_boot_prefs"
    const val KEY_BG_SERVICE_ENABLED = "bg_service_enabled"
    const val KEY_START_ON_BOOT = "start_on_boot"
    const val KEY_PENDING_RESUME_AFTER_BOOT = "pending_resume_after_boot"
    const val KEY_OPERATING_MODE = "operating_mode"

    fun consumePendingResumeAfterBoot(context: Context): Boolean {
      val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      val pending = prefs.getBoolean(KEY_PENDING_RESUME_AFTER_BOOT, false)
      if (pending) {
        prefs.edit().putBoolean(KEY_PENDING_RESUME_AFTER_BOOT, false).apply()
      }
      return pending
    }

    fun setBackgroundServicePersisted(context: Context, enabled: Boolean) {
      context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(KEY_BG_SERVICE_ENABLED, enabled)
        .apply()
    }

    fun setPersistedOperatingMode(context: Context, mode: ListeningOperatingMode) {
      val resolved = JarvisForegroundService.resolveBackgroundListeningMode(mode)
      context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_OPERATING_MODE, resolved.name)
        .apply()
    }

    fun getPersistedOperatingMode(context: Context): ListeningOperatingMode {
      val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getString(KEY_OPERATING_MODE, null)
      val parsed = ListeningOperatingMode.entries.firstOrNull { it.name == raw }
      return if (parsed == ListeningOperatingMode.WAKE_WORD) {
        ListeningOperatingMode.WAKE_WORD
      } else {
        ListeningOperatingMode.CONTINUOUS_COMMAND
      }
    }
  }
}
