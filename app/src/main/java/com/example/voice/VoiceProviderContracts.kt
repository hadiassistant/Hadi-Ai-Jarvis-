package com.example.voice

import com.example.model.EmotionalSpeechStyle
import com.example.model.SpeechLanguageMode
import com.example.model.VoiceGender
import com.example.model.VoiceProfile
import com.example.model.VoiceProviderKind
import kotlinx.coroutines.flow.StateFlow

data class SynthesisRequest(
  val text: String,
  val ssml: String,
  val profile: VoiceProfile,
  val emotion: EmotionalSpeechStyle,
  val speedMultiplier: Float,
  val volume: Float,
  val languageTag: String = profile.languageTag,
  val queueAdd: Boolean = false,
)

sealed interface VoiceEnrollmentOutcome {
  data class Enrolled(
    val voiceId: String,
    val message: String,
  ) : VoiceEnrollmentOutcome

  data class Failed(
    val reasonCode: String,
    val errorMessage: String,
  ) : VoiceEnrollmentOutcome
}

sealed interface SynthesisOutcome {
  data class Started(
    val providerId: String,
    val usedVoiceId: String,
    val streamed: Boolean,
    val detail: String,
  ) : SynthesisOutcome

  data class Failed(
    val providerId: String,
    val reasonCode: String,
    val preservedVoiceId: String,
    val errorMessage: String,
    val isTransient: Boolean,
  ) : SynthesisOutcome
}

interface SpeechRecognitionProvider {
  val isAvailable: Boolean
  fun startListening(
    languageMode: SpeechLanguageMode,
    onReady: () -> Unit,
    onRmsLevel: (normalized: Float, decibels: Float, bands: List<Float>) -> Unit,
    onPartialText: (String) -> Unit,
    onFinalText: (String) -> Unit,
    onError: (message: String, isNoMatch: Boolean) -> Unit,
  )
  fun stopListening()
}

interface SpeechSynthesisProvider {
  val kind: VoiceProviderKind
  val supportsRealTimeStreaming: Boolean
  suspend fun synthesizeAndPlay(request: SynthesisRequest): SynthesisOutcome
  fun stop()
}

interface VoiceProvider {
  val kind: VoiceProviderKind
  val speechSynthesis: SpeechSynthesisProvider
  val speechRecognition: SpeechRecognitionProvider?
  suspend fun healthCheck(): Pair<Boolean, String>
}

interface RealTimeVoiceSession {
  val isActive: StateFlow<Boolean>
  val isUserSpeaking: StateFlow<Boolean>
  val isAssistantSpeaking: StateFlow<Boolean>
  val assistantAmplitude: StateFlow<Float>
  val activeProviderId: String
  val activeVoiceId: String
  fun interruptAssistant()
  fun startTurn(languageMode: SpeechLanguageMode)
  fun stopTurn()
}

interface VoiceConfigurationRepository {
  val maleVoiceProfile: VoiceProfile
  val femaleVoiceProfile: VoiceProfile
  val activeProviderKind: VoiceProviderKind
  val proxyBaseUrl: String
  val allowSilentFallback: Boolean

  fun profileFor(gender: VoiceGender): VoiceProfile =
    if (gender == VoiceGender.MALE) maleVoiceProfile else femaleVoiceProfile

  fun isAuthorizedVoiceEnrolled(gender: VoiceGender): Boolean =
    profileFor(gender).hasRealVoiceId

  fun updateVoiceProfile(profile: VoiceProfile)
  fun updateProvider(kind: VoiceProviderKind, proxyBaseUrl: String, clientToken: String = "")
}
