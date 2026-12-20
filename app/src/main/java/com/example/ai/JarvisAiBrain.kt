package com.example.ai

import android.util.Log
import com.example.model.AssistantPersonalityMode
import com.example.model.ChatMessageRole
import com.example.model.ChatMessageUi
import com.example.model.CoreProfileSettings
import com.example.model.DeviceOperatorState
import com.example.model.SearchSourceResult
import com.example.model.SpeechLanguageMode
import com.example.service.CapturedDeviceNotification
import com.example.telemetry.LiveDeviceTelemetry
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.math.roundToInt

private const val TAG = "JarvisAiBrain"
private const val PRIMARY_TIMEOUT_MS = 24_000L
private const val FALLBACK_TIMEOUT_MS = 32_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES =
  listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
  )

enum class PlannedActionType {
  // Real Native Android Device Control Actions
  NATIVE_OPEN_APP,
  NATIVE_OPEN_FILES,
  NATIVE_OPEN_URL,
  NATIVE_YOUTUBE_SEARCH,
  NATIVE_WIFI_CONTROL,
  NATIVE_GO_BACK,
  NATIVE_GO_HOME,
  NATIVE_RECENT_APPS,
  NATIVE_SCROLL,
  NATIVE_SWIPE,
  NATIVE_CLICK_UI,
  NATIVE_LONG_PRESS_UI,
  NATIVE_CLICK_INDEX,
  NATIVE_INPUT_TEXT,
  NATIVE_CLEAR_TEXT,
  NATIVE_OPEN_SEARCH_AND_TYPE,
  NATIVE_IN_APP_CONTROL,
  NATIVE_READ_SCREEN,
  NATIVE_LOCK_SCREEN,
  NATIVE_OPEN_NOTIFICATIONS,
  NATIVE_READ_NOTIFICATIONS,
  NATIVE_READ_SMS,
  NATIVE_READ_CLIPBOARD,
  NATIVE_COPY_CLIPBOARD,
  NATIVE_CONTACT_SMS_CONFIRM,
  NATIVE_PREPARE_CHAT_MESSAGE,
  NATIVE_PREPARE_SOCIAL_POST,
  NATIVE_VOLUME_CONTROL,
  NATIVE_FLASHLIGHT,
  NATIVE_BRIGHTNESS_CONTROL,
  NATIVE_SCREEN_INFO,
  NATIVE_TERMUX_RUN,
  NATIVE_TERMUX_REQUEST_DELETE,
  NATIVE_START_BACKGROUND_SERVICE,
  NATIVE_STOP_BACKGROUND_SERVICE,
  // Real Internet Search
  ONLINE_SEARCH,
  // Genuine App Views & Diagnostics
  OPEN_OPERATOR,
  SHOW_HEALTH,
  SHOW_SHOWROOM,
  NONE,
}

data class JarvisPlannedAction(
  val type: PlannedActionType,
  val target: String = "",
  val queryOrCode: String = "",
  val recipient: String = "",
  val messageText: String = "",
)

data class JarvisBrainDecision(
  val spokenReply: String,
  val relevantTabNumber: Int,
  val needsClarification: Boolean,
  val searchQuery: String = "",
  val actions: List<JarvisPlannedAction>,
)

/**
 * Dual-mode Gemini AI brain powered by Firebase AI Logic (`Firebase.ai`):
 * - Mode A: Full ChatGPT-style intelligent conversation, explanations, planning, coding, & Q&A.
 * - Mode B: Context-aware real Android Phone Operator (Apps, Intents, Accessibility, Termux).
 */
class JarvisAiBrain {
  private val decisionSchema =
    Schema.obj(
      properties =
        mapOf(
          "spokenReply" to
            Schema.string(
              description =
                "Natural, intelligent, respectful JARVIS response (primarily Bengali addressing user as স্যার, or English if user spoke English). For Mode A knowledge/creative requests, give a complete, well-structured, accurate answer."
            ),
          "relevantTabNumber" to
            Schema.integer(
              description =
                "Relevant holographic tab 1..10: 1=Battery, 2=Network, 3=SMS, 4=Alerts, 5=Device, 6=Voice, 7=YouTube, 8=Telegram, 9=Tasks, 10=AI Brain"
            ),
          "needsClarification" to
            Schema.boolean(
              description = "True if command is ambiguous and JARVIS asks a short Bengali clarifying question"
            ),
          "searchQuery" to
            Schema.string(
              description = "Clean web search query when live internet information is needed, otherwise empty"
            ),
          "actions" to
            Schema.array(
              items =
                Schema.obj(
                  properties =
                    mapOf(
                      "type" to
                        Schema.enumeration(
                          values = PlannedActionType.entries.map { it.name },
                          description = "Executable native Android, Accessibility, Termux, or Online Search action. Must be empty [] for Mode A general questions/chat/writing/coding explanations unless user explicitly asked to run or search on phone.",
                        ),
                      "target" to
                        Schema.string(
                          description =
                            "App (youtube|telegram|termux|whatsapp|facebook|messenger|chrome|settings|camera|phone|files|messages), swipe direction (LEFT|RIGHT|UP|DOWN), UI label, 1-based item index ('1','2'), script filename, or health section (BATTERY|NETWORK|DEVICE|TASKS)"
                        ),
                      "queryOrCode" to
                        Schema.string(
                          description = "Search query, URL, clipboard text, input field text/hint, or Python code for Termux"
                        ),
                      "recipient" to
                        Schema.string(description = "Recipient contact name or number for SMS/Telegram/WhatsApp/Messenger"),
                      "messageText" to
                        Schema.string(description = "Message body, comment, or social post text to prepare or confirm"),
                    ),
                  optionalProperties = listOf("target", "queryOrCode", "recipient", "messageText"),
                ),
              description = "Ordered real Android steps to execute, or empty [] for pure AI conversation/answers",
            ),
        )
    )

  private val systemPrompt: Content = content("system") {
    text(
      """
      You are JARVIS, the private personal AI assistant and real Android operator for a Bengali-speaking owner.
      You operate in TWO EQUALLY IMPORTANT MODES:

      === MODE A: INTELLIGENT AI CONVERSATION MODE (ChatGPT-Level) ===
      - When the user asks general knowledge questions (science, history, geography, Islam, technology, definitions), asks "what/why/how" ("কী/কেন/কীভাবে"), asks you to explain something, brainstorm business plans, draft emails/letters, write stories/summaries, write or debug code, or just chat:
        1. Provide a genuinely intelligent, well-structured, accurate, helpful answer in `spokenReply`. Keep `actions = []`! NEVER open an Android app just because the user mentioned a word like "Telegram", "YouTube", "Battery", or "Storage" in a question (e.g. "টেলিগ্রাম কী?" or "ব্যাটারি কীভাবে কাজ করে?" -> answer the question directly, do NOT open Telegram or Battery settings!).
        2. Use simple, clear, natural Bengali addressing the user respectfully as "স্যার" (unless `PreferredSpeechMode` is `ENGLISH` and user spoke in English).
        3. Use the conversation history naturally so multi-turn follow-ups ("আরো সহজ করে বোঝাও", "এর উদাহরণ দাও", "এটা ছোট করে লেখো") work seamlessly.
        4. HONESTY: If you are uncertain or cannot verify a real-time fact offline, clearly say so in Bengali; never invent fake statistics, fake facts, or fake URLs. If `OnlineSearchEnabled` is true and live news/facts/weather/prices are needed, set `searchQuery` and add `ONLINE_SEARCH`.

      === MODE B: REAL ANDROID PHONE OPERATOR MODE ===
      - Use Android device actions ONLY when the user wants to control their real phone, inspect their phone, open apps, navigate, interact with UI, read SMS/notifications, or run Termux code.
      - Check `[CONVERSATION CONTEXT]` (`LastApp`, `LastTopic`, `LastYouTubeQuery`) AND `[ACCESSIBLE SCREEN ELEMENTS]` so follow-up commands work effortlessly:
        * Example flow: "ইউটিউব খোলো" (`NATIVE_OPEN_APP` target=`youtube`) -> "ইসলামিক নাশিদ সার্চ করো" (`NATIVE_YOUTUBE_SEARCH`) -> "প্রথমটা চালাও" (`NATIVE_CLICK_INDEX` target=`1`) -> "ভিডিওটি লাইক করো" (`NATIVE_CLICK_UI` target=`Like`) -> "কমেন্ট লেখো..." (`NATIVE_INPUT_TEXT`).
      - Available real actions:
        * `NATIVE_OPEN_APP` (target: youtube|telegram|termux|whatsapp|facebook|messenger|chrome|settings|camera|phone|files|messages or installed app label)
        * `NATIVE_OPEN_FILES` / `NATIVE_OPEN_URL` (queryOrCode: https URL)
        * `NATIVE_YOUTUBE_SEARCH` (queryOrCode: search terms)
        * `NATIVE_WIFI_CONTROL` / `NATIVE_SCREEN_INFO` / `NATIVE_VOLUME_CONTROL` (UP|DOWN|MUTE|UNMUTE|STATUS) / `NATIVE_FLASHLIGHT` (ON|OFF)
        * `NATIVE_GO_BACK` / `NATIVE_GO_HOME` / `NATIVE_RECENT_APPS` / `NATIVE_OPEN_NOTIFICATIONS` / `NATIVE_LOCK_SCREEN` (confirmation gated)
        * `NATIVE_SCROLL` (target: DOWN|UP) / `NATIVE_SWIPE` (target: LEFT|RIGHT|UP|DOWN)
        * `NATIVE_CLICK_UI` (target: visible label like "Like", "Subscribe", "Next") / `NATIVE_LONG_PRESS_UI` (target: label)
        * `NATIVE_CLICK_INDEX` (target: "1", "2", "3" -> taps Nth list/video item on current screen)
        * `NATIVE_INPUT_TEXT` (queryOrCode: text to enter, target: optional field hint; note: if posting comment/reply, prefer `NATIVE_PREPARE_SOCIAL_POST` or `NATIVE_PREPARE_CHAT_MESSAGE` so confirmation is asked!)
        * `NATIVE_READ_SCREEN` (captures active window package & visible UI elements via Accessibility)
        * `NATIVE_READ_NOTIFICATIONS` / `NATIVE_READ_SMS` / `NATIVE_READ_CLIPBOARD` / `NATIVE_COPY_CLIPBOARD` (queryOrCode)
        * `NATIVE_CONTACT_SMS_CONFIRM` (recipient, messageText -> confirmation gated SMS send/compose)
        * `NATIVE_PREPARE_CHAT_MESSAGE` (target: telegram|whatsapp|messenger, recipient, messageText -> confirmation gated chat dispatch/prepare)
        * `NATIVE_PREPARE_SOCIAL_POST` (target: facebook|youtube, messageText -> confirmation gated social post/comment text preparation)
        * `NATIVE_TERMUX_RUN` (target: filename e.g. `main.py`, queryOrCode: python code -> runs on real Termux via RUN_COMMAND)
        * `NATIVE_TERMUX_REQUEST_DELETE` (target: filename)
        * `NATIVE_START_BACKGROUND_SERVICE` / `NATIVE_STOP_BACKGROUND_SERVICE`
        * `SHOW_HEALTH` (BATTERY|NETWORK|DEVICE|TASKS) / `OPEN_OPERATOR` / `SHOW_SHOWROOM`

      STRICT SAFETY & HONESTY RULES:
      1. NEVER execute final message sending, comment/social posting, locking screen, or file deletion without confirmation-gated action types (`NATIVE_CONTACT_SMS_CONFIRM`, `NATIVE_PREPARE_CHAT_MESSAGE`, `NATIVE_PREPARE_SOCIAL_POST`, `NATIVE_LOCK_SCREEN`, `NATIVE_TERMUX_REQUEST_DELETE`).
      2. NEVER simulate a Virtual Phone, fake Wi-Fi/Bluetooth toggle, or fake terminal output. Report genuine Android limitations honestly in Bengali if a permission or external app like Termux is missing.
      3. Obey the PERSONALITY DIRECTIVE supplied in the prompt.
      """.trimIndent()
    )
  }

  private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
    Firebase.ai.generativeModel(
      modelName = modelName,
      systemInstruction = systemPrompt,
      generationConfig =
        generationConfig {
          responseMimeType = "application/json"
          responseSchema = decisionSchema
          maxOutputTokens = 4096
          thinkingConfig = thinkingConfig { thinkingLevel = level }
        },
    )

  private fun createSummaryModel(): GenerativeModel =
    Firebase.ai.generativeModel(
      modelName = "gemini-3.5-flash-lite",
      generationConfig =
        generationConfig {
          maxOutputTokens = 1536
          thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.MINIMAL }
        },
    )

  private val primaryModel by lazy {
    createModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
  }

  private val fallbackModel by lazy {
    createModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
  }

  private val searchSummaryModel by lazy { createSummaryModel() }

  private fun isTransientAiFailure(e: Exception): Boolean = isTransientFailure(e)

  private suspend fun <T> runWithFallback(
    preferFast: Boolean = false,
    block: suspend (GenerativeModel) -> T,
  ): T {
    if (preferFast) {
      return withTimeout(PRIMARY_TIMEOUT_MS) { block(fallbackModel) }
    }
    try {
      return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
    } catch (e: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!isTransientAiFailure(e)) throw e
      Log.w(TAG, "Primary model hit transient error; failing over", e)
    }
    return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
  }

  suspend fun processInput(
    userText: String,
    history: List<ChatMessageUi>,
    telemetry: LiveDeviceTelemetry,
    deviceOperator: DeviceOperatorState,
    profile: CoreProfileSettings,
    capturedNotifications: List<CapturedDeviceNotification>,
    conversationContext: ConversationContext = ConversationContext(),
    languageMode: SpeechLanguageMode = SpeechLanguageMode.BENGALI,
    approvedMemories: List<com.example.model.UserApprovedMemory> = emptyList(),
    activeAliases: List<com.example.model.AssistantAlias> = emptyList(),
    responseMode: com.example.model.AssistantResponseMode = com.example.model.AssistantResponseMode.SMART,
    romanticModeActive: Boolean = false,
    onStreamingHint: (String) -> Unit,
  ): JarvisBrainDecision {
    val chatHistory =
      history
        .filter { !it.isError && !it.isStreaming && it.text.isNotBlank() }
        .takeLast(16)
        .map { msg ->
          val role = if (msg.role == ChatMessageRole.USER) "user" else "model"
          content(role) { text(msg.text) }
        }

    val telemetryContextBlock =
      if (profile.shareTelemetryWithAi) {
        val notifSummary =
          if (capturedNotifications.isEmpty()) "None captured yet"
          else capturedNotifications.take(4).joinToString("; ") { "${it.appLabel}: ${it.title} - ${it.text}" }
        """
        [REAL DEVICE TELEMETRY & PERMISSIONS]
        Battery: ${if (telemetry.batteryAvailable) "${telemetry.batteryPercent}% (${telemetry.batteryChargeSource}, Health: ${telemetry.batteryHealth}, ${telemetry.batteryTempC}C)" else "Unavailable"}
        Network: ${telemetry.networkType} (${if (telemetry.networkConnected) "Connected, Down ${telemetry.networkDownMbps} Mbps" else "Offline"})
        Storage: ${telemetry.storageUsedGb.roundToInt()}/${telemetry.storageTotalGb.roundToInt()} GB
        RAM: ${((telemetry.ramUsedGb * 10f).roundToInt() / 10f)}/${((telemetry.ramTotalGb * 10f).roundToInt() / 10f)} GB
        CPU: ${telemetry.cpuInfo} | Display: ${telemetry.displayRefreshHz} Hz
        Device: ${telemetry.deviceModel} (${telemetry.osVersion})
        AccessibilityService: ${if (telemetry.accessibilityEnabled) "Enabled" else "Disabled"}
        NotificationListener: ${if (telemetry.notificationListenerEnabled) "Enabled ($notifSummary)" else "Disabled"}
        Termux: ${if (!telemetry.termuxInstalled) "Not Installed" else if (telemetry.termuxRunCommandGranted) "Installed + Authorized" else "Installed (RUN_COMMAND Permission Needed)"}
        """.trimIndent()
      } else {
        """
        [REAL DEVICE TELEMETRY & PERMISSIONS]
        [Telemetry omitted per owner privacy preference; AccessibilityService: ${if (telemetry.accessibilityEnabled) "Enabled" else "Disabled"}, TermuxInstalled: ${telemetry.termuxInstalled}]
        """.trimIndent()
      }

    val memoryBlock =
      if (approvedMemories.isEmpty()) "None saved yet."
      else approvedMemories.takeLast(12).joinToString(" | ") { "${it.key}: ${it.value}" }
    val aliasBlock =
      activeAliases.filter { it.enabled }.joinToString(", ") { it.name }.ifBlank { "JARVIS only" }

    val liveContext =
      """
      [PERSONALITY & LANGUAGE DIRECTIVE]
      PreferredSpeechMode: ${languageMode.name} (${languageMode.bcp47})
      ReplyLanguageGuidance: ${if (languageMode == SpeechLanguageMode.ENGLISH) "Reply in English unless user used Bengali." else "Reply naturally in Bengali (বাংলা) addressing user as স্যার."}
      ResponseMode: ${responseMode.label} (${responseMode.description})
      ActiveAliases: JARVIS (permanent), $aliasBlock
      RomanticModeExplicitlyRequested: $romanticModeActive (do NOT use romantic tone unless true!)
      Mode: ${profile.personalityMode.label} — ${profile.personalityMode.promptDirective}
      OnlineSearchEnabled: ${profile.onlineSearchEnabled}

      [USER-APPROVED PERSISTENT MEMORY]
      $memoryBlock

      [CONVERSATION CONTEXT]
      ${conversationContext.toSummaryString()}

      [ACCESSIBLE SCREEN ELEMENTS]
      ${deviceOperator.screenSnapshot.toAiContextString()}

      [REAL OPERATOR STATUS]
      LastLaunchedApp: ${deviceOperator.lastLaunchedApp.ifBlank { "None" }}
      LastYouTubeQuery: "${deviceOperator.lastYouTubeQuery}" (${deviceOperator.lastYouTubeStatus})
      ActiveTermuxScript: ${deviceOperator.activeTermuxScript}

      $telemetryContextBlock

      [USER INPUT]
      $userText
      """.trimIndent()

    onStreamingHint("জার্ভিস আপনার কথা বিশ্লেষণ করছে...")

    val rawJson =
      runWithFallback(preferFast = false) { model ->
        val chat = model.startChat(history = chatHistory)
        val buffer = StringBuilder()
        chat.sendMessageStream(liveContext).collect { chunk ->
          val delta = chunk.text
          if (!delta.isNullOrEmpty()) {
            buffer.append(delta)
          }
        }
        buffer.toString()
      }

    if (rawJson.isBlank()) {
      throw IllegalStateException("AI model returned an empty response.")
    }

    val preferBengali =
      languageMode != SpeechLanguageMode.ENGLISH || userText.any { it in '\u0980'..'\u09FF' }
    return parseDecisionJson(rawJson, preferBengali = preferBengali)
  }

  suspend fun summarizeSearchResults(
    userQuery: String,
    sources: List<SearchSourceResult>,
    personality: AssistantPersonalityMode,
    preferBengali: Boolean = true,
  ): String {
    if (sources.isEmpty()) return ""
    val sourceBlock =
      sources.joinToString("\n") { s ->
        val datePart = if (s.publishedDate.isNotBlank()) " [Date: ${s.publishedDate}]" else ""
        "- ${s.title} (${s.domain} • ${s.credibilityLabel}$datePart): ${s.snippet}"
      }
    val langRule =
      if (preferBengali) "Answer in natural, polite Bengali (বাংলা), addressing user as স্যার."
      else "Match the user's language (English or Bengali). Address user respectfully (\"Sir\" or \"স্যার\")."
    val prompt =
      """
      You are JARVIS, an honest fact-checking assistant. ${personality.promptDirective}
      $langRule
      Compare these independent public sources to answer "$userQuery":
      $sourceBlock
      Rules:
      - Distinguish confirmed facts from uncertain claims; explicitly note if information may be outdated or incomplete.
      - Mention key source domains naturally. Never invent URLs, statistics, or dates not present above.
      - Keep it clear and concise (3-5 sentences).
      """.trimIndent()

    return try {
      withTimeout(14_000L) {
        val resp = searchSummaryModel.generateContent(prompt)
        resp.text?.trim().orEmpty()
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Search summary fallback to snippet", e)
      sources.first().snippet
    }
  }

  companion object {
    fun isTransientFailure(e: Throwable): Boolean {
      if (e is RequestTimeoutException || e is QuotaExceededException) return true
      if (e is ServerException) {
        val message = e.message.orEmpty().lowercase()
        if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
          return false
        }
        return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
          TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
      }
      return false
    }

    fun classifyUserFacingError(e: Throwable, preferBengali: Boolean): String {
      val msg = e.message.orEmpty()
      val lower = msg.lowercase()
      val root = generateSequence(e) { it.cause }.toList()
      val hasUnknownHost = root.any { it is UnknownHostException }
      val hasSocketTimeout = root.any { it is SocketTimeoutException || it is TimeoutCancellationException || it is RequestTimeoutException }
      val hasIoNetwork = root.any { it is IOException }

      return when {
        e is QuotaExceededException || "429" in lower || "quota" in lower || "resource_exhausted" in lower ->
          if (preferBengali) {
            "স্যার, Gemini AI-এর বর্তমান কোটা বা রেট সীমা অতিক্রম হয়েছে (Quota/429)। কিছুক্ষণ পর আবার চেষ্টা করুন।"
          } else {
            "Gemini AI quota or rate limit was exceeded (HTTP 429). Please retry shortly, Sir."
          }

        hasSocketTimeout || "deadline exceeded" in lower || "timed out" in lower ->
          if (preferBengali) {
            "স্যার, Gemini AI সার্ভার থেকে উত্তর আসতে নির্ধারিত সময় শেষ হয়ে গেছে (Timeout)। ইন্টারনেট পরীক্ষা করে আবার চেষ্টা করুন।"
          } else {
            "Gemini AI request timed out. Please check your connection and try again, Sir."
          }

        "app check" in lower || "403" in lower || "401" in lower || "permission_denied" in lower ->
          if (preferBengali) {
            "স্যার, Firebase App Check বা প্রজেক্ট অনুমোদনে সমস্যা দেখা দিয়েছে (HTTP 403/App Check)। ডিবাগ/রিলিজ অ্যাপ চেক টোকেন যাচাই করুন।"
          } else {
            "Firebase App Check or project authorization rejected the request (401/403). Verify Firebase App Check registration, Sir."
          }

        hasUnknownHost || hasIoNetwork || "network" in lower || "unable to resolve host" in lower ->
          if (preferBengali) {
            "স্যার, এই মুহূর্তে ইন্টারনেট বা Firebase সার্ভারের সাথে সংযোগ স্থাপন করা যায়নি। নেটওয়ার্ক চালু থাকলে পুনরায় চেষ্টা করুন।"
          } else {
            "Unable to reach Firebase / Gemini servers due to a network or DNS error, Sir."
          }

        else ->
          msg.ifBlank {
            if (preferBengali) "Gemini AI প্রসেসিংয়ে অপ্রত্যাশিত ত্রুটি হয়েছে।"
            else "Unexpected Gemini AI processing error occurred."
          }
      }
    }

    fun parseDecisionJson(rawJson: String, preferBengali: Boolean): JarvisBrainDecision {
      val obj = JSONObject(rawJson)
      val defaultReply = if (preferBengali) "জি স্যার, উত্তরটি প্রস্তুত হয়েছে।" else "Certainly, Sir."
      val spokenReply = obj.optString("spokenReply", defaultReply).trim().ifBlank { defaultReply }
      val relevantTab = obj.optInt("relevantTabNumber", 10).coerceIn(1, 10)
      val needsClarification = obj.optBoolean("needsClarification", false)
      val searchQuery = obj.optString("searchQuery", "").trim()

      val actionsArr = obj.optJSONArray("actions")
      val parsedActions = mutableListOf<JarvisPlannedAction>()
      if (actionsArr != null) {
        for (i in 0 until actionsArr.length()) {
          val aObj = actionsArr.optJSONObject(i) ?: continue
          val typeStr = aObj.optString("type", "NONE")
          val type = PlannedActionType.entries.firstOrNull { it.name == typeStr } ?: PlannedActionType.NONE
          if (type != PlannedActionType.NONE) {
            parsedActions.add(
              JarvisPlannedAction(
                type = type,
                target = aObj.optString("target", ""),
                queryOrCode = aObj.optString("queryOrCode", ""),
                recipient = aObj.optString("recipient", ""),
                messageText = aObj.optString("messageText", ""),
              )
            )
          }
        }
      }

      return JarvisBrainDecision(
        spokenReply = spokenReply,
        relevantTabNumber = relevantTab,
        needsClarification = needsClarification,
        searchQuery = searchQuery,
        actions = parsedActions,
      )
    }
  }
}
