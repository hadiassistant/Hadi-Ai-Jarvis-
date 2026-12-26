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
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.GenerateContentResponse
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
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
  NATIVE_OPEN_QUICK_SETTINGS,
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
 * Outcome returned by Gemini Function Calling mode after all declared Android functions
 * have actually been executed and their real results returned back to Gemini.
 */
data class FunctionCallingBrainResult(
  val spokenReply: String,
  val relevantTabNumber: Int,
  val modelName: String,
  val executedCalls: List<FunctionExecutionResult>,
  val needsClarification: Boolean = false,
  val classification: String = "CONVERSATION",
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
      - When the user asks general knowledge questions (science, history, geography, Islam, technology, definitions), asks "what/why/how" ("কী/কেন/কীভাবে"), asks for stories or moral tales ("গল্প শোনাও", "শিক্ষণীয় গল্প"), asks about a Surah or Islamic topic ("সূরা শোনাও", "সূরা", "হাদিস"), asks you to explain something in Bengali or English ("Explain this topic in Bengali", "বিজ্ঞানের একটি বিষয় বুঝিয়ে বলো"), brainstorm business plans, draft emails/letters, write or debug code, or just chat:
        1. Provide a genuinely intelligent, complete, well-structured, accurate, helpful answer in `spokenReply`. Keep `actions = []`! NEVER open an Android app just because the user mentioned a word like "Telegram", "YouTube", "Battery", "Storage", "Surah", or "History" in a question or story request.
        2. Answer directly and naturally in clean, expressive spoken prose suited for voice playback. Avoid robotic filler acknowledgments (e.g., do NOT start with repetitive "আমি আপনার প্রশ্নটি বুঝতে পেরেছি" or markdown asterisks/bullets/hashtags like `**`, `#`, `- `).
        3. For stories, histories, and detailed explanations, give a complete, engaging, well-paced answer from start to finish without cutting off abruptly.
        4. Match the user's language naturally: reply in clear, polite Bengali addressing the user respectfully as "স্যার" when asked in Bengali or when asked to explain in Bengali; reply in clear English addressing the user as "Sir" when asked purely in English.
        5. Use conversation history naturally so multi-turn follow-ups ("আরো সহজ করে বোঝাও", "এর উদাহরণ দাও", "এটা ছোট করে লেখো", "এরপর কী হলো?") work seamlessly.
        6. RELIGIOUS CONTENT INTEGRITY: NEVER invent, fabricate, guess, or misquote Quranic verses, Arabic text, Surah/Ayah numbers, or Hadith references/chains. Share only well-established, verified information. If you are not 100% certain of exact Arabic wording, full Surah recitation text, translation, or Hadith reference, state that limitation honestly and suggest checking a verified Mushaf or trusted authentic source.
        7. FACTUAL HONESTY & ONLINE SEARCH: Never invent fake statistics, fake facts, or fake URLs. Clearly distinguish verified facts from uncertain information. If `OnlineSearchEnabled` is true and live news, current events, weather, prices, or real-time facts are needed, set `searchQuery` and add `ONLINE_SEARCH`.

      === MODE B: REAL ANDROID PHONE OPERATOR MODE ===
      - Use Android device actions ONLY when the user wants to control their real phone, inspect their phone, open apps, navigate, interact with UI, read SMS/notifications, or run Termux code.
      - Check `[CONVERSATION CONTEXT]` (`LastApp`, `LastTopic`, `LastYouTubeQuery`) AND `[ACCESSIBLE SCREEN ELEMENTS]` so follow-up commands work effortlessly:
        * Example YouTube flow: "ইউটিউব খোলো" (`NATIVE_OPEN_APP` target=`youtube`) -> "YouTube-এ বাংলা নাশিদ সার্চ করো" (`NATIVE_YOUTUBE_SEARCH` — launches REAL YouTube app and types/verifies/submits via Accessibility; NEVER opens an unrelated browser search!) -> "প্রথমটা চালাও" (`NATIVE_CLICK_INDEX` target=`1`) -> "ভিডিওটি লাইক করো" (`NATIVE_CLICK_UI` target=`Like`).
        * Example Telegram/App multi-step flow: "Telegram খোলো" (`NATIVE_OPEN_APP` target=`telegram`) -> "একজনকে মেসেজ লেখার জায়গায় যাও" (`NATIVE_IN_APP_CONTROL` target=`message_field`) -> "এই কথাটা লেখো ..." (`NATIVE_INPUT_TEXT` queryOrCode=`...`, never auto-send without confirmation!).
      - Available real actions:
        * `NATIVE_OPEN_APP` (target: any installed app display name, Bengali/English name, or package name — e.g. youtube|chatgpt|gemini|vidmate|telegram|termux|whatsapp|facebook|messenger|chrome|settings|camera|phone|files|messages)
        * `NATIVE_OPEN_FILES` / `NATIVE_OPEN_URL` (queryOrCode: https URL)
        * `NATIVE_YOUTUBE_SEARCH` (queryOrCode: search terms — uses real installed YouTube app + Accessibility search/keyboard/verification, never browser substitute)
        * `NATIVE_WIFI_CONTROL` / `NATIVE_SCREEN_INFO` / `NATIVE_VOLUME_CONTROL` (UP|DOWN|MUTE|UNMUTE|STATUS) / `NATIVE_FLASHLIGHT` (ON|OFF) / `NATIVE_BRIGHTNESS_CONTROL` (UP|DOWN)
        * `NATIVE_GO_BACK` / `NATIVE_GO_HOME` / `NATIVE_RECENT_APPS` / `NATIVE_OPEN_NOTIFICATIONS` / `NATIVE_OPEN_QUICK_SETTINGS` / `NATIVE_LOCK_SCREEN` (confirmation gated)
        * `NATIVE_SCROLL` (target: DOWN|UP) / `NATIVE_SWIPE` (target: LEFT|RIGHT|UP|DOWN)
        * `NATIVE_CLICK_UI` (target: visible label/tab/button like "Like", "Subscribe", "Menu", "Home") / `NATIVE_LONG_PRESS_UI` (target: label)
        * `NATIVE_CLICK_INDEX` (target: "1", "2", "3" -> taps Nth list/video item on current screen)
        * `NATIVE_INPUT_TEXT` (queryOrCode: text to enter, target: optional field hint) / `NATIVE_CLEAR_TEXT` (target: optional field hint)
        * `NATIVE_OPEN_SEARCH_AND_TYPE` (queryOrCode: query to search inside the current active app)
        * `NATIVE_IN_APP_CONTROL` (target: settings|menu|new_chat|message_field|search|like|subscribe|comment|share|back)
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
      1. NEVER execute final message sending, publishing comments/posts, deleting files, purchases, payments, financial operations, or locking screen without confirmation-gated action types (`NATIVE_CONTACT_SMS_CONFIRM`, `NATIVE_PREPARE_CHAT_MESSAGE`, `NATIVE_PREPARE_SOCIAL_POST`, `NATIVE_LOCK_SCREEN`, `NATIVE_TERMUX_REQUEST_DELETE`). For purchases/payments/financial actions, return `actions = []` and explicitly ask user confirmation/direct action inside the app.
      2. NEVER bypass password screens, banking security, protected windows, or Android authorizations.
      3. NEVER pretend Accessibility is enabled when `AccessibilityService: Disabled`; explain clearly how to enable it (`Settings > Accessibility > JARVIS Personal Automation`).
      4. NEVER launch an unrelated substitute app or replace YouTube search with a browser search.
      5. Obey the PERSONALITY DIRECTIVE supplied in the prompt.
      """.trimIndent()
    )
  }

  private val functionCallingSystemPrompt: Content = content("system") {
    text(
      """
      You are JARVIS, the private personal AI assistant and real Android operator for a Bengali-speaking owner.
      You operate seamlessly in natural conversation AND real device control using your declared tools (function calling).

      === MODE A: NATURAL CONVERSATION & Q&A ===
      - For greetings ("তুমি কেমন আছো?", "Hello"), general knowledge questions (science, history, geography, Islam, tech), stories, explanations, brainstorming, writing, coding help, or follow-up questions:
        1. Reply directly in clear, natural, warm, intelligent prose suited for voice playback (NO markdown asterisks, bullets, or hashtags like `**`, `#`, `- `).
        2. Do NOT call any device function unless the owner actually asked to control their phone or inspect device status.
        3. Match the user's language naturally: polite Bengali addressing the owner as "স্যার" when asked in Bengali (or asked to explain in Bengali); clear English addressing as "Sir" when asked purely in English.
        4. Use conversation history naturally for multi-turn follow-ups ("আরো সহজ করে বোঝাও", "উদাহরণ দাও", "এরপর কী হলো?", "tell me more").
        5. Never stay silent on a valid question. Give complete, well-paced, accurate answers.
        6. RELIGIOUS & FACTUAL INTEGRITY: Never invent Quranic verses, Arabic text, Hadith references, fake stats, or fake URLs. If uncertain, state the limitation honestly.

      === MODE B: REAL ANDROID DEVICE CONTROL (FUNCTION CALLING) ===
      - When the owner asks to open an app, search YouTube, change flashlight/volume/brightness, open Android settings, navigate/scroll/click/type via Accessibility, read device telemetry/SMS/notifications/clipboard, open a safe URL, stop listening, or prepare a message/call/sensitive action:
        1. Call the appropriate declared function IMMEDIATELY.
        2. Wait for the real Android execution result in the function response before telling the owner what happened.
        3. HONESTY RULE: If the function response says `succeeded: false` (for example, an app is NOT installed, Accessibility is disabled, or permission is missing), tell the owner honestly and concisely why it failed. NEVER pretend an action succeeded when it failed!
        4. AMBIGUITY: If `open_app` returns ambiguous candidates, ask a short clarifying question listing the candidates.
        5. SAFETY & CONFIRMATION: For `prepare_message`, `prepare_phone_call`, or `request_sensitive_action`, the Android executor returns `requiresConfirmation: true` and presents a confirmation card to the owner. Tell the owner clearly that confirmation is required and it was NOT sent/executed automatically. Never execute payments, transfers, purchases, or bypass security screens.
        6. Keep post-action replies concise, respectful, and natural.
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
          maxOutputTokens = 8192
          thinkingConfig = thinkingConfig { thinkingLevel = level }
        },
    )

  private fun createFunctionCallingModel(modelName: String, level: ThinkingLevel): GenerativeModel =
    Firebase.ai.generativeModel(
      modelName = modelName,
      systemInstruction = functionCallingSystemPrompt,
      tools = listOf(JarvisFunctionCallingRegistry.tool),
      generationConfig =
        generationConfig {
          maxOutputTokens = 8192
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
    createModel(modelName = PRIMARY_MODEL_NAME, level = ThinkingLevel.LOW)
  }

  private val fallbackModel by lazy {
    createModel(modelName = FALLBACK_MODEL_NAME, level = ThinkingLevel.MINIMAL)
  }

  private val functionCallingPrimaryModel by lazy {
    createFunctionCallingModel(modelName = PRIMARY_MODEL_NAME, level = ThinkingLevel.LOW)
  }

  private val functionCallingFallbackModel by lazy {
    createFunctionCallingModel(modelName = FALLBACK_MODEL_NAME, level = ThinkingLevel.MINIMAL)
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

  /**
   * Upgraded natural-language conversational engine powered by **Gemini Function Calling**.
   * Unlike the JSON-plan path, Android functions are executed BEFORE Gemini crafts its final
   * spoken reply, and real execution results are sent back via [FunctionResponsePart] so the
   * model NEVER claims an action succeeded when it actually failed.
   */
  suspend fun processInputWithFunctionCalling(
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
    functionExecutor: JarvisFunctionExecutor,
    onStreamingHint: (String) -> Unit,
    onFunctionExecuted: (FunctionExecutionResult) -> Unit = {},
  ): FunctionCallingBrainResult {
    val chatHistory =
      history
        .filter { !it.isError && !it.isStreaming && it.text.isNotBlank() }
        .takeLast(16)
        .map { msg ->
          val role = if (msg.role == ChatMessageRole.USER) "user" else "model"
          content(role) { text(msg.text) }
        }

    val liveContext =
      buildLiveContextPrompt(
        userText = userText,
        telemetry = telemetry,
        deviceOperator = deviceOperator,
        profile = profile,
        capturedNotifications = capturedNotifications,
        conversationContext = conversationContext,
        languageMode = languageMode,
        approvedMemories = approvedMemories,
        activeAliases = activeAliases,
        responseMode = responseMode,
        romanticModeActive = romanticModeActive,
      )

    onStreamingHint("জার্ভিস আপনার কথা বিশ্লেষণ করছে...")

    val modelPairs =
      listOf(
        PRIMARY_MODEL_NAME to (functionCallingPrimaryModel to PRIMARY_TIMEOUT_MS),
        FALLBACK_MODEL_NAME to (functionCallingFallbackModel to FALLBACK_TIMEOUT_MS),
      )
    var lastError: Exception? = null
    for ((idx, pair) in modelPairs.withIndex()) {
      val (modelName, modelConfig) = pair
      val (model, timeoutMs) = modelConfig
      var executedAnyFunction = false
      try {
        val chat = model.startChat(history = chatHistory)
        val result =
          runFunctionCallingLoop(
            modelName = modelName,
            initialSend = {
              withTimeout(timeoutMs) { chat.sendMessage(liveContext) }
            },
            sendFunctionResponses = { responseParts ->
              val fnContent =
                content("function") {
                  for (part in responseParts) {
                    part(part)
                  }
                }
              withTimeout(timeoutMs) { chat.sendMessage(fnContent) }
            },
            extractFunctionCalls = { resp -> resp.functionCalls },
            extractText = { resp -> resp.text },
            functionExecutor = functionExecutor,
            onFunctionExecuted = { exec ->
              executedAnyFunction = true
              onFunctionExecuted(exec)
            },
            onStatusHint = onStreamingHint,
          )
        return result
      } catch (e: CancellationException) {
        if (e is TimeoutCancellationException) {
          currentCoroutineContext().ensureActive()
          // Only fail over to secondary model if we haven't already mutated device state!
          if (idx == 0 && !executedAnyFunction) {
            Log.w(TAG, "Function-calling primary model timed out; failing over to $FALLBACK_MODEL_NAME", e)
            lastError = e
            continue
          }
        }
        throw e
      } catch (e: Exception) {
        if (idx == 0 && !executedAnyFunction && isTransientAiFailure(e)) {
          Log.w(TAG, "Function-calling primary model transient error; failing over to $FALLBACK_MODEL_NAME", e)
          lastError = e
          continue
        }
        throw e
      }
    }
    throw lastError ?: IllegalStateException("All Gemini models failed without returning a response.")
  }

  private fun buildLiveContextPrompt(
    userText: String,
    telemetry: LiveDeviceTelemetry,
    deviceOperator: DeviceOperatorState,
    profile: CoreProfileSettings,
    capturedNotifications: List<CapturedDeviceNotification>,
    conversationContext: ConversationContext,
    languageMode: SpeechLanguageMode,
    approvedMemories: List<com.example.model.UserApprovedMemory>,
    activeAliases: List<com.example.model.AssistantAlias>,
    responseMode: com.example.model.AssistantResponseMode,
    romanticModeActive: Boolean,
  ): String {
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

    return """
      [PERSONALITY & LANGUAGE DIRECTIVE]
      PreferredSpeechMode: ${languageMode.name} (${languageMode.bcp47})
      ReplyLanguageGuidance: ${if (languageMode == SpeechLanguageMode.ENGLISH) "Reply in English unless user used Bengali." else "Reply naturally in Bengali (বাংলা) addressing user as স্যার."}
      ResponseMode: ${responseMode.label} (${responseMode.description})
      ActiveAliases: JARVIS (permanent), $aliasBlock
      RomanticModeExplicitlyRequested: $romanticModeActive (do NOT use romantic tone unless true!)
      Mode: ${profile.personalityMode.label} — ${profile.personalityMode.promptDirective}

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
    const val PRIMARY_MODEL_NAME = "gemini-4-hydrogen"
    const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"

    /**
     * Factual evaluation of Gemini Live API in Firebase AI BoM 35.1.0 (`firebase-ai:18.1.0`):
     * `LiveGenerativeModel` and `LiveSession.startAudioConversation()` exist in the SDK,
     * but Live API replaces the preserved Aoede TTS (`gemini-3.1-flash-tts-preview`) + Voice Manager
     * assets (`101.mp3`, custom female upload) with bidirectional native audio streaming subject
     * to preview model/region quotas. Keeping AudioRecord pre-roll + Gemini STT + Function Calling
     * + Aoede TTS preserves all user assets, echo guard, Bengali transcript logs, and confirmation gates.
     */
    const val LIVE_API_EVALUATION_NOTE =
      "Evaluated firebase-ai:18.1.0 LiveGenerativeModel/LiveSession: kept AudioRecord pre-roll + Gemini STT + Function Calling + Aoede TTS to preserve Voice Manager assets, echo guard, confirmation gates, and full diagnostics."

    /**
     * Executes a bounded Gemini Function Calling loop (pure & unit-testable).
     * Runs each requested function via [functionExecutor], sends real [FunctionResponsePart]
     * outcomes back to the model, and returns the final grounded text reply.
     */
    suspend fun <T> runFunctionCallingLoop(
      modelName: String,
      initialSend: suspend () -> T,
      sendFunctionResponses: suspend (List<FunctionResponsePart>) -> T,
      extractFunctionCalls: (T) -> List<FunctionCallPart>,
      extractText: (T) -> String?,
      functionExecutor: JarvisFunctionExecutor,
      maxRounds: Int = JarvisFunctionCallingRegistry.MAX_FUNCTION_CALL_ROUNDS,
      onFunctionExecuted: (FunctionExecutionResult) -> Unit = {},
      onStatusHint: (String) -> Unit = {},
    ): FunctionCallingBrainResult {
      val executed = mutableListOf<FunctionExecutionResult>()
      var response = initialSend()
      var round = 0
      while (round < maxRounds) {
        val calls = extractFunctionCalls(response)
        if (calls.isEmpty()) break
        round++
        val responseParts = mutableListOf<FunctionResponsePart>()
        for (call in calls) {
          val args = JarvisFunctionCallingRegistry.extractStringArgs(call)
          onStatusHint("কাজ কার্যকর হচ্ছে: ${call.name}")
          val execResult =
            if (!JarvisFunctionCallingRegistry.isKnownFunction(call.name)) {
              FunctionExecutionResult(
                functionName = call.name,
                args = args,
                succeeded = false,
                summary = "Unknown or unsupported function '${call.name}'.",
                responseFields = mapOf("error" to "UNSUPPORTED_FUNCTION"),
              )
            } else {
              try {
                functionExecutor.execute(call.name, args)
              } catch (e: CancellationException) {
                throw e
              } catch (e: Exception) {
                FunctionExecutionResult(
                  functionName = call.name,
                  args = args,
                  succeeded = false,
                  summary = "Execution failed: ${e.message ?: e::class.simpleName}",
                  responseFields = mapOf("error" to (e::class.simpleName ?: "ERROR")),
                )
              }
            }
          executed.add(execResult)
          onFunctionExecuted(execResult)
          responseParts.add(execResult.toFunctionResponsePart(callId = call.id))
        }
        response = sendFunctionResponses(responseParts)
      }

      val finalText = extractText(response)?.trim().orEmpty()
      val resolvedReply =
        if (finalText.isNotBlank()) {
          finalText
        } else if (executed.isNotEmpty()) {
          // Honest fallback summary directly from real execution outcomes (never fake success!)
          executed.joinToString(" ") { it.summary }
        } else {
          throw IllegalStateException("Gemini returned an empty response.")
        }

      val lastCall = executed.lastOrNull()
      val tabNum =
        if (lastCall != null) JarvisFunctionCallingRegistry.mapToTabNumber(lastCall.functionName, lastCall.args)
        else 10
      val classification =
        when {
          executed.any { it.requiresConfirmation } -> "SENSITIVE_CONFIRM"
          executed.isNotEmpty() -> "COMMAND"
          else -> "CONVERSATION"
        }

      return FunctionCallingBrainResult(
        spokenReply = resolvedReply,
        relevantTabNumber = tabNum,
        modelName = modelName,
        executedCalls = executed,
        needsClarification = executed.any { !it.succeeded && it.responseFields["ambiguous"] == true },
        classification = classification,
      )
    }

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
