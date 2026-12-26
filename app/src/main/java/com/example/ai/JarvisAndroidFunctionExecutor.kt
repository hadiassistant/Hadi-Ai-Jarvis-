package com.example.ai

import com.example.model.PendingSensitiveAction
import com.example.nativecontrol.NativeAndroidController
import com.example.service.JarvisAccessibilityService
import com.example.telemetry.LiveDeviceTelemetry
import java.util.UUID

/**
 * Real Android-side executor for Gemini Function Calling (`JarvisFunctionCallingRegistry`).
 * Executes real Android Intents, dynamic [InstalledAppRegistry] discovery, hardware controls,
 * and Accessibility actions via [NativeAndroidController], returning exact, truthful outcomes
 * back to Gemini. Sensitive actions ALWAYS require user confirmation.
 */
class JarvisAndroidFunctionExecutor(
  private val nativeController: NativeAndroidController,
  private val telemetryProvider: () -> LiveDeviceTelemetry,
  private val onAppLaunched: (label: String, packageName: String) -> Unit = { _, _ -> },
  private val onAmbiguousApps: (candidates: List<String>) -> Unit = {},
  private val onYouTubeSearched: (query: String, label: String?, packageName: String?, status: String) -> Unit =
    { _, _, _, _ -> },
  private val onScreenSnapshot: (com.example.model.ScreenSnapshotSummary) -> Unit = {},
  private val onRequestConfirmation: (PendingSensitiveAction) -> Unit = {},
  private val onReadNotifications: suspend () -> FunctionExecutionResult? = { null },
  private val onReadSms: suspend () -> FunctionExecutionResult? = { null },
  private val onStopListening: () -> Unit = {},
) : JarvisFunctionExecutor {

  override suspend fun execute(callName: String, args: Map<String, String>): FunctionExecutionResult =
    when (callName) {
      JarvisFunctionCallingRegistry.FN_OPEN_APP -> handleOpenApp(callName, args)
      JarvisFunctionCallingRegistry.FN_SEARCH_YOUTUBE -> handleSearchYouTube(callName, args)
      JarvisFunctionCallingRegistry.FN_OPEN_SETTINGS -> handleOpenSettings(callName, args)
      JarvisFunctionCallingRegistry.FN_CONTROL_FLASHLIGHT -> handleFlashlight(callName, args)
      JarvisFunctionCallingRegistry.FN_CONTROL_VOLUME -> handleVolume(callName, args)
      JarvisFunctionCallingRegistry.FN_CONTROL_BRIGHTNESS -> handleBrightness(callName, args)
      JarvisFunctionCallingRegistry.FN_ACCESSIBILITY_ACTION -> handleAccessibility(callName, args)
      JarvisFunctionCallingRegistry.FN_READ_DEVICE_STATUS -> handleReadStatus(callName, args)
      JarvisFunctionCallingRegistry.FN_COPY_CLIPBOARD -> handleCopyClipboard(callName, args)
      JarvisFunctionCallingRegistry.FN_OPEN_URL -> handleOpenUrl(callName, args)
      JarvisFunctionCallingRegistry.FN_PREPARE_MESSAGE -> handlePrepareMessage(callName, args)
      JarvisFunctionCallingRegistry.FN_PREPARE_PHONE_CALL -> handlePreparePhoneCall(callName, args)
      JarvisFunctionCallingRegistry.FN_REQUEST_SENSITIVE_ACTION -> handleSensitiveAction(callName, args)
      JarvisFunctionCallingRegistry.FN_CONTROL_LISTENING -> handleControlListening(callName, args)
      else ->
        FunctionExecutionResult(
          functionName = callName,
          args = args,
          succeeded = false,
          summary = "Unsupported function '$callName'.",
          responseFields = mapOf("error" to "UNSUPPORTED_FUNCTION"),
        )
    }

  private fun handleOpenApp(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val appName = args["appName"].orEmpty().trim()
    if (appName.isBlank()) {
      return FunctionExecutionResult(
        functionName = callName,
        args = args,
        succeeded = false,
        summary = "App name was empty.",
        responseFields = mapOf("installed" to false, "error" to "EMPTY_APP_NAME"),
      )
    }
    val res = nativeController.launchApp(appName)
    return when {
      res.succeeded -> {
        val label = res.launchedAppLabel ?: appName
        val pkg = res.launchedPackageName.orEmpty()
        onAppLaunched(label, pkg)
        FunctionExecutionResult(
          functionName = callName,
          args = args,
          succeeded = true,
          summary = res.message,
          responseFields =
            mapOf(
              "installed" to true,
              "appLabel" to label,
              "packageName" to pkg,
            ),
        )
      }
      res.ambiguousCandidates.isNotEmpty() -> {
        val names = res.ambiguousCandidates.map { it.label }
        onAmbiguousApps(names)
        FunctionExecutionResult(
          functionName = callName,
          args = args,
          succeeded = false,
          summary = res.message,
          responseFields =
            mapOf(
              "installed" to true,
              "ambiguous" to true,
              "candidates" to names,
            ),
        )
      }
      else ->
        FunctionExecutionResult(
          functionName = callName,
          args = args,
          succeeded = false,
          summary = res.message,
          responseFields =
            mapOf(
              "installed" to false,
              "ambiguous" to false,
              "requestedApp" to appName,
              "error" to "APP_NOT_INSTALLED_OR_UNLAUNCHABLE",
            ),
        )
    }
  }

  private suspend fun handleSearchYouTube(
    callName: String,
    args: Map<String, String>,
  ): FunctionExecutionResult {
    val query = args["query"].orEmpty().trim()
    if (query.isBlank()) {
      return FunctionExecutionResult(
        functionName = callName,
        args = args,
        succeeded = false,
        summary = "Search query was empty.",
        responseFields = mapOf("error" to "EMPTY_QUERY"),
      )
    }
    val res = nativeController.executeVerifiedYouTubeSearch(query)
    val status =
      when {
        res.succeeded -> "Verified Search: \"$query\""
        res.missingPermissionHint == "ACCESSIBILITY" -> "YouTube Opened — Accessibility Required"
        else -> "Search Not Verified"
      }
    onYouTubeSearched(query, res.launchedAppLabel, res.launchedPackageName, status)
    return FunctionExecutionResult(
      functionName = callName,
      args = args,
      succeeded = res.succeeded,
      summary = res.message,
      responseFields =
        buildMap {
          put("query", query)
          put("youtubeLaunched", res.launchedPackageName != null)
          res.missingPermissionHint?.let { put("missingPermission", it) }
        },
    )
  }

  private fun handleOpenSettings(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val section = args["section"].orEmpty().ifBlank { "GENERAL" }.uppercase()
    val res = nativeController.openSettingsSection(section)
    return FunctionExecutionResult(
      functionName = callName,
      args = args,
      succeeded = res.succeeded,
      summary = res.message,
      responseFields = mapOf("section" to section),
    )
  }

  private fun handleFlashlight(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val enabledRaw = args["enabled"].orEmpty().trim().lowercase()
    val enable = enabledRaw != "false" && enabledRaw != "off" && enabledRaw != "0"
    val res = nativeController.setFlashlight(enable)
    return FunctionExecutionResult(
      functionName = callName,
      args = args,
      succeeded = res.succeeded,
      summary = res.message,
      responseFields = mapOf("requestedState" to if (enable) "ON" else "OFF"),
    )
  }

  private fun handleVolume(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val action = args["action"].orEmpty().ifBlank { "STATUS" }.uppercase()
    val res = nativeController.controlVolume(action)
    return FunctionExecutionResult(
      functionName = callName,
      args = args,
      succeeded = res.succeeded,
      summary = res.message,
      responseFields = mapOf("action" to action),
    )
  }

  private fun handleBrightness(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val action = args["action"].orEmpty().ifBlank { "DOWN" }.uppercase()
    val res = nativeController.controlBrightness(action)
    return FunctionExecutionResult(
      functionName = callName,
      args = args,
      succeeded = res.succeeded,
      summary = res.message,
      responseFields =
        buildMap {
          put("action", action)
          res.missingPermissionHint?.let { put("missingPermission", it) }
        },
    )
  }

  private fun handleAccessibility(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val action = args["action"].orEmpty().trim().uppercase()
    val target = args["target"].orEmpty().trim()
    val text = args["text"].orEmpty()

    if ((action == "CLICK" || action == "LONG_PRESS") &&
      JarvisAccessibilityService.isIrreversibleSensitiveActionLabel(target)
    ) {
      return FunctionExecutionResult(
        functionName = callName,
        args = args,
        succeeded = false,
        requiresConfirmation = true,
        summary = "Blocked automatic tap on sensitive/irreversible control \"$target\". Owner must tap manually.",
        responseFields = mapOf("blockedSensitiveTarget" to target),
      )
    }

    val res =
      when (action) {
        "BACK" -> nativeController.performGlobalBack()
        "HOME" -> nativeController.performGlobalHome()
        "RECENTS" -> nativeController.performRecents()
        "SCROLL_UP" -> nativeController.performScroll(down = false)
        "SCROLL_DOWN" -> nativeController.performScroll(down = true)
        "SWIPE_LEFT" -> nativeController.performSwipe("LEFT")
        "SWIPE_RIGHT" -> nativeController.performSwipe("RIGHT")
        "CLICK" -> nativeController.clickUiText(target.ifBlank { text })
        "LONG_PRESS" -> nativeController.longPressUiText(target.ifBlank { text })
        "CLICK_INDEX" -> nativeController.clickNthScreenItem(target.toIntOrNull()?.coerceIn(1, 20) ?: 1)
        "INPUT_TEXT" -> nativeController.inputTextOnScreen(text, target)
        "CLEAR_TEXT" -> nativeController.clearTextOnScreen(target)
        "IN_APP_CONTROL" -> nativeController.clickSmartControl(target.ifBlank { "settings" })
        "NOTIFICATIONS" -> nativeController.openNotificationsShade()
        "QUICK_SETTINGS" -> nativeController.openQuickSettings()
        "READ_SCREEN" -> {
          val snap = nativeController.readActiveScreenSnapshot()
          return if (snap == null || !snap.hasContent) {
            FunctionExecutionResult(
              functionName = callName,
              args = args,
              succeeded = false,
              summary = "No readable screen snapshot available (enable JARVIS Accessibility Service).",
              responseFields = mapOf("missingPermission" to "ACCESSIBILITY"),
            )
          } else {
            onScreenSnapshot(snap)
            FunctionExecutionResult(
              functionName = callName,
              args = args,
              succeeded = true,
              summary = snap.toAiContextString(),
              responseFields =
                mapOf(
                  "foregroundPackage" to snap.foregroundPackage,
                  "visibleCount" to snap.visibleTexts.size,
                ),
            )
          }
        }
        else ->
          return FunctionExecutionResult(
            functionName = callName,
            args = args,
            succeeded = false,
            summary = "Unsupported Accessibility action '$action'.",
            responseFields = mapOf("error" to "UNSUPPORTED_ACCESSIBILITY_ACTION"),
          )
      }

    return FunctionExecutionResult(
      functionName = callName,
      args = args,
      succeeded = res.succeeded,
      summary = res.message,
      responseFields =
        buildMap {
          put("action", action)
          res.missingPermissionHint?.let { put("missingPermission", it) }
        },
    )
  }

  private suspend fun handleReadStatus(
    callName: String,
    args: Map<String, String>,
  ): FunctionExecutionResult {
    val section = args["section"].orEmpty().ifBlank { "DEVICE" }.uppercase()
    val tel = telemetryProvider()
    return when (section) {
      "BATTERY" ->
        FunctionExecutionResult(
          functionName = callName,
          args = args,
          succeeded = tel.batteryAvailable,
          summary =
            if (tel.batteryAvailable) {
              "Battery ${tel.batteryPercent}% (${tel.batteryChargeSource}, Health: ${tel.batteryHealth}, ${tel.batteryTempC}C)"
            } else {
              "Battery telemetry unavailable on this device."
            },
          responseFields =
            mapOf(
              "batteryPercent" to tel.batteryPercent,
              "chargeSource" to tel.batteryChargeSource,
              "batteryHealth" to tel.batteryHealth,
              "available" to tel.batteryAvailable,
            ),
        )
      "NETWORK" ->
        FunctionExecutionResult(
          functionName = callName,
          args = args,
          succeeded = true,
          summary =
            if (tel.networkConnected) "${tel.networkType} connected (${tel.networkDownMbps} Mbps downlink)"
            else "Device is offline.",
          responseFields =
            mapOf(
              "connected" to tel.networkConnected,
              "networkType" to tel.networkType,
              "downMbps" to tel.networkDownMbps,
            ),
        )
      "SCREEN_INFO" ->
        FunctionExecutionResult(
          functionName = callName,
          args = args,
          succeeded = true,
          summary =
            "Display ${tel.screenResolution.ifBlank { "unknown" }}, ${tel.displayRefreshHz} Hz, ${tel.screenDensityDpi} dpi" +
              if (tel.screenBrightnessPercent >= 0) ", brightness ${tel.screenBrightnessPercent}%" else "",
          responseFields =
            mapOf(
              "resolution" to tel.screenResolution,
              "refreshHz" to tel.displayRefreshHz,
              "brightnessPercent" to tel.screenBrightnessPercent,
            ),
        )
      "CLIPBOARD" -> {
        val clip = nativeController.readClipboard()
        FunctionExecutionResult(callName, args, clip.succeeded, summary = clip.message)
      }
      "NOTIFICATIONS" ->
        onReadNotifications()
          ?: FunctionExecutionResult(
            functionName = callName,
            args = args,
            succeeded = false,
            summary = "Notification Access reader unavailable.",
            responseFields = mapOf("missingPermission" to "NOTIFICATION_LISTENER"),
          )
      "SMS" ->
        onReadSms()
          ?: FunctionExecutionResult(
            functionName = callName,
            args = args,
            succeeded = false,
            summary = "SMS reader unavailable or READ_SMS not granted.",
            responseFields = mapOf("missingPermission" to "READ_SMS"),
          )
      else ->
        FunctionExecutionResult(
          functionName = callName,
          args = args,
          succeeded = true,
          summary =
            "Device ${tel.deviceModel} (${tel.osVersion}), Storage ${tel.storageUsedGb.toInt()}/${tel.storageTotalGb.toInt()} GB, " +
              "RAM ${"%.1f".format(tel.ramUsedGb)}/${"%.1f".format(tel.ramTotalGb)} GB, Accessibility=${tel.accessibilityEnabled}",
          responseFields =
            mapOf(
              "model" to tel.deviceModel,
              "osVersion" to tel.osVersion,
              "accessibilityEnabled" to tel.accessibilityEnabled,
            ),
        )
    }
  }

  private fun handleCopyClipboard(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val text = args["text"].orEmpty()
    if (text.isBlank()) {
      return FunctionExecutionResult(
        functionName = callName,
        args = args,
        succeeded = false,
        summary = "Clipboard text was empty.",
      )
    }
    val res = nativeController.copyToClipboard("JARVIS", text)
    return FunctionExecutionResult(callName, args, res.succeeded, summary = res.message)
  }

  private fun handleOpenUrl(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val rawUrl = args["url"].orEmpty().trim()
    val label = args["label"].orEmpty().ifBlank { "Web URL" }
    if (!JarvisFunctionCallingRegistry.isSafeHttpUrl(rawUrl)) {
      return FunctionExecutionResult(
        functionName = callName,
        args = args,
        succeeded = false,
        summary = "Blocked unsafe or invalid URL scheme (only http/https allowed).",
        responseFields = mapOf("error" to "UNSAFE_URL"),
      )
    }
    val safeUrl = JarvisFunctionCallingRegistry.normalizeUrl(rawUrl)
    val res = nativeController.openUrl(safeUrl, label)
    return FunctionExecutionResult(
      functionName = callName,
      args = args,
      succeeded = res.succeeded,
      summary = res.message,
      responseFields = mapOf("url" to safeUrl),
    )
  }

  private fun handlePrepareMessage(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val app = args["app"].orEmpty().ifBlank { "SMS" }.uppercase()
    val recipient = args["recipient"].orEmpty().ifBlank { "Recipient" }
    val message = args["message"].orEmpty()
    val isSms = app == "SMS"
    val pending =
      PendingSensitiveAction(
        id = UUID.randomUUID().toString(),
        title = if (isSms) "রিয়েল এসএমএস পাঠানো নিশ্চিত করুন" else "$app বার্তা প্রস্তুত নিশ্চিত করুন",
        description =
          if (isSms) "আপনার ফোন থেকে $recipient-কে এই এসএমএস পাঠাতে নিশ্চিত করুন।"
          else "নিশ্চিত করলে $app অ্যাপে $recipient-এর জন্য বার্তা কম্পোজ খোলা হবে (Send নিজে নিশ্চিত করবেন)।",
        actionKind = if (isSms) "NATIVE_SMS_SEND" else "NATIVE_CHAT_PREPARE",
        target = if (isSms) recipient else "${app.lowercase()}:$recipient",
        payload = message,
      )
    onRequestConfirmation(pending)
    return FunctionExecutionResult(
      functionName = callName,
      args = args,
      succeeded = true,
      requiresConfirmation = true,
      summary = "Message NOT sent yet. Confirmation card presented for $app to $recipient.",
      responseFields =
        mapOf(
          "sent" to false,
          "app" to app,
          "recipient" to recipient,
        ),
    )
  }

  private fun handlePreparePhoneCall(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val recipient = args["recipientOrNumber"].orEmpty().trim()
    if (recipient.isBlank()) {
      return FunctionExecutionResult(
        functionName = callName,
        args = args,
        succeeded = false,
        summary = "Phone number or contact name was empty.",
      )
    }
    val pending =
      PendingSensitiveAction(
        id = UUID.randomUUID().toString(),
        title = "ফোন কল নিশ্চিত করুন",
        description = "নিশ্চিত করলে \"$recipient\"-এর জন্য Android ডায়ালার খোলা হবে (কল নিজে প্রেস করবেন)।",
        actionKind = "NATIVE_PHONE_DIAL",
        target = recipient,
        payload = "ACTION_DIAL",
      )
    onRequestConfirmation(pending)
    return FunctionExecutionResult(
      functionName = callName,
      args = args,
      succeeded = true,
      requiresConfirmation = true,
      summary = "Call NOT placed automatically. Confirmation card presented to open the dialer for $recipient.",
      responseFields =
        mapOf(
          "called" to false,
          "recipientOrNumber" to recipient,
        ),
    )
  }

  private fun handleSensitiveAction(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val actionType = args["actionType"].orEmpty().trim().uppercase()
    val target = args["target"].orEmpty().trim()
    val detail = args["detail"].orEmpty().trim()
    val pending =
      when (actionType) {
        "LOCK_SCREEN" ->
          PendingSensitiveAction(
            id = UUID.randomUUID().toString(),
            title = "স্ক্রিন লক নিশ্চিত করুন",
            description = "আপনি কি এখন আপনার ফোনের স্ক্রিন লক করতে চান?",
            actionKind = "NATIVE_LOCK_SCREEN",
            target = "Device Screen",
            payload = "GLOBAL_ACTION_LOCK_SCREEN",
          )
        "DELETE_FILE" ->
          PendingSensitiveAction(
            id = UUID.randomUUID().toString(),
            title = "ফাইল মোছা নিশ্চিত করুন",
            description = "আপনি কি \"$target\" ফাইলটি স্থায়ীভাবে মুছে ফেলতে চান?",
            actionKind = "TERMUX_DELETE",
            target = NativeAndroidController.sanitizePrivateFilename(target.ifBlank { "script.py" }),
            payload = "DELETE_PRIVATE_FILE",
          )
        "SOCIAL_POST" ->
          PendingSensitiveAction(
            id = UUID.randomUUID().toString(),
            title = "কমেন্ট / পোস্ট নিশ্চিত করুন",
            description = "নিশ্চিত করলে লেখাটি অ্যাক্সেসিবিলিটি ইনপুট ও ক্লিপবোর্ডের মাধ্যমে প্রস্তুত করা হবে।",
            actionKind = "NATIVE_SOCIAL_POST",
            target = target.ifBlank { "youtube" },
            payload = detail,
          )
        else ->
          return FunctionExecutionResult(
            functionName = callName,
            args = args,
            succeeded = false,
            summary = "Unsupported sensitive action type '$actionType'.",
          )
      }
    onRequestConfirmation(pending)
    return FunctionExecutionResult(
      functionName = callName,
      args = args,
      succeeded = true,
      requiresConfirmation = true,
      summary = "Action '$actionType' NOT executed yet. Confirmation card presented to owner.",
      responseFields =
        mapOf(
          "executed" to false,
          "actionType" to actionType,
        ),
    )
  }

  private fun handleControlListening(callName: String, args: Map<String, String>): FunctionExecutionResult {
    val state = args["state"].orEmpty().uppercase()
    return if (state == "OFF") {
      onStopListening()
      FunctionExecutionResult(
        functionName = callName,
        args = args,
        succeeded = true,
        summary = "Microphone and background listening stopped.",
        responseFields = mapOf("listening" to false),
      )
    } else {
      FunctionExecutionResult(
        functionName = callName,
        args = args,
        succeeded = false,
        summary = "Unsupported listening control state '$state'.",
      )
    }
  }
}
