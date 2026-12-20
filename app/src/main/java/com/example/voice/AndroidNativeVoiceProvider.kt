package com.example.voice

import com.example.audio.JarvisSpeechEngine
import com.example.model.SpeechLanguageMode
import com.example.model.VoiceProviderKind

/**
 * Speech-to-Text (STT) input adapter backed by Android SpeechRecognizer (bn-BD / en-US).
 *
 * STRICT POLICY:
 * Android Default TTS, Google TTS, and system voices are PERMANENTLY DISABLED for output.
 * This adapter NEVER speaks using any device/system/default voice.
 */
class AndroidNativeVoiceProvider(
  private val speechEngine: JarvisSpeechEngine,
) : VoiceProvider {
  override val kind: VoiceProviderKind = VoiceProviderKind.ELEVENLABS_PROXY

  override val speechRecognition: SpeechRecognitionProvider =
    object : SpeechRecognitionProvider {
      override val isAvailable: Boolean
        get() = speechEngine.isRecognitionSupported

      override fun startListening(
        languageMode: SpeechLanguageMode,
        onReady: () -> Unit,
        onRmsLevel: (Float, Float, List<Float>) -> Unit,
        onPartialText: (String) -> Unit,
        onFinalText: (String) -> Unit,
        onError: (String, Boolean) -> Unit,
      ) {
        speechEngine.startListening(
          languageMode = languageMode,
          onReady = onReady,
          onAudioLevel = { sample ->
            onRmsLevel(sample.normalizedLevel, sample.decibels, sample.waveformBands)
          },
          onPartialText = onPartialText,
          onFinalText = onFinalText,
          onError = onError,
        )
      }

      override fun stopListening() {
        speechEngine.stopListening()
      }
    }

  override val speechSynthesis: SpeechSynthesisProvider =
    object : SpeechSynthesisProvider {
      override val kind: VoiceProviderKind = VoiceProviderKind.ELEVENLABS_PROXY
      override val supportsRealTimeStreaming: Boolean = false

      override suspend fun synthesizeAndPlay(request: SynthesisRequest): SynthesisOutcome {
        return SynthesisOutcome.Failed(
          providerId = "blocked_system_tts",
          reasonCode = "SYSTEM_TTS_FORBIDDEN",
          preservedVoiceId = request.profile.voiceId,
          errorMessage =
            "নিরাপত্তা ও কণ্ঠ-পরিচয় নীতিমালা অনুযায়ী Android Default / System TTS সম্পূর্ণ নিষ্ক্রিয় রাখা হয়েছে। শুধুমাত্র অনুমোদিত পুরুষ ও নারী ভয়েস ব্যবহার করা যাবে।",
          isTransient = false,
        )
      }

      override fun stop() {
        speechEngine.stopSpeaking()
      }
    }

  override suspend fun healthCheck(): Pair<Boolean, String> {
    val sttOk = speechEngine.isRecognitionSupported
    return if (sttOk) {
      true to "Android SpeechRecognizer প্রস্তুত (bn-BD / en-US STT শুধুমাত্র ইনপুটের জন্য)"
    } else {
      false to "ডিভাইসে SpeechRecognitionService পাওয়া যায়নি"
    }
  }
}
