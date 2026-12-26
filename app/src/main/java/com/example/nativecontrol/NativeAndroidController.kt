package com.example.nativecontrol

import android.Manifest
import android.app.DownloadManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.example.bridge.PhoneAutomationBridge
import com.example.model.LiveSmsItem
import com.example.model.ScreenSnapshotSummary
import com.example.service.JarvisAccessibilityService
import com.example.service.SearchExecutionResult
import com.example.service.SearchFailureReason
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NativeActionResult(
  val succeeded: Boolean,
  val message: String,
  val missingPermissionHint: String? = null,
  val ambiguousCandidates: List<InstalledAppEntry> = emptyList(),
  val launchedAppLabel: String? = null,
  val launchedPackageName: String? = null,
)

/**
 * Real Android native device integration layer for JARVIS Private Personal Edition.
 * Uses Android Intents, dynamic [InstalledAppRegistry] launcher resolution, AccessibilityService,
 * ClipboardManager, ContactsContract, Telephony SMS, Termux RUN_COMMAND + PendingIntent
 * result receiver, File Manager intents, and Settings.
 */
class NativeAndroidController(
  private val context: Context,
  val appRegistry: InstalledAppRegistry = InstalledAppRegistry(context),
) : PhoneAutomationBridge {
  private val appPackageMap =
    mapOf(
      "youtube" to listOf("com.google.android.youtube"),
      "telegram" to listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"),
      "termux" to listOf("com.termux"),
      "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
      "facebook" to listOf("com.facebook.katana", "com.facebook.lite"),
      "messenger" to listOf("com.facebook.orca", "com.facebook.mlite"),
      "chrome" to listOf("com.android.chrome"),
      "settings" to listOf("com.android.settings"),
      "messages" to listOf("com.google.android.apps.messaging", "com.android.mms"),
      "sms" to listOf("com.google.android.apps.messaging", "com.android.mms"),
      "files" to listOf("com.google.android.documentsui", "com.android.documentsui"),
    )

  override fun openApp(packageOrAppName: String): Boolean = launchApp(packageOrAppName).succeeded

  override fun goHome(): Boolean = performGlobalHome().succeeded

  override fun searchYouTube(query: String): Boolean = searchYouTubeOnDevice(query).succeeded

  override fun draftMessage(app: String, recipient: String, message: String): Boolean {
    val normApp = app.trim().lowercase()
    return if ("sms" in normApp || "message" in normApp) {
      openSmsComposer(recipient, message).succeeded
    } else if ("telegram" in normApp || "whatsapp" in normApp) {
      val targetPkg = resolveFirstInstalledPackage(normApp)
      val shareIntent =
        Intent(Intent.ACTION_SEND).apply {
          type = "text/plain"
          putExtra(Intent.EXTRA_TEXT, message)
          if (targetPkg != null) setPackage(targetPkg)
        }
      if (message.isNotBlank() && shareIntent.resolveActivity(context.packageManager) != null) {
        startIntentSafe(shareIntent, "Opened $app with prepared draft").succeeded
      } else {
        launchApp(app).succeeded
      }
    } else {
      openSmsComposer(recipient, message).succeeded
    }
  }

  override fun sendMessageConfirmed(app: String, recipient: String, message: String): Boolean {
    val normApp = app.trim().lowercase()
    return if ("sms" in normApp || "message" in normApp) {
      sendSmsConfirmed(recipient, message).succeeded
    } else {
      draftMessage(app, recipient, message)
    }
  }

  override fun openCodeEditor(filename: String, content: String): Boolean {
    val cleanName = sanitizePrivateFilename(filename)
    return try {
      File(context.filesDir, cleanName).writeText(content)
      if (resolveFirstInstalledPackage("termux") != null) {
        launchApp("termux").succeeded
      } else {
        true
      }
    } catch (_: Throwable) {
      false
    }
  }

  override fun deleteFileConfirmed(filename: String): Boolean {
    val cleanName = sanitizePrivateFilename(filename)
    if (cleanName == PROTECTED_STATE_FILENAME) return false
    return try {
      val target = File(context.filesDir, cleanName)
      target.exists() && target.delete()
    } catch (_: Throwable) {
      false
    }
  }

  fun launchApp(appName: String): NativeActionResult {
    val norm = normalizeAppQuery(appName)
    if (norm == "settings") {
      return startIntentSafe(Intent(Settings.ACTION_SETTINGS), "Opened Android Settings")
    }
    if (norm == "camera") {
      return startIntentSafe(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), "Opened Camera")
    }
    if (norm == "phone" || norm == "dialer") {
      return startIntentSafe(Intent(Intent.ACTION_DIAL), "Opened Phone Dialer")
    }
    if (norm == "files" || norm == "file manager") {
      return openFileManager()
    }

    val pm = context.packageManager

    // 1. Primary path: dynamic registry of ALL launchable apps exposed by Android PackageManager
    val matchResult = appRegistry.findBestMatch(appName)
    when (matchResult) {
      is AppMatchResult.ExactMatch -> return launchResolvedEntry(matchResult.app)
      is AppMatchResult.SingleBestMatch -> return launchResolvedEntry(matchResult.app)
      is AppMatchResult.Ambiguous -> {
        val names = matchResult.candidates.joinToString(", ") { it.label }
        return NativeActionResult(
          succeeded = false,
          message = "Multiple matching apps found for \"$appName\": $names. Please specify which one to open.",
          ambiguousCandidates = matchResult.candidates,
        )
      }
      is AppMatchResult.NotFound -> Unit
    }

    // 2. Fallback: explicit package name (e.g., "com.openai.chatgpt") or known package alias
    val directPkg = norm.takeIf { '.' in it && !it.contains(' ') }
    if (directPkg != null) {
      pm.getLaunchIntentForPackage(directPkg)?.let { intent ->
        return startLaunchIntent(intent, appName, directPkg)
      }
    }
    val mappedPackages = appPackageMap.entries.firstOrNull { it.key == norm || it.key in norm }?.value.orEmpty()
    for (pkg in mappedPackages) {
      pm.getLaunchIntentForPackage(pkg)?.let { intent ->
        return startLaunchIntent(intent, appName, pkg)
      }
    }

    // Honest failure: never launch an unrelated substitute app
    return NativeActionResult(
      succeeded = false,
      message = "$appName is not installed on this Android device.",
    )
  }

  private fun launchResolvedEntry(entry: InstalledAppEntry): NativeActionResult {
    val pm = context.packageManager
    val comp = entry.componentName
    if (comp != null) {
      val explicit =
        Intent(Intent.ACTION_MAIN).apply {
          addCategory(Intent.CATEGORY_LAUNCHER)
          component = comp
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
      try {
        context.startActivity(explicit)
        return NativeActionResult(
          succeeded = true,
          message = "Launched ${entry.label} on your Android phone",
          launchedAppLabel = entry.label,
          launchedPackageName = entry.packageName,
        )
      } catch (_: Throwable) {
        // Fall through to getLaunchIntentForPackage
      }
    }
    val fallback = pm.getLaunchIntentForPackage(entry.packageName)
    return if (fallback != null) {
      startLaunchIntent(fallback, entry.label, entry.packageName)
    } else {
      NativeActionResult(false, "Could not obtain a launch intent for ${entry.label} (${entry.packageName}).")
    }
  }

  private fun startLaunchIntent(intent: Intent, label: String, pkg: String): NativeActionResult {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    return try {
      context.startActivity(intent)
      NativeActionResult(
        succeeded = true,
        message = "Launched $label on your Android phone",
        launchedAppLabel = label,
        launchedPackageName = pkg,
      )
    } catch (e: Exception) {
      NativeActionResult(false, "Failed to launch $label: ${e.localizedMessage}")
    }
  }

  fun queryInstalledLauncherApps(): List<InstalledAppEntry> = appRegistry.refresh()

  fun getCurrentForegroundPackage(): String = JarvisAccessibilityService.currentForegroundPackage.value

  private fun resolveFirstInstalledPackage(appKey: String): String? {
    val candidates = appPackageMap[appKey] ?: return null
    val pm = context.packageManager
    return candidates.firstOrNull { pkg -> pm.getLaunchIntentForPackage(pkg) != null }
  }

  fun openFileManager(): NativeActionResult {
    val docIntent =
      Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    if (docIntent.resolveActivity(context.packageManager) != null) {
      return startIntentSafe(docIntent, "Opened Android Document & File Explorer")
    }
    val downloadsIntent =
      Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    if (downloadsIntent.resolveActivity(context.packageManager) != null) {
      return startIntentSafe(downloadsIntent, "Opened Android Downloads Manager")
    }
    val localFiles = listAppPrivateFiles()
    return NativeActionResult(
      succeeded = true,
      message =
        if (localFiles.isEmpty()) "No private workspace files stored yet."
        else "Private JARVIS files: ${localFiles.joinToString(", ")}",
    )
  }

  fun listAppPrivateFiles(): List<String> {
    return try {
      context.filesDir
        .listFiles()
        ?.map { it.name }
        ?.filterNot { it == PROTECTED_STATE_FILENAME }
        .orEmpty()
    } catch (_: Throwable) {
      emptyList()
    }
  }

  fun searchYouTubeOnDevice(query: String): NativeActionResult {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) {
      return NativeActionResult(false, "Cannot search YouTube with an empty query.")
    }
    if (!isYouTubeInstalled()) {
      return NativeActionResult(
        succeeded = false,
        message = "YouTube is not installed on this Android device. I will not open an unrelated app or browser substitute.",
      )
    }
    val launchRes = launchApp("youtube")
    if (!launchRes.succeeded) {
      return NativeActionResult(
        succeeded = false,
        message = "Could not open the installed YouTube app: ${launchRes.message}",
      )
    }
    if (!JarvisAccessibilityService.isEnabled(context)) {
      copyToClipboard("JARVIS YouTube Search", cleanQuery)
      return NativeActionResult(
        succeeded = false,
        message =
          "Opened YouTube, but Accessibility Service is disabled so I cannot tap Search, type \"$cleanQuery\", verify the text, and submit Search inside YouTube. ${JarvisAccessibilityService.ACCESSIBILITY_ENABLE_INSTRUCTIONS_EN} Copied \"$cleanQuery\" to clipboard.",
        missingPermissionHint = "ACCESSIBILITY",
        launchedAppLabel = "YouTube",
        launchedPackageName = YOUTUBE_PACKAGE,
      )
    }
    return NativeActionResult(
      succeeded = false,
      message =
        "Opened YouTube for \"$cleanQuery\". Run the verified Accessibility search step to focus the search field, confirm text entry, and submit Search inside YouTube.",
      launchedAppLabel = "YouTube",
      launchedPackageName = YOUTUBE_PACKAGE,
    )
  }

  /**
   * Executes the exact 10-step YouTube search workflow inside the real installed YouTube app:
   * 1) Verify YouTube is installed (never substitute browser search).
   * 2) Open YouTube if not already foreground.
   * 3) Require enabled Accessibility Service (never pretend enabled).
   * 4) Wait until com.google.android.youtube is actually in foreground.
   * 5) Detect visible Search button or search input field.
   * 6) Open Search interface if needed.
   * 7) Focus search input (requesting Android soft keyboard naturally).
   * 8) Type requested text into the actual field.
   * 9) Verify the requested text actually appears in the field.
   * 10) Submit Search via ACTION_IME_ENTER or visible Search button & report honestly.
   */
  suspend fun executeVerifiedYouTubeSearch(query: String): NativeActionResult {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) {
      return NativeActionResult(false, "Cannot search YouTube with an empty query.")
    }
    if (!isYouTubeInstalled()) {
      return resolveYouTubeSearchOutcome(
        query = cleanQuery,
        isYouTubeInstalled = false,
        isAccessibilityEnabled = JarvisAccessibilityService.isEnabled(context),
        launchSucceeded = false,
        searchResult = null,
      )
    }

    val alreadyForeground =
      getCurrentForegroundPackage().equals(YOUTUBE_PACKAGE, ignoreCase = true)
    val launchSucceeded =
      if (alreadyForeground) {
        true
      } else {
        launchApp("youtube").succeeded
      }

    if (!launchSucceeded) {
      return resolveYouTubeSearchOutcome(
        query = cleanQuery,
        isYouTubeInstalled = true,
        isAccessibilityEnabled = JarvisAccessibilityService.isEnabled(context),
        launchSucceeded = false,
        searchResult = null,
      )
    }

    val a11yEnabled = JarvisAccessibilityService.isEnabled(context)
    if (!a11yEnabled) {
      copyToClipboard("JARVIS YouTube Search", cleanQuery)
      return resolveYouTubeSearchOutcome(
        query = cleanQuery,
        isYouTubeInstalled = true,
        isAccessibilityEnabled = false,
        launchSucceeded = true,
        searchResult = null,
      )
    }

    val searchResult =
      JarvisAccessibilityService.performVerifiedSearch(
        query = cleanQuery,
        expectedPackage = YOUTUBE_PACKAGE,
        submitSearch = true,
        maxWaitMs = 4_800L,
      )
    if (!searchResult.succeeded) {
      copyToClipboard("JARVIS YouTube Search", cleanQuery)
    }
    return resolveYouTubeSearchOutcome(
      query = cleanQuery,
      isYouTubeInstalled = true,
      isAccessibilityEnabled = true,
      launchSucceeded = true,
      searchResult = searchResult,
    )
  }

  suspend fun executeVerifiedInAppSearch(
    query: String,
    expectedPackage: String = "",
    submitSearch: Boolean = true,
  ): NativeActionResult {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) {
      return NativeActionResult(false, "Cannot search with empty text.")
    }
    if (JarvisAccessibilityService.isForegroundPackageProtected()) {
      return NativeActionResult(false, "Blocked on protected banking/payment/authentication screen for security.")
    }
    if (!JarvisAccessibilityService.isEnabled(context)) {
      copyToClipboard("JARVIS Search", cleanQuery)
      return NativeActionResult(
        succeeded = false,
        message =
          "Accessibility Service is disabled. ${JarvisAccessibilityService.ACCESSIBILITY_ENABLE_INSTRUCTIONS_EN} Copied \"$cleanQuery\" to clipboard.",
        missingPermissionHint = "ACCESSIBILITY",
      )
    }
    val res =
      JarvisAccessibilityService.performVerifiedSearch(
        query = cleanQuery,
        expectedPackage = expectedPackage,
        submitSearch = submitSearch,
        maxWaitMs = 2_600L,
      )
    if (!res.succeeded) {
      copyToClipboard("JARVIS Search", cleanQuery)
      return NativeActionResult(
        succeeded = false,
        message = "${res.detail} Copied \"$cleanQuery\" to clipboard.",
        missingPermissionHint =
          if (res.failureReason == SearchFailureReason.ACCESSIBILITY_DISABLED) "ACCESSIBILITY" else null,
      )
    }
    return NativeActionResult(
      succeeded = true,
      message = res.detail,
      launchedPackageName = res.foregroundPackage.ifBlank { null },
    )
  }

  private fun isYouTubeInstalled(): Boolean {
    val pm = context.packageManager
    if (pm.getLaunchIntentForPackage(YOUTUBE_PACKAGE) != null) return true
    val matched = appRegistry.findBestMatch("youtube")
    return when (matched) {
      is AppMatchResult.ExactMatch -> matched.app.packageName.equals(YOUTUBE_PACKAGE, ignoreCase = true)
      is AppMatchResult.SingleBestMatch -> matched.app.packageName.equals(YOUTUBE_PACKAGE, ignoreCase = true)
      else -> false
    }
  }

  fun openUrl(url: String, label: String = "URL"): NativeActionResult {
    val intent =
      Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    return startIntentSafe(intent, "Opened $label")
  }

  fun openWifiControls(): NativeActionResult {
    val intent =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
      } else {
        Intent(Settings.ACTION_WIFI_SETTINGS)
      }
    return startIntentSafe(
      intent,
      "Opened Android Wi-Fi & Internet panel (Android requires user confirmation to toggle Wi-Fi)",
    )
  }

  fun performGlobalBack(): NativeActionResult {
    if (JarvisAccessibilityService.performBack()) {
      return NativeActionResult(true, "Executed Android Back navigation")
    }
    return NativeActionResult(
      succeeded = false,
      message = "Accessibility permission is needed for global Back navigation.",
      missingPermissionHint = "ACCESSIBILITY",
    )
  }

  fun performGlobalHome(): NativeActionResult {
    if (JarvisAccessibilityService.performHome()) {
      return NativeActionResult(true, "Returned to Android Home screen")
    }
    val homeIntent =
      Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    return startIntentSafe(homeIntent, "Navigated to Android Home screen")
  }

  fun performRecents(): NativeActionResult {
    if (JarvisAccessibilityService.performRecents()) {
      return NativeActionResult(true, "Opened Android Recent Apps switcher")
    }
    return NativeActionResult(
      succeeded = false,
      message = "Accessibility permission is needed to open Recent Apps.",
      missingPermissionHint = "ACCESSIBILITY",
    )
  }

  fun performLockScreen(): NativeActionResult {
    if (JarvisAccessibilityService.lockScreen()) {
      return NativeActionResult(true, "Locked Android screen")
    }
    return NativeActionResult(
      succeeded = false,
      message = "Accessibility permission (Android 9+) is required to lock the screen.",
      missingPermissionHint = "ACCESSIBILITY",
    )
  }

  fun performScroll(down: Boolean): NativeActionResult {
    val ok = if (down) JarvisAccessibilityService.scrollDown() else JarvisAccessibilityService.scrollUp()
    if (ok) {
      return NativeActionResult(true, if (down) "Scrolled screen down" else "Scrolled screen up")
    }
    return NativeActionResult(
      succeeded = false,
      message = "Accessibility permission is needed to scroll other apps.",
      missingPermissionHint = "ACCESSIBILITY",
    )
  }

  fun clickUiText(label: String): NativeActionResult {
    if (JarvisAccessibilityService.isForegroundPackageProtected()) {
      return NativeActionResult(false, "Blocked on protected banking/payment/authentication screen for security.")
    }
    if (JarvisAccessibilityService.clickUiElement(label)) {
      return NativeActionResult(true, "Clicked \"$label\" on screen")
    }
    val hint =
      if (!JarvisAccessibilityService.isEnabled(context)) {
        "Accessibility permission is required for UI element clicking."
      } else {
        val visible = JarvisAccessibilityService.readActiveScreenContent()?.clickableLabels?.take(5).orEmpty()
        if (visible.isNotEmpty()) {
          "Could not find \"$label\" on screen. Visible options include: ${visible.joinToString(", ")}."
        } else {
          "Could not find a clickable element matching \"$label\" on screen."
        }
      }
    return NativeActionResult(
      succeeded = false,
      message = hint,
      missingPermissionHint =
        if (!JarvisAccessibilityService.isEnabled(context)) "ACCESSIBILITY" else null,
    )
  }

  fun longPressUiText(label: String): NativeActionResult {
    if (JarvisAccessibilityService.isForegroundPackageProtected()) {
      return NativeActionResult(false, "Blocked on protected banking/payment/authentication screen for security.")
    }
    if (JarvisAccessibilityService.longPressUiElement(label)) {
      return NativeActionResult(true, "Long-pressed \"$label\" on screen")
    }
    return NativeActionResult(
      succeeded = false,
      message =
        if (!JarvisAccessibilityService.isEnabled(context)) {
          "Accessibility permission is required for long-press gestures."
        } else {
          "Could not find element matching \"$label\" for long-press."
        },
      missingPermissionHint =
        if (!JarvisAccessibilityService.isEnabled(context)) "ACCESSIBILITY" else null,
    )
  }

  fun clickSmartControl(controlKey: String): NativeActionResult {
    if (JarvisAccessibilityService.isForegroundPackageProtected()) {
      return NativeActionResult(false, "Blocked on protected banking/payment/authentication screen for security.")
    }
    if (!JarvisAccessibilityService.isEnabled(context)) {
      return NativeActionResult(
        succeeded = false,
        message = "Accessibility permission is required to operate controls inside the current app.",
        missingPermissionHint = "ACCESSIBILITY",
      )
    }
    if (JarvisAccessibilityService.clickSmartControl(controlKey)) {
      return NativeActionResult(true, "Opened \"$controlKey\" in the active app.")
    }
    val visible = JarvisAccessibilityService.readActiveScreenContent()?.clickableLabels?.take(5).orEmpty()
    val optionsText = if (visible.isNotEmpty()) " Visible controls: ${visible.joinToString(", ")}." else ""
    return NativeActionResult(
      succeeded = false,
      message = "Could not find a \"$controlKey\" control in the active app.$optionsText",
    )
  }

  fun clearTextOnScreen(fieldHint: String = ""): NativeActionResult {
    if (JarvisAccessibilityService.isForegroundPackageProtected()) {
      return NativeActionResult(false, "Blocked on protected banking/payment/authentication screen for security.")
    }
    if (!JarvisAccessibilityService.isEnabled(context)) {
      return NativeActionResult(
        succeeded = false,
        message = "Accessibility permission is required to clear text fields.",
        missingPermissionHint = "ACCESSIBILITY",
      )
    }
    return if (JarvisAccessibilityService.clearActiveText(fieldHint)) {
      NativeActionResult(true, "Cleared text from the active input field.")
    } else {
      NativeActionResult(false, "No editable non-password text field found to clear.")
    }
  }

  fun openSearchAndType(query: String): NativeActionResult {
    if (query.isBlank()) {
      return NativeActionResult(false, "Cannot search with empty text.")
    }
    if (JarvisAccessibilityService.isForegroundPackageProtected()) {
      return NativeActionResult(false, "Blocked on protected banking/payment/authentication screen for security.")
    }
    if (!JarvisAccessibilityService.isEnabled(context)) {
      copyToClipboard("JARVIS Search", query)
      return NativeActionResult(
        succeeded = false,
        message = "Accessibility permission is disabled. Copied \"$query\" to clipboard instead.",
        missingPermissionHint = "ACCESSIBILITY",
      )
    }
    return if (JarvisAccessibilityService.openSearchAndType(query)) {
      NativeActionResult(true, "Opened search field and entered \"$query\".")
    } else {
      copyToClipboard("JARVIS Search", query)
      NativeActionResult(
        succeeded = false,
        message = "Could not find a search field in the active app. Copied \"$query\" to clipboard.",
      )
    }
  }

  fun performSwipe(direction: String): NativeActionResult {
    val cleanDir = direction.trim().uppercase().ifBlank { "DOWN" }
    if (JarvisAccessibilityService.swipe(cleanDir)) {
      return NativeActionResult(true, "Swiped $cleanDir on screen")
    }
    return NativeActionResult(
      succeeded = false,
      message = "Accessibility permission is needed for screen swipes.",
      missingPermissionHint = "ACCESSIBILITY",
    )
  }

  fun inputTextOnScreen(text: String, fieldHint: String = ""): NativeActionResult {
    if (text.isBlank()) {
      return NativeActionResult(false, "Cannot insert blank text.")
    }
    if (JarvisAccessibilityService.isForegroundPackageProtected()) {
      return NativeActionResult(false, "Blocked on protected banking/payment/authentication screen for security.")
    }
    if (JarvisAccessibilityService.inputText(text, fieldHint)) {
      return NativeActionResult(true, "Entered text into active input field")
    }
    // Always preserve user text in clipboard so user can paste if target app blocks ACTION_SET_TEXT
    copyToClipboard("JARVIS Input", text)
    return NativeActionResult(
      succeeded = false,
      message =
        if (!JarvisAccessibilityService.isEnabled(context)) {
          "Accessibility permission is disabled. Copied text to clipboard instead."
        } else {
          "No active editable non-password field accepted Accessibility input. Copied text to clipboard so you can paste."
        },
      missingPermissionHint =
        if (!JarvisAccessibilityService.isEnabled(context)) "ACCESSIBILITY" else null,
    )
  }

  fun clickNthScreenItem(oneBasedIndex: Int): NativeActionResult {
    if (JarvisAccessibilityService.isForegroundPackageProtected()) {
      return NativeActionResult(false, "Blocked on protected banking/payment/authentication screen for security.")
    }
    if (JarvisAccessibilityService.clickNthResult(oneBasedIndex)) {
      return NativeActionResult(true, "Clicked item #$oneBasedIndex on screen")
    }
    return NativeActionResult(
      succeeded = false,
      message =
        if (!JarvisAccessibilityService.isEnabled(context)) {
          "Accessibility permission is required to select item #$oneBasedIndex."
        } else {
          "Could not find clickable list item #$oneBasedIndex on the active screen."
        },
      missingPermissionHint =
        if (!JarvisAccessibilityService.isEnabled(context)) "ACCESSIBILITY" else null,
    )
  }

  fun readActiveScreenSnapshot(): ScreenSnapshotSummary? =
    JarvisAccessibilityService.readActiveScreenContent()

  fun prepareSocialOrChatAction(appName: String, recipient: String, message: String): NativeActionResult {
    val normApp = normalizeAppQuery(appName).ifBlank { "telegram" }
    if (message.isNotBlank()) {
      copyToClipboard("JARVIS $normApp Draft", message)
    }

    val targetPkg = resolveFirstInstalledPackage(normApp)
    if (targetPkg == null) {
      return NativeActionResult(
        succeeded = false,
        message = "$appName is not installed on this device.",
      )
    }

    if (message.isNotBlank()) {
      val shareIntent =
        Intent(Intent.ACTION_SEND).apply {
          type = "text/plain"
          putExtra(Intent.EXTRA_TEXT, message)
          setPackage(targetPkg)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      if (shareIntent.resolveActivity(context.packageManager) != null) {
        return startIntentSafe(
          shareIntent,
          "Opened $appName share/compose screen with prepared text${if (recipient.isNotBlank()) " for $recipient" else ""} (confirmation required inside app to finish sending)",
        )
      }
    }

    val launched = launchApp(normApp)
    return if (launched.succeeded) {
      NativeActionResult(
        true,
        "Opened $appName and copied prepared text to clipboard.",
      )
    } else launched
  }

  fun openNotificationsShade(): NativeActionResult {
    if (JarvisAccessibilityService.openNotificationShade()) {
      return NativeActionResult(true, "Opened Android Notification shade")
    }
    return NativeActionResult(
      succeeded = false,
      message =
        "Accessibility Service is required to pull down notifications. ${JarvisAccessibilityService.ACCESSIBILITY_ENABLE_INSTRUCTIONS_EN}",
      missingPermissionHint = "ACCESSIBILITY",
    )
  }

  fun openQuickSettings(): NativeActionResult {
    if (JarvisAccessibilityService.openQuickSettings()) {
      return NativeActionResult(true, "Opened Android Quick Settings panel")
    }
    return NativeActionResult(
      succeeded = false,
      message =
        "Accessibility Service is required to open Quick Settings. ${JarvisAccessibilityService.ACCESSIBILITY_ENABLE_INSTRUCTIONS_EN}",
      missingPermissionHint = "ACCESSIBILITY",
    )
  }

  fun copyToClipboard(label: String, text: String): NativeActionResult {
    return try {
      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
      cm.setPrimaryClip(ClipData.newPlainText(label, text))
      NativeActionResult(true, "Copied to Android clipboard")
    } catch (e: Exception) {
      NativeActionResult(false, "Clipboard error: ${e.localizedMessage}")
    }
  }

  fun readClipboard(): NativeActionResult {
    return try {
      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
      val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
      if (clip.isBlank()) NativeActionResult(true, "Clipboard is currently empty.")
      else NativeActionResult(true, "Clipboard: \"$clip\"")
    } catch (e: Exception) {
      NativeActionResult(false, "Unable to read clipboard: ${e.localizedMessage}")
    }
  }

  fun controlVolume(command: String): NativeActionResult {
    return try {
      val am =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
          ?: return NativeActionResult(false, "Android AudioManager is unavailable.")
      val mode = command.trim().uppercase()
      when (mode) {
        "UP" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
        "DOWN" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        "MUTE" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
        "UNMUTE" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
        else -> return NativeActionResult(false, "Unsupported volume command: \"$command\". Use UP, DOWN, MUTE, or UNMUTE.")
      }
      val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
      val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
      val pct = ((cur * 100f) / max).toInt().coerceIn(0, 100)
      NativeActionResult(true, "Media volume is at $pct% ($cur/$max).")
    } catch (e: SecurityException) {
      NativeActionResult(
        false,
        "Volume adjustment blocked by Do Not Disturb / system policy: ${e.localizedMessage}",
        missingPermissionHint = "DND_POLICY",
      )
    } catch (e: Exception) {
      NativeActionResult(false, "Volume control failed: ${e.localizedMessage}")
    }
  }

  fun controlBrightness(command: String): NativeActionResult {
    return try {
      val canWrite =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
          android.provider.Settings.System.canWrite(context)
        } else {
          true
        }
      if (!canWrite) {
        try {
          val manageIntent =
            Intent(
              android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
              Uri.parse("package:${context.packageName}"),
            ).apply {
              addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
          context.startActivity(manageIntent)
        } catch (_: Throwable) {
        }
        return NativeActionResult(
          succeeded = false,
          message = "Modify system settings permission (WRITE_SETTINGS) is required to change screen brightness. Settings opened.",
          missingPermissionHint = "WRITE_SETTINGS",
        )
      }
      val resolver = context.contentResolver
      val current =
        android.provider.Settings.System.getInt(
          resolver,
          android.provider.Settings.System.SCREEN_BRIGHTNESS,
          128,
        ).coerceIn(0, 255)
      val mode = command.trim().uppercase()
      val next =
        when (mode) {
          "DOWN", "DECREASE", "REDUCE", "LOWER" -> (current - 51).coerceAtLeast(15)
          "UP", "INCREASE", "RAISE" -> (current + 51).coerceAtMost(255)
          "MIN", "LOW" -> 25
          "MAX", "HIGH" -> 255
          else -> return NativeActionResult(false, "Unsupported brightness command: \"$command\".")
        }
      try {
        android.provider.Settings.System.putInt(
          resolver,
          android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE,
          android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
        )
      } catch (_: Throwable) {
      }
      android.provider.Settings.System.putInt(
        resolver,
        android.provider.Settings.System.SCREEN_BRIGHTNESS,
        next,
      )
      val pct = ((next * 100f) / 255f).toInt().coerceIn(0, 100)
      NativeActionResult(true, "Screen brightness adjusted to $pct%.")
    } catch (e: SecurityException) {
      NativeActionResult(
        succeeded = false,
        message = "Brightness change blocked by Android OS: ${e.localizedMessage}",
        missingPermissionHint = "WRITE_SETTINGS",
      )
    } catch (e: Exception) {
      NativeActionResult(false, "Brightness control failed: ${e.localizedMessage}")
    }
  }

  fun setFlashlight(enabled: Boolean): NativeActionResult {
    val hasFlash =
      try {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
      } catch (_: Throwable) {
        false
      }
    if (!hasFlash) {
      return NativeActionResult(
        succeeded = false,
        message = "Unsupported: No camera flashlight hardware detected on this device.",
      )
    }
    return try {
      val cm =
        context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
          ?: return NativeActionResult(false, "CameraManager unavailable on this device.")
      val flashCameraId =
        cm.cameraIdList.firstOrNull { id ->
          val chars = cm.getCameraCharacteristics(id)
          val has = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
          val back = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
          has && back
        }
          ?: cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
          }
          ?: return NativeActionResult(false, "Unsupported: No torch-capable camera found.")

      cm.setTorchMode(flashCameraId, enabled)
      NativeActionResult(true, if (enabled) "Flashlight turned ON." else "Flashlight turned OFF.")
    } catch (e: Exception) {
      NativeActionResult(false, "Flashlight control failed: ${e.localizedMessage}")
    }
  }

  fun runPythonViaTermux(filename: String, code: String): NativeActionResult {
    val cleanName = sanitizePrivateFilename(filename)
    val savedFile =
      try {
        File(context.filesDir, cleanName).apply { writeText(code) }
      } catch (e: Exception) {
        return NativeActionResult(false, "Failed saving script locally: ${e.localizedMessage}")
      }

    val termuxPkg = resolveFirstInstalledPackage("termux")
    if (termuxPkg == null) {
      return NativeActionResult(
        succeeded = false,
        message =
          "Unsupported (Termux Not Installed): Saved $cleanName privately at ${savedFile.name}, but real Python execution requires installing the Termux app (com.termux).",
        missingPermissionHint = "TERMUX_NOT_INSTALLED",
      )
    }

    val runCmdGranted =
      ContextCompat.checkSelfPermission(context, TERMUX_RUN_COMMAND_PERMISSION) ==
        PackageManager.PERMISSION_GRANTED
    if (!runCmdGranted) {
      return NativeActionResult(
        succeeded = false,
        message =
          "Permission Required: Saved $cleanName, but Termux permission com.termux.permission.RUN_COMMAND is not granted by Android.",
        missingPermissionHint = TERMUX_RUN_COMMAND_PERMISSION,
      )
    }

    return try {
      val callbackIntent =
        Intent(context, TermuxResultReceiver::class.java).apply {
          setPackage(context.packageName)
        }
      val flags =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
          PendingIntent.FLAG_UPDATE_CURRENT
        }
      val pendingResult = PendingIntent.getBroadcast(context, 4041, callbackIntent, flags)

      val runIntent =
        Intent(TERMUX_RUN_COMMAND_ACTION).apply {
          setClassName(termuxPkg, "com.termux.app.RunCommandService")
          putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/python3")
          putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", code))
          putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
          putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
          putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pendingResult)
        }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(runIntent)
      } else {
        context.startService(runIntent)
      }
      NativeActionResult(
        true,
        "Dispatched $cleanName to real Termux RunCommandService with output callback registered (ensure allow-external-apps=true in ~/.termux/termux.properties).",
      )
    } catch (e: Exception) {
      NativeActionResult(
        succeeded = false,
        message =
          "Termux RUN_COMMAND rejected (${e.localizedMessage ?: "security/background restriction"}). Ensure allow-external-apps=true in ~/.termux/termux.properties.",
        missingPermissionHint = "TERMUX_EXTERNAL_APPS",
      )
    }
  }

  fun lookupContactPhone(nameQuery: String): String? {
    val granted =
      ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
        PackageManager.PERMISSION_GRANTED
    if (!granted || nameQuery.isBlank()) return null

    return try {
      context.contentResolver
        .query(
          ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
          arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
          ),
          "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
          arrayOf("%$nameQuery%"),
          null,
        )
        ?.use { cursor ->
          if (cursor.moveToFirst()) cursor.getString(1) else null
        }
    } catch (_: Throwable) {
      null
    }
  }

  fun readRecentSmsInbox(limit: Int = 5): List<LiveSmsItem> {
    val granted =
      ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
        PackageManager.PERMISSION_GRANTED
    if (!granted) return emptyList()

    val fmt = SimpleDateFormat("MMM d, hh:mm a", Locale.getDefault())
    val items = mutableListOf<LiveSmsItem>()
    return try {
      context.contentResolver
        .query(
          Telephony.Sms.Inbox.CONTENT_URI,
          arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
          ),
          null,
          null,
          "${Telephony.Sms.DATE} DESC",
        )
        ?.use { cursor ->
          while (cursor.moveToNext() && items.size < limit) {
            val sender = cursor.getString(0)?.ifBlank { "Unknown" } ?: "Unknown"
            val body = cursor.getString(1).orEmpty()
            val millis = cursor.getLong(2)
            val dateLabel = if (millis > 0L) fmt.format(Date(millis)) else "Recent"
            items.add(LiveSmsItem(sender = sender, body = body, dateLabel = dateLabel))
          }
          items
        } ?: emptyList()
    } catch (_: Throwable) {
      emptyList()
    }
  }

  fun sendSmsConfirmed(recipientOrNumber: String, messageBody: String): NativeActionResult {
    val resolvedNumber = lookupContactPhone(recipientOrNumber) ?: recipientOrNumber
    val sendGranted =
      ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
        PackageManager.PERMISSION_GRANTED

    if (sendGranted && resolvedNumber.any { it.isDigit() } && messageBody.isNotBlank()) {
      return try {
        val smsManager =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
          } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
          }
        if (smsManager != null) {
          val parts = smsManager.divideMessage(messageBody)
          if (parts.size > 1) {
            smsManager.sendMultipartTextMessage(resolvedNumber, null, parts, null, null)
          } else {
            smsManager.sendTextMessage(resolvedNumber, null, messageBody, null, null)
          }
          NativeActionResult(true, "Sent SMS to $recipientOrNumber ($resolvedNumber)")
        } else {
          openSmsComposer(recipientOrNumber, messageBody)
        }
      } catch (_: Throwable) {
        openSmsComposer(recipientOrNumber, messageBody)
      }
    }
    return openSmsComposer(recipientOrNumber, messageBody)
  }

  fun openSmsComposer(recipientOrNumber: String, messageBody: String): NativeActionResult {
    val resolvedNumber = lookupContactPhone(recipientOrNumber) ?: recipientOrNumber
    val uri = Uri.parse("smsto:${Uri.encode(resolvedNumber)}")
    val intent =
      Intent(Intent.ACTION_SENDTO, uri).apply {
        putExtra("sms_body", messageBody)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    return startIntentSafe(intent, "Opened Android Messages app with prepared draft")
  }

  fun openAccessibilitySettings() {
    startIntentSafe(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "Accessibility Settings")
  }

  fun openNotificationListenerSettings() {
    startIntentSafe(
      Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
      "Notification Access Settings",
    )
  }

  fun openManageAllFilesSettings() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val appIntent =
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
          data = Uri.fromParts("package", context.packageName, null)
        }
      val res = startIntentSafe(appIntent, "All Files Access Settings")
      if (!res.succeeded) {
        startIntentSafe(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), "All Files Access")
      }
    } else {
      openAppPermissionsSettings()
    }
  }

  fun openBatteryOptimizationSettings() {
    val direct =
      Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = Uri.fromParts("package", context.packageName, null)
      }
    val res = startIntentSafe(direct, "Battery Optimization Exemption")
    if (!res.succeeded) {
      startIntentSafe(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), "Battery Settings")
    }
  }

  fun openLocationSettings() {
    startIntentSafe(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), "Location Settings")
  }

  fun openAppNotificationSettings() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
          putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
      startIntentSafe(intent, "Notification Settings")
    } else {
      openAppPermissionsSettings()
    }
  }

  fun openAppPermissionsSettings() {
    val intent =
      Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
      }
    startIntentSafe(intent, "App Permissions")
  }

  fun openSettingsSection(section: String): NativeActionResult =
    when (section.trim().uppercase()) {
      "WIFI" -> openWifiControls()
      "DISPLAY" -> startIntentSafe(Intent(Settings.ACTION_DISPLAY_SETTINGS), "Opened Android Display Settings")
      "SOUND" -> startIntentSafe(Intent(Settings.ACTION_SOUND_SETTINGS), "Opened Android Sound Settings")
      "BATTERY" -> startIntentSafe(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), "Opened Android Battery Settings")
      "ACCESSIBILITY" ->
        startIntentSafe(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "Opened Android Accessibility Settings")
      "NOTIFICATIONS" ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          val intent =
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
              putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
          startIntentSafe(intent, "Opened Notification Settings")
        } else {
          startIntentSafe(Intent(Settings.ACTION_SETTINGS), "Opened Android Settings")
        }
      "APPS" ->
        startIntentSafe(Intent(Settings.ACTION_APPLICATION_SETTINGS), "Opened Android Applications Settings")
      "LOCATION" ->
        startIntentSafe(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), "Opened Android Location Settings")
      "ALL_FILES" ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          val appIntent =
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
              data = Uri.fromParts("package", context.packageName, null)
            }
          val res = startIntentSafe(appIntent, "Opened All Files Access Settings")
          if (res.succeeded) res
          else startIntentSafe(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), "Opened All Files Access")
        } else {
          startIntentSafe(Intent(Settings.ACTION_SETTINGS), "Opened Android Settings")
        }
      else -> startIntentSafe(Intent(Settings.ACTION_SETTINGS), "Opened Android Settings")
    }

  /**
   * Safe phone dialer launcher using ACTION_DIAL (user explicitly presses Call; never places silent calls).
   */
  fun openPhoneDialer(recipientOrNumber: String): NativeActionResult {
    val raw = recipientOrNumber.trim()
    val resolvedNumber =
      if (raw.isBlank()) ""
      else lookupContactPhone(raw) ?: raw.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
    val uri = if (resolvedNumber.isNotBlank()) Uri.parse("tel:${Uri.encode(resolvedNumber)}") else null
    val intent =
      if (uri != null) Intent(Intent.ACTION_DIAL, uri)
      else Intent(Intent.ACTION_DIAL)
    val label =
      if (resolvedNumber.isNotBlank()) "Opened Phone Dialer with $resolvedNumber (tap Call to dial)"
      else "Opened Phone Dialer"
    return startIntentSafe(intent, label)
  }

  private fun startIntentSafe(intent: Intent, successMessage: String): NativeActionResult {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
      if (intent.resolveActivity(context.packageManager) != null) {
        context.startActivity(intent)
        NativeActionResult(true, successMessage)
      } else {
        NativeActionResult(false, "No compatible Android handler found.")
      }
    } catch (e: Exception) {
      NativeActionResult(false, "Android blocked or failed intent: ${e.localizedMessage}")
    }
  }

  companion object {
    const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    const val PROTECTED_STATE_FILENAME = "jarvis_persisted_state.json"
    const val TERMUX_RUN_COMMAND_ACTION = "com.termux.RUN_COMMAND"
    const val TERMUX_RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"

    /**
     * Pure deterministic outcome builder for the mandatory verified YouTube search workflow.
     * Guarantees we never report success unless text entry AND search submission were both verified,
     * and never substitute an unrelated browser search.
     */
    fun resolveYouTubeSearchOutcome(
      query: String,
      isYouTubeInstalled: Boolean,
      isAccessibilityEnabled: Boolean,
      launchSucceeded: Boolean,
      searchResult: SearchExecutionResult?,
    ): NativeActionResult {
      val cleanQuery = query.trim()
      if (!isYouTubeInstalled) {
        return NativeActionResult(
          succeeded = false,
          message = "YouTube ($YOUTUBE_PACKAGE) is not installed on this device. I will not open a browser or unrelated substitute.",
        )
      }
      if (!launchSucceeded) {
        return NativeActionResult(
          succeeded = false,
          message = "Failed to launch the installed YouTube app for \"$cleanQuery\".",
        )
      }
      if (!isAccessibilityEnabled) {
        return NativeActionResult(
          succeeded = false,
          message =
            "Opened YouTube, but Accessibility Service is disabled so I cannot open Search, focus the keyboard, verify \"$cleanQuery\", and submit Search. ${JarvisAccessibilityService.ACCESSIBILITY_ENABLE_INSTRUCTIONS_EN} Copied \"$cleanQuery\" to clipboard.",
          missingPermissionHint = "ACCESSIBILITY",
          launchedAppLabel = "YouTube",
          launchedPackageName = YOUTUBE_PACKAGE,
        )
      }
      if (searchResult == null) {
        return NativeActionResult(
          succeeded = false,
          message = "Opened YouTube, but search automation did not return a verification result.",
          launchedAppLabel = "YouTube",
          launchedPackageName = YOUTUBE_PACKAGE,
        )
      }
      if (searchResult.succeeded && searchResult.enteredTextVerified && searchResult.searchSubmitted) {
        return NativeActionResult(
          succeeded = true,
          message = "Verified YouTube search for \"$cleanQuery\" inside $YOUTUBE_PACKAGE (keyboard focused, text verified, search submitted).",
          launchedAppLabel = "YouTube",
          launchedPackageName = YOUTUBE_PACKAGE,
        )
      }
      return NativeActionResult(
        succeeded = false,
        message =
          "${searchResult.detail} (step=${searchResult.stepReached}, textVerified=${searchResult.enteredTextVerified}, submitted=${searchResult.searchSubmitted}). Copied \"$cleanQuery\" to clipboard.",
        missingPermissionHint =
          if (searchResult.failureReason == SearchFailureReason.ACCESSIBILITY_DISABLED) "ACCESSIBILITY" else null,
        launchedAppLabel = "YouTube",
        launchedPackageName = YOUTUBE_PACKAGE,
      )
    }

    fun normalizeAppQuery(raw: String): String = InstalledAppRegistry.normalizeQuery(raw)

    fun matchInstalledAppPackage(
      query: String,
      installedApps: List<InstalledAppEntry>,
    ): String? =
      when (val res = InstalledAppRegistry.matchApp(query, installedApps)) {
        is AppMatchResult.ExactMatch -> res.app.packageName
        is AppMatchResult.SingleBestMatch -> res.app.packageName
        is AppMatchResult.Ambiguous -> null
        is AppMatchResult.NotFound -> null
      }

    fun sanitizePrivateFilename(rawFilename: String): String {
      val leaf = rawFilename.substringAfterLast('/').substringAfterLast('\\').trim()
      val clean = leaf.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim('.')
      return clean.ifBlank { "jarvis_snippet.txt" }
    }
  }
}
