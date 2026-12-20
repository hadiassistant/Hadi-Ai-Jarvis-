package com.example.voice

import com.example.model.VoiceLanguagePreference

/**
 * Pure Kotlin language detector for natural Bangla & English speech synthesis.
 *
 * STRICT IDENTITY RULE:
 * Detecting Bangla vs English ONLY adjusts the pronunciation language tag sent
 * to the voice provider — it NEVER switches to a different speaker or voiceId.
 */
object VoiceLanguageDetector {
  /**
   * Resolves the effective BCP-47 language tag for the active voice profile.
   */
  fun resolveLanguageTag(
    text: String,
    preference: VoiceLanguagePreference,
  ): String {
    return when (preference) {
      VoiceLanguagePreference.BANGLA_BN_BD -> "bn-BD"
      VoiceLanguagePreference.ENGLISH_EN_US -> "en-US"
      VoiceLanguagePreference.BILINGUAL_BN_EN -> detectScriptTag(text, fallback = "bn-BD")
      VoiceLanguagePreference.AUTO_DETECT -> detectScriptTag(text, fallback = "bn-BD")
    }
  }

  /**
   * Counts Bengali Unicode letters (`\u0980..\u09FF`) vs ASCII Latin letters.
   */
  fun detectScriptTag(text: String, fallback: String = "bn-BD"): String {
    var bengaliCount = 0
    var latinCount = 0
    for (ch in text) {
      when {
        ch in '\u0980'..'\u09FF' -> bengaliCount++
        (ch in 'a'..'z') || (ch in 'A'..'Z') -> latinCount++
      }
    }
    return when {
      bengaliCount == 0 && latinCount == 0 -> fallback
      bengaliCount > 0 && latinCount == 0 -> "bn-BD"
      latinCount > 0 && bengaliCount == 0 -> "en-US"
      // Mixed Bangla + English: choose dominant script
      bengaliCount >= latinCount -> "bn-BD"
      else -> "en-US"
    }
  }

  fun shortTestSentenceFor(
    genderLabelBn: String,
    languageTag: String,
    profileName: String,
  ): String {
    return if (languageTag.startsWith("en", ignoreCase = true)) {
      "Hello Sir. This is a voice test for your locked $profileName profile. No fallback voice is used."
    } else {
      "আসসালামু আলাইকুম স্যার। এটি আপনার লক করা $genderLabelBn ভয়েস প্রোফাইলের ($profileName) পরীক্ষা। অন্য কোনো ফলব্যাক ভয়েস ব্যবহার করা হচ্ছে না।"
    }
  }
}
