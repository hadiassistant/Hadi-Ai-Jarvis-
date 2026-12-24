package com.example.voice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.audio.EmotionalSpeechEngine
import com.example.audio.ExpressiveSpeechPlan
import com.example.audio.JarvisSpeechEngine
import com.example.model.SpeechLanguageMode
import com.example.model.VoiceConnectionStatus
import com.example.model.VoiceEnrollmentStatus
import com.example.model.VoiceGender
import com.example.model.VoiceProfile
import com.example.model.VoiceProviderKind
import com.example.model.VoiceSystemState
import com.example.model.isValidAuthorizedVoiceId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

typealias MaleVoiceProfile = VoiceProfile
typealias FemaleVoiceProfile = VoiceProfile

/**
 * Coordinates the strict two-voice-only JARVIS Voice AI system:
 * - STT (Listening): Android SpeechRecognizer (`bn-BD` / `en-US`) via [AndroidNativeVoiceProvider].
 * - TTS (Speaking): STRICTLY the owner's two enrolled Voice IDs via [ElevenLabsProxyVoiceProvider].
 * - ZERO fallback: Never speaks with Android Default TTS, Google TTS, System Voice,
 *   or any third-party generic voice — even offline or on provider errors.
 */
class VoiceSystemCoordinator(
  private val context: Context,
  val speechEngine: JarvisSpeechEngine,
  initialStateProvider: () -> VoiceSystemState,
  private val onVoiceStateChanged: (VoiceSystemState) -> Unit,
  private val onStatusNote: (String) -> Unit,
  private val onSpeakingChanged: (Boolean) -> Unit,
  private val geminiProviderOverride: GeminiAiVoiceProvider? = null,
  private val hasInternetOverride: (() -> Boolean)? = null,
) : VoiceConfigurationRepository, RealTimeVoiceSession {
  private val stateProvider = initialStateProvider

  private val sttAdapter = AndroidNativeVoiceProvider(speechEngine = speechEngine)

  private val _sessionActive = MutableStateFlow(false)
  override val isActive: StateFlow<Boolean> = _sessionActive.asStateFlow()

  private val _userSpeaking = MutableStateFlow(false)
  override val isUserSpeaking: StateFlow<Boolean> = _userSpeaking.asStateFlow()

  private val _assistantSpeaking = MutableStateFlow(false)
  override val isAssistantSpeaking: StateFlow<Boolean> = _assistantSpeaking.asStateFlow()

  private val _assistantAmplitude = MutableStateFlow(0f)
  override val assistantAmplitude: StateFlow<Float> = _assistantAmplitude.asStateFlow()

  private val geminiVoiceProvider: GeminiAiVoiceProvider =
    geminiProviderOverride ?: GeminiAiVoiceProvider(
      context = context,
      femaleVoiceNameProvider = { stateProvider().geminiVoiceName },
      maleVoiceNameProvider = { stateProvider().geminiMaleVoiceName },
      onSpeakingChanged = { speaking ->
        _assistantSpeaking.value = speaking
        onSpeakingChanged(speaking)
      },
      onAmplitudeChanged = { amp ->
        _assistantAmplitude.value = amp
      },
    )

  private val proxyProvider =
    ElevenLabsProxyVoiceProvider(
      context = context,
      providerKindProvider = { stateProvider().providerKind },
      proxyBaseUrlProvider = { stateProvider().proxyBaseUrl },
      clientAuthTokenProvider = { stateProvider().proxyClientToken },
      onSpeakingChanged = { speaking ->
        _assistantSpeaking.value = speaking
        onSpeakingChanged(speaking)
      },
      onAmplitudeChanged = { amp ->
        _assistantAmplitude.value = amp
      },
    )

  override val maleVoiceProfile: MaleVoiceProfile
    get() = stateProvider().maleProfile

  override val femaleVoiceProfile: FemaleVoiceProfile
    get() = stateProvider().femaleProfile

  override val activeProviderKind: VoiceProviderKind
    get() = stateProvider().providerKind

  override val proxyBaseUrl: String
    get() = stateProvider().proxyBaseUrl

  // Permanently locked FALSE: never silently falls back to Android/Google/System TTS
  override val allowSilentFallback: Boolean = false

  override val activeProviderId: String
    get() = activeProviderKind.providerId

  @Volatile private var lastGenderUsed: VoiceGender = VoiceGender.FEMALE

  override val activeVoiceId: String
    get() {
      val s = stateProvider()
      return if (s.providerKind == VoiceProviderKind.GEMINI_AI_VOICE) {
        GeminiAiVoiceProvider.resolveVoiceName(lastGenderUsed, s.geminiVoiceName, s.geminiMaleVoiceName)
      } else {
        profileFor(lastGenderUsed).voiceId
      }
    }

  fun recognitionProvider(): SpeechRecognitionProvider? = sttAdapter.speechRecognition

  fun currentSynthesisProvider(): VoiceProvider =
    if (activeProviderKind == VoiceProviderKind.GEMINI_AI_VOICE) geminiVoiceProvider else proxyProvider

  override fun updateVoiceProfile(profile: VoiceProfile) {
    val cleanId = profile.voiceId.trim()
    val valid = isValidAuthorizedVoiceId(cleanId)
    val rejectedNonEmpty = cleanId.isNotBlank() && !valid
    val rejectionNote =
      if (rejectedNonEmpty) {
        "অবৈধ বা প্লেসহোল্ডার Voice Model ID ('$cleanId') প্রত্যাখ্যান করা হয়েছে। শুধুমাত্র প্রকৃত এনরোল্ড ID গ্রহণযোগ্য।"
      } else null
    val cur = stateProvider()
    val sanitized =
      profile.copy(
        providerId = cur.providerKind.providerId,
        voiceId = if (valid) cleanId else "",
        lockedVoiceIdentity = true,
        modelStatus =
          when {
            valid && profile.modelStatus == com.example.model.VoiceModelStatus.VERIFIED_READY ->
              com.example.model.VoiceModelStatus.VERIFIED_READY
            valid -> com.example.model.VoiceModelStatus.ENROLLED_UNVERIFIED
            profile.hasStoredSample -> com.example.model.VoiceModelStatus.SAMPLE_ONLY_NO_MODEL
            else -> com.example.model.VoiceModelStatus.NOT_CONFIGURED
          },
        enrollmentStatus =
          when {
            valid -> VoiceEnrollmentStatus.ENROLLED_CONFIGURED
            profile.hasStoredSample -> VoiceEnrollmentStatus.PENDING_CLEAN_AUDIO_AND_CONSENT
            else -> VoiceEnrollmentStatus.NOT_CONFIGURED
          },
        lastTestSummary = rejectionNote ?: profile.lastTestSummary,
      )
    val updated =
      if (sanitized.gender == VoiceGender.MALE) cur.copy(maleProfile = sanitized)
      else cur.copy(femaleProfile = sanitized)
    val status = computeConnectionStatus(updated)
    onVoiceStateChanged(
      updated.copy(
        connectionStatus = status,
        lastProviderError = rejectionNote,
        allowSilentFallback = false,
      )
    )
    if (rejectionNote != null) {
      onStatusNote(rejectionNote)
    }
  }

  override fun updateProvider(kind: VoiceProviderKind, proxyBaseUrl: String, clientToken: String) {
    val cur = stateProvider()
    val cleanUrl = proxyBaseUrl.trim()
    val invalidUrlNote =
      if (kind != VoiceProviderKind.GEMINI_AI_VOICE &&
        cleanUrl.isNotBlank() &&
        !ElevenLabsProxyVoiceProvider.isValidHttpsProxyUrl(cleanUrl)
      ) {
        "Proxy URL অবশ্যই বৈধ https:// ঠিকানা হতে হবে (userInfo/স্পেস ছাড়া)।"
      } else null
    val updated =
      cur.copy(
        providerKind = kind,
        proxyBaseUrl = cleanUrl,
        proxyClientToken = clientToken.trim(),
        connectionStatus = VoiceConnectionStatus.UNCONFIGURED,
        allowSilentFallback = false,
        lastProviderError = invalidUrlNote,
        maleProfile = cur.maleProfile.copy(providerId = kind.providerId),
        femaleProfile = cur.femaleProfile.copy(providerId = kind.providerId),
      )
    onVoiceStateChanged(updated.copy(connectionStatus = computeConnectionStatus(updated)))
    if (invalidUrlNote != null) {
      onStatusNote(invalidUrlNote)
    }
  }

  fun updateGeminiVoiceName(gender: VoiceGender, voiceName: String) {
    val clean = voiceName.trim()
    if (clean.isBlank()) return
    val cur = stateProvider()
    val updated =
      if (gender == VoiceGender.FEMALE) cur.copy(geminiVoiceName = clean)
      else cur.copy(geminiMaleVoiceName = clean)
    onVoiceStateChanged(updated.copy(connectionStatus = computeConnectionStatus(updated), allowSilentFallback = false))
    onStatusNote("Gemini AI ${if (gender == VoiceGender.FEMALE) "নারী" else "পুরুষ"} ভয়েস নির্ধারিত হয়েছে: $clean")
  }

  private fun computeConnectionStatus(s: VoiceSystemState): VoiceConnectionStatus {
    if (s.providerKind == VoiceProviderKind.GEMINI_AI_VOICE) {
      return when {
        s.lastProviderError != null -> VoiceConnectionStatus.DEGRADED
        s.connectionStatus == VoiceConnectionStatus.CONNECTED -> VoiceConnectionStatus.CONNECTED
        else -> VoiceConnectionStatus.UNCONFIGURED
      }
    }
    if (s.providerKind == VoiceProviderKind.GEMINI_LIVE_AUDIO_RESERVED) {
      return VoiceConnectionStatus.UNCONFIGURED
    }
    val hasAnyRealId = s.maleProfile.hasRealVoiceId || s.femaleProfile.hasRealVoiceId
    return when {
      !ElevenLabsProxyVoiceProvider.isValidHttpsProxyUrl(s.proxyBaseUrl) ->
        VoiceConnectionStatus.UNCONFIGURED
      !hasAnyRealId ->
        VoiceConnectionStatus.ENROLLMENT_REQUIRED
      else ->
        VoiceConnectionStatus.CONNECTED
    }
  }

  fun setUserSpeakingState(speaking: Boolean) {
    _userSpeaking.value = speaking
  }

  override fun interruptAssistant() {
    val wasSpeaking = _assistantSpeaking.value
    geminiVoiceProvider.speechSynthesis.stop()
    proxyProvider.speechSynthesis.stop()
    _assistantAmplitude.value = 0f
    _assistantSpeaking.value = false
    if (wasSpeaking) {
      onSpeakingChanged(false)
    }
  }

  override fun startTurn(languageMode: SpeechLanguageMode) {
    _sessionActive.value = true
  }

  override fun stopTurn() {
    _sessionActive.value = false
    _userSpeaking.value = false
  }

  private fun hasActiveInternet(): Boolean {
    hasInternetOverride?.let { return it() }
    return try {
      val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
      val net = cm?.activeNetwork
      val caps = if (net != null) cm.getNetworkCapabilities(net) else null
      caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: Throwable) {
      false
    }
  }

  suspend fun enrollSampleViaProxy(
    gender: VoiceGender,
    sampleFile: java.io.File,
    consentConfirmed: Boolean,
    authorizationNote: String,
  ): VoiceEnrollmentOutcome {
    val cur = stateProvider()
    val profile = cur.profileFor(gender)
    if (cur.providerKind == VoiceProviderKind.GEMINI_AI_VOICE) {
      return VoiceEnrollmentOutcome.Failed(
        reasonCode = "GEMINI_PREBUILT_MODE",
        errorMessage =
          "Gemini 3.1 Flash TTS-এ কোনো ভয়েস স্যাম্পল আপলোড বা এনরোলমেন্টের প্রয়োজন নেই—স্বয়ংক্রিয় নারী AI ভয়েস ইতিমধ্যে প্রস্তুত। কাস্টম ক্লোনের জন্য Local Proxy বা ElevenLabs Proxy নির্বাচন করুন।",
      )
    }
    if (cur.providerKind == VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY) {
      return VoiceEnrollmentOutcome.Failed(
        reasonCode = "LOCAL_MODE_MANUAL_MOUNT",
        errorMessage =
          "লোকাল ওপেন-সোর্স মোডে (F5-TTS/XTTS-v2/Chatterbox) প্রস্তুতকৃত 24 kHz WAV ফাইলটি আপনার লোকাল TTS সার্ভারে রাখুন এবং প্রাপ্ত Voice ID এখানে লক করুন।",
      )
    }
    return proxyProvider.enrollVoiceSample(
      gender = gender,
      profileName = profile.displayName,
      sampleFile = sampleFile,
      consentConfirmed = consentConfirmed,
      authorizationNote = authorizationNote,
    )
  }

  suspend fun speakWithLockedIdentity(
    rawReply: String,
    userText: String,
    gender: VoiceGender,
    speedMultiplier: Float,
    volume: Float,
    queueAdd: Boolean = false,
  ): Pair<ExpressiveSpeechPlan, SynthesisOutcome> {
    lastGenderUsed = gender
    val cur = stateProvider()
    val profile = cur.profileFor(gender)
    val genderBn = if (gender == VoiceGender.MALE) "পুরুষ" else "নারী"

    // Automatic Bangla / English language tag selection WITHOUT changing the locked voice identity!
    val resolvedLangTag = VoiceLanguageDetector.resolveLanguageTag(rawReply, profile.languagePreference)

    val emotion =
      EmotionalSpeechEngine.detectEmotion(
        userText = userText,
        replyText = rawReply,
        romanticModeActive = cur.romanticModeActive,
      )
    val plan =
      EmotionalSpeechEngine.buildPlan(
        rawReply = rawReply,
        style = emotion,
        profile = profile,
        userSpeedMultiplier = speedMultiplier,
        providerKind = cur.providerKind,
      )

    // Reserved/unimplemented provider guard (never silently falls back)
    if (cur.providerKind == VoiceProviderKind.GEMINI_LIVE_AUDIO_RESERVED) {
      val failed =
        SynthesisOutcome.Failed(
          providerId = cur.providerKind.providerId,
          reasonCode = "PROVIDER_NOT_ACTIVE",
          preservedVoiceId = profile.voiceId,
          errorMessage =
            "স্যার, আমার অনুমোদিত ভয়েসটি বর্তমানে পাওয়া যাচ্ছে না। (নির্বাচিত রিয়েল-টাইম অডিও প্রক্সি এখনো সক্রিয় করা হয়নি।)",
          isTransient = false,
        )
      updateProfileModelStatus(cur, gender, com.example.model.VoiceModelStatus.PROVIDER_UNAVAILABLE, emotion, VoiceConnectionStatus.UNCONFIGURED, failed.errorMessage)
      return plan to failed
    }

    // Automatic Gemini 3.1 Flash TTS path via Firebase AI Logic (no proxy URL / no upload needed)
    if (cur.providerKind == VoiceProviderKind.GEMINI_AI_VOICE) {
      val lockedGeminiVoice =
        GeminiAiVoiceProvider.resolveVoiceName(gender, cur.geminiVoiceName, cur.geminiMaleVoiceName)
      if (!hasActiveInternet()) {
        val failed =
          SynthesisOutcome.Failed(
            providerId = cur.providerKind.providerId,
            reasonCode = "OFFLINE",
            preservedVoiceId = lockedGeminiVoice,
            errorMessage =
              "ইন্টারনেট সংযোগ নেই — Gemini AI ভয়েস এখন তৈরি করা যাচ্ছে না। কোনো Android Default ভয়েস ব্যবহার করা হয়নি।",
            isTransient = true,
          )
        onVoiceStateChanged(
          cur.copy(
            activeEmotion = emotion,
            connectionStatus = VoiceConnectionStatus.DEGRADED,
            lastProviderError = failed.errorMessage,
            allowSilentFallback = false,
          )
        )
        onStatusNote(failed.errorMessage)
        return plan to failed
      }

      val geminiReq =
        SynthesisRequest(
          text = plan.effectiveText,
          ssml = plan.ssmlText,
          profile = profile.copy(voiceId = lockedGeminiVoice, modelId = GEMINI_TTS_MODEL_ID),
          emotion = emotion,
          speedMultiplier = plan.effectiveRate,
          volume = volume,
          languageTag = resolvedLangTag,
          queueAdd = queueAdd,
        )

      val outcome = geminiVoiceProvider.speechSynthesis.synthesizeAndPlay(geminiReq)
      when (outcome) {
        is SynthesisOutcome.Started -> {
          onVoiceStateChanged(
            cur.copy(
              activeEmotion = emotion,
              connectionStatus = VoiceConnectionStatus.CONNECTED,
              providerHealthSummary = outcome.detail,
              lastProviderError = null,
              allowSilentFallback = false,
            )
          )
          onStatusNote(outcome.detail)
        }
        is SynthesisOutcome.Failed -> {
          val nextConn =
            when (outcome.reasonCode) {
              "INTERRUPTED" -> cur.connectionStatus
              else -> VoiceConnectionStatus.DEGRADED
            }
          onVoiceStateChanged(
            cur.copy(
              activeEmotion = emotion,
              connectionStatus = nextConn,
              lastProviderError = if (outcome.reasonCode == "INTERRUPTED") cur.lastProviderError else outcome.errorMessage,
              allowSilentFallback = false,
            )
          )
          onStatusNote(outcome.errorMessage)
        }
      }
      return plan to outcome
    }

    // Strict enrollment check before network for custom cloned proxy providers
    if (!profile.hasRealVoiceId) {
      val modelSt =
        if (profile.hasStoredSample) com.example.model.VoiceModelStatus.SAMPLE_ONLY_NO_MODEL
        else com.example.model.VoiceModelStatus.NOT_CONFIGURED
      val detailBn =
        if (profile.hasStoredSample) "$genderBn ভয়েসের রেফারেন্স স্যাম্পল সংরক্ষিত আছে, তবে এখনো কোনো ভয়েস মডেল তৈরি/লক করা হয়নি।"
        else "$genderBn ভয়েসটি এখনো কনফিগার করা হয়নি।"
      val failed =
        SynthesisOutcome.Failed(
          providerId = cur.providerKind.providerId,
          reasonCode = "VOICE_NOT_ENROLLED",
          preservedVoiceId = profile.voiceId,
          errorMessage =
            "স্যার, আমার অনুমোদিত ভয়েসটি বর্তমানে পাওয়া যাচ্ছে না। ($detailBn)",
          isTransient = false,
        )
      updateProfileModelStatus(cur, gender, modelSt, emotion, VoiceConnectionStatus.ENROLLMENT_REQUIRED, failed.errorMessage)
      return plan to failed
    }

    // Strict proxy URL check
    if (!ElevenLabsProxyVoiceProvider.isValidHttpsProxyUrl(cur.proxyBaseUrl)) {
      val failed =
        SynthesisOutcome.Failed(
          providerId = cur.providerKind.providerId,
          reasonCode = "PROXY_UNCONFIGURED",
          preservedVoiceId = profile.voiceId,
          errorMessage =
            "স্যার, আমার অনুমোদিত ভয়েসটি বর্তমানে পাওয়া যাচ্ছে না। (HTTPS ভয়েস প্রক্সি URL সেট করা নেই।)",
          isTransient = false,
        )
      updateProfileModelStatus(cur, gender, com.example.model.VoiceModelStatus.PROVIDER_UNAVAILABLE, emotion, VoiceConnectionStatus.UNCONFIGURED, failed.errorMessage)
      return plan to failed
    }

    // Strict offline check — NEVER fall back to Android TTS when offline!
    if (!hasActiveInternet()) {
      val failed =
        SynthesisOutcome.Failed(
          providerId = cur.providerKind.providerId,
          reasonCode = "OFFLINE",
          preservedVoiceId = profile.voiceId,
          errorMessage =
            "স্যার, আমার অনুমোদিত ভয়েসটি বর্তমানে পাওয়া যাচ্ছে না। (ইন্টারনেট সংযোগ নেই — অন্য কোনো Default ভয়েস ব্যবহার করা হয়নি।)",
          isTransient = true,
        )
      updateProfileModelStatus(cur, gender, com.example.model.VoiceModelStatus.PROVIDER_UNAVAILABLE, emotion, VoiceConnectionStatus.DEGRADED, failed.errorMessage)
      return plan to failed
    }

    val req =
      SynthesisRequest(
        text = plan.effectiveText,
        ssml = plan.ssmlText,
        profile = profile,
        emotion = emotion,
        speedMultiplier = plan.effectiveRate,
        volume = volume,
        languageTag = resolvedLangTag,
        queueAdd = queueAdd,
      )

    val outcome = proxyProvider.speechSynthesis.synthesizeAndPlay(req)
    val nowLabel = java.text.SimpleDateFormat("hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
    when (outcome) {
      is SynthesisOutcome.Started -> {
        val nextProf =
          profile.copy(
            modelStatus = com.example.model.VoiceModelStatus.VERIFIED_READY,
            languageTag = resolvedLangTag,
            lastTestSummary = "OK • ${cur.providerKind.label} • $resolvedLangTag",
            lastVerifiedAtLabel = nowLabel,
          )
        onVoiceStateChanged(
          cur.copy(
            maleProfile = if (gender == VoiceGender.MALE) nextProf else cur.maleProfile,
            femaleProfile = if (gender == VoiceGender.FEMALE) nextProf else cur.femaleProfile,
            activeEmotion = emotion,
            connectionStatus = VoiceConnectionStatus.CONNECTED,
            lastProviderError = null,
            allowSilentFallback = false,
          )
        )
        onStatusNote(outcome.detail)
      }
      is SynthesisOutcome.Failed -> {
        val nextModelStatus =
          when (outcome.reasonCode) {
            "VOICE_NOT_ENROLLED" ->
              if (profile.hasStoredSample) com.example.model.VoiceModelStatus.SAMPLE_ONLY_NO_MODEL
              else com.example.model.VoiceModelStatus.NOT_CONFIGURED
            "PROXY_UNCONFIGURED", "NETWORK_ERROR", "OFFLINE" ->
              com.example.model.VoiceModelStatus.PROVIDER_UNAVAILABLE
            "INTERRUPTED" -> profile.modelStatus
            else -> com.example.model.VoiceModelStatus.ERROR
          }
        val nextConn =
          when (outcome.reasonCode) {
            "VOICE_NOT_ENROLLED" -> VoiceConnectionStatus.ENROLLMENT_REQUIRED
            "PROXY_UNCONFIGURED" -> VoiceConnectionStatus.UNCONFIGURED
            else -> VoiceConnectionStatus.DEGRADED
          }
        updateProfileModelStatus(cur, gender, nextModelStatus, emotion, nextConn, outcome.errorMessage)
      }
    }
    return plan to outcome
  }

  private fun updateProfileModelStatus(
    cur: VoiceSystemState,
    gender: VoiceGender,
    modelStatus: com.example.model.VoiceModelStatus,
    emotion: com.example.model.EmotionalSpeechStyle,
    connStatus: VoiceConnectionStatus,
    errorMessage: String,
  ) {
    val updatedProf =
      cur.profileFor(gender).copy(
        modelStatus = modelStatus,
        lastTestSummary = errorMessage.take(120),
      )
    onVoiceStateChanged(
      cur.copy(
        maleProfile = if (gender == VoiceGender.MALE) updatedProf else cur.maleProfile,
        femaleProfile = if (gender == VoiceGender.FEMALE) updatedProf else cur.femaleProfile,
        activeEmotion = emotion,
        connectionStatus = connStatus,
        lastProviderError = errorMessage,
        allowSilentFallback = false,
      )
    )
    onStatusNote(errorMessage)
  }

  suspend fun checkProviderHealth(kind: VoiceProviderKind): Pair<Boolean, String> =
    when (kind) {
      VoiceProviderKind.GEMINI_AI_VOICE -> geminiVoiceProvider.healthCheck()
      VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY,
      VoiceProviderKind.ELEVENLABS_PROXY -> proxyProvider.healthCheck()
      VoiceProviderKind.GEMINI_LIVE_AUDIO_RESERVED ->
        false to "রিয়েল-টাইম অডিও প্রক্সি এখনো ব্যাকএন্ডে কনফিগার করা হয়নি"
    }

  suspend fun checkSpeechInputHealth(): Pair<Boolean, String> = sttAdapter.healthCheck()
}
