package com.example.telemetry

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.view.Display
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.service.JarvisAccessibilityService
import com.example.service.JarvisForegroundService
import kotlin.math.roundToInt

enum class DevicePermissionStatus(val bnLabel: String) {
  GRANTED("অনুমোদিত (Granted)"),
  NOT_GRANTED("অনুমোদিত নয় (Not Granted)"),
  REQUIRES_MANUAL_ACTIVATION("ম্যানুয়াল সেটিংস (Requires Manual Activation)"),
  NOT_APPLICABLE("প্রযোজ্য নয় (Not Applicable)"),
}

data class LiveDeviceTelemetry(
  val batteryPercent: Int = 0,
  val batteryCharging: Boolean = false,
  val batteryChargeSource: String = "Battery",
  val batteryHealth: String = "Unknown",
  val batteryTempC: Float = 0f,
  val batteryAvailable: Boolean = false,
  val networkType: String = "Checking...",
  val networkConnected: Boolean = false,
  val networkDownMbps: Int = 0,
  val networkUpMbps: Int = 0,
  val networkSignalLabel: String = "Unavailable",
  val storageUsedGb: Float = 0f,
  val storageTotalGb: Float = 0f,
  val ramUsedGb: Float = 0f,
  val ramTotalGb: Float = 0f,
  val cpuCores: Int = Runtime.getRuntime().availableProcessors(),
  val cpuInfo: String = Build.SUPPORTED_ABIS?.firstOrNull() ?: "ARM",
  val displayRefreshHz: Int = 60,
  val screenResolution: String = "",
  val screenDensityDpi: Int = 0,
  val screenBrightnessPercent: Int = -1,
  val deviceModel: String = Build.MODEL ?: "Android",
  val osVersion: String = "Android ${Build.VERSION.RELEASE ?: ""}",
  val notificationListenerEnabled: Boolean = false,
  val accessibilityEnabled: Boolean = false,
  val contactsPermissionGranted: Boolean = false,
  val readSmsGranted: Boolean = false,
  val sendSmsGranted: Boolean = false,
  val fileAccessGranted: Boolean = false,
  val locationGranted: Boolean = false,
  val cameraGranted: Boolean = false,
  val postNotificationsGranted: Boolean = false,
  val batteryOptimizationIgnored: Boolean = false,
  val foregroundServiceActive: Boolean = false,
  val hasTelephonyHardware: Boolean = true,
  val hasCameraHardware: Boolean = true,
  val hasFlashHardware: Boolean = false,
  val termuxInstalled: Boolean = false,
  val termuxRunCommandGranted: Boolean = false,
) {
  val smsGranted: Boolean
    get() = readSmsGranted && sendSmsGranted
}

/**
 * Reads genuine Android hardware, network, CPU, display refresh rate, and permission telemetry.
 */
object AndroidDeviceTelemetryReader {
  fun readSnapshot(context: Context): LiveDeviceTelemetry {
    val batteryIntent =
      try {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
      } catch (_: Throwable) {
        null
      }

    var batteryPercent = 0
    var batteryCharging = false
    var chargeSource = "On Battery"
    var batteryHealth = "Unavailable"
    var batteryTempC = 0f
    var batteryAvailable = false

    if (batteryIntent != null) {
      val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
      val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
      if (level >= 0 && scale > 0) {
        batteryPercent = ((level * 100f) / scale).roundToInt().coerceIn(0, 100)
        batteryAvailable = true
      }
      val status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
      batteryCharging =
        status == BatteryManager.BATTERY_STATUS_CHARGING ||
          status == BatteryManager.BATTERY_STATUS_FULL

      val plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
      chargeSource =
        when {
          status == BatteryManager.BATTERY_STATUS_FULL -> "Full • Plugged"
          plugged == BatteryManager.BATTERY_PLUGGED_AC -> "Charging (AC)"
          plugged == BatteryManager.BATTERY_PLUGGED_USB -> "Charging (USB)"
          plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless Charge"
          batteryCharging -> "Charging"
          else -> "Discharging"
        }

      batteryHealth =
        when (batteryIntent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)) {
          BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
          BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
          BatteryManager.BATTERY_HEALTH_DEAD -> "Degraded"
          BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage"
          BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
          else -> "Nominal"
        }

      val tempTenths = batteryIntent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
      batteryTempC = tempTenths / 10f
    }

    if (!batteryAvailable) {
      try {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val cap = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: Int.MIN_VALUE
        if (cap in 0..100) {
          batteryPercent = cap
          batteryAvailable = true
          batteryCharging = bm?.isCharging == true
          chargeSource = if (batteryCharging) "Charging" else "Discharging"
          batteryHealth = "Nominal"
        }
      } catch (_: Throwable) {
      }
    }

    var networkType = "Offline"
    var networkConnected = false
    var downMbps = 0
    var upMbps = 0
    var signalLabel = "No Link"

    try {
      val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
      val activeNet = cm?.activeNetwork
      val caps = if (activeNet != null) cm.getNetworkCapabilities(activeNet) else null
      if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
        networkConnected = true
        networkType =
          when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
          }
        downMbps = (caps.linkDownstreamBandwidthKbps / 1000f).roundToInt().coerceAtLeast(1)
        upMbps = (caps.linkUpstreamBandwidthKbps / 1000f).roundToInt().coerceAtLeast(1)

        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        signalLabel =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            caps.signalStrength != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED
          ) {
            "${caps.signalStrength} dBm"
          } else if (validated) {
            "Validated Link"
          } else {
            "Connected"
          }
      }
    } catch (_: Throwable) {
      networkType = "Unavailable"
    }

    var storageUsedGb = 0f
    var storageTotalGb = 0f
    try {
      val stat = StatFs(Environment.getDataDirectory().path)
      val totalBytes = stat.blockCountLong * stat.blockSizeLong
      val availBytes = stat.availableBlocksLong * stat.blockSizeLong
      val bytesPerGb = 1024.0 * 1024.0 * 1024.0
      storageTotalGb = (totalBytes / bytesPerGb).toFloat()
      storageUsedGb = ((totalBytes - availBytes) / bytesPerGb).toFloat().coerceAtLeast(0f)
    } catch (_: Throwable) {
    }

    var ramUsedGb = 0f
    var ramTotalGb = 0f
    try {
      val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
      val memInfo = ActivityManager.MemoryInfo()
      am?.getMemoryInfo(memInfo)
      val bytesPerGb = 1024.0 * 1024.0 * 1024.0
      ramTotalGb = (memInfo.totalMem / bytesPerGb).toFloat()
      ramUsedGb = ((memInfo.totalMem - memInfo.availMem) / bytesPerGb).toFloat().coerceAtLeast(0f)
    } catch (_: Throwable) {
    }

    val refreshHz =
      try {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        (display?.refreshRate ?: 60f).roundToInt().coerceAtLeast(30)
      } catch (_: Throwable) {
        60
      }

    val dmMetrics =
      try {
        context.resources.displayMetrics
      } catch (_: Throwable) {
        null
      }
    val screenRes =
      if (dmMetrics != null && dmMetrics.widthPixels > 0 && dmMetrics.heightPixels > 0) {
        "${dmMetrics.widthPixels}x${dmMetrics.heightPixels}"
      } else {
        ""
      }
    val screenDpi = dmMetrics?.densityDpi ?: 0
    val brightnessPct =
      try {
        val rawBrightness =
          Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        if (rawBrightness in 0..255) ((rawBrightness * 100f) / 255f).roundToInt().coerceIn(0, 100)
        else -1
      } catch (_: Throwable) {
        -1
      }

    val cpuLabel =
      buildString {
        append("${Runtime.getRuntime().availableProcessors()} Cores • ")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && Build.SOC_MODEL.isNotBlank() && Build.SOC_MODEL != Build.UNKNOWN) {
          append(Build.SOC_MODEL)
        } else {
          append(Build.HARDWARE ?: Build.SUPPORTED_ABIS?.firstOrNull() ?: "ARM64")
        }
      }

    val notifEnabled =
      try {
        context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
      } catch (_: Throwable) {
        false
      }

    val contactsGranted = hasPerm(context, Manifest.permission.READ_CONTACTS)
    val readSmsGranted = hasPerm(context, Manifest.permission.READ_SMS)
    val sendSmsGranted = hasPerm(context, Manifest.permission.SEND_SMS)
    val cameraGranted = hasPerm(context, Manifest.permission.CAMERA)
    val locationGranted =
      hasPerm(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
        hasPerm(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    val postNotificationsGranted =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        hasPerm(context, Manifest.permission.POST_NOTIFICATIONS)
      } else true

    val fileAccessGranted =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        try {
          Environment.isExternalStorageManager()
        } catch (_: Throwable) {
          false
        }
      } else {
        hasPerm(context, Manifest.permission.READ_EXTERNAL_STORAGE)
      }

    val batteryOptIgnored =
      try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
      } catch (_: Throwable) {
        false
      }

    val pm = context.packageManager
    val hasTelephony =
      try {
        pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
      } catch (_: Throwable) {
        true
      }
    val hasCamera =
      try {
        pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
      } catch (_: Throwable) {
        true
      }
    val hasFlash =
      try {
        pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
      } catch (_: Throwable) {
        false
      }
    val termuxInstalled =
      try {
        pm.getLaunchIntentForPackage("com.termux") != null
      } catch (_: Throwable) {
        false
      }
    val termuxRunCommandGranted =
      hasPerm(context, "com.termux.permission.RUN_COMMAND")

    return LiveDeviceTelemetry(
      batteryPercent = batteryPercent,
      batteryCharging = batteryCharging,
      batteryChargeSource = chargeSource,
      batteryHealth = batteryHealth,
      batteryTempC = batteryTempC,
      batteryAvailable = batteryAvailable,
      networkType = networkType,
      networkConnected = networkConnected,
      networkDownMbps = downMbps,
      networkUpMbps = upMbps,
      networkSignalLabel = signalLabel,
      storageUsedGb = storageUsedGb,
      storageTotalGb = storageTotalGb,
      ramUsedGb = ramUsedGb,
      ramTotalGb = ramTotalGb,
      cpuCores = Runtime.getRuntime().availableProcessors(),
      cpuInfo = cpuLabel,
      displayRefreshHz = refreshHz,
      screenResolution = screenRes,
      screenDensityDpi = screenDpi,
      screenBrightnessPercent = brightnessPct,
      notificationListenerEnabled = notifEnabled,
      accessibilityEnabled = JarvisAccessibilityService.isEnabled(context),
      contactsPermissionGranted = contactsGranted,
      readSmsGranted = readSmsGranted,
      sendSmsGranted = sendSmsGranted,
      fileAccessGranted = fileAccessGranted,
      locationGranted = locationGranted,
      cameraGranted = cameraGranted,
      postNotificationsGranted = postNotificationsGranted,
      batteryOptimizationIgnored = batteryOptIgnored,
      foregroundServiceActive = JarvisForegroundService.isRunning.value,
      hasTelephonyHardware = hasTelephony,
      hasCameraHardware = hasCamera,
      hasFlashHardware = hasFlash,
      termuxInstalled = termuxInstalled,
      termuxRunCommandGranted = termuxRunCommandGranted,
    )
  }

  private fun hasPerm(context: Context, permission: String): Boolean =
    try {
      ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
      false
    }
}
