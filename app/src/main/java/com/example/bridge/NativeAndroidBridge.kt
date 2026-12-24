package com.example.bridge

/**
 * Architectural contract defining how JARVIS commands connect to real Android OS
 * integrations (`PackageManager`, Intents, `AccessibilityService`, `NotificationListenerService`,
 * `Telephony.Sms`, `ForegroundService`, and real `Termux` RUN_COMMAND).
 *
 * Sensitive actions (sending SMS/messages, locking screen, or deleting files) MUST
 * always require explicit user confirmation before execution.
 */
enum class NativeBridgeCapability(
  val featureName: String,
  val requiredAndroidPermissionOrService: String,
  val prototypeStatus: String,
  val requiresConfirmation: Boolean = false,
) {
  SPEECH_RECOGNITION(
    featureName = "Voice Input (Bengali bn-BD & English)",
    requiredAndroidPermissionOrService = "android.permission.RECORD_AUDIO + SpeechRecognizer",
    prototypeStatus = "ACTIVE (Real Android SpeechRecognizer / AudioRecord)",
  ),
  DEVICE_TELEMETRY(
    featureName = "Battery, Network, Storage & RAM",
    requiredAndroidPermissionOrService = "BatteryManager, ConnectivityManager, StatFs, ActivityManager",
    prototypeStatus = "ACTIVE (Live Android Hardware Telemetry)",
  ),
  TEXT_TO_SPEECH(
    featureName = "Automatic Female AI Voice (Gemini 3.1 Flash TTS) & Optional Cloned Voice Proxy",
    requiredAndroidPermissionOrService = "Firebase AI Logic (gemini-3.1-flash-tts-preview via App Check) / Optional HTTPS Voice Proxy (System TTS Disabled)",
    prototypeStatus = "PENDING VOICE ENROLLMENT FOR CUSTOM CLONE • GEMINI AI VOICE AUTO-ACTIVE (No default/system fallback allowed)",
  ),
  APP_AUTOMATION(
    featureName = "Launch Installed Apps & System Navigation",
    requiredAndroidPermissionOrService = "PackageManager LAUNCHER Intents + JarvisAccessibilityService",
    prototypeStatus = "ACTIVE (Real App Launch + Accessibility Global Navigation when enabled)",
    requiresConfirmation = false,
  ),
  NOTIFICATIONS_AND_SMS(
    featureName = "Read Notifications & Send/Read SMS",
    requiredAndroidPermissionOrService = "JarvisNotificationListenerService + READ_SMS / SEND_SMS + CONFIRMATION GATE",
    prototypeStatus = "ACTIVE + CONFIRMATION GATE (Requires owner permission grant)",
    requiresConfirmation = true,
  ),
  FILE_MUTATION(
    featureName = "File Manager Access & Private Workspace Files",
    requiredAndroidPermissionOrService = "ACTION_OPEN_DOCUMENT + App Private Files Dir + CONFIRMATION GATE",
    prototypeStatus = "ACTIVE + CONFIRMATION GATE (Sandboxed file operations)",
    requiresConfirmation = true,
  ),
  DEVICE_CONTROLS(
    featureName = "Volume, Flashlight & Screen Hardware Controls",
    requiredAndroidPermissionOrService = "AudioManager + CameraManager.setTorchMode + DisplayMetrics",
    prototypeStatus = "ACTIVE (Real Android Hardware Control)",
  ),
  BACKGROUND_SERVICE(
    featureName = "Background Foreground Service & Boot Readiness",
    requiredAndroidPermissionOrService = "JarvisForegroundService (dataSync) + BOOT_COMPLETED",
    prototypeStatus = "ACTIVE (Owner-controlled persistent status & network telemetry)",
  ),
  TERMUX_AUTOMATION(
    featureName = "Termux Script Execution (RUN_COMMAND)",
    requiredAndroidPermissionOrService = "com.termux + com.termux.permission.RUN_COMMAND (allow-external-apps=true)",
    prototypeStatus = "ACTIVE IF TERMUX AUTHORIZED (Honest Unsupported/Permission feedback otherwise)",
  ),
}

interface PhoneAutomationBridge {
  fun openApp(packageOrAppName: String): Boolean
  fun goHome(): Boolean
  fun searchYouTube(query: String): Boolean
  fun draftMessage(app: String, recipient: String, message: String): Boolean
  fun sendMessageConfirmed(app: String, recipient: String, message: String): Boolean
  fun openCodeEditor(filename: String, content: String): Boolean
  fun deleteFileConfirmed(filename: String): Boolean
}
