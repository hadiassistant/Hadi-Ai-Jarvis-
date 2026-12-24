package com.example.ai

import com.example.model.SpeechLanguageMode
import com.example.telemetry.LiveDeviceTelemetry
import kotlin.math.roundToInt

enum class ClarificationType {
  APP_LAUNCH,
  YOUTUBE_SEARCH,
}

data class ConversationContext(
  val lastApp: String = "",
  val lastLaunchedPackage: String = "",
  val lastTopic: String = "",
  val lastYouTubeQuery: String = "",
  val pendingClarification: ClarificationType? = null,
  val ambiguousAppCandidates: List<String> = emptyList(),
) {
  fun toSummaryString(): String =
    buildList {
      if (lastApp.isNotBlank()) add("LastApp=$lastApp")
      if (lastLaunchedPackage.isNotBlank()) add("LastPackage=$lastLaunchedPackage")
      if (lastTopic.isNotBlank()) add("LastTopic=$lastTopic")
      if (lastYouTubeQuery.isNotBlank()) add("LastYouTubeQuery=\"$lastYouTubeQuery\"")
      if (pendingClarification != null) add("PendingClarification=${pendingClarification.name}")
      if (ambiguousAppCandidates.isNotEmpty()) add("Candidates=${ambiguousAppCandidates.joinToString("/")}")
    }.joinToString(", ").ifBlank { "Fresh conversation" }
}

data class OfflineDecision(
  val handledLocally: Boolean,
  val reply: String,
  val relevantTabNumber: Int,
  val actions: List<JarvisPlannedAction>,
  val needsClarification: Boolean = false,
  val awaitVoiceFollowUp: Boolean = false,
  val updatedContext: ConversationContext = ConversationContext(),
)

private data class AppAlias(
  val target: String,
  val bnLabel: String,
  val tabNumber: Int,
  val aliases: List<String>,
)

/**
 * Bengali-first Natural Language Understanding & local deterministic command router.
 * Cleanly separates Mode A (general knowledge, writing, coding, & creative questions -> Gemini AI)
 * from Mode B (real Android phone control, follow-up context, Accessibility, & Termux).
 */
object OfflineCommandProcessor {
  private val wakeWordsRegex =
    Regex(
      """^(?:(?:হেই|হ্যালো|ও|এই|আরে|শোনো|hey|hello|hi|ok)\s+)?(?:জার্ভিস|জারভিস|jarvis)[\s,।.!?:-]*""",
      RegexOption.IGNORE_CASE,
    )

  private val trailingPunctuationRegex = Regex("""[।.,!?;:"'""'']+$""")

  private val appAliases =
    listOf(
      AppAlias(
        target = "telegram",
        bnLabel = "টেলিগ্রাম",
        tabNumber = 8,
        aliases = listOf("telegram", "টেলিগ্রাম", "টেলীগ্রাম", "টেলিগ্রাফ"),
      ),
      AppAlias(
        target = "youtube",
        bnLabel = "ইউটিউব",
        tabNumber = 7,
        aliases = listOf("youtube", "ইউটিউব", "ইউ টিউব", "ইউটুব", "ইয়ুটিউব", "ইয়ুটিউব"),
      ),
      AppAlias(
        target = "whatsapp",
        bnLabel = "হোয়াটসঅ্যাপ",
        tabNumber = 9,
        aliases = listOf("whatsapp", "হোয়াটসঅ্যাপ", "হোয়াটসঅ্যাপ", "হোয়াটস অ্যাপ", "হোয়াটস অ্যাপ", "ওয়াটসঅ্যাপ"),
      ),
      AppAlias(
        target = "facebook",
        bnLabel = "ফেসবুক",
        tabNumber = 9,
        aliases = listOf("facebook", "ফেসবুক", "ফেসবুকে"),
      ),
      AppAlias(
        target = "messenger",
        bnLabel = "মেসেঞ্জার",
        tabNumber = 9,
        aliases = listOf("messenger", "মেসেঞ্জার", "মেসেঞ্জারে"),
      ),
      AppAlias(
        target = "termux",
        bnLabel = "টার্মাক্স",
        tabNumber = 9,
        aliases = listOf("termux", "টার্মাক্স", "টারমাক্স", "টার্মিনাল", "টার্মাকস"),
      ),
      AppAlias(
        target = "chrome",
        bnLabel = "ক্রোম ব্রাউজার",
        tabNumber = 9,
        aliases = listOf("chrome", "ক্রোম", "গুগল ক্রোম", "ব্রাউজার"),
      ),
      AppAlias(
        target = "settings",
        bnLabel = "সেটিংস",
        tabNumber = 9,
        aliases = listOf("settings", "সেটিংস", "সেটিং", "সেটিংসে"),
      ),
      AppAlias(
        target = "camera",
        bnLabel = "ক্যামেরা",
        tabNumber = 9,
        aliases = listOf("camera", "ক্যামেরা"),
      ),
      AppAlias(
        target = "phone",
        bnLabel = "ফোন ডায়ালার",
        tabNumber = 9,
        aliases = listOf("dialer", "ডায়ালার", "ডায়ালার", "কল অ্যাপ", "ফোন অ্যাপ"),
      ),
      AppAlias(
        target = "messages",
        bnLabel = "মেসেজ অ্যাপ",
        tabNumber = 3,
        aliases = listOf("messages", "মেসেজেস", "মেসেজ অ্যাপ"),
      ),
    )

  private val openActionHints =
    listOf(
      "খোলো",
      "খুলো",
      "খুলে দাও",
      "খুলে দেন",
      "খুলুন",
      "চালু করো",
      "চালু করে দাও",
      "চালু করুন",
      "ওপেন করো",
      "ওপেন",
      "অন করো",
      "যাও",
      "open",
      "launch",
      "start",
    )

  private val searchActionHints =
    listOf("সার্চ", "খোঁজো", "খুঁজে দাও", "খুজো", "খুঁজুন", "দেখাও", "চালাও", "প্লে করো", "search", "play", "find")

  fun tryHandle(
    text: String,
    telemetry: LiveDeviceTelemetry,
    context: ConversationContext = ConversationContext(),
    languageMode: SpeechLanguageMode = SpeechLanguageMode.BENGALI,
    aliases: List<com.example.model.AssistantAlias> = emptyList(),
    foregroundPackage: String = "",
    ownPackageName: String = "com.example",
  ): OfflineDecision {
    val rawClean = text.trim().replace(trailingPunctuationRegex, "").trim()
    val aliasMatch = DynamicAliasEngine.matchAndStripWakeWord(rawClean, aliases)
    val stripped =
      when (aliasMatch) {
        is AliasMatchResult.MatchedWakeWord -> aliasMatch.remainingCommand
        AliasMatchResult.NoWakeWord -> rawClean.replace(wakeWordsRegex, "").replace(trailingPunctuationRegex, "").trim()
      }
    val norm = stripped.lowercase()
    val fullNorm = rawClean.lowercase()
    val preferBengali =
      languageMode != SpeechLanguageMode.ENGLISH || text.any { it in '\u0980'..'\u09FF' }

    // 0. Pure wake-word activation ("জার্ভিস", "হেই জার্ভিস", or any ENABLED dynamic alias)
    val wakeOnlyCheck =
      norm in listOf("", "শুনছো", "শুনছেন", "কথা শোনো", "শোনো", "হ্যালো", "হাই", "yes", "listening")
    val containsWakeWord = aliasMatch is AliasMatchResult.MatchedWakeWord || wakeWordsRegex.containsMatchIn(rawClean)
    if ((norm.isBlank() || (containsWakeWord && wakeOnlyCheck)) && fullNorm.isNotBlank()) {
      // Do NOT activate on a disabled alias name alone
      val matchedDisabled =
        aliases.firstOrNull { !it.enabled && it.name.trim().equals(rawClean, ignoreCase = true) }
      if (matchedDisabled != null) {
        return OfflineDecision(
          handledLocally = false,
          reply = "",
          relevantTabNumber = 6,
          actions = emptyList(),
          awaitVoiceFollowUp = false,
          updatedContext = context,
        )
      }
      val reply =
        if (preferBengali) "জি স্যার, বলুন। আমি কীভাবে আপনাকে সাহায্য করতে পারি?"
        else "Yes, Sir. JARVIS is listening. How may I assist you?"
      return OfflineDecision(
        handledLocally = true,
        reply = reply,
        relevantTabNumber = 6,
        actions = emptyList(),
        awaitVoiceFollowUp = true,
        updatedContext = context.copy(lastTopic = "activated", pendingClarification = null),
      )
    }

    // 1. Resolve pending clarification follow-up without needing full repeat
    if (context.pendingClarification == ClarificationType.APP_LAUNCH) {
      if (context.ambiguousAppCandidates.isNotEmpty()) {
        val pickedCandidate =
          context.ambiguousAppCandidates.firstOrNull { cand ->
            cand.equals(stripped, ignoreCase = true) ||
              norm in cand.lowercase() ||
              cand.lowercase() in norm
          } ?: when {
            norm in listOf("1", "one", "first", "প্রথম", "প্রথমটা", "১") -> context.ambiguousAppCandidates.getOrNull(0)
            norm in listOf("2", "two", "second", "দ্বিতীয়", "দ্বিতীয়", "২") -> context.ambiguousAppCandidates.getOrNull(1)
            norm in listOf("3", "three", "third", "তৃতীয়", "তৃতীয়", "৩") -> context.ambiguousAppCandidates.getOrNull(2)
            else -> null
          }
        if (pickedCandidate != null) {
          return OfflineDecision(
            handledLocally = true,
            reply =
              if (preferBengali) "জি স্যার, $pickedCandidate চালু করছি।"
              else "Opening $pickedCandidate, Sir.",
            relevantTabNumber = 9,
            actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_OPEN_APP, target = pickedCandidate)),
            updatedContext =
              context.copy(
                lastApp = pickedCandidate,
                lastTopic = pickedCandidate,
                pendingClarification = null,
                ambiguousAppCandidates = emptyList(),
              ),
          )
        }
      }
      val matchedApp = findAppAlias(norm)
      if (matchedApp != null) {
        return OfflineDecision(
          handledLocally = true,
          reply =
            if (preferBengali) "জি স্যার, ${matchedApp.bnLabel} চালু করছি।"
            else "Certainly, Sir. Launching ${matchedApp.target}.",
          relevantTabNumber = matchedApp.tabNumber,
          actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_OPEN_APP, target = matchedApp.target)),
          updatedContext =
            context.copy(
              lastApp = matchedApp.target,
              lastTopic = matchedApp.target,
              pendingClarification = null,
              ambiguousAppCandidates = emptyList(),
            ),
        )
      }
      if ("ফাইল" in norm || "file" in norm) {
        return OfflineDecision(
          handledLocally = true,
          reply = "জি স্যার, ফাইল ম্যানেজার খুলে দিচ্ছি।",
          relevantTabNumber = 9,
          actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_OPEN_FILES)),
          updatedContext =
            context.copy(
              lastApp = "files",
              lastTopic = "files",
              pendingClarification = null,
              ambiguousAppCandidates = emptyList(),
            ),
        )
      }
    } else if (context.pendingClarification == ClarificationType.YOUTUBE_SEARCH && norm.isNotBlank()) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, ইউটিউবে \"$stripped\" খুঁজে দিচ্ছি।",
        relevantTabNumber = 7,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_YOUTUBE_SEARCH, queryOrCode = stripped)),
        updatedContext =
          context.copy(
            lastApp = "youtube",
            lastTopic = "youtube",
            lastYouTubeQuery = stripped,
            pendingClarification = null,
          ),
      )
    }

    // 1.5 CRITICAL GUARD: General AI questions, creative writing, coding/debugging & explanations
    // must ALWAYS route to Mode A (Gemini AI Brain) when online, never hijacked by keyword triggers.
    if (isGeneralAiQuestionOrCreativeRequest(norm, telemetry)) {
      return OfflineDecision(
        handledLocally = false,
        reply =
          if (preferBengali) {
            "স্যার, এই সাধারণ প্রশ্ন বা বুদ্ধিবৃত্তিক কাজের উত্তর দিতে আমার অনলাইন Gemini AI মস্তিষ্ক প্রয়োজন—আপনি অফলাইন মোডে আছেন। ইন্টারনেট চালু করে পুনরায় জিজ্ঞেস করুন।"
          } else {
            "I'm currently in Offline Mode, Sir. Connect to the internet so Gemini AI can answer your question intelligently."
          },
        relevantTabNumber = 10,
        actions = emptyList(),
        needsClarification = false,
        updatedContext = context.copy(pendingClarification = null),
      )
    }

    // 2. Natural Bengali Conversation ("জার্ভিস, আমার সঙ্গে কথা বলো", "কেমন আছো")
    if (
      "আমার সঙ্গে কথা বলো" in norm ||
        "আমার সাথে কথা বলো" in norm ||
        "কথা বলো" == norm ||
        "talk to me" in norm
    ) {
      return OfflineDecision(
        handledLocally = true,
        reply =
          "জি স্যার, অবশ্যই! আমি আপনার ব্যক্তিগত এআই অ্যাসিস্ট্যান্ট জার্ভিস। আপনি আমাকে যেকোনো সাধারণ প্রশ্ন করতে পারেন, কোড বা লেখা তৈরি করতে বলতে পারেন, অথবা বাংলায় ফোনের যেকোনো কাজের নির্দেশ দিতে পারেন। বলুন, এখন কী করবো?",
        relevantTabNumber = 10,
        actions = emptyList(),
        updatedContext = context.copy(lastTopic = "conversation", pendingClarification = null),
      )
    }

    if ("কেমন আছো" in norm || "কেমন আছেন" in norm || "কি অবস্থা" in norm || "kemon acho" in norm || "how are you" in norm) {
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, আমি একদম ভালো ও সক্রিয় আছি। আপনার ফোনের সব সিস্টেম স্বাভাবিকভাবে কাজ করছে। কী সাহায্য করতে পারি?"
          else "I'm operating smoothly, Sir. How may I assist you?",
        relevantTabNumber = 10,
        actions = emptyList(),
        updatedContext = context.copy(lastTopic = "conversation", pendingClarification = null),
      )
    }

    if ("ধন্যবাদ" in norm || "থ্যাংকস" in norm || "থ্যাংক ইউ" in norm || "thank you" in norm || "thanks" in norm) {
      return OfflineDecision(
        handledLocally = true,
        reply = if (preferBengali) "আপনাকেও ধন্যবাদ, স্যার। প্রয়োজন হলেই আমাকে ডাকবেন।" else "You're welcome, Sir.",
        relevantTabNumber = 10,
        actions = emptyList(),
        updatedContext = context.copy(pendingClarification = null),
      )
    }

    // 3. Real Battery Status ("আমার ব্যাটারি কত আছে?", "চার্জ কত?")
    if (isDeviceBatteryStatusCommand(norm)) {
      val chargeBn = translateChargeSourceBn(telemetry.batteryChargeSource)
      val reply =
        if (telemetry.batteryAvailable) {
          if (preferBengali) {
            "জি স্যার, আপনার ফোনের ব্যাটারি এখন ${telemetry.batteryPercent}% রয়েছে ($chargeBn)।"
          } else {
            "Battery is at ${telemetry.batteryPercent}% (${telemetry.batteryChargeSource}, Health: ${telemetry.batteryHealth}), Sir."
          }
        } else {
          if (preferBengali) "স্যার, এই মুহূর্তে ডিভাইসের ব্যাটারি সেন্সরের তথ্য পাওয়া যায়নি।"
          else "Battery telemetry is unavailable on this device, Sir."
        }
      return OfflineDecision(
        handledLocally = true,
        reply = reply,
        relevantTabNumber = 1,
        actions = listOf(JarvisPlannedAction(PlannedActionType.SHOW_HEALTH, target = "BATTERY")),
        updatedContext = context.copy(lastTopic = "battery", pendingClarification = null),
      )
    }

    // 4. Phone Storage / RAM / Device Health ("ফোনের স্টোরেজ দেখাও", "ফোনে কতটুকু স্টোরেজ খালি আছে?")
    if (isDeviceStorageRamStatusCommand(norm)) {
      val avail = (telemetry.storageTotalGb - telemetry.storageUsedGb).coerceAtLeast(0f).roundToInt()
      val total = telemetry.storageTotalGb.roundToInt()
      val ramUsed = ((telemetry.ramUsedGb * 10f).roundToInt() / 10f)
      val ramTotal = ((telemetry.ramTotalGb * 10f).roundToInt() / 10f)
      val reply =
        if (preferBengali) {
          "জি স্যার, আপনার ফোনের মোট $total জিবি স্টোরেজের মধ্যে $avail জিবি খালি আছে এবং $ramTotal জিবি র‍্যামের মধ্যে $ramUsed জিবি ব্যবহৃত হচ্ছে।"
        } else {
          "Certainly, Sir. Available storage is $avail GB out of $total GB, and $ramUsed/$ramTotal GB RAM is in use."
        }
      return OfflineDecision(
        handledLocally = true,
        reply = reply,
        relevantTabNumber = 5,
        actions = listOf(JarvisPlannedAction(PlannedActionType.SHOW_HEALTH, target = "DEVICE")),
        updatedContext = context.copy(lastTopic = "storage", pendingClarification = null),
      )
    }

    // 5. Wi-Fi & Network ("ওয়াইফাই চালু করো", "ইন্টারনেট আছে?")
    if ("ওয়াইফাই" in norm || "ওয়াইফাই" in norm || "ওয়াই-ফাই" in norm || containsAsciiWord(norm, "wifi") || "wi-fi" in norm) {
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, ফোনের ওয়াইফাই ও ইন্টারনেট নিয়ন্ত্রণ প্যানেল খুলে দিচ্ছি।"
          else "Opening Android Wi-Fi & Internet controls for you, Sir.",
        relevantTabNumber = 2,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_WIFI_CONTROL)),
        updatedContext = context.copy(lastTopic = "network", pendingClarification = null),
      )
    }
    if (isDeviceNetworkCheckCommand(norm)) {
      val netBn = translateNetworkTypeBn(telemetry.networkType)
      val reply =
        if (telemetry.networkConnected) {
          if (preferBengali) "জি স্যার, আপনার ফোন এখন $netBn নেটওয়ার্কে যুক্ত আছে (গতি প্রায় ${telemetry.networkDownMbps} এমবিপিএস)।"
          else "You are connected via ${telemetry.networkType} (${telemetry.networkDownMbps} Mbps downlink), Sir."
        } else {
          if (preferBengali) "স্যার, আপনার ফোন এখন অফলাইনে আছে, কোনো ইন্টারনেট সংযোগ নেই।"
          else "Your device is currently offline, Sir."
        }
      return OfflineDecision(
        handledLocally = true,
        reply = reply,
        relevantTabNumber = 2,
        actions = listOf(JarvisPlannedAction(PlannedActionType.SHOW_HEALTH, target = "NETWORK")),
        updatedContext = context.copy(lastTopic = "network", pendingClarification = null),
      )
    }

    // 6. Notifications
    if ("নোটিফিকেশন" in norm || "নোটিফিকেশনগুলো" in norm || containsAsciiWord(norm, "notification") || containsAsciiWord(norm, "notifications")) {
      val openPanel = "প্যানেল" in norm || "শেইড" in norm || "উপর থেকে" in norm || containsAsciiWord(norm, "open") || "খোলো" in norm
      return if (openPanel && "পড়" !in norm && "পড়" !in norm && !containsAsciiWord(norm, "read")) {
        OfflineDecision(
          handledLocally = true,
          reply = "জি স্যার, নোটিফিকেশন প্যানেল নামিয়ে দিচ্ছি।",
          relevantTabNumber = 4,
          actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_OPEN_NOTIFICATIONS)),
          updatedContext = context.copy(lastTopic = "notifications", pendingClarification = null),
        )
      } else {
        OfflineDecision(
          handledLocally = true,
          reply =
            if (preferBengali) "জি স্যার, আপনার ফোনের সাম্প্রতিক নোটিফিকেশনগুলো পরীক্ষা করছি।"
            else "Checking your Android notifications, Sir.",
          relevantTabNumber = 4,
          actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_READ_NOTIFICATIONS)),
          updatedContext = context.copy(lastTopic = "notifications", pendingClarification = null),
        )
      }
    }
    if (context.lastTopic == "notifications" && ("প্যানেল" in norm || "খোলো" in norm || "নামাও" in norm)) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, নোটিফিকেশন প্যানেল খুলে দিচ্ছি।",
        relevantTabNumber = 4,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_OPEN_NOTIFICATIONS)),
        updatedContext = context.copy(lastTopic = "notifications", pendingClarification = null),
      )
    }

    // 7. Read SMS
    if (
      "এসএমএস" in norm ||
        "মেসেজগুলো" in norm ||
        "মেসেজ পড়" in norm ||
        "মেসেজ পড়" in norm ||
        "read sms" in norm ||
        "read my sms" in norm ||
        "check sms" in norm ||
        "read messages" in norm
    ) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, আপনার অনুমোদিত এসএমএস ইনবক্স পড়ছি।",
        relevantTabNumber = 3,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_READ_SMS)),
        updatedContext = context.copy(lastTopic = "sms", pendingClarification = null),
      )
    }

    // 8. Files / File Manager
    if (
      containsWordPrefix(norm, "ফাইল") ||
        containsWordPrefix(norm, "ডকুমেন্ট") ||
        "my files" in norm ||
        "file manager" in norm ||
        "open files" in norm
    ) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, আপনার ফাইল ও প্রাইভেট ওয়ার্কস্পেস খুলে দিচ্ছি।",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_OPEN_FILES)),
        updatedContext = context.copy(lastApp = "files", lastTopic = "files", pendingClarification = null),
      )
    }

    // 9. Accessibility Screen Reading, Global Navigation, Nth Selection, Like, Swipe, Lock
    val isScreenTelemetryQuery =
      "তথ্য" in norm || "রেজুলেশন" in norm || "ব্রাইটনেস" in norm || "রিফ্রেশ" in norm
    if (
      !isScreenTelemetryQuery &&
        (("স্ক্রিন" in norm && ("পড়" in norm || "পড়" in norm || "কী আছে" in norm || "কি আছে" in norm || "উপাদান" in norm || "দেখ" in norm)) ||
          "read screen" in norm)
    ) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, সক্রিয় স্ক্রিনের উপাদানগুলো পড়ে দেখছি।",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_READ_SCREEN)),
        updatedContext = context.copy(lastTopic = "screen_read", pendingClarification = null),
      )
    }

    // Nth result click ("প্রথমটা চালাও", "দ্বিতীয়টা খোলো", "তৃতীয়টা ক্লিক করো")
    val nthIndex = parseOrdinalClickIndex(norm)
    if (nthIndex != null) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, স্ক্রিনের ${nthIndex} নম্বর আইটেমটি চালু করছি।",
        relevantTabNumber = if (context.lastApp == "youtube") 7 else 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_CLICK_INDEX, target = nthIndex.toString())),
        updatedContext = context.copy(pendingClarification = null),
      )
    }

    // YouTube / Social Like ("ভিডিওটি লাইক করো", "লাইক দাও")
    if (norm in listOf("লাইক করো", "ভিডিওটি লাইক করো", "লাইক দাও", "পছন্দ করো", "like", "like video", "like this")) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, স্ক্রিনে লাইক বাটনে ট্যাপ করার চেষ্টা করছি।",
        relevantTabNumber = if (context.lastApp == "youtube") 7 else 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_CLICK_UI, target = "Like")),
        updatedContext = context.copy(pendingClarification = null),
      )
    }

    // Comment preparation ("কমেন্ট লেখো ...") -> confirmation gated!
    if ("কমেন্ট লেখ" in norm || "কমেন্ট কর" in norm || "write a comment" in norm) {
      val commentBody = extractCommentBody(stripped)
      if (commentBody.isNotBlank()) {
        return OfflineDecision(
          handledLocally = true,
          reply = "জি স্যার, কমেন্ট প্রস্তুত করেছি; নিশ্চিত করলে তা লিখে দেওয়া হবে।",
          relevantTabNumber = if (context.lastApp == "youtube") 7 else 9,
          actions =
            listOf(
              JarvisPlannedAction(
                type = PlannedActionType.NATIVE_PREPARE_SOCIAL_POST,
                target = context.lastApp.ifBlank { "youtube" },
                messageText = commentBody,
              )
            ),
          updatedContext = context.copy(pendingClarification = null),
        )
      }
    }

    if (
      "হোম স্ক্রিন" in norm ||
        "হোমে" in norm ||
        "হোম" == norm ||
        "return home" in norm ||
        "phone home" in norm ||
        "go home" in norm
    ) {
      return OfflineDecision(
        handledLocally = true,
        reply = if (preferBengali) "জি স্যার, হোম স্ক্রিনে ফিরে যাচ্ছি।" else "Returning to the Android Home screen, Sir.",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_GO_HOME)),
        updatedContext = context.copy(lastTopic = "home", pendingClarification = null),
      )
    }
    if (
      "পিছনে" in norm ||
        "পেছনে" in norm ||
        "ব্যাক করো" in norm ||
        "ব্যাক যাও" in norm ||
        "back যাও" in norm ||
        "back করো" in norm ||
        "আগের পেজ" in norm ||
        "আগের স্ক্রিনে" in norm ||
        "go back" in norm ||
        (containsAsciiWord(norm, "back") && ("যাও" in norm || "go" in norm)) ||
        "back" == norm
    ) {
      return OfflineDecision(
        handledLocally = true,
        reply = if (preferBengali) "জি স্যার, আগের স্ক্রিনে ফিরে যাচ্ছি।" else "Executing Back navigation, Sir.",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_GO_BACK)),
        updatedContext = context.copy(pendingClarification = null),
      )
    }
    if ("রিসেন্ট" in norm || "recent apps" in norm || "recents" in norm) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, রিসেন্ট অ্যাপগুলো দেখাচ্ছি।",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_RECENT_APPS)),
        updatedContext = context.copy(pendingClarification = null),
      )
    }
    if ("নিচে" in norm && "স্ক্রল" in norm || "scroll down" in norm || "নিচে নামাও" in norm) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, নিচে স্ক্রল করছি।",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_SCROLL, target = "DOWN")),
        updatedContext = context.copy(pendingClarification = null),
      )
    }
    if ("উপরে" in norm && "স্ক্রল" in norm || "scroll up" in norm || "উপরে তোলো" in norm) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, উপরে স্ক্রল করছি।",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_SCROLL, target = "UP")),
        updatedContext = context.copy(pendingClarification = null),
      )
    }
    if ("বামে সোয়াইপ" in norm || "বামে সরাও" in norm || "swipe left" in norm) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, বামে সোয়াইপ করছি।",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_SWIPE, target = "LEFT")),
        updatedContext = context.copy(pendingClarification = null),
      )
    }
    if ("ডানে সোয়াইপ" in norm || "ডানে সরাও" in norm || "swipe right" in norm) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, ডানে সোয়াইপ করছি।",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_SWIPE, target = "RIGHT")),
        updatedContext = context.copy(pendingClarification = null),
      )
    }
    if (
      "কুইক সেটিংস" in norm ||
        "quick settings" in norm ||
        "open quick settings" in norm ||
        "কন্ট্রোল প্যানেল" in norm
    ) {
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, ফোনের কুইক সেটিংস প্যানেল খুলে দিচ্ছি।"
          else "Opening Android Quick Settings panel, Sir.",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_OPEN_QUICK_SETTINGS)),
        updatedContext = context.copy(lastTopic = "quick_settings", pendingClarification = null),
      )
    }
    if ("স্ক্রিন লক" in norm || "ফোন লক" in norm || "lock screen" in norm || "lock my phone" in norm || "lock phone" in norm) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, স্ক্রিন লক করার আগে আপনার নিশ্চিতকরণ চাইছি।",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_LOCK_SCREEN)),
        updatedContext = context.copy(pendingClarification = null),
      )
    }

    // 9.1 Safety guard: never auto-execute financial operations, purchases, or irreversible deletions
    val isSensitiveFinancialOrPurchase =
      "টাকা পাঠা" in norm ||
        "পেমেন্ট কর" in norm ||
        "বিকাশ থেকে পাঠা" in norm ||
        "নগদ থেকে পাঠা" in norm ||
        "কিনে ফেল" in norm ||
        "অর্ডার কর" in norm ||
        "ফাইল ডিলিট" in norm ||
        "সব মুছে" in norm ||
        "pay now" in norm ||
        "send money" in norm ||
        "transfer money" in norm ||
        "buy now" in norm ||
        "place order" in norm ||
        "purchase " in norm
    if (isSensitiveFinancialOrPurchase) {
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) {
            "স্যার, নিরাপত্তা কারণে আর্থিক লেনদেন, পেমেন্ট, কেনাকাটা বা স্থায়ীভাবে ফাইল মোছার কাজ আমি আপনার সরাসরি নিশ্চিতকরণ ছাড়া স্বয়ংক্রিয়ভাবে করি না। অনুগ্রহ করে সংশ্লিষ্ট অ্যাপে নিজে যাচাই ও সম্পন্ন করুন।"
          } else {
            "For your security, I will not automatically execute financial transfers, payments, purchases, or permanent deletions without your direct confirmation inside the app, Sir."
          },
        relevantTabNumber = 9,
        actions = emptyList(),
        needsClarification = true,
        updatedContext = context.copy(pendingClarification = null),
      )
    }

    // 9.2 Context-Aware Universal In-App Accessibility Operation
    // ("open its settings", "start a new chat", "open menu", "clear text", "open search field and type X", "tap Menu")
    val hasThirdPartyAppContext =
      (foregroundPackage.isNotBlank() &&
        !foregroundPackage.equals(ownPackageName, ignoreCase = true) &&
        !foregroundPackage.equals("com.android.settings", ignoreCase = true)) ||
        (context.lastApp.isNotBlank() &&
          context.lastApp.lowercase() !in listOf("settings", "files", "phone", "camera"))

    // Clear text field
    if (
      "clear text" in norm ||
        "clear the text" in norm ||
        "clear input" in norm ||
        "clear search" in norm ||
        "লেখা মুছে" in norm ||
        "টেক্সট মুছে" in norm ||
        "টেক্সট ক্লিয়ার" in norm ||
        "টেক্সট ক্লিয়ার" in norm
    ) {
      return OfflineDecision(
        handledLocally = true,
        reply = if (preferBengali) "জি স্যার, সক্রিয় টেক্সট ফিল্ডটি পরিষ্কার করছি।" else "Clearing the active text field, Sir.",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_CLEAR_TEXT)),
        updatedContext = context.copy(pendingClarification = null),
      )
    }

    // Open search field and type <query>
    val searchAndTypeEnRegex =
      Regex("""(?i)^(?:open\s+(?:the\s+)?search(?:\s+field|\s+bar|\s+box)?\s+(?:and\s+)?(?:type|enter|write)|search\s+(?:field\s+)?(?:and\s+)?type|type\s+in\s+search)\s+(.+)$""")
    val searchAndTypeBnRegex =
      Regex("""(?:সার্চ\s*(?:বক্সে|ফিল্ডে|বারে)|খোঁজার\s*ঘরে)\s+(.+?)\s*(?:লেখো|লিখো|টাইপ করো|লিখে দাও)$""")
    val searchTypeQuery =
      searchAndTypeEnRegex.find(stripped)?.groupValues?.getOrNull(1)?.trim()
        ?: searchAndTypeBnRegex.find(stripped)?.groupValues?.getOrNull(1)?.trim()
    if (!searchTypeQuery.isNullOrBlank()) {
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, সার্চ ফিল্ডে \"$searchTypeQuery\" লিখছি।"
          else "Opening the search field and typing \"$searchTypeQuery\", Sir.",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_OPEN_SEARCH_AND_TYPE, queryOrCode = searchTypeQuery)),
        updatedContext = context.copy(lastTopic = "in_app_search", pendingClarification = null),
      )
    }

    // New chat / conversation inside active AI or chat app
    if (
      "new chat" in norm ||
        "start a new chat" in norm ||
        "new conversation" in norm ||
        "নতুন চ্যাট" in norm ||
        "নতুন কথোপকথন" in norm
    ) {
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, বর্তমান অ্যাপে নতুন চ্যাট শুরু করার চেষ্টা করছি।"
          else "Starting a new chat in the active app, Sir.",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_IN_APP_CONTROL, target = "new_chat")),
        updatedContext = context.copy(lastTopic = "new_chat", pendingClarification = null),
      )
    }

    // Context-aware "open its settings" / "এর সেটিংস খোলো" inside active third-party app
    val explicitInAppSettings =
      "its settings" in norm ||
        "app settings" in norm ||
        "this app's settings" in norm ||
        "এর সেটিংস" in norm ||
        "ওটার সেটিংস" in norm ||
        "ভেতরের সেটিংস" in norm ||
        "এটার সেটিংস" in norm ||
        (hasThirdPartyAppContext && norm in listOf("open settings", "settings", "সেটিংস খোলো", "সেটিংস ওপেন করো"))
    if (explicitInAppSettings) {
      val ctxName = context.lastApp.ifBlank { foregroundPackage.substringAfterLast('.').ifBlank { "current app" } }
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, $ctxName-এর সেটিংস খোলার চেষ্টা করছি।"
          else "Opening settings inside $ctxName, Sir.",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_IN_APP_CONTROL, target = "settings")),
        updatedContext = context.copy(lastTopic = "in_app_settings", pendingClarification = null),
      )
    }

    // Context-aware menu toggle
    if (
      "open menu" in norm ||
        "open the menu" in norm ||
        "open its menu" in norm ||
        "মেনু খোলো" in norm ||
        "মেনু ওপেন করো" in norm ||
        "মেনু দেখাও" in norm
    ) {
      return OfflineDecision(
        handledLocally = true,
        reply = if (preferBengali) "জি স্যার, অ্যাপের মেনু খোলার চেষ্টা করছি।" else "Opening the app menu, Sir.",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_IN_APP_CONTROL, target = "menu")),
        updatedContext = context.copy(lastTopic = "in_app_menu", pendingClarification = null),
      )
    }

    // Multi-step messaging compose navigation ("একজনকে মেসেজ লেখার জায়গায় যাও", "go to message box")
    val goToMessageCompose =
      "মেসেজ লেখার জায়গা" in norm ||
        "মেসেজ লেখার জায়গা" in norm ||
        "মেসেজ লেখার ঘর" in norm ||
        "বার্তা লেখার জায়গা" in norm ||
        "বার্তা লেখার জায়গা" in norm ||
        "মেসেজ বক্সে যাও" in norm ||
        "চ্যাট বক্সে যাও" in norm ||
        "go to message box" in norm ||
        "open message box" in norm ||
        "open chat input" in norm ||
        "go to compose" in norm
    if (goToMessageCompose) {
      val activeAppName = context.lastApp.ifBlank { foregroundPackage.substringAfterLast('.').ifBlank { "active app" } }
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, $activeAppName-এ মেসেজ লেখার ঘরে ফোকাস করার চেষ্টা করছি।"
          else "Focusing the message input field in $activeAppName, Sir.",
        relevantTabNumber = if (context.lastApp.equals("telegram", ignoreCase = true)) 8 else 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_IN_APP_CONTROL, target = "message_field")),
        updatedContext = context.copy(lastTopic = "compose_message", pendingClarification = null),
      )
    }

    // Multi-step follow-up direct text typing ("এই কথাটা লেখো ...", "এটা লেখো ...", "টাইপ করো ...", "type ...")
    val directTypeBnRegex =
      Regex("""^(?:এই\s+কথাটা|এই\s+লেখাটা|এটা|এইটা)?\s*(?:লেখো|লিখো|টাইপ\s+করো|লিখে\s+দাও)\s*[:\-–—]?\s*(.+)$""")
    val directTypeEnRegex =
      Regex("""(?i)^(?:type|enter\s+text|input\s+text)\s*[:\-–—]?\s*(.+)$""")
    val directTypeText =
      if (hasThirdPartyAppContext || context.lastTopic == "compose_message" || norm.startsWith("এই কথাটা লেখো") || norm.startsWith("এই কথাটা লিখো") || norm.startsWith("টাইপ করো")) {
        directTypeBnRegex.find(stripped)?.groupValues?.getOrNull(1)?.trim()
          ?: directTypeEnRegex.find(stripped)?.groupValues?.getOrNull(1)?.trim()
      } else null
    if (!directTypeText.isNullOrBlank() && "কমেন্ট" !in norm && "ইমেইল" !in norm && "চিঠি" !in norm && "গল্প" !in norm) {
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, সক্রিয় ইনপুট ঘরে \"$directTypeText\" লিখছি। পাঠানোর আগে আপনার নিশ্চিতকরণ নেবো।"
          else "Typing \"$directTypeText\" into the active field, Sir. I will not send it without your confirmation.",
        relevantTabNumber = if (context.lastApp.equals("telegram", ignoreCase = true)) 8 else 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_INPUT_TEXT, queryOrCode = directTypeText)),
        updatedContext = context.copy(pendingClarification = null),
      )
    }

    // Tab selection inside current app ("switch to Shorts tab", "select Subscriptions tab", "Library ট্যাব খোলো")
    val tabEnRegex = Regex("""(?i)^(?:switch\s+to|select|open)\s+(?:the\s+)?(.+?)\s+tab$""")
    val tabBnRegex = Regex("""^(.+?)\s+ট্যাব(?:এ|টি|টা)?\s*(?:খোলো|চালু করো|যাও|সিলেক্ট করো|ক্লিক করো)$""")
    val tabTarget =
      tabEnRegex.find(stripped)?.groupValues?.getOrNull(1)?.trim()
        ?: tabBnRegex.find(stripped)?.groupValues?.getOrNull(1)?.trim()
    if (!tabTarget.isNullOrBlank() && tabTarget.length <= 32) {
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, \"$tabTarget\" ট্যাবটি নির্বাচন করছি।"
          else "Selecting the \"$tabTarget\" tab, Sir.",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_CLICK_UI, target = tabTarget)),
        updatedContext = context.copy(lastTopic = "tab_select", pendingClarification = null),
      )
    }

    // Generic tap / click visible element by label ("tap Menu", "click Submit", "Save বাটনে ক্লিক করো")
    val tapEnRegex = Regex("""(?i)^(?:tap|click|press|select)\s+(?:the\s+|on\s+)?(.+?)(?:\s+button)?$""")
    val tapBnRegex = Regex("""^(.+?)\s+(?:বাটনে|অপশনে|আইকনে|এ)\s*(?:ক্লিক|ট্যাপ|টাচ)\s*(?:করো|দাও|করুন)$""")
    val tapLabel =
      tapEnRegex.find(stripped)?.groupValues?.getOrNull(1)?.trim()
        ?: tapBnRegex.find(stripped)?.groupValues?.getOrNull(1)?.trim()
    if (!tapLabel.isNullOrBlank() && tapLabel.length <= 36 && tapLabel.lowercase() !in listOf("back", "home", "recents")) {
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, স্ক্রিনে \"$tapLabel\"-এ ট্যাপ করছি।"
          else "Tapping \"$tapLabel\" on screen, Sir.",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_CLICK_UI, target = tapLabel)),
        updatedContext = context.copy(lastTopic = "ui_tap", pendingClarification = null),
      )
    }

    // 9.5 Background Service
    if ("ব্যাকগ্রাউন্ড" in norm || containsAsciiWord(norm, "background")) {
      val wantsStop =
        "বন্ধ" in norm || "থামা" in norm || "থামাও" in norm || containsAsciiWord(norm, "stop") || containsAsciiWord(norm, "disable") || containsAsciiWord(norm, "off")
      return if (wantsStop) {
        OfflineDecision(
          handledLocally = true,
          reply = if (preferBengali) "জি স্যার, ব্যাকগ্রাউন্ড সার্ভিস বন্ধ করছি।" else "Stopping JARVIS background service, Sir.",
          relevantTabNumber = 9,
          actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_STOP_BACKGROUND_SERVICE)),
          updatedContext = context.copy(lastTopic = "background", pendingClarification = null),
        )
      } else {
        OfflineDecision(
          handledLocally = true,
          reply = if (preferBengali) "জি স্যার, জার্ভিস এখন ব্যাকগ্রাউন্ডে কাজ চালিয়ে যাবে।" else "Starting JARVIS background service now, Sir.",
          relevantTabNumber = 9,
          actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_START_BACKGROUND_SERVICE)),
          updatedContext = context.copy(lastTopic = "background", pendingClarification = null),
        )
      }
    }

    // 9.6 Flashlight / Torch
    if (
      "ফ্ল্যাশলাইট" in norm ||
        "ফ্ল্যাশ" in norm ||
        "টর্চ" in norm ||
        containsAsciiWord(norm, "flashlight") ||
        containsAsciiWord(norm, "torch")
    ) {
      val turnOff =
        "বন্ধ" in norm ||
          "অফ" in norm ||
          "নিভা" in norm ||
          "নেভা" in norm ||
          containsAsciiWord(norm, "off") ||
          containsAsciiWord(norm, "disable")
      val target = if (turnOff) "OFF" else "ON"
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) {
            if (turnOff) "জি স্যার, ফ্ল্যাশলাইট বন্ধ করছি।" else "জি স্যার, ফ্ল্যাশলাইট চালু করছি।"
          } else {
            if (turnOff) "Turning flashlight off, Sir." else "Turning flashlight on, Sir."
          },
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_FLASHLIGHT, target = target)),
        updatedContext = context.copy(lastTopic = "flashlight", pendingClarification = null),
      )
    }

    // 9.7 Volume Control
    if (
      "ভলিউম" in norm ||
        "সাউন্ড" in norm ||
        "আওয়াজ" in norm ||
        "আওয়াজ" in norm ||
        "মিউট" in norm ||
        containsAsciiWord(norm, "volume") ||
        containsAsciiWord(norm, "mute") ||
        containsAsciiWord(norm, "unmute")
    ) {
      val volAction =
        when {
          "আনমিউট" in norm || containsAsciiWord(norm, "unmute") -> "UNMUTE"
          "মিউট" in norm || containsAsciiWord(norm, "mute") -> "MUTE"
          "কমা" in norm || "কম" in norm || "নিচে" in norm || containsAsciiWord(norm, "down") || containsAsciiWord(norm, "lower") || containsAsciiWord(norm, "decrease") -> "DOWN"
          "বাড়া" in norm || "বাড়া" in norm || "বেশি" in norm || "উপরে" in norm || containsAsciiWord(norm, "up") || containsAsciiWord(norm, "raise") || containsAsciiWord(norm, "increase") -> "UP"
          else -> "STATUS"
        }
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, ডিভাইসের ভলিউম পরীক্ষা ও সমন্বয় করছি।"
          else "Adjusting and checking device media volume, Sir.",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_VOLUME_CONTROL, target = volAction)),
        updatedContext = context.copy(lastTopic = "volume", pendingClarification = null),
      )
    }

    // 9.75 Brightness Control ("উজ্জ্বলতা কমাও", "ব্রাইটনেস বাড়াও", "reduce brightness")
    val mentionsBrightnessWord =
      "উজ্জ্বলতা" in norm ||
        "ব্রাইটনেস" in norm ||
        "স্ক্রিনের আলো" in norm ||
        containsAsciiWord(norm, "brightness")
    val brightnessDown =
      mentionsBrightnessWord &&
        ("কমাও" in norm || "কমান" in norm || "কম করো" in norm || "কমিয়ে" in norm || "কমিয়ে" in norm ||
          containsAsciiWord(norm, "reduce") || containsAsciiWord(norm, "decrease") ||
          containsAsciiWord(norm, "lower") || containsAsciiWord(norm, "down") || containsAsciiWord(norm, "dim"))
    val brightnessUp =
      mentionsBrightnessWord &&
        ("বাড়াও" in norm || "বাড়াও" in norm || "বাড়ান" in norm || "বাড়ান" in norm || "বেশি করো" in norm ||
          containsAsciiWord(norm, "increase") || containsAsciiWord(norm, "raise") || containsAsciiWord(norm, "up"))
    if (brightnessDown || brightnessUp) {
      val target = if (brightnessDown) "DOWN" else "UP"
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) {
            if (brightnessDown) "জি স্যার, স্ক্রিনের উজ্জ্বলতা কমানোর চেষ্টা করছি।"
            else "জি স্যার, স্ক্রিনের উজ্জ্বলতা বাড়ানোর চেষ্টা করছি।"
          } else {
            if (brightnessDown) "Reducing screen brightness where permitted, Sir."
            else "Increasing screen brightness where permitted, Sir."
          },
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_BRIGHTNESS_CONTROL, target = target)),
        updatedContext = context.copy(lastTopic = "brightness", pendingClarification = null),
      )
    }

    // 9.8 Screen Info
    if (
      ("স্ক্রিন" in norm && ("তথ্য" in norm || "রেজুলেশন" in norm || "ব্রাইটনেস" in norm || "আলো" in norm || "রিফ্রেশ" in norm || "কত" in norm || "দেখাও" in norm)) ||
        "ব্রাইটনেস" in norm ||
        "রেজুলেশন" in norm ||
        containsAsciiWord(norm, "brightness") ||
        containsAsciiWord(norm, "resolution") ||
        "screen info" in norm
    ) {
      val resPart = telemetry.screenResolution.ifBlank { "অজানা" }
      val brightPart =
        if (telemetry.screenBrightnessPercent >= 0) "ব্রাইটনেস ${telemetry.screenBrightnessPercent}%"
        else "ব্রাইটনেস তথ্য সিস্টেম দ্বারা সীমাবদ্ধ"
      val reply =
        if (preferBengali) {
          "জি স্যার, আপনার স্ক্রিনের রেজুলেশন $resPart, রিফ্রেশ রেট ${telemetry.displayRefreshHz} হার্টজ এবং $brightPart।"
        } else {
          val brEn = if (telemetry.screenBrightnessPercent >= 0) "${telemetry.screenBrightnessPercent}% brightness" else "brightness unavailable"
          "Screen resolution is ${telemetry.screenResolution.ifBlank { "unknown" }} at ${telemetry.displayRefreshHz} Hz ($brEn), Sir."
        }
      return OfflineDecision(
        handledLocally = true,
        reply = reply,
        relevantTabNumber = 5,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_SCREEN_INFO)),
        updatedContext = context.copy(lastTopic = "screen", pendingClarification = null),
      )
    }

    // 9.9 Termux direct Python run command ("টার্মাক্সে পাইথন চালাও", "টার্মাক্সে স্ক্রিপ্ট রান করো")
    if (("টার্মাক্স" in norm || "termux" in norm) && ("চালাও" in norm || "রান" in norm || containsAsciiWord(norm, "run") || containsAsciiWord(norm, "execute"))) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, Termux-এ পাইথন স্ক্রিপ্ট চালানোর চেষ্টা করছি।",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_TERMUX_RUN, target = "jarvis_hello.py")),
        updatedContext = context.copy(lastApp = "termux", lastTopic = "termux", pendingClarification = null),
      )
    }

    // 10. Clipboard
    if ("ক্লিপবোর্ড" in norm || "read clipboard" in norm) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, আপনার ক্লিপবোর্ড দেখে নিচ্ছি।",
        relevantTabNumber = 9,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_READ_CLIPBOARD)),
        updatedContext = context.copy(pendingClarification = null),
      )
    }

    // 11. YouTube Search in Bengali / Banglish OR Follow-up Search when YouTube is active context
    val matchedApp = findAppAlias(norm)
    val hasSearchVerb = searchActionHints.any { matchesHint(norm, it) }
    val hasOpenVerb = openActionHints.any { matchesHint(norm, it) }

    if (matchedApp?.target == "youtube") {
      val ytQuery = extractYouTubeQuery(stripped, matchedApp.aliases)
      val hasHyphenLocative = Regex("""(?i)(?:youtube|ইউটিউব|ইয়ুটিউব|ইয়ুটিউব)\s*-\s*(?:এ|তে)""").containsMatchIn(norm)
      if (ytQuery.isNotBlank() && (hasSearchVerb || hasHyphenLocative || "শোনাও" in norm || "তে " in norm || "এ " in norm)) {
        return OfflineDecision(
          handledLocally = true,
          reply = "জি স্যার, ইউটিউব অ্যাপ খুলে \"$ytQuery\" সার্চ ও যাচাই করার চেষ্টা করছি।",
          relevantTabNumber = 7,
          actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_YOUTUBE_SEARCH, queryOrCode = ytQuery)),
          updatedContext =
            context.copy(
              lastApp = "youtube",
              lastLaunchedPackage = "com.google.android.youtube",
              lastTopic = "youtube",
              lastYouTubeQuery = ytQuery,
              pendingClarification = null,
            ),
        )
      }
      if (hasSearchVerb && !hasOpenVerb && ytQuery.isBlank()) {
        return OfflineDecision(
          handledLocally = true,
          reply = "জি স্যার, ইউটিউবে কী লিখে সার্চ করবো?",
          relevantTabNumber = 7,
          actions = emptyList(),
          needsClarification = true,
          awaitVoiceFollowUp = true,
          updatedContext = context.copy(lastApp = "youtube", lastTopic = "youtube", pendingClarification = ClarificationType.YOUTUBE_SEARCH),
        )
      }
    }

    // Context-aware follow-up on YouTube ("এখন ইসলামিক নাশিদ সার্চ করো", "ওখানে কুরআন তিলাওয়াত সার্চ করো")
    if (matchedApp == null && (context.lastApp == "youtube" || context.lastTopic == "youtube") &&
      (hasSearchVerb || "ওখানে" in norm || "এটাতে" in norm || "এখানে" in norm)
    ) {
      val followQuery = extractYouTubeQuery(stripped, emptyList())
      if (followQuery.isNotBlank()) {
        return OfflineDecision(
          handledLocally = true,
          reply = "জি স্যার, ইউটিউবে \"$followQuery\" সার্চ করছি।",
          relevantTabNumber = 7,
          actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_YOUTUBE_SEARCH, queryOrCode = followQuery)),
          updatedContext =
            context.copy(
              lastApp = "youtube",
              lastTopic = "youtube",
              lastYouTubeQuery = followQuery,
              pendingClarification = null,
            ),
        )
      }
    }

    // 12. Launch App ("টেলিগ্রাম খোলো", "ফেসবুক খোলো", "মেসেঞ্জার চালু করো", "ইউটিউব খুলে দাও")
    if (matchedApp != null && (hasOpenVerb || stripped.split(Regex("\\s+")).size <= 2)) {
      return OfflineDecision(
        handledLocally = true,
        reply =
          if (preferBengali) "জি স্যার, ${matchedApp.bnLabel} চালু করছি।"
          else "Certainly, Sir. Launching ${matchedApp.target.replaceFirstChar { it.uppercase() }}.",
        relevantTabNumber = matchedApp.tabNumber,
        actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_OPEN_APP, target = matchedApp.target)),
        updatedContext = context.copy(lastApp = matchedApp.target, lastTopic = matchedApp.target, pendingClarification = null),
      )
    }

    // 13. Generic installed Android app launch ("ক্যালকুলেটর খোলো", "open Spotify")
    if (matchedApp == null && hasOpenVerb) {
      val genericApp = extractGenericAppLaunchTarget(stripped)
      if (genericApp != null) {
        return OfflineDecision(
          handledLocally = true,
          reply =
            if (preferBengali) "জি স্যার, $genericApp চালু করছি।"
            else "Certainly, Sir. Launching $genericApp.",
          relevantTabNumber = 9,
          actions = listOf(JarvisPlannedAction(PlannedActionType.NATIVE_OPEN_APP, target = genericApp)),
          updatedContext = context.copy(lastApp = genericApp, lastTopic = genericApp, pendingClarification = null),
        )
      }
    }

    // 14. Ambiguous bare action ("খোলো", "চালু করো", "ওপেন করো")
    if (matchedApp == null && hasOpenVerb && norm.split(Regex("\\s+")).size <= 3) {
      return OfflineDecision(
        handledLocally = true,
        reply = "জি স্যার, কোন অ্যাপটি খুলতে চান? যেমন: টেলিগ্রাম, ইউটিউব, হোয়াটসঅ্যাপ বা ফেসবুক?",
        relevantTabNumber = 9,
        actions = emptyList(),
        needsClarification = true,
        awaitVoiceFollowUp = true,
        updatedContext = context.copy(pendingClarification = ClarificationType.APP_LAUNCH),
      )
    }

    // Unhandled locally -> escalates to Mode A/B Gemini AI Brain when online
    return OfflineDecision(
      handledLocally = false,
      reply =
        if (preferBengali) {
          "জি স্যার, আমি এখন অফলাইন / লোকাল মোডে আছি। সাধারণ প্রশ্নের উত্তর দিতে অনলাইন সংযোগ প্রয়োজন—তবে ফোনের অ্যাপ খোলা, ব্যাটারি, স্টোরেজ বা নোটিফিকেশন অফলাইনেই ব্যবহার করতে পারবেন।"
        } else {
          "JARVIS is running in Local / Offline Mode. Connect online for AI questions, or command device apps, battery, storage, or navigation, Sir."
        },
      relevantTabNumber = 10,
      actions = emptyList(),
      needsClarification = true,
      updatedContext = context,
    )
  }

  /**
   * Prevents Mode A intellectual/ChatGPT-style requests (knowledge Q&A, coding, writing, plans)
   * from being misrouted to hardware commands when words like "ব্যাটারি", "ইন্টারনেট", "মেমোরি",
   * or "টেলিগ্রাম" appear inside a question or essay prompt.
   */
  fun isGeneralAiQuestionOrCreativeRequest(
    norm: String,
    telemetry: LiveDeviceTelemetry,
  ): Boolean {
    // Allow explicit device telemetry status checks ("আমার ব্যাটারি কত?", "ফোনের স্টোরেজ দেখাও", "ইন্টারনেট আছে কি?")
    if (isDeviceBatteryStatusCommand(norm) || isDeviceStorageRamStatusCommand(norm) || isDeviceNetworkCheckCommand(norm)) {
      return false
    }

    // Preserve explicit YouTube or follow-up search/play commands (e.g., "ইউটিউবে সূরা ইয়াসিন শোনাও", "ওখানে কুরআন তিলাওয়াত সার্চ করো")
    val isComposeBoxNavigation =
      "মেসেজ লেখার জায়গা" in norm ||
        "মেসেজ লেখার জায়গা" in norm ||
        "মেসেজ লেখার ঘর" in norm ||
        "বার্তা লেখার জায়গা" in norm ||
        "বার্তা লেখার জায়গা" in norm ||
        "মেসেজ বক্সে" in norm ||
        "চ্যাট বক্সে" in norm ||
        "go to message box" in norm ||
        "open message box" in norm ||
        "open chat input" in norm ||
        "go to compose" in norm
    if (isComposeBoxNavigation) {
      return false
    }
    val mentionsYouTube = "ইউটিউব" in norm || "youtube" in norm
    val isExplicitSearchOrPlay =
      "সার্চ" in norm ||
        containsAsciiWord(norm, "search") ||
        "খোঁজো" in norm ||
        "খুঁজে দাও" in norm ||
        "খুজো" in norm ||
        "খুঁজুন" in norm
    if (isExplicitSearchOrPlay ||
      (mentionsYouTube && (openActionHints.any { matchesHint(norm, it) } || searchActionHints.any { matchesHint(norm, it) } || "শোনাও" in norm))
    ) {
      return false
    }

    val creativeOrCodingMarkers =
      listOf(
        "ব্যবসার পরিকল্পনা",
        "প্ল্যান তৈরি",
        "প্ল্যান লিখে",
        "ইমেইল লিখে",
        "ইমেইল লেখ",
        "মেসেজ লিখে",
        "মেসেজ লেখ",
        "বার্তা লিখে",
        "বার্তা লেখ",
        "লিখে দাও",
        "চিঠি লিখে",
        "রচনা",
        "গল্প লেখ",
        "গল্প বলো",
        "গল্প শোনাও",
        "শিক্ষণীয় গল্প",
        "শিক্ষনীয় গল্প",
        "একটি গল্প",
        "একটা গল্প",
        "ইসলামিক গল্প",
        "নবীদের গল্প",
        "সূরা",
        "সুরা",
        "কুরআন",
        "কোরআন",
        "হাদিস",
        "দোয়া",
        "দোয়া",
        "কবিতা",
        "সারাংশ",
        "ভুল খুঁজে",
        "ডিবাগ",
        "কোড লিখে",
        "কোড বুঝিয়ে",
        "কোড বুঝিয়ে",
        "ব্যাখ্যা করো",
        "ব্যাখ্যা দাও",
        "ব্যাখ্যা",
        "বুঝিয়ে বলো",
        "বুঝিয়ে বলো",
        "বুঝিয়ে দাও",
        "বুঝিয়ে দাও",
        "বিষয় বুঝিয়ে",
        "বিষয় বুঝিয়ে",
        "সহজ করে বোঝাও",
        "উদাহরণ দাও",
        "পার্থক্য কী",
        "সম্পর্কে বলো",
        "সম্পর্কে বিস্তারিত",
        "বিস্তারিত বলো",
        "বিস্তারিত জানাও",
        "সম্পর্কে জানাও",
        "ইতিহাস",
        "বিজ্ঞান",
        "বিজ্ঞানের",
        "বিশ্লেষণ",
        "আবহাওয়া",
        "আবহাওয়া",
        "কৃত্রিম বুদ্ধিমত্তা",
        "পৃথিবীর সবচেয়ে",
        "পৃথিবীর সবচেয়ে",
        "কেন হয়",
        "কীভাবে কাজ করে",
        "কিভাবে কাজ করে",
        "কাকে বলে",
        "business plan",
        "write an email",
        "write a message",
        "draft a message",
        "compose a message",
        "write a ",
        "tell me a story",
        "tell me about",
        "story about",
        "moral story",
        "history of",
        "in bengali",
        "in bangla",
        "in english",
        "surah",
        "quran",
        "hadith",
        "debug",
        "explain",
        "summarize",
        "compare ",
        "quantum",
        "artificial intelligence",
        "what is ",
        "who is ",
        "why is ",
        "how does ",
        "how do ",
      )
    if (creativeOrCodingMarkers.any { marker -> marker in norm }) {
      return true
    }

    // Questions like "টেলিগ্রাম কী?", "পাইথন কী?", "বাংলাদেশের ইতিহাস কী?" (unless explicit screen/device status command)
    val hasDirectActionVerb =
      openActionHints.any { matchesHint(norm, it) } ||
        "পাঠাও" in norm ||
        "স্ক্রল" in norm ||
        "সোয়াইপ" in norm ||
        "লক" in norm ||
        "সার্চ" in norm ||
        "পড়ো" in norm ||
        "পড়ো" in norm

    val hasPureQuestionWords =
      listOf("কী", "কেন", "কীভাবে", "কিভাবে", "কাকে", "কবে", "কোথায়", "কোথায়", "কখন").any {
        it in norm
      } || containsAsciiWord(norm, "what") || containsAsciiWord(norm, "why") || containsAsciiWord(norm, "how") || containsAsciiWord(norm, "who")

    if (hasPureQuestionWords && !hasDirectActionVerb && "কত" !in norm) {
      return true
    }
    return false
  }

  private fun isDeviceBatteryStatusCommand(norm: String): Boolean {
    val hasBat = "ব্যাটারি" in norm || "চার্জ" in norm || containsAsciiWord(norm, "battery") || containsAsciiWord(norm, "charge")
    if (!hasBat) return false
    val isEducational = "কীভাবে" in norm || "কিভাবে" in norm || "কেন" in norm || "কী" in norm || "কাকে" in norm || "what is" in norm || "how does" in norm
    return !isEducational
  }

  private fun isDeviceStorageRamStatusCommand(norm: String): Boolean {
    val hasMem =
      "স্টোরেজ" in norm ||
        "মেমোরি" in norm ||
        "র‍্যাম" in norm ||
        "র্যাম" in norm ||
        containsAsciiWord(norm, "storage") ||
        containsAsciiWord(norm, "ram") ||
        containsAsciiWord(norm, "memory") ||
        "ডিভাইস হেলথ" in norm ||
        "ফোনের অবস্থা" in norm ||
        "device health" in norm
    if (!hasMem) return false
    val isEducational =
      ("কীভাবে" in norm || "কিভাবে" in norm || "কেন" in norm || "কী" in norm || "কাকে" in norm || "what is" in norm || "how does" in norm) &&
        "কত" !in norm &&
        "খালি" !in norm &&
        "ফোন" !in norm &&
        "check" !in norm &&
        "দেখাও" !in norm
    return !isEducational
  }

  private fun isDeviceNetworkCheckCommand(norm: String): Boolean {
    val hasNet =
      "ইন্টারনেট" in norm ||
        containsWordPrefix(norm, "নেট") ||
        "নেটওয়ার্ক" in norm ||
        "নেটওয়ার্ক" in norm ||
        containsAsciiWord(norm, "internet") ||
        containsAsciiWord(norm, "network")
    if (!hasNet) return false
    val isEducational =
      ("কীভাবে" in norm || "কিভাবে" in norm || "কেন" in norm || "কী" in norm || "আবিষ্কার" in norm || "what is" in norm || "how does" in norm || "who invented" in norm) &&
        "আছে" !in norm &&
        "সংযোগ" !in norm &&
        "স্পিড" !in norm &&
        "গতি" !in norm &&
        "চেক" !in norm
    return !isEducational
  }

  private fun parseOrdinalClickIndex(norm: String): Int? =
    when {
      ("প্রথম" in norm || "১ম" in norm || containsAsciiWord(norm, "first") || "number 1" in norm) &&
        ("চালাও" in norm || "খোলো" in norm || "ক্লিক" in norm || "টাচ" in norm || "টা" in norm || "play" in norm || "open" in norm || "click" in norm) -> 1
      ("দ্বিতীয়" in norm || "দ্বিতীয়" in norm || "২য়" in norm || containsAsciiWord(norm, "second") || "number 2" in norm) &&
        ("চালাও" in norm || "খোলো" in norm || "ক্লিক" in norm || "টা" in norm || "play" in norm || "open" in norm || "click" in norm) -> 2
      ("তৃতীয়" in norm || "তৃতীয়" in norm || "৩য়" in norm || containsAsciiWord(norm, "third") || "number 3" in norm) &&
        ("চালাও" in norm || "খোলো" in norm || "ক্লিক" in norm || "টা" in norm || "play" in norm || "open" in norm || "click" in norm) -> 3
      else -> null
    }

  private fun extractCommentBody(stripped: String): String {
    val prefixes = listOf("কমেন্ট লেখো", "কমেন্ট লিখো", "কমেন্ট করো", "একটা কমেন্ট লেখো", "একটি কমেন্ট লেখো", "write a comment", "comment")
    var out = stripped
    for (p in prefixes) {
      out = out.replace(Regex(Regex.escape(p), RegexOption.IGNORE_CASE), "")
    }
    return out.trim().trim(':', '-', '—', '"', '\'')
  }

  fun extractGenericAppLaunchTarget(strippedCommand: String): String? {
    val norm = strippedCommand.lowercase()
    val questionMarkers =
      listOf("কী", "কেন", "কিভাবে", "কীভাবে", "কে", "কোনটা", "what", "why", "how", "who", "explain")
    if (questionMarkers.any { matchesHint(norm, it) }) return null

    var candidate = strippedCommand.trim()
    val phrasesToStrip =
      openActionHints +
        listOf(
          "আমার ফোনের",
          "এই ফোনের",
          "ফোনের",
          "আমার",
          "অ্যাপটি",
          "অ্যাপটা",
          "অ্যাপস",
          "অ্যাপ",
          "দয়া করে",
          "দয়া করে",
          "একটু",
          "my phone's",
          "my phone",
          "my",
          "please",
          "the",
          "app",
        )
    for (phrase in phrasesToStrip) {
      candidate =
        if (phrase.all { it.code < 128 }) {
          candidate.replace(Regex("""(?:^|\s)${Regex.escape(phrase)}(?:$|\s)""", RegexOption.IGNORE_CASE), " ")
        } else {
          candidate.replace(phrase, " ")
        }
    }
    candidate = candidate.replace(trailingPunctuationRegex, "").replace(Regex("\\s+"), " ").trim()
    if (candidate.isBlank()) return null
    if (candidate.lowercase() in listOf("কোন", "কোনো", "একটা", "এটা", "ওটা", "this", "that", "it")) {
      return null
    }
    return if (candidate.split(Regex("\\s+")).size <= 3) candidate else null
  }

  private fun findAppAlias(norm: String): AppAlias? =
    appAliases.firstOrNull { app -> app.aliases.any { alias -> matchesHint(norm, alias) } }

  private fun matchesHint(text: String, hint: String): Boolean =
    if (hint.all { it.code < 128 }) {
      containsAsciiWord(text, hint)
    } else {
      hint in text
    }

  private fun containsAsciiWord(text: String, word: String): Boolean =
    Regex("""(?:^|[^a-z0-9])${Regex.escape(word)}(?:$|[^a-z0-9])""").containsMatchIn(text)

  private fun containsWordPrefix(text: String, prefix: String): Boolean =
    Regex("""(?:^|[\s,।.!?-])${Regex.escape(prefix)}""").containsMatchIn(text)

  private fun extractYouTubeQuery(rawText: String, appAliasesToRemove: List<String>): String {
    var q = rawText
    // Strip hyphenated Bengali locatives directly attached to YouTube aliases first (e.g., "YouTube-এ")
    for (alias in appAliasesToRemove) {
      q = q.replace(Regex("""${Regex.escape(alias)}\s*-\s*(?:এ|তে|এর)""", RegexOption.IGNORE_CASE), " ")
    }
    val removals =
      appAliasesToRemove +
        listOf(
          "ওখানে",
          "এখানে",
          "এটাতে",
          "এখন",
          "ইউটিউবে",
          "ইয়ুটিউবে",
          "ইয়ুটিউবে",
          "সার্চ করো",
          "সার্চ",
          "খোঁজো",
          "খুঁজে দাও",
          "খুজো",
          "খুলে দাও",
          "খোলো",
          "চালু করো",
          "চালাও",
          "দেখাও",
          "প্লে করো",
          "search for",
          "search",
          "play",
          "open",
          "and",
          "for",
          "on",
          "গিয়ে",
          "গিয়ে",
          "থেকে",
          "দিয়ে",
          "দিয়ে",
        )
    for (token in removals) {
      q =
        if (token.all { it.code < 128 }) {
          q.replace(Regex("""(?:^|[^a-z0-9])${Regex.escape(token)}(?:$|[^a-z0-9])""", RegexOption.IGNORE_CASE), " ")
        } else {
          q.replace(Regex(Regex.escape(token), RegexOption.IGNORE_CASE), " ")
        }
    }
    return q.replace(Regex("""^\s*[-–—:এতে]+\s+"""), "").replace(Regex("\\s+"), " ").trim()
  }

  private fun translateChargeSourceBn(source: String): String =
    when {
      "Full" in source -> "চার্জ পূর্ণ • সংযুক্ত"
      "AC" in source -> "চার্জ হচ্ছে (AC)"
      "USB" in source -> "চার্জ হচ্ছে (USB)"
      "Wireless" in source -> "ওয়্যারলেস চার্জ হচ্ছে"
      "Charging" in source -> "চার্জ হচ্ছে"
      else -> "ব্যাটারি চালিত"
    }

  private fun translateNetworkTypeBn(type: String): String =
    when {
      "Wi-Fi" in type -> "ওয়াই-ফাই"
      "Mobile" in type -> "মোবাইল ডেটা"
      "Ethernet" in type -> "ইথারনেট"
      else -> type
    }
}
