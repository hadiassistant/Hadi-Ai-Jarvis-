package com.example.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CapturedDeviceNotification(
  val key: String,
  val packageName: String,
  val appLabel: String,
  val title: String,
  val text: String,
  val timeLabel: String,
  val isSmsLike: Boolean,
)

/**
 * Real Android NotificationListenerService capturing active notifications in memory
 * only when the user explicitly grants Notification Access in Android Settings.
 */
class JarvisNotificationListenerService : NotificationListenerService() {
  override fun onListenerConnected() {
    super.onListenerConnected()
    activeServiceRef = WeakReference(this)
    refreshActiveList()
  }

  override fun onListenerDisconnected() {
    activeServiceRef = null
    super.onListenerDisconnected()
  }

  override fun onDestroy() {
    if (activeServiceRef?.get() === this) {
      activeServiceRef = null
    }
    super.onDestroy()
  }

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    super.onNotificationPosted(sbn)
    refreshActiveList()
  }

  override fun onNotificationRemoved(sbn: StatusBarNotification?) {
    super.onNotificationRemoved(sbn)
    refreshActiveList()
  }

  private fun refreshActiveList() {
    try {
      val ownPackage = packageName
      val list = activeNotifications?.take(20).orEmpty().mapNotNull { sbn ->
        val pkg = sbn.packageName.orEmpty()
        if (pkg == ownPackage) return@mapNotNull null
        val extras = sbn.notification?.extras ?: return@mapNotNull null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val rawBody =
          extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
            .ifBlank { extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty() }
        if (title.isBlank() && rawBody.isBlank()) return@mapNotNull null
        val label =
          try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
          } catch (_: Throwable) {
            pkg.substringAfterLast('.')
          }
        val smsLike =
          "messaging" in pkg.lowercase() ||
            "mms" in pkg.lowercase() ||
            "sms" in pkg.lowercase() ||
            "messages" in label.lowercase()
        val time =
          SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(sbn.postTime))
        CapturedDeviceNotification(
          key = sbn.key,
          packageName = pkg,
          appLabel = label,
          title = title.ifBlank { label },
          text = rawBody,
          timeLabel = time,
          isSmsLike = smsLike,
        )
      }
      _notifications.value = list
    } catch (_: Throwable) {
    }
  }

  companion object {
    private val _notifications = MutableStateFlow<List<CapturedDeviceNotification>>(emptyList())
    val notifications: StateFlow<List<CapturedDeviceNotification>> = _notifications.asStateFlow()

    @Volatile private var activeServiceRef: WeakReference<JarvisNotificationListenerService>? = null

    fun refreshNow() {
      activeServiceRef?.get()?.refreshActiveList()
    }
  }
}
