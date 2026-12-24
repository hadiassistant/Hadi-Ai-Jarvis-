package com.example.model

/**
 * Operating modes governing spoken replies vs silent execution:
 * - SMART: Questions receive spoken answers; direct commands execute cleanly with concise feedback.
 * - VOICE: Speak and execute for every interaction.
 * - SILENT: Execute commands without unnecessary speech (text remains visible).
 */
enum class AssistantResponseMode(
  val label: String,
  val bnLabel: String,
  val description: String,
) {
  SMART("Smart Mode", "স্মার্ট মোড", "Questions get spoken answers; commands execute concisely"),
  VOICE("Voice Mode", "ভয়েস মোড", "Speak aloud and execute for every interaction"),
  SILENT("Silent Mode", "সাইলেন্ট মোড", "Execute commands quietly without unnecessary speech"),
}

/**
 * Context-sensitive expressive speech styles.
 * Changing emotion MUST NEVER alter the underlying locked speaker voiceId.
 */
enum class EmotionalSpeechStyle(
  val label: String,
  val bnLabel: String,
  val pitchOffset: Float,
  val rateMultiplier: Float,
  val elevenLabsStability: Float,
  val elevenLabsStyle: Float,
  val ssmlToneHint: String,
) {
  NEUTRAL("Neutral", "স্বাভাবিক", 0.0f, 1.0f, 0.52f, 0.15f, "calm"),
  HAPPY("Happy", "আনন্দিত", 0.05f, 1.05f, 0.42f, 0.45f, "cheerful"),
  GENTLE_LAUGHTER("Gentle Laughter", "মৃদু হাসি", 0.06f, 1.06f, 0.36f, 0.58f, "amused-chuckle"),
  AMUSED("Amused", "রসিক", 0.04f, 1.03f, 0.40f, 0.48f, "amused"),
  PLAYFUL_TEASING("Playful Teasing", "খুনসুটি", 0.04f, 1.04f, 0.38f, 0.52f, "playful"),
  RESPECTFUL_SARCASM("Respectful Sarcasm", "ভদ্র ব্যঙ্গ", -0.02f, 0.96f, 0.50f, 0.38f, "dry-wit"),
  EMPATHY("Empathy", "সহানুভূতি", -0.03f, 0.92f, 0.58f, 0.35f, "empathetic"),
  SADNESS("Sadness", "দুঃখিত", -0.05f, 0.89f, 0.62f, 0.32f, "gentle-sad"),
  COMFORTING("Comforting", "সান্ত্বনা", -0.03f, 0.91f, 0.60f, 0.38f, "soothing"),
  ROMANTIC("Romantic", "রোমান্টিক", -0.02f, 0.90f, 0.56f, 0.50f, "warm-affectionate"),
  SERIOUS("Serious", "গম্ভীর", -0.04f, 0.95f, 0.68f, 0.18f, "serious"),
  CALM("Calm", "শান্ত", -0.01f, 0.94f, 0.64f, 0.20f, "calm"),
  EXCITED("Excited", "উত্তেজিত", 0.07f, 1.09f, 0.35f, 0.62f, "excited"),
  WARM("Warm", "আন্তরিক", 0.01f, 0.98f, 0.50f, 0.35f, "warm"),
}

/**
 * Dynamic user-defined alias.
 * JARVIS itself is permanently active and NEVER stored as a disableable alias.
 */
data class AssistantAlias(
  val id: String,
  val name: String,
  val enabled: Boolean = true,
  val boundVoiceGender: VoiceGender? = null,
  val createdAtEpochMs: Long = System.currentTimeMillis(),
)

/**
 * Authorized voice synthesis providers ONLY.
 * Android Default TTS, Google TTS, System Voices, and generic third-party voices
 * are strictly excluded by the owner's two-voice-only policy.
 */
enum class VoiceProviderKind(
  val providerId: String,
  val label: String,
  val bnLabel: String,
  val supportsStreaming: Boolean,
  val supportsEmotionTags: Boolean,
  val supportsVoiceCloningViaProxy: Boolean,
  val supportsTrueLaughter: Boolean,
  val isFreeFirst: Boolean = false,
) {
  GEMINI_AI_VOICE(
    providerId = "gemini_ai_voice",
    label = "Gemini 3.1 Flash TTS (Firebase AI Logic)",
    bnLabel = "স্বয়ংক্রিয় নারী AI ভয়েস (Firebase AI Logic • Gemini 3.1 Flash TTS)",
    supportsStreaming = false,
    supportsEmotionTags = true,
    supportsVoiceCloningViaProxy = false,
    supportsTrueLaughter = false,
    isFreeFirst = true,
  ),
  LOCAL_OPEN_SOURCE_PROXY(
    providerId = "local_open_source_proxy",
    label = "Local Open-Source Proxy (Free-First)",
    bnLabel = "লোকাল ওপেন-সোর্স প্রক্সি (F5-TTS / XTTS-v2 / Chatterbox)",
    supportsStreaming = true,
    supportsEmotionTags = false,
    supportsVoiceCloningViaProxy = true,
    supportsTrueLaughter = false,
    isFreeFirst = true,
  ),
  ELEVENLABS_PROXY(
    providerId = "elevenlabs_proxy",
    label = "ElevenLabs Cloned Voice Proxy",
    bnLabel = "ElevenLabs (ঐচ্ছিক ক্লোনড ভয়েস প্রক্সি)",
    supportsStreaming = true,
    supportsEmotionTags = true,
    supportsVoiceCloningViaProxy = true,
    supportsTrueLaughter = true,
    isFreeFirst = false,
  ),
  GEMINI_LIVE_AUDIO_RESERVED(
    providerId = "gemini_audio_proxy",
    label = "Real-Time Audio Proxy (Not Active)",
    bnLabel = "রিয়েল-টাইম অডিও প্রক্সি (ভবিষ্যৎ)",
    supportsStreaming = true,
    supportsEmotionTags = true,
    supportsVoiceCloningViaProxy = false,
    supportsTrueLaughter = false,
    isFreeFirst = false,
  ),
}

enum class VoiceSampleStatus(val label: String, val bnLabel: String) {
  NOT_CONFIGURED("Not configured", "কনফিগার করা হয়নি"),
  IMPORTED_VALID("Reference Sample Imported", "রেফারেন্স স্যাম্পল সংরক্ষিত"),
  IMPORTED_NEEDS_MORE_DATA("Sample Imported (More Audio Needed)", "স্যাম্পল আছে (আরও অডিও প্রয়োজন)"),
  INVALID_SAMPLE("Invalid Audio Sample", "অবৈধ অডিও স্যাম্পল"),
  MISSING_FILE("Sample File Missing", "অডিও ফাইল পাওয়া যায়নি"),
}

enum class VoiceSampleQuality(val label: String, val bnLabel: String) {
  NONE("No Sample", "কোনো স্যাম্পল নেই"),
  INVALID("Invalid", "অবৈধ"),
  INSUFFICIENT("Insufficient", "অপর্যাপ্ত"),
  USABLE_ZERO_SHOT("Usable (Zero-Shot)", "ব্যবহারযোগ্য (জিরো-শট)"),
  EXCELLENT("High Quality", "উচ্চমানের"),
}

enum class VoiceModelStatus(val label: String, val bnLabel: String) {
  NOT_CONFIGURED("Not configured", "কনফিগার করা হয়নি"),
  SAMPLE_ONLY_NO_MODEL("Sample Only • Model Pending", "শুধু স্যাম্পল • মডেল তৈরি বাকি"),
  ENROLLED_UNVERIFIED("Model ID Saved (Verify via Proxy)", "মডেল ID সংরক্ষিত (প্রক্সি যাচাই বাকি)"),
  VERIFIED_READY("Model Verified & Ready", "মডেল যাচাইকৃত ও প্রস্তুত"),
  PROVIDER_UNAVAILABLE("Provider Unavailable", "প্রোভাইডার অনুপলব্ধ"),
  ERROR("Model Error", "মডেল ত্রুটি"),
}

enum class VoiceLanguagePreference(val label: String, val bnLabel: String) {
  AUTO_DETECT("Auto Detect", "অটো (বাংলা/EN)"),
  BANGLA_BN_BD("Bangla (bn-BD)", "বাংলা (bn-BD)"),
  ENGLISH_EN_US("English (en-US)", "ইংরেজি (en-US)"),
  BILINGUAL_BN_EN("Bilingual", "দ্বিভাষিক"),
}

enum class VoiceEnrollmentStatus(val label: String, val bnLabel: String) {
  NOT_CONFIGURED(
    "Not configured",
    "কনফিগার করা হয়নি",
  ),
  PENDING_CLEAN_AUDIO_AND_CONSENT(
    "Sample Stored • Voice Model Pending",
    "স্যাম্পল সংরক্ষিত • ভয়েস মডেল বাকি",
  ),
  NOT_ENROLLED(
    "Voice ID Not Enrolled",
    "বাস্তব Voice ID যুক্ত করা হয়নি",
  ),
  ENROLLED_CONFIGURED(
    "Real Voice ID Locked (Verify via Proxy)",
    "বাস্তব Voice ID লকড (প্রক্সিতে যাচাই করুন)",
  ),
}

enum class VoiceConnectionStatus(val label: String, val bnLabel: String) {
  CONNECTED("Proxy Connected", "ভয়েস প্রক্সি সংযুক্ত"),
  ENROLLMENT_REQUIRED("Real Voice Model Not Enrolled", "ভয়েস মডেল এনরোলমেন্ট বাকি"),
  UNCONFIGURED("Backend Proxy URL Missing", "HTTPS ভয়েস প্রক্সি URL সেট করা নেই"),
  DEGRADED("Authorized Voice Unavailable", "অনুমোদিত ভয়েস বর্তমানে কাজ করছে না"),
  CONSENT_REQUIRED("Clean Authorized Sample & Consent Required", "অনুমোদিত পরিষ্কার ভয়েস ও সম্মতি প্রয়োজন"),
}

const val AUTHORIZED_MALE_SOURCE_CLIP = "101.mp3"
const val AUTHORIZED_FEMALE_SOURCE_CLIP = ""
const val DEFAULT_GEMINI_FEMALE_VOICE_NAME = "Aoede"
const val DEFAULT_GEMINI_MALE_VOICE_NAME = "Charon"
val GEMINI_FEMALE_VOICE_OPTIONS = listOf("Aoede", "Kore", "Leda", "Zephyr")
val GEMINI_MALE_VOICE_OPTIONS = listOf("Charon", "Puck")

/**
 * Strictly validates that a voiceId is a real provider-issued ID and NOT a blank
 * string or placeholder value like "pinned-male-bn-bd", "default", or "system".
 */
fun isValidAuthorizedVoiceId(rawId: String): Boolean {
  val id = rawId.trim()
  if (id.length < 8) return false
  val lower = id.lowercase()
  val forbiddenTokens =
    listOf(
      "pinned-",
      "placeholder",
      "todo",
      "default",
      "system",
      "google",
      "android",
      "mock",
      "fake",
      "demo",
      "your_voice",
      "your-voice",
      "replace_me",
      "none",
    )
  if (forbiddenTokens.any { it in lower }) return false
  return id.all { it.isLetterOrDigit() || it == '_' || it == '-' }
}

/**
 * Persistent voice identity profile managed through the in-app Voice Manager.
 * NEVER confuses a stored reference audio sample with a completed neural voice clone,
 * and NEVER falls back to Android/Google/Default voices.
 */
data class VoiceProfile(
  val profileId: String,
  val gender: VoiceGender,
  val displayName: String,
  val providerId: String,
  val voiceId: String,
  val modelId: String,
  val languageTag: String = "bn-BD",
  val languagePreference: VoiceLanguagePreference = VoiceLanguagePreference.AUTO_DETECT,
  val pitch: Float = 1.0f,
  val speed: Float = 1.0f,
  val speakingStyle: EmotionalSpeechStyle = EmotionalSpeechStyle.WARM,
  val lockedVoiceIdentity: Boolean = true,
  val authorizedSourceClipName: String = "",
  val originalSamplePath: String = "",
  val preparedSamplePath: String = "",
  val sampleFormat: String = "",
  val sampleDurationSec: Double = 0.0,
  val sampleRateHz: Int = 0,
  val sampleChannels: Int = 0,
  val sampleSizeBytes: Long = 0L,
  val sampleStatus: VoiceSampleStatus = VoiceSampleStatus.NOT_CONFIGURED,
  val sampleQuality: VoiceSampleQuality = VoiceSampleQuality.NONE,
  val modelStatus: VoiceModelStatus = VoiceModelStatus.NOT_CONFIGURED,
  val enrollmentStatus: VoiceEnrollmentStatus = VoiceEnrollmentStatus.NOT_CONFIGURED,
  val referenceClipAuditNote: String = "",
  val lastTestSummary: String = "",
  val lastVerifiedAtLabel: String = "",
  val requiresExternalConsentVerification: Boolean = true,
) {
  val hasRealVoiceId: Boolean
    get() = isValidAuthorizedVoiceId(voiceId)

  val hasStoredSample: Boolean
    get() = originalSamplePath.isNotBlank() && sampleStatus != VoiceSampleStatus.NOT_CONFIGURED && sampleStatus != VoiceSampleStatus.MISSING_FILE

  /**
   * Honest usability flag: ONLY true when a real Voice ID is locked AND verified/enrolled.
   * Never true when only an uploaded/recorded audio sample exists.
   */
  val isVoiceModelUsable: Boolean
    get() =
      hasRealVoiceId &&
        (modelStatus == VoiceModelStatus.VERIFIED_READY || modelStatus == VoiceModelStatus.ENROLLED_UNVERIFIED)
}

fun defaultMaleVoiceProfile(): VoiceProfile =
  VoiceProfile(
    profileId = "jarvis_male_authorized_v1",
    gender = VoiceGender.MALE,
    displayName = "Owner Male Voice (101.mp3)",
    providerId = VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY.providerId,
    voiceId = "", // Strictly empty until real neural voice model ID is created & locked
    modelId = "eleven_multilingual_v2",
    languageTag = "bn-BD",
    languagePreference = VoiceLanguagePreference.AUTO_DETECT,
    pitch = 1.0f,
    speed = 1.0f,
    speakingStyle = EmotionalSpeechStyle.WARM,
    lockedVoiceIdentity = true,
    authorizedSourceClipName = AUTHORIZED_MALE_SOURCE_CLIP,
    originalSamplePath = "",
    preparedSamplePath = "",
    sampleFormat = "MP3",
    sampleDurationSec = 14.37,
    sampleRateHz = 44100,
    sampleChannels = 2,
    sampleSizeBytes = 574750L,
    sampleStatus = VoiceSampleStatus.IMPORTED_VALID,
    sampleQuality = VoiceSampleQuality.USABLE_ZERO_SHOT,
    modelStatus = VoiceModelStatus.SAMPLE_ONLY_NO_MODEL,
    enrollmentStatus = VoiceEnrollmentStatus.PENDING_CLEAN_AUDIO_AND_CONSENT,
    referenceClipAuditNote =
      "অডিট (101.mp3): ১৪.৩৭ সেকেন্ড, ৪৪.১ kHz, ৩২০ kbps MP3 (ডুয়াল-মনো, গড় -২০.৯ dB, সর্বোচ্চ ০.০ dB ক্লিপিং, নয়েজ ফ্লোর -৩৮.৩ dB)। আপনার নিজের বাংলা কণ্ঠ স্পষ্ট আছে। জিরো-শট রেফারেন্সের জন্য ব্যবহারযোগ্য, তবে উচ্চমানের ক্লোনিংয়ের জন্য ৩০–১৮০ সেকেন্ডের নয়েজ-মুক্ত ও ক্লিপিং-মুক্ত বাংলা ও ইংরেজি রেকর্ডিং যুক্ত করুন। প্রস্তুতকৃত কপি: 24 kHz mono WAV (-1.5 dB পিক)। এখনো কোনো ভয়েস মডেল তৈরি হয়নি।",
    requiresExternalConsentVerification = false,
  )

fun defaultFemaleVoiceProfile(): VoiceProfile =
  VoiceProfile(
    profileId = "jarvis_female_authorized_v1",
    gender = VoiceGender.FEMALE,
    displayName = "Female Voice (Not configured)",
    providerId = VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY.providerId,
    voiceId = "",
    modelId = "eleven_multilingual_v2",
    languageTag = "bn-BD",
    languagePreference = VoiceLanguagePreference.AUTO_DETECT,
    pitch = 1.0f,
    speed = 1.0f,
    speakingStyle = EmotionalSpeechStyle.WARM,
    lockedVoiceIdentity = true,
    authorizedSourceClipName = AUTHORIZED_FEMALE_SOURCE_CLIP,
    originalSamplePath = "",
    preparedSamplePath = "",
    sampleFormat = "",
    sampleDurationSec = 0.0,
    sampleRateHz = 0,
    sampleChannels = 0,
    sampleSizeBytes = 0L,
    sampleStatus = VoiceSampleStatus.NOT_CONFIGURED,
    sampleQuality = VoiceSampleQuality.NONE,
    modelStatus = VoiceModelStatus.NOT_CONFIGURED,
    enrollmentStatus = VoiceEnrollmentStatus.NOT_CONFIGURED,
    referenceClipAuditNote =
      "কনফিগার করা হয়নি। কোনো ডিফল্ট বা র‍্যান্ডম নারী ভয়েস ব্যবহার করা হয় না। ভবিষ্যতে যেকোনো সময় File Manager থেকে WAV/MP3/M4A আপলোড করুন অথবা সরাসরি রেকর্ড করুন।",
    requiresExternalConsentVerification = true,
  )

data class UserApprovedMemory(
  val id: String,
  val key: String,
  val value: String,
  val savedAtLabel: String,
)

enum class DiagnosticHealthStatus(val bnLabel: String) {
  OK("স্বাভাবিক"),
  WARNING("সতর্কতা"),
  ERROR("সমস্যা"),
  UNCONFIGURED("সেটআপ বাকি"),
}

data class DiagnosticCheckResult(
  val id: String,
  val title: String,
  val bnTitle: String,
  val status: DiagnosticHealthStatus,
  val detail: String,
  val recoveryAttempted: Boolean = false,
  val recoveryVerified: Boolean = false,
)

data class DiagnosticReport(
  val checkedAtLabel: String = "",
  val items: List<DiagnosticCheckResult> = emptyList(),
) {
  val okCount: Int get() = items.count { it.status == DiagnosticHealthStatus.OK }
  val issueCount: Int get() = items.count { it.status != DiagnosticHealthStatus.OK }
}

data class VoiceSystemState(
  val maleProfile: VoiceProfile = defaultMaleVoiceProfile(),
  val femaleProfile: VoiceProfile = defaultFemaleVoiceProfile(),
  val providerKind: VoiceProviderKind = VoiceProviderKind.GEMINI_AI_VOICE,
  val geminiVoiceName: String = DEFAULT_GEMINI_FEMALE_VOICE_NAME,
  val geminiMaleVoiceName: String = DEFAULT_GEMINI_MALE_VOICE_NAME,
  val proxyBaseUrl: String = "",
  val proxyClientToken: String = "", // Encrypted at rest via Android Keystore AES-256-GCM
  val maleInitialSeedConsumed: Boolean = false,
  val connectionStatus: VoiceConnectionStatus = VoiceConnectionStatus.UNCONFIGURED,
  val providerHealthSummary: String = "",
  val activeEmotion: EmotionalSpeechStyle = EmotionalSpeechStyle.WARM,
  val lastProviderError: String? = null,
  val romanticModeActive: Boolean = false,
  val allowSilentFallback: Boolean = false, // Permanently false: no silent Android/system TTS fallback
) {
  fun profileFor(gender: VoiceGender): VoiceProfile =
    if (gender == VoiceGender.MALE) maleProfile else femaleProfile

  fun isActiveVoiceUsable(gender: VoiceGender): Boolean {
    if (providerKind == VoiceProviderKind.GEMINI_AI_VOICE) {
      return true
    }
    val p = profileFor(gender)
    val proxyOk = proxyBaseUrl.isNotBlank() && proxyBaseUrl.startsWith("https://")
    return proxyOk && p.isVoiceModelUsable && providerKind != VoiceProviderKind.GEMINI_LIVE_AUDIO_RESERVED
  }
}

/**
 * Default runtime VoiceSystemState for JARVIS: automatically activates the generic,
 * licensed feminine AI voice via Firebase AI Logic (Gemini 3.1 Flash TTS, "Aoede")
 * with no manual upload or proxy required, while preserving the custom Male 101.mp3
 * and Female upload slots intact.
 */
fun defaultAutomaticVoiceSystemState(): VoiceSystemState =
  VoiceSystemState(
    providerKind = VoiceProviderKind.GEMINI_AI_VOICE,
    geminiVoiceName = DEFAULT_GEMINI_FEMALE_VOICE_NAME,
    geminiMaleVoiceName = DEFAULT_GEMINI_MALE_VOICE_NAME,
    connectionStatus = VoiceConnectionStatus.UNCONFIGURED,
    allowSilentFallback = false,
  )
