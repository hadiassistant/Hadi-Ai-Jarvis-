package com.example.service

import com.example.ai.AliasMatchResult
import com.example.ai.DynamicAliasEngine
import com.example.model.AssistantAlias

/**
 * The four explicit listening modes exposed to the user.
 * Never conflates acoustic VAD with Wake Word Detection.
 */
enum class ListeningOperatingMode(
  val label: String,
  val bnLabel: String,
  val requiresWakeWord: Boolean,
  val runsInBackgroundService: Boolean,
  val bnDescription: String,
) {
  WAKE_WORD(
    label = "Wake Word Mode",
    bnLabel = "ওয়েক-ওয়ার্ড মোড",
    requiresWakeWord = true,
    runsInBackgroundService = true,
    bnDescription = "লোকাল VAD প্রি-গেট → অফলাইন Wake Word ('JARVIS' বা সক্রিয় Alias) + Confidence Threshold যাচাই হলেই সক্রিয় হবে।",
  ),
  CONTINUOUS_COMMAND(
    label = "Continuous Command",
    bnLabel = "কন্টিনিউয়াস কমান্ড",
    requiresWakeWord = false,
    runsInBackgroundService = true,
    bnDescription = "চালু থাকলে প্রতিবার JARVIS বলা ছাড়াই সরাসরি পরবর্তী কমান্ড গ্রহণ করবে।",
  ),
  ALWAYS_LISTENING(
    label = "Always Listening",
    bnLabel = "অলওয়েজ লিসেনিং",
    requiresWakeWord = true,
    runsInBackgroundService = true,
    bnDescription = "ভিজিবল নোটিফিকেশন সহ ফোরগ্রাউন্ড মাইক সার্ভিসে চলবে এবং 'JARVIS'/Alias শনাক্ত হলেই সাড়া দেবে।",
  ),
  MANUAL_MIC(
    label = "Manual Mic Only",
    bnLabel = "শুধু ম্যানুয়াল মাইক",
    requiresWakeWord = false,
    runsInBackgroundService = false,
    bnDescription = "ব্যাকগ্রাউন্ড মাইক্রোফোন বন্ধ থাকবে; শুধু মাইক বাটনে ট্যাপ করলে শুনবে।",
  ),
}

sealed interface WakeWordVerificationResult {
  data class Verified(
    val triggeredName: String,
    val isPrimaryJarvis: Boolean,
    val matchedAlias: AssistantAlias?,
    val remainingCommand: String,
    val confidence: Float,
    val usedHeuristicScore: Boolean,
  ) : WakeWordVerificationResult

  data class RejectedLowConfidence(
    val candidateText: String,
    val triggeredName: String,
    val confidence: Float,
    val threshold: Float,
  ) : WakeWordVerificationResult

  data class NoWakeWord(
    val heardText: String,
  ) : WakeWordVerificationResult
}

/**
 * Pure Kotlin Wake-Word Verification Engine with confidence thresholding.
 *
 * Honest Architecture Note:
 * - Acoustic energy detection (RMS/ZCR) lives separately in [LocalAudioWakeEngine] (VAD pre-gate).
 * - This engine verifies whether the recognized speech hypothesis actually begins with
 *   permanent primary wake word "JARVIS" (including Bengali/ASR spelling variants) OR an
 *   enabled dynamic user [AssistantAlias], and enforces a minimum confidence threshold to cut
 *   false wake-ups.
 * - For dedicated always-on tiny neural KWS (sub-5mW DSP), a trained `jarvis.onnx` / Porcupine
 *   model file would be required externally (not bundled in this open-source APK).
 */
object WakeWordVerificationEngine {
  const val DEFAULT_MIN_CONFIDENCE = 0.55f
  const val MIN_ALLOWED_THRESHOLD = 0.30f
  const val MAX_ALLOWED_THRESHOLD = 0.90f

  private val phoneticJarvisVariants =
    listOf("jarvis", "জার্ভিস", "জারভিস", "জার্ভীস", "jarves", "jarvish", "jarviz", "jervis")
  private val politePrefixes = listOf("হেই", "হ্যালো", "ও", "এই", "আরে", "শোনো", "hey", "hello", "hi", "ok")
  private val trailingPunct = Regex("""[\s,।.!?:-]+$""")
  private val leadingPunct = Regex("""^[\s,।.!?:-]+""")

  fun verify(
    candidates: List<String>,
    confidenceScores: FloatArray? = null,
    aliases: List<AssistantAlias> = emptyList(),
    minConfidence: Float = DEFAULT_MIN_CONFIDENCE,
  ): WakeWordVerificationResult {
    val threshold = minConfidence.coerceIn(MIN_ALLOWED_THRESHOLD, MAX_ALLOWED_THRESHOLD)
    val cleanCandidates = candidates.mapIndexedNotNull { idx, raw ->
      val text = raw.trim()
      if (text.isEmpty()) null else idx to text
    }
    if (cleanCandidates.isEmpty()) {
      return WakeWordVerificationResult.NoWakeWord("")
    }

    var bestLowConf: WakeWordVerificationResult.RejectedLowConfidence? = null

    for ((idx, text) in cleanCandidates) {
      val scoreFromAsr =
        if (confidenceScores != null && idx < confidenceScores.size && confidenceScores[idx] >= 0f) {
          confidenceScores[idx].coerceIn(0f, 1f)
        } else null

      // 1. Primary exact check via DynamicAliasEngine (includes all enabled user aliases)
      val exact = DynamicAliasEngine.matchAndStripWakeWord(text, aliases)
      if (exact is AliasMatchResult.MatchedWakeWord) {
        val effectiveConfidence = scoreFromAsr ?: 0.78f
        if (effectiveConfidence >= threshold) {
          return WakeWordVerificationResult.Verified(
            triggeredName = exact.triggeredName,
            isPrimaryJarvis = exact.isPrimaryJarvis,
            matchedAlias = exact.matchedAlias,
            remainingCommand = exact.remainingCommand,
            confidence = effectiveConfidence,
            usedHeuristicScore = scoreFromAsr == null,
          )
        } else if (bestLowConf == null || effectiveConfidence > bestLowConf.confidence) {
          bestLowConf =
            WakeWordVerificationResult.RejectedLowConfidence(
              candidateText = text,
              triggeredName = exact.triggeredName,
              confidence = effectiveConfidence,
              threshold = threshold,
            )
        }
        continue
      }

      // 2. Phonetic ASR variant check strictly for primary JARVIS (lower heuristic confidence)
      val phonetic = matchPhoneticPrimaryJarvis(text)
      if (phonetic != null) {
        val effectiveConfidence = scoreFromAsr ?: 0.60f
        if (effectiveConfidence >= threshold) {
          return WakeWordVerificationResult.Verified(
            triggeredName = "JARVIS",
            isPrimaryJarvis = true,
            matchedAlias = null,
            remainingCommand = phonetic,
            confidence = effectiveConfidence,
            usedHeuristicScore = scoreFromAsr == null,
          )
        } else if (bestLowConf == null || effectiveConfidence > bestLowConf.confidence) {
          bestLowConf =
            WakeWordVerificationResult.RejectedLowConfidence(
              candidateText = text,
              triggeredName = "JARVIS",
              confidence = effectiveConfidence,
              threshold = threshold,
            )
        }
      }
    }

    return bestLowConf ?: WakeWordVerificationResult.NoWakeWord(cleanCandidates.first().second)
  }

  private fun matchPhoneticPrimaryJarvis(rawText: String): String? {
    val clean = rawText.trim().replace(trailingPunct, "").trim()
    if (clean.isBlank()) return null
    val lower = clean.lowercase()
    val withoutPrefix =
      politePrefixes.firstOrNull { p -> lower.startsWith("$p ") }?.let { p ->
        clean.substring(p.length).trim()
      } ?: clean
    val lowerNoPrefix = withoutPrefix.lowercase()
    for (variant in phoneticJarvisVariants) {
      if (!lowerNoPrefix.startsWith(variant)) continue
      if (withoutPrefix.length == variant.length) return ""
      val boundary = withoutPrefix[variant.length]
      val isBoundary =
        boundary.isWhitespace() || boundary in listOf(',', '।', '.', '!', '?', ':', '-')
      if (isBoundary) {
        return withoutPrefix.substring(variant.length).replace(leadingPunct, "").trim()
      }
    }
    return null
  }
}
