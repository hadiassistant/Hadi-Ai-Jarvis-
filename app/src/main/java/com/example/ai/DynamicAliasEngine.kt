package com.example.ai

import com.example.model.AssistantAlias
import com.example.model.AssistantResponseMode
import com.example.model.SpeechLanguageMode
import com.example.model.VoiceGender
import java.util.UUID

sealed interface AliasMatchResult {
  data class MatchedWakeWord(
    val triggeredName: String,
    val isPrimaryJarvis: Boolean,
    val matchedAlias: AssistantAlias? = null,
    val remainingCommand: String,
  ) : AliasMatchResult

  data object NoWakeWord : AliasMatchResult
}

sealed interface AliasCommandIntent {
  data class AddAlias(val aliasName: String, val boundGender: VoiceGender? = null) : AliasCommandIntent
  data class RemoveAlias(val aliasName: String) : AliasCommandIntent
  data class DisableAlias(val aliasName: String) : AliasCommandIntent
  data class EnableAlias(val aliasName: String) : AliasCommandIntent
  data object ListAliases : AliasCommandIntent
  data class ChangeMode(val mode: AssistantResponseMode) : AliasCommandIntent
  data class ChangeLanguage(val languageMode: SpeechLanguageMode) : AliasCommandIntent
  data object NothingNeeded : AliasCommandIntent
  data object StartListening : AliasCommandIntent
  data object StopListening : AliasCommandIntent
  data class RememberFact(val key: String, val value: String) : AliasCommandIntent
  data object ForgetMemory : AliasCommandIntent
  data object None : AliasCommandIntent
}

/**
 * Dynamic user-defined alias & conversation-control engine.
 * - "JARVIS" / "জার্ভিস" is PERMANENT and can never be removed or disabled.
 * - Zero hardcoded example aliases: users create any Bengali/English name dynamically.
 * - Disabled aliases strictly stop activating the assistant.
 */
object DynamicAliasEngine {
  private val primaryJarvisTokens = listOf("jarvis", "জার্ভিস", "জারভিস")
  private val politePrefixes = listOf("হেই", "হ্যালো", "ও", "এই", "আরে", "শোনো", "hey", "hello", "hi", "ok")
  private val trailingPunct = Regex("""[\s,।.!?:-]+$""")
  private val leadingPunct = Regex("""^[\s,।.!?:-]+""")

  fun matchAndStripWakeWord(
    rawText: String,
    aliases: List<AssistantAlias>,
  ): AliasMatchResult {
    val clean = rawText.trim().replace(trailingPunct, "").trim()
    if (clean.isBlank()) return AliasMatchResult.NoWakeWord

    val lower = clean.lowercase()
    val withoutPrefix =
      politePrefixes.firstOrNull { p -> lower.startsWith("$p ") }?.let { p ->
        clean.substring(p.length).trim()
      } ?: clean
    val lowerNoPrefix = withoutPrefix.lowercase()

    // 1. Check permanent primary name: JARVIS
    for (token in primaryJarvisTokens) {
      val match = matchLeadingToken(withoutPrefix, lowerNoPrefix, token)
      if (match != null) {
        return AliasMatchResult.MatchedWakeWord(
          triggeredName = "JARVIS",
          isPrimaryJarvis = true,
          matchedAlias = null,
          remainingCommand = match,
        )
      }
    }

    // 2. Check ONLY ENABLED dynamic user-defined aliases (longest first)
    val activeAliases =
      aliases
        .filter { it.enabled && it.name.isNotBlank() }
        .sortedByDescending { it.name.length }

    for (alias in activeAliases) {
      val candidate = alias.name.trim().lowercase()
      val match = matchLeadingToken(withoutPrefix, lowerNoPrefix, candidate)
      if (match != null) {
        return AliasMatchResult.MatchedWakeWord(
          triggeredName = alias.name,
          isPrimaryJarvis = false,
          matchedAlias = alias,
          remainingCommand = match,
        )
      }
    }

    return AliasMatchResult.NoWakeWord
  }

  private fun matchLeadingToken(
    original: String,
    lower: String,
    tokenLower: String,
  ): String? {
    if (!lower.startsWith(tokenLower)) return null
    if (original.length == tokenLower.length) return ""
    val boundaryChar = original[tokenLower.length]
    val isBoundary =
      boundaryChar.isWhitespace() || boundaryChar in listOf(',', '।', '.', '!', '?', ':', '-')
    if (!isBoundary) return null
    return original.substring(tokenLower.length).replace(leadingPunct, "").trim()
  }

  fun parseControlIntent(rawText: String): AliasCommandIntent {
    val clean = rawText.trim().replace(trailingPunct, "").trim()
    val norm = clean.lowercase()

    // Memory commands
    val rememberBnRegex = Regex("""(?:মনে রেখো|সেভ করো|মনে রাখবে)\s+(?:যে\s+)?(.+)""")
    val rememberEnRegex = Regex("""(?i)^(?:remember that|remember)\s+(.+)$""")
    rememberBnRegex.find(clean)?.let { m ->
      val body = m.groupValues[1].trim()
      if (body.length >= 3) {
        return AliasCommandIntent.RememberFact(
          key = body.take(28),
          value = body,
        )
      }
    }
    rememberEnRegex.find(clean)?.let { m ->
      val body = m.groupValues[1].trim()
      if (body.length >= 3) {
        return AliasCommandIntent.RememberFact(
          key = body.take(28),
          value = body,
        )
      }
    }
    if ("মেমোরি মুছে দাও" in norm || "সব মনে রাখা মুছে" in norm || "clear memory" in norm || "forget everything" in norm) {
      return AliasCommandIntent.ForgetMemory
    }

    // Listening Start / Stop (also handles explicit Microphone ON/OFF phrases)
    val stopPhrases =
      listOf(
        "শোনা বন্ধ করো",
        "লিসেনিং বন্ধ",
        "ভয়েস বন্ধ করো",
        "ভয়েস বন্ধ করো",
        "মাইক্রোফোন বন্ধ",
        "মাইক্রোফোন অফ",
        "মাইক বন্ধ",
        "মাইক অফ",
        "স্টপ লিসেনিং",
        "stop listening",
        "microphone off",
        "mic off",
        "turn off microphone",
        "turn off the microphone",
        "turn off mic",
        "stop microphone",
        "disable microphone",
      )
    if (stopPhrases.any { it in norm }) {
      return AliasCommandIntent.StopListening
    }
    val startPhrases =
      listOf(
        "শোনা চালু করো",
        "লিসেনিং চালু",
        "মাইক্রোফোন চালু",
        "মাইক্রোফোন অন",
        "মাইক চালু",
        "মাইক অন",
        "স্টার্ট লিসেনিং",
        "start listening",
        "microphone on",
        "mic on",
        "turn on microphone",
        "turn on the microphone",
        "turn on mic",
        "enable microphone",
      )
    if (startPhrases.any { it in norm }) {
      return AliasCommandIntent.StartListening
    }

    // Response modes: SMART / VOICE / SILENT
    when {
      "সাইলেন্ট মোড" in norm || "নীরব মোড" in norm || "silent mode" in norm ->
        return AliasCommandIntent.ChangeMode(AssistantResponseMode.SILENT)
      "ভয়েস মোড" in norm || "ভয়েস মোড" in norm || "voice mode" in norm ->
        return AliasCommandIntent.ChangeMode(AssistantResponseMode.VOICE)
      "স্মার্ট মোড" in norm || "smart mode" in norm ->
        return AliasCommandIntent.ChangeMode(AssistantResponseMode.SMART)
    }

    // Language switch through voice commands
    when {
      "ইংরেজিতে কথা বলো" in norm || "ইংরেজি ভাষা চালু" in norm || "switch to english" in norm || "speak english" in norm ->
        return AliasCommandIntent.ChangeLanguage(SpeechLanguageMode.ENGLISH)
      "বাংলায় কথা বলো" in norm || "বাংলায় কথা বলো" in norm || "বাংলা ভাষা চালু" in norm || "switch to bengali" in norm || "speak bengali" in norm ->
        return AliasCommandIntent.ChangeLanguage(SpeechLanguageMode.BENGALI)
    }

    // Polite "nothing needed" closure
    if (
      norm in
        listOf(
          "কিছু লাগবে না",
          "কিছুই লাগবে না",
          "এখন কিছু না",
          "লাগবে না",
          "থাক, কিছু লাগবে না",
          "না কিছু লাগবে না",
          "nothing",
          "nothing needed",
          "no thanks",
          "never mind",
        )
    ) {
      return AliasCommandIntent.NothingNeeded
    }

    // List aliases
    if (
      (("নাম" in norm || "এলিয়াস" in norm || "alias" in norm) &&
        ("কী কী" in norm || "কি কি" in norm || "তালিকা" in norm || "দেখাও" in norm || "list" in norm || "show" in norm))
    ) {
      return AliasCommandIntent.ListAliases
    }

    // Dynamic Add Alias — e.g.:
    // "আজ থেকে তোমাকে ___ নামেও ডাকলে সাড়া দেবে"
    // "তোমাকে ___ নামে ডাকবো"
    // "add alias ___"
    // "call you ___"
    val addPatterns =
      listOf(
        Regex("""(?:আজ থেকে\s+)?তোমাকে\s+['"“”]?([^\s'"“”,।]+(?:\s+[^\s'"“”,।]+)?)['"“”]?\s+(?:নামেও|নামে|বলে)\s+(?:ডাকলে|ডাকবো|সাড়া|সাড়া)"""),
        Regex("""(?:নতুন\s+নাম|এলিয়াস)\s+(?:যোগ\s+করো|দাও|রাখো)\s+['"“”]?([^'"“”,।]+?)['"“”]?$"""),
        Regex("""(?i)^(?:add alias|set alias|also respond to|from now on call you|i will call you)\s+['"“”]?([^'"“”,।]+?)['"“”]?$"""),
      )
    for (pat in addPatterns) {
      val m = pat.find(clean)
      if (m != null) {
        val name = sanitizeAliasName(m.groupValues[1])
        if (name.isNotBlank()) {
          val gender =
            when {
              "মহিলা" in norm || "নারী" in norm || "মেয়ে" in norm || "মেয়ে" in norm || "female" in norm -> VoiceGender.FEMALE
              "পুরুষ" in norm || "ছেলে" in norm || "male" in norm -> VoiceGender.MALE
              else -> null
            }
          return AliasCommandIntent.AddAlias(name, gender)
        }
      }
    }

    // Disable Alias
    val disablePatterns =
      listOf(
        Regex("""['"“”]?([^\s'"“”,।]+)['"“”]?\s+(?:নামটি|নামটা|এলিয়াস|alias)\s+(?:বন্ধ|ডিজেবল|নিষ্ক্রিয়)\s*করো"""),
        Regex("""(?i)^disable alias\s+['"“”]?([^'"“”,।]+?)['"“”]?$"""),
      )
    for (pat in disablePatterns) {
      val m = pat.find(clean)
      if (m != null) {
        val name = sanitizeAliasName(m.groupValues[1])
        if (name.isNotBlank()) return AliasCommandIntent.DisableAlias(name)
      }
    }

    // Enable Alias
    val enablePatterns =
      listOf(
        Regex("""['"“”]?([^\s'"“”,।]+)['"“”]?\s+(?:নামটি|নামটা|এলিয়াস|alias)\s+(?:চালু|এনেবল|সক্রিয়)\s*করো"""),
        Regex("""(?i)^enable alias\s+['"“”]?([^'"“”,।]+?)['"“”]?$"""),
      )
    for (pat in enablePatterns) {
      val m = pat.find(clean)
      if (m != null) {
        val name = sanitizeAliasName(m.groupValues[1])
        if (name.isNotBlank()) return AliasCommandIntent.EnableAlias(name)
      }
    }

    // Remove Alias
    val removePatterns =
      listOf(
        Regex("""['"“”]?([^\s'"“”,।]+)['"“”]?\s+(?:নামটি|নামটা|এলিয়াস|alias)\s+(?:মুছে\s+দাও|ডিলিট|সরিয়ে\s+দাও|বাদ\s+দাও|রিমুভ)"""),
        Regex("""(?i)^(?:remove alias|delete alias)\s+['"“”]?([^'"“”,।]+?)['"“”]?$"""),
      )
    for (pat in removePatterns) {
      val m = pat.find(clean)
      if (m != null) {
        val name = sanitizeAliasName(m.groupValues[1])
        if (name.isNotBlank()) return AliasCommandIntent.RemoveAlias(name)
      }
    }

    return AliasCommandIntent.None
  }

  fun sanitizeAliasName(raw: String): String =
    raw.trim().trim('"', '\'', '“', '”', ',', '।', '.', '!', '?').take(32).trim()

  fun isProtectedPrimaryName(name: String): Boolean =
    name.trim().lowercase() in primaryJarvisTokens

  fun createAlias(name: String, boundVoiceGender: VoiceGender? = null): AssistantAlias =
    AssistantAlias(
      id = UUID.randomUUID().toString(),
      name = sanitizeAliasName(name),
      enabled = true,
      boundVoiceGender = boundVoiceGender,
    )
}
