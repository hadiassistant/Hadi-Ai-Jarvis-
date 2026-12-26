package com.example.ai

import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Real outcome returned by Android after executing a Gemini function call.
 * Sent straight back to Gemini via [FunctionResponsePart] so the model never guesses
 * or claims success for a failed action.
 */
data class FunctionExecutionResult(
  val functionName: String,
  val args: Map<String, String>,
  val succeeded: Boolean,
  val requiresConfirmation: Boolean = false,
  val summary: String,
  val responseFields: Map<String, Any?> = emptyMap(),
  val confirmationAction: JarvisPlannedAction? = null,
) {
  fun toJsonObject(): JsonObject = buildJsonObject {
    put("succeeded", succeeded)
    put("requiresConfirmation", requiresConfirmation)
    put("summary", summary)
    for ((key, value) in responseFields) {
      if (key.isBlank()) continue
      put(key, toJsonElement(value))
    }
  }

  fun toFunctionResponsePart(callId: String? = null): FunctionResponsePart =
    FunctionResponsePart(
      name = functionName,
      response = toJsonObject(),
      id = callId,
    )

  companion object {
    private fun toJsonElement(value: Any?): JsonElement =
      when (value) {
        null -> JsonNull
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is String -> JsonPrimitive(value)
        is Iterable<*> -> JsonArray(value.map { toJsonElement(it) })
        else -> JsonPrimitive(value.toString())
      }
  }
}

/**
 * Abstraction bridging Gemini Function Calling to real Android device execution.
 * Easy to wire to [com.example.nativecontrol.NativeAndroidController] at runtime
 * and to verify cleanly in JVM/Robolectric unit tests without mocking cloud responses.
 */
fun interface JarvisFunctionExecutor {
  suspend fun execute(callName: String, args: Map<String, String>): FunctionExecutionResult
}

/**
 * Structured Gemini Function Calling registry declaring every real Android capability
 * that JARVIS can invoke through Firebase AI Logic (`Tool.functionDeclarations`).
 *
 * Security policy:
 * - Sensitive or irreversible actions ([SENSITIVE_FUNCTIONS]) NEVER auto-execute;
 *   their handlers return `requiresConfirmation = true` and surface a user-confirmation card.
 * - URL launches restrict schemes strictly to `http://` / `https://`.
 * - Every declared function matches a real Android handler — zero fake/stub functions.
 */
object JarvisFunctionCallingRegistry {
  const val MAX_FUNCTION_CALL_ROUNDS = 4

  const val FN_OPEN_APP = "open_app"
  const val FN_SEARCH_YOUTUBE = "search_youtube"
  const val FN_OPEN_SETTINGS = "open_android_settings"
  const val FN_CONTROL_FLASHLIGHT = "control_flashlight"
  const val FN_CONTROL_VOLUME = "control_volume"
  const val FN_CONTROL_BRIGHTNESS = "control_brightness"
  const val FN_ACCESSIBILITY_ACTION = "accessibility_action"
  const val FN_READ_DEVICE_STATUS = "read_device_status"
  const val FN_COPY_CLIPBOARD = "copy_to_clipboard"
  const val FN_OPEN_URL = "open_url"
  const val FN_PREPARE_MESSAGE = "prepare_message"
  const val FN_PREPARE_PHONE_CALL = "prepare_phone_call"
  const val FN_REQUEST_SENSITIVE_ACTION = "request_sensitive_action"
  const val FN_CONTROL_LISTENING = "control_listening"

  val SENSITIVE_FUNCTIONS: Set<String> =
    setOf(FN_PREPARE_MESSAGE, FN_PREPARE_PHONE_CALL, FN_REQUEST_SENSITIVE_ACTION)

  val SETTINGS_SECTIONS: List<String> =
    listOf(
      "GENERAL",
      "WIFI",
      "DISPLAY",
      "SOUND",
      "BATTERY",
      "ACCESSIBILITY",
      "NOTIFICATIONS",
      "APPS",
      "LOCATION",
      "ALL_FILES",
    )

  val VOLUME_ACTIONS: List<String> = listOf("UP", "DOWN", "MUTE", "UNMUTE", "STATUS")
  val BRIGHTNESS_ACTIONS: List<String> = listOf("UP", "DOWN")
  val ACCESSIBILITY_ACTIONS: List<String> =
    listOf(
      "BACK",
      "HOME",
      "RECENTS",
      "SCROLL_UP",
      "SCROLL_DOWN",
      "SWIPE_LEFT",
      "SWIPE_RIGHT",
      "CLICK",
      "LONG_PRESS",
      "CLICK_INDEX",
      "INPUT_TEXT",
      "CLEAR_TEXT",
      "IN_APP_CONTROL",
      "READ_SCREEN",
      "NOTIFICATIONS",
      "QUICK_SETTINGS",
    )
  val STATUS_SECTIONS: List<String> =
    listOf("BATTERY", "NETWORK", "DEVICE", "SCREEN_INFO", "SMS", "NOTIFICATIONS", "CLIPBOARD")
  val MESSAGE_APPS: List<String> = listOf("SMS", "TELEGRAM", "WHATSAPP", "MESSENGER")
  val SENSITIVE_ACTION_TYPES: List<String> = listOf("LOCK_SCREEN", "DELETE_FILE", "SOCIAL_POST")

  val declarations: List<FunctionDeclaration> =
    listOf(
      FunctionDeclaration(
        name = FN_OPEN_APP,
        description =
          "Dynamically discover and launch an installed launchable Android app by English name, Bengali name, display name, or package name (e.g., YouTube, Telegram, ChatGPT, Gemini, WhatsApp, Chrome, Camera, Settings, Phone, Files). Returns exact launch success/failure or ambiguous candidates; NEVER assume success before seeing the result.",
        parameters =
          mapOf(
            "appName" to Schema.string(description = "App name or package name to open."),
          ),
      ),
      FunctionDeclaration(
        name = FN_SEARCH_YOUTUBE,
        description =
          "Launch the real installed YouTube app and search for a query using Accessibility UI automation (never replaces YouTube with a web browser).",
        parameters =
          mapOf(
            "query" to Schema.string(description = "Search query to enter inside the YouTube app."),
          ),
      ),
      FunctionDeclaration(
        name = FN_OPEN_SETTINGS,
        description =
          "Open a specific Android system settings screen (General, Wi-Fi, Display, Sound, Battery, Accessibility, Notifications, Apps, Location, or All Files).",
        parameters =
          mapOf(
            "section" to
              Schema.enumeration(
                values = SETTINGS_SECTIONS,
                description = "Settings screen section to open.",
              ),
          ),
      ),
      FunctionDeclaration(
        name = FN_CONTROL_FLASHLIGHT,
        description = "Turn the device camera flashlight (torch) ON or OFF.",
        parameters =
          mapOf(
            "enabled" to Schema.boolean(description = "True to turn flashlight ON, false to turn OFF."),
          ),
      ),
      FunctionDeclaration(
        name = FN_CONTROL_VOLUME,
        description = "Adjust or query Android media volume.",
        parameters =
          mapOf(
            "action" to Schema.enumeration(values = VOLUME_ACTIONS, description = "Volume action."),
          ),
      ),
      FunctionDeclaration(
        name = FN_CONTROL_BRIGHTNESS,
        description = "Increase or decrease device screen brightness where Android permissions allow.",
        parameters =
          mapOf(
            "action" to
              Schema.enumeration(values = BRIGHTNESS_ACTIONS, description = "UP or DOWN."),
          ),
      ),
      FunctionDeclaration(
        name = FN_ACCESSIBILITY_ACTION,
        description =
          "Perform authorized Android Accessibility navigation, scrolling, swiping, clicking, typing, or screen reading on the current app.",
        parameters =
          mapOf(
            "action" to
              Schema.enumeration(
                values = ACCESSIBILITY_ACTIONS,
                description = "Accessibility action to execute.",
              ),
            "target" to
              Schema.string(
                description =
                  "Optional visible button label, 1-based item index ('1', '2'), in-app control key (settings|menu|new_chat|message_field|search|like|subscribe|comment|share|back), or field hint.",
              ),
            "text" to
              Schema.string(
                description = "Optional text to type when action is INPUT_TEXT.",
              ),
          ),
        optionalParameters = listOf("target", "text"),
      ),
      FunctionDeclaration(
        name = FN_READ_DEVICE_STATUS,
        description =
          "Read live device telemetry or authorized inbox/screen/clipboard status (BATTERY, NETWORK, DEVICE, SCREEN_INFO, SMS, NOTIFICATIONS, CLIPBOARD).",
        parameters =
          mapOf(
            "section" to
              Schema.enumeration(values = STATUS_SECTIONS, description = "Status category to inspect."),
          ),
      ),
      FunctionDeclaration(
        name = FN_COPY_CLIPBOARD,
        description = "Copy text into the Android clipboard.",
        parameters =
          mapOf(
            "text" to Schema.string(description = "Text to copy to clipboard."),
          ),
      ),
      FunctionDeclaration(
        name = FN_OPEN_URL,
        description = "Open a safe http/https URL in the device browser.",
        parameters =
          mapOf(
            "url" to Schema.string(description = "Full http:// or https:// URL."),
            "label" to Schema.string(description = "Optional short label for diagnostics."),
          ),
        optionalParameters = listOf("label"),
      ),
      FunctionDeclaration(
        name = FN_PREPARE_MESSAGE,
        description =
          "Prepare an SMS, Telegram, WhatsApp, or Messenger message with MANDATORY user confirmation before sending. Never auto-sends.",
        parameters =
          mapOf(
            "app" to Schema.enumeration(values = MESSAGE_APPS, description = "Messaging app."),
            "recipient" to Schema.string(description = "Recipient contact name or phone number."),
            "message" to Schema.string(description = "Message body text to prepare."),
          ),
      ),
      FunctionDeclaration(
        name = FN_PREPARE_PHONE_CALL,
        description =
          "Request user confirmation to open the Android dialer with a contact name or phone number. Never places a call automatically.",
        parameters =
          mapOf(
            "recipientOrNumber" to
              Schema.string(description = "Contact name or phone number to dial after confirmation."),
          ),
      ),
      FunctionDeclaration(
        name = FN_REQUEST_SENSITIVE_ACTION,
        description =
          "Request user confirmation for sensitive/irreversible actions: locking the screen, deleting a Termux script file, or preparing a social media comment/post. Never executes automatically.",
        parameters =
          mapOf(
            "actionType" to
              Schema.enumeration(
                values = SENSITIVE_ACTION_TYPES,
                description = "Sensitive action requiring confirmation.",
              ),
            "target" to Schema.string(description = "Target app or filename."),
            "detail" to Schema.string(description = "Optional comment/post text or reason."),
          ),
        optionalParameters = listOf("target", "detail"),
      ),
      FunctionDeclaration(
        name = FN_CONTROL_LISTENING,
        description = "Stop JARVIS microphone and background listening when the owner asks to stop listening.",
        parameters =
          mapOf(
            "state" to Schema.enumeration(values = listOf("OFF"), description = "Use OFF to stop listening."),
          ),
      ),
    )

  val declaredFunctionNames: List<String> =
    listOf(
      FN_OPEN_APP,
      FN_SEARCH_YOUTUBE,
      FN_OPEN_SETTINGS,
      FN_CONTROL_FLASHLIGHT,
      FN_CONTROL_VOLUME,
      FN_CONTROL_BRIGHTNESS,
      FN_ACCESSIBILITY_ACTION,
      FN_READ_DEVICE_STATUS,
      FN_COPY_CLIPBOARD,
      FN_OPEN_URL,
      FN_PREPARE_MESSAGE,
      FN_PREPARE_PHONE_CALL,
      FN_REQUEST_SENSITIVE_ACTION,
      FN_CONTROL_LISTENING,
    )

  val tool: Tool = Tool.functionDeclarations(declarations)

  fun isKnownFunction(name: String): Boolean = name in declaredFunctionNames

  fun isSensitiveFunction(name: String): Boolean = name in SENSITIVE_FUNCTIONS

  fun extractStringArgs(call: FunctionCallPart): Map<String, String> =
    call.args.entries.associate { (key, element) ->
      key to (extractPrimitiveText(element).trim())
    }

  fun extractPrimitiveText(element: JsonElement): String =
    try {
      element.jsonPrimitive.contentOrNull.orEmpty()
    } catch (_: Exception) {
      element.toString().trim('"')
    }

  fun isSafeHttpUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return false
    val lower = trimmed.lowercase()
    if (lower.startsWith("javascript:") ||
      lower.startsWith("file:") ||
      lower.startsWith("content:") ||
      lower.startsWith("intent:") ||
      lower.startsWith("data:")
    ) {
      return false
    }
    val candidate = if (lower.startsWith("http://") || lower.startsWith("https://")) trimmed else "https://$trimmed"
    return (candidate.startsWith("http://") || candidate.startsWith("https://")) &&
      candidate.substringAfter("://").isNotBlank() &&
      !candidate.contains(' ')
  }

  fun normalizeUrl(raw: String): String {
    val trimmed = raw.trim()
    val lower = trimmed.lowercase()
    return if (lower.startsWith("http://") || lower.startsWith("https://")) trimmed else "https://$trimmed"
  }

  fun formatCallSummary(callName: String, args: Map<String, String>): String {
    val formattedArgs =
      if (args.isEmpty()) ""
      else args.entries.joinToString(", ") { (k, v) -> "$k=${v.take(40)}" }
    return "$callName($formattedArgs)"
  }

  fun mapToTabNumber(callName: String, args: Map<String, String>): Int =
    when (callName) {
      FN_SEARCH_YOUTUBE -> 7
      FN_OPEN_APP -> {
        val target = args["appName"].orEmpty().lowercase()
        when {
          "youtube" in target || "ইউটিউব" in target -> 7
          "telegram" in target || "টেলিগ্রাম" in target -> 8
          else -> 9
        }
      }
      FN_READ_DEVICE_STATUS ->
        when (args["section"].orEmpty().uppercase()) {
          "BATTERY" -> 1
          "NETWORK" -> 2
          "SMS" -> 3
          "NOTIFICATIONS" -> 4
          "DEVICE", "SCREEN_INFO" -> 5
          else -> 9
        }
      FN_PREPARE_MESSAGE ->
        if (args["app"].orEmpty().equals("TELEGRAM", ignoreCase = true)) 8
        else if (args["app"].orEmpty().equals("SMS", ignoreCase = true)) 3
        else 9
      else -> 9
    }
}
