package com.example.audio

import com.example.model.EmotionalSpeechStyle
import com.example.model.VoiceProfile
import com.example.model.VoiceProviderKind

data class ExpressiveSpeechPlan(
  val style: EmotionalSpeechStyle,
  val effectiveText: String,
  val ssmlText: String,
  val effectivePitch: Float,
  val effectiveRate: Float,
  val elevenLabsStability: Float,
  val elevenLabsStyle: Float,
  val pinnedVoiceId: String,
  val capabilityNote: String,
)

/**
 * Context-sensitive emotional speech planner.
 * Adjusts expressive cadence/style parameters while ALWAYS pinning the exact same
 * underlying speaker voiceId so changing emotion never changes speaker identity.
 */
object EmotionalSpeechEngine {
  private val romanticExplicitMarkers =
    listOf(
      "রোমান্টিক",
      "ভালোবাসার সুরে",
      "প্রেমময়",
      "রোমান্টিকভাবে",
      "romantic mode",
      "be romantic",
      "talk romantically",
      "sweetly romantic",
    )

  private val romanticExitMarkers =
    listOf(
      "রোমান্টিক মোড বন্ধ",
      "স্বাভাবিকভাবে কথা বলো",
      "নরমাল মোড",
      "exit romantic",
      "stop romantic",
      "normal mode",
    )

  private val laughterMarkers =
    listOf("হা হা", "হাহা", "মজার", "জোক", "কৌতুক", "হাসাও", "হেসে", "funny", "joke", "laugh", "haha", "chuckle")

  private val teasingMarkers =
    listOf("খুনসুটি", "ঠাট্টা", "দুষ্টুমি", "tease", "playful", "kidding")

  private val sarcasmMarkers =
    listOf("ব্যঙ্গ", "সারকাজম", "sarcasm", "sarcastic", "ironic")

  private val sadnessMarkers =
    listOf("দুঃখিত", "কষ্ট পাচ্ছি", "মন খারাপ", "কান্না", "একা লাগছে", "মারা গেছে", "হেরে গেছি", "sad", "heartbroken", "crying", "lonely", "upset", "sorry")

  private val comfortMarkers =
    listOf("চিন্তা হচ্ছে", "ভয় লাগছে", "হতাশ", "ক্লান্ত", "চাপে আছি", "stressed", "anxious", "worried", "exhausted", "tired")

  private val empathyMarkers =
    listOf("অসুস্থ", "ব্যথা", "সমস্যায় আছি", "ভালো লাগছে না", "sick", "pain", "struggling", "hurt")

  private val excitedMarkers =
    listOf("দারুণ খবর", "অসাধারণ", "জিতেছি", "সফল হয়েছি", "অভিনন্দন", "হুররে", "amazing", "awesome", "congratulations", "excited", "won!")

  private val happyMarkers =
    listOf("খুশি", "ভালো আছি", "ধন্যবাদ", "দারুণ", "চমৎকার", "happy", "glad", "great", "wonderful", "thank you")

  private val seriousMarkers =
    listOf("জরুরি", "নিরাপত্তা", "পাসওয়ার্ড", "আইন", "সতর্কতা", "গুরুত্বপূর্ণ", "সমস্যা", "ত্রুটি", "critical", "warning", "security", "urgent", "error")

  private val calmMarkers =
    listOf("ব্যাখ্যা করো", "বুঝিয়ে বলো", "ধীরে", "শান্ত", "explain", "calmly", "step by step")

  fun updateRomanticMode(userText: String, currentActive: Boolean): Boolean {
    val norm = userText.lowercase()
    if (romanticExitMarkers.any { it in norm }) return false
    if (romanticExplicitMarkers.any { it in norm }) return true
    return currentActive
  }

  /**
   * Detects the appropriate emotional style from user intent and assistant reply text.
   * Romantic style activates ONLY when explicitly requested by the user.
   */
  fun detectEmotion(
    userText: String,
    replyText: String = "",
    romanticModeActive: Boolean = false,
  ): EmotionalSpeechStyle {
    val u = userText.lowercase()
    val r = replyText.lowercase()
    val combined = "$u $r"

    if (romanticModeActive || romanticExplicitMarkers.any { it in u }) {
      return EmotionalSpeechStyle.ROMANTIC
    }
    if (seriousMarkers.any { it in u }) {
      return EmotionalSpeechStyle.SERIOUS
    }
    if (sadnessMarkers.any { it in combined }) {
      return EmotionalSpeechStyle.SADNESS
    }
    if (comfortMarkers.any { it in u }) {
      return EmotionalSpeechStyle.COMFORTING
    }
    if (empathyMarkers.any { it in u }) {
      return EmotionalSpeechStyle.EMPATHY
    }
    if (sarcasmMarkers.any { it in u }) {
      return EmotionalSpeechStyle.RESPECTFUL_SARCASM
    }
    if (teasingMarkers.any { it in u }) {
      return EmotionalSpeechStyle.PLAYFUL_TEASING
    }
    if (laughterMarkers.any { it in u }) {
      return EmotionalSpeechStyle.GENTLE_LAUGHTER
    }
    if (excitedMarkers.any { it in combined }) {
      return EmotionalSpeechStyle.EXCITED
    }
    if (happyMarkers.any { it in combined }) {
      return EmotionalSpeechStyle.HAPPY
    }
    if (calmMarkers.any { it in u }) {
      return EmotionalSpeechStyle.CALM
    }
    return EmotionalSpeechStyle.WARM
  }

  /**
   * Builds a speaker-locked synthesis plan. Never changes profile.voiceId!
   */
  fun buildPlan(
    rawReply: String,
    style: EmotionalSpeechStyle,
    profile: VoiceProfile,
    userSpeedMultiplier: Float,
    providerKind: VoiceProviderKind,
  ): ExpressiveSpeechPlan {
    // Clean artificial repetitive "HA HA HA" strings into natural gentle pacing
    val cleanedText =
      rawReply
        .replace(Regex("""(?:হা\s*){3,}"""), "হুঁ... ")
        .replace(Regex("""(?i)\b(?:ha\s*){3,}"""), "heh... ")
        .replace(Regex("""\[(?:chuckle|laugh|sigh|warm|sad|excited)\]""", RegexOption.IGNORE_CASE), "")
        .trim()

    val effectivePitch = (profile.pitch + style.pitchOffset).coerceIn(0.65f, 1.45f)
    val effectiveRate = (profile.speed * style.rateMultiplier * userSpeedMultiplier).coerceIn(0.6f, 1.65f)

    val ssml =
      buildString {
        append("<speak>")
        append("<prosody rate=\"${((style.rateMultiplier * 100f).toInt())}%\" ")
        val pitchSign = if (style.pitchOffset >= 0f) "+" else ""
        append("pitch=\"$pitchSign${(style.pitchOffset * 100f).toInt()}%\">")
        append(escapeXml(cleanedText))
        append("</prosody>")
        append("</speak>")
      }

    val capabilityNote =
      when {
        !profile.hasRealVoiceId ->
          "বাস্তব অনুমোদিত Voice ID এখনো যুক্ত হয়নি। '${style.bnLabel}' এক্সপ্রেশন প্রস্তুত আছে, তবে অন্য কোনো Default ভয়েস ব্যবহার করা হয় না।"
        style == EmotionalSpeechStyle.GENTLE_LAUGHTER && !providerKind.supportsTrueLaughter ->
          "নির্বাচিত প্রক্সি প্রকৃত হাসির ট্যাগ সমর্থন করে না; অনুমোদিত Voice ID '${profile.voiceId}' লকড রাখা হয়েছে।"
        else ->
          "অনুমোদিত Voice ID '${profile.voiceId}' লকড রেখে '${style.bnLabel}' এক্সপ্রেশন প্যারামিটার প্রয়োগ করা হয়েছে।"
      }

    return ExpressiveSpeechPlan(
      style = style,
      effectiveText = cleanedText,
      ssmlText = ssml,
      effectivePitch = effectivePitch,
      effectiveRate = effectiveRate,
      elevenLabsStability = style.elevenLabsStability,
      elevenLabsStyle = style.elevenLabsStyle,
      pinnedVoiceId = profile.voiceId,
      capabilityNote = capabilityNote,
    )
  }

  private fun escapeXml(text: String): String =
    text
      .replace("&", "&amp;")
      .replace("<", "&lt;")
      .replace(">", "&gt;")
      .replace("\"", "&quot;")
}
