package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.model.AssistantAlias
import com.example.model.AssistantPersonalityMode
import com.example.model.AssistantResponseMode
import com.example.model.ChatMessageRole
import com.example.model.ChatMessageUi
import com.example.model.CoreProfileSettings
import com.example.model.DesignStyleVariant
import com.example.model.DeviceOperatorSection
import com.example.model.EmotionalSpeechStyle
import com.example.model.LabThemePreset
import com.example.model.SearchSourceResult
import com.example.model.ShowroomScreenId
import com.example.model.ShowroomUiState
import com.example.model.SpeechLanguageMode
import com.example.model.TermuxScriptFile
import com.example.model.UserApprovedMemory
import com.example.model.VoiceConnectionStatus
import com.example.model.VoiceEnrollmentStatus
import com.example.model.VoiceGender
import com.example.model.VoiceProfile
import com.example.model.VoiceProviderKind
import com.example.model.VoiceSystemState
import com.example.model.defaultFemaleVoiceProfile
import com.example.model.defaultMaleVoiceProfile
import com.example.model.isValidAuthorizedVoiceId
import com.example.service.JarvisBootReceiver
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class StoreEncryptionStatus(val bnLabel: String) {
  NOT_CREATED("প্রথম সেভের অপেক্ষায় (ডিরেক্টরি প্রস্তুত)"),
  ENCRYPTED_AES_GCM("Android Keystore AES-256-GCM এনক্রিপ্টেড"),
  PLAINTEXT_LEGACY("পুরোনো প্লেইনটেক্সট ফাইল (পরবর্তী সেভে এনক্রিপ্ট হবে)"),
  CORRUPTED_RECOVERED("দুর্নীতিগ্রস্ত ফাইল ব্যাকআপ করে রিকভার করা হয়েছে"),
  KEYSTORE_UNAVAILABLE("Android Keystore পাওয়া যায়নি (নিরাপত্তার কারণে প্লেইনটেক্সটে লেখা হয়নি)"),
}

/**
 * Private device-only persistent store encrypted via Android Keystore AES-256-GCM.
 * Saves personal settings, privacy preferences, conversation history, shortlisted tabs,
 * and Device Operator Termux scripts locally without any external database or user account.
 */
class JarvisStateStore(private val context: Context) {
  private val stateFile: File
    get() = File(context.filesDir, STATE_FILENAME)

  @Volatile
  var lastStoreStatus: StoreEncryptionStatus = StoreEncryptionStatus.NOT_CREATED
    private set

  fun loadInto(defaultState: ShowroomUiState): ShowroomUiState {
    if (!stateFile.exists()) {
      lastStoreStatus = StoreEncryptionStatus.NOT_CREATED
      return defaultState
    }
    return try {
      val rawOnDisk = stateFile.readText()
      if (rawOnDisk.isBlank()) {
        lastStoreStatus = StoreEncryptionStatus.NOT_CREATED
        return defaultState
      }
      val isEncryptedEnvelope = isEncryptedPayload(rawOnDisk)
      val plainJson = unwrapAndDecrypt(rawOnDisk)
      lastStoreStatus =
        if (isEncryptedEnvelope) StoreEncryptionStatus.ENCRYPTED_AES_GCM
        else StoreEncryptionStatus.PLAINTEXT_LEGACY
      deserializeFromJsonString(plainJson, defaultState)
    } catch (_: Throwable) {
      backupCorruptStateFile()
      lastStoreStatus = StoreEncryptionStatus.CORRUPTED_RECOVERED
      defaultState
    }
  }

  fun save(state: ShowroomUiState): Boolean {
    val tempFile = File(context.filesDir, "$STATE_FILENAME.tmp")
    return try {
      val plainJson = serializeToJsonString(state)
      val secretKey = getOrCreateAesKey()
      if (secretKey == null) {
        // Security invariant: never silently downgrade secrets/tokens/chat history to plaintext on disk.
        lastStoreStatus = StoreEncryptionStatus.KEYSTORE_UNAVAILABLE
        return false
      }
      val payloadToWrite =
        encryptWithKey(
          plainJson = plainJson,
          secretKey = secretKey,
          base64Encode = { bytes -> Base64.encodeToString(bytes, Base64.NO_WRAP) },
        )
      tempFile.writeText(payloadToWrite)
      if (!tempFile.renameTo(stateFile)) {
        stateFile.writeText(payloadToWrite)
      }
      lastStoreStatus = StoreEncryptionStatus.ENCRYPTED_AES_GCM

      // Keep lightweight non-sensitive boot preference synced for JarvisBootReceiver
      context
        .getSharedPreferences(JarvisBootReceiver.PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(
          JarvisBootReceiver.KEY_BG_SERVICE_ENABLED,
          state.profileSettings.backgroundServiceEnabled,
        )
        .putBoolean(
          JarvisBootReceiver.KEY_START_ON_BOOT,
          state.profileSettings.startOnBootEnabled,
        )
        .apply()
      true
    } catch (_: Throwable) {
      false
    } finally {
      if (tempFile.exists()) {
        try {
          tempFile.delete()
        } catch (_: Throwable) {
        }
      }
    }
  }

  private fun backupCorruptStateFile() {
    try {
      val backupFile = File(context.filesDir, CORRUPT_BACKUP_FILENAME)
      if (backupFile.exists()) backupFile.delete()
      if (!stateFile.renameTo(backupFile)) {
        stateFile.copyTo(backupFile, overwrite = true)
        stateFile.delete()
      }
    } catch (_: Throwable) {
    }
  }

  private fun unwrapAndDecrypt(rawOnDisk: String): String {
    if (!isEncryptedPayload(rawOnDisk)) {
      // Backwards-compatible migration from earlier plaintext format; next save encrypts via Keystore
      return rawOnDisk
    }
    val secretKey =
      getOrCreateAesKey()
        ?: throw IllegalStateException("Android Keystore AES key unavailable for decryption.")
    return decryptWithKey(
      rawOnDisk = rawOnDisk,
      secretKey = secretKey,
      base64Decode = { b64 -> Base64.decode(b64, Base64.NO_WRAP) },
    )
  }

  private fun getOrCreateAesKey(): SecretKey? {
    return try {
      val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
      val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
      if (existing != null) return existing

      val keyGenerator =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
      val spec =
        KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setKeySize(256)
          .build()
      keyGenerator.init(spec)
      keyGenerator.generateKey()
    } catch (_: Throwable) {
      null
    }
  }

  companion object {
    const val STATE_FILENAME = "jarvis_persisted_state.json"
    const val CORRUPT_BACKUP_FILENAME = "jarvis_persisted_state.corrupt.bak"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "JarvisPrivateLocalKey"
    private const val AES_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val MIN_GCM_IV_BYTES = 12
    private const val MAX_GCM_IV_BYTES = 16
    private const val GCM_TAG_BITS = 128

    /**
     * Checks real on-disk envelope state so diagnostics report honestly instead of assuming encryption.
     */
    fun inspectEncryptionStatus(context: Context): Pair<StoreEncryptionStatus, Long> {
      val file = File(context.filesDir, STATE_FILENAME)
      val backup = File(context.filesDir, CORRUPT_BACKUP_FILENAME)
      if (!file.exists()) {
        return (if (backup.exists()) StoreEncryptionStatus.CORRUPTED_RECOVERED
        else StoreEncryptionStatus.NOT_CREATED) to 0L
      }
      return try {
        val raw = file.readText()
        val status =
          when {
            raw.isBlank() -> StoreEncryptionStatus.NOT_CREATED
            isEncryptedPayload(raw) -> StoreEncryptionStatus.ENCRYPTED_AES_GCM
            else -> StoreEncryptionStatus.PLAINTEXT_LEGACY
          }
        status to file.length()
      } catch (_: Throwable) {
        StoreEncryptionStatus.CORRUPTED_RECOVERED to file.length()
      }
    }

    internal fun isEncryptedPayload(rawOnDisk: String): Boolean =
      try {
        val root = JSONObject(rawOnDisk)
        root.optString("enc", "").isNotBlank()
      } catch (_: Throwable) {
        false
      }

    internal fun encryptWithKey(
      plainJson: String,
      secretKey: SecretKey,
      base64Encode: (ByteArray) -> String,
    ): String {
      val cipher = Cipher.getInstance(AES_TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, secretKey)
      val iv = cipher.iv
      val cipherText = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
      val combined = ByteArray(1 + iv.size + cipherText.size)
      combined[0] = iv.size.toByte()
      System.arraycopy(iv, 0, combined, 1, iv.size)
      System.arraycopy(cipherText, 0, combined, 1 + iv.size, cipherText.size)
      return JSONObject().apply { put("enc", base64Encode(combined)) }.toString()
    }

    internal fun decryptWithKey(
      rawOnDisk: String,
      secretKey: SecretKey,
      base64Decode: (String) -> ByteArray,
    ): String {
      val root = JSONObject(rawOnDisk)
      val encB64 = root.optString("enc", "")
      require(encB64.isNotBlank()) { "Missing encrypted envelope field 'enc'." }
      val combined = base64Decode(encB64)
      require(combined.size >= 1 + MIN_GCM_IV_BYTES + 16) { "Encrypted payload truncated." }
      val ivLen = combined[0].toInt() and 0xFF
      require(ivLen in MIN_GCM_IV_BYTES..MAX_GCM_IV_BYTES && 1 + ivLen < combined.size) {
        "Invalid AES-GCM IV length header: $ivLen"
      }
      val iv = combined.copyOfRange(1, 1 + ivLen)
      val cipherText = combined.copyOfRange(1 + ivLen, combined.size)
      val cipher = Cipher.getInstance(AES_TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
      return String(cipher.doFinal(cipherText), Charsets.UTF_8)
    }

    fun deserializeFromJsonString(
      plainJson: String,
      defaultState: ShowroomUiState = ShowroomUiState(),
    ): ShowroomUiState {
      val json = JSONObject(plainJson)

      val voiceGender =
        VoiceGender.entries.firstOrNull { it.name == json.optString("voiceGender") }
          ?: defaultState.voiceGender
      val langMode =
        SpeechLanguageMode.entries.firstOrNull { it.name == json.optString("speechLanguageMode") }
          ?: defaultState.speechLanguageMode
      val ttsEnabled = json.optBoolean("ttsEnabled", defaultState.ttsEnabled)
      val activeVariant =
        DesignStyleVariant.entries.firstOrNull { it.name == json.optString("activeVariant") }
          ?: defaultState.activeVariant

      val profileObj = json.optJSONObject("profileSettings")
      val defProf = defaultState.profileSettings
      val loadedProfile =
        if (profileObj != null) {
          CoreProfileSettings(
            coreBrightness = profileObj.optDouble("coreBrightness", defProf.coreBrightness.toDouble()).toFloat().coerceIn(0.4f, 1.8f),
            coreGlowIntensity = profileObj.optDouble("coreGlowIntensity", defProf.coreGlowIntensity.toDouble()).toFloat().coerceIn(0.2f, 1.8f),
            coreRotationSpeed = profileObj.optDouble("coreRotationSpeed", defProf.coreRotationSpeed.toDouble()).toFloat().coerceIn(0.2f, 2.5f),
            coreEnergyEffects = profileObj.optDouble("coreEnergyEffects", defProf.coreEnergyEffects.toDouble()).toFloat().coerceIn(0f, 1.6f),
            bgBrightness = profileObj.optDouble("bgBrightness", defProf.bgBrightness.toDouble()).toFloat().coerceIn(0.4f, 1.6f),
            bgIntensity = profileObj.optDouble("bgIntensity", defProf.bgIntensity.toDouble()).toFloat().coerceIn(0.2f, 1.6f),
            bgDarkness = profileObj.optDouble("bgDarkness", defProf.bgDarkness.toDouble()).toFloat().coerceIn(0f, 0.85f),
            labTheme =
              LabThemePreset.entries.firstOrNull { it.name == profileObj.optString("labTheme") }
                ?: defProf.labTheme,
            voiceSpeed = profileObj.optDouble("voiceSpeed", defProf.voiceSpeed.toDouble()).toFloat().coerceIn(0.6f, 1.6f),
            voiceVolume = profileObj.optDouble("voiceVolume", defProf.voiceVolume.toDouble()).toFloat().coerceIn(0.1f, 1.0f),
            personalityMode =
              AssistantPersonalityMode.entries.firstOrNull { it.name == profileObj.optString("personalityMode") }
                ?: defProf.personalityMode,
            confirmBeforeSend = profileObj.optBoolean("confirmBeforeSend", defProf.confirmBeforeSend),
            confirmBeforeDelete = profileObj.optBoolean("confirmBeforeDelete", defProf.confirmBeforeDelete),
            confirmBeforeSecurityOrPay = profileObj.optBoolean("confirmBeforeSecurityOrPay", defProf.confirmBeforeSecurityOrPay),
            saveConversationHistory = profileObj.optBoolean("saveConversationHistory", defProf.saveConversationHistory),
            forceOfflineMode = profileObj.optBoolean("forceOfflineMode", defProf.forceOfflineMode),
            onlineSearchEnabled = profileObj.optBoolean("onlineSearchEnabled", defProf.onlineSearchEnabled),
            highPerformanceAnimations = profileObj.optBoolean("highPerformanceAnimations", defProf.highPerformanceAnimations),
            personalSetupCompleted = profileObj.optBoolean("personalSetupCompleted", defProf.personalSetupCompleted),
            allowExternalGeminiAi = profileObj.optBoolean("allowExternalGeminiAi", defProf.allowExternalGeminiAi),
            shareTelemetryWithAi = profileObj.optBoolean("shareTelemetryWithAi", defProf.shareTelemetryWithAi),
            backgroundServiceEnabled = profileObj.optBoolean("backgroundServiceEnabled", defProf.backgroundServiceEnabled),
            alwaysListeningEnabled = profileObj.optBoolean("alwaysListeningEnabled", defProf.alwaysListeningEnabled),
            continuousCommandMode = profileObj.optBoolean("continuousCommandMode", defProf.continuousCommandMode),
            listeningMode =
              com.example.service.ListeningOperatingMode.entries.firstOrNull {
                it.name == profileObj.optString("listeningMode")
              } ?: defProf.listeningMode,
            wakeWordConfidenceThreshold =
              profileObj.optDouble("wakeWordConfidenceThreshold", defProf.wakeWordConfidenceThreshold.toDouble())
                .toFloat()
                .coerceIn(0.30f, 0.90f),
            startOnBootEnabled = profileObj.optBoolean("startOnBootEnabled", defProf.startOnBootEnabled),
            handsFreeLoopEnabled = profileObj.optBoolean("handsFreeLoopEnabled", defProf.handsFreeLoopEnabled),
          )
        } else defProf

      val shortlistArr = json.optJSONArray("shortlistedScreens")
      val shortlisted =
        if (shortlistArr != null) {
          (0 until shortlistArr.length())
            .mapNotNull { i ->
              ShowroomScreenId.entries.firstOrNull { it.name == shortlistArr.optString(i) }
            }
            .toSet()
        } else defaultState.shortlistedScreens

      val chatArr = json.optJSONArray("chatMessages")
      val chatMessages =
        if (chatArr != null && loadedProfile.saveConversationHistory) {
          (0 until chatArr.length()).mapNotNull { i ->
            val obj = chatArr.optJSONObject(i) ?: return@mapNotNull null
            val role =
              ChatMessageRole.entries.firstOrNull { it.name == obj.optString("role") }
                ?: ChatMessageRole.JARVIS
            val planArr = obj.optJSONArray("planSteps")
            val planSteps =
              if (planArr != null) (0 until planArr.length()).map { idx -> planArr.optString(idx) }
              else emptyList()
            val srcArr = obj.optJSONArray("sources")
            val sources =
              if (srcArr != null) {
                (0 until srcArr.length()).mapNotNull { idx ->
                  val sObj = srcArr.optJSONObject(idx) ?: return@mapNotNull null
                  SearchSourceResult(
                    title = sObj.optString("title", ""),
                    snippet = sObj.optString("snippet", ""),
                    url = sObj.optString("url", ""),
                    domain = sObj.optString("domain", ""),
                  )
                }
              } else emptyList()
            ChatMessageUi(
              id = obj.optString("id", "msg_$i"),
              role = role,
              text = obj.optString("text", ""),
              timestampLabel = obj.optString("timestampLabel", ""),
              planSteps = planSteps,
              sources = sources,
              isStreaming = false,
              isError = obj.optBoolean("isError", false),
            )
          }
        } else emptyList()

      val opObj = json.optJSONObject("deviceOperator") ?: json.optJSONObject("virtualPhone")
      var devOp = defaultState.deviceOperator
      if (opObj != null) {
        val section =
          DeviceOperatorSection.entries.firstOrNull { it.name == opObj.optString("activeSection") }
            ?: devOp.activeSection
        val scriptsArr = opObj.optJSONArray("termuxScripts") ?: opObj.optJSONArray("termuxFiles")
        val scripts =
          if (scriptsArr != null && scriptsArr.length() > 0) {
            (0 until scriptsArr.length()).mapNotNull { i ->
              val fObj = scriptsArr.optJSONObject(i) ?: return@mapNotNull null
              TermuxScriptFile(
                filename = fObj.optString("filename", "jarvis_hello.py"),
                content = fObj.optString("content", ""),
                lastRunOutput = fObj.optString("lastRunOutput", ""),
              )
            }
          } else devOp.termuxScripts

        devOp =
          devOp.copy(
            activeSection = section,
            lastLaunchedApp = opObj.optString("lastLaunchedApp", devOp.lastLaunchedApp),
            lastYouTubeQuery = opObj.optString("lastYouTubeQuery", opObj.optString("youTubeSearchQuery", devOp.lastYouTubeQuery)),
            lastYouTubeStatus = opObj.optString("lastYouTubeStatus", devOp.lastYouTubeStatus),
            lastTelegramRecipient = opObj.optString("lastTelegramRecipient", devOp.lastTelegramRecipient),
            lastTelegramStatus = opObj.optString("lastTelegramStatus", devOp.lastTelegramStatus),
            activeTermuxScript =
              opObj.optString("activeTermuxScript", opObj.optString("activeTermuxFile", devOp.activeTermuxScript)),
            termuxScripts = scripts,
          )
      }

      val responseMode =
        AssistantResponseMode.entries.firstOrNull { it.name == json.optString("responseMode") }
          ?: defaultState.responseMode

      val aliasArr = json.optJSONArray("aliases")
      val loadedAliases =
        if (aliasArr != null) {
          (0 until aliasArr.length()).mapNotNull { i ->
            val aObj = aliasArr.optJSONObject(i) ?: return@mapNotNull null
            val name = aObj.optString("name", "").trim()
            if (name.isBlank()) return@mapNotNull null
            val genderStr = aObj.optString("boundVoiceGender", "")
            val boundGender = VoiceGender.entries.firstOrNull { it.name == genderStr }
            AssistantAlias(
              id = aObj.optString("id", "alias_$i"),
              name = name,
              enabled = aObj.optBoolean("enabled", true),
              boundVoiceGender = boundGender,
              createdAtEpochMs = aObj.optLong("createdAtEpochMs", System.currentTimeMillis()),
            )
          }
        } else defaultState.aliases

      val voiceObj = json.optJSONObject("voiceSystem")
      val loadedVoiceSystem =
        if (voiceObj != null) {
          val kind =
            VoiceProviderKind.entries.firstOrNull { it.providerId == voiceObj.optString("providerId") }
              ?: VoiceProviderKind.GEMINI_AI_VOICE
          val geminiVoiceName =
            voiceObj.optString("geminiVoiceName", com.example.model.DEFAULT_GEMINI_FEMALE_VOICE_NAME)
              .trim()
              .ifBlank { com.example.model.DEFAULT_GEMINI_FEMALE_VOICE_NAME }
          val geminiMaleVoiceName =
            voiceObj.optString("geminiMaleVoiceName", com.example.model.DEFAULT_GEMINI_MALE_VOICE_NAME)
              .trim()
              .ifBlank { com.example.model.DEFAULT_GEMINI_MALE_VOICE_NAME }
          val proxyUrl = voiceObj.optString("proxyBaseUrl", "").trim()
          val proxyClientToken = voiceObj.optString("proxyClientToken", "").trim()
          val maleSeedConsumed = voiceObj.optBoolean("maleInitialSeedConsumed", false)
          val healthSummary = voiceObj.optString("providerHealthSummary", "")
          val maleObj = voiceObj.optJSONObject("maleProfile")
          val femaleObj = voiceObj.optJSONObject("femaleProfile")
          val maleProf = parseVoiceProfile(maleObj, defaultMaleVoiceProfile(), kind.providerId)
          val femaleProf = parseVoiceProfile(femaleObj, defaultFemaleVoiceProfile(), kind.providerId)
          val hasAnyRealId = maleProf.hasRealVoiceId || femaleProf.hasRealVoiceId
          val connStatus =
            when {
              kind == VoiceProviderKind.GEMINI_AI_VOICE ->
                VoiceConnectionStatus.UNCONFIGURED
              kind == VoiceProviderKind.GEMINI_LIVE_AUDIO_RESERVED ->
                VoiceConnectionStatus.UNCONFIGURED
              !com.example.voice.ElevenLabsProxyVoiceProvider.isValidHttpsProxyUrl(proxyUrl) ->
                VoiceConnectionStatus.UNCONFIGURED
              !hasAnyRealId -> VoiceConnectionStatus.ENROLLMENT_REQUIRED
              else -> VoiceConnectionStatus.CONNECTED
            }
          VoiceSystemState(
            maleProfile = maleProf,
            femaleProfile = femaleProf,
            providerKind = kind,
            geminiVoiceName = geminiVoiceName,
            geminiMaleVoiceName = geminiMaleVoiceName,
            proxyBaseUrl = proxyUrl,
            proxyClientToken = proxyClientToken,
            maleInitialSeedConsumed = maleSeedConsumed,
            connectionStatus = connStatus,
            providerHealthSummary = healthSummary,
            allowSilentFallback = false, // Permanently locked false
          )
        } else defaultState.voiceSystem

      val memArr = json.optJSONArray("approvedMemories")
      val loadedMemories =
        if (memArr != null) {
          (0 until memArr.length()).mapNotNull { i ->
            val mObj = memArr.optJSONObject(i) ?: return@mapNotNull null
            val value = mObj.optString("value", "").trim()
            if (value.isBlank()) return@mapNotNull null
            UserApprovedMemory(
              id = mObj.optString("id", "mem_$i"),
              key = mObj.optString("key", value.take(24)),
              value = value,
              savedAtLabel = mObj.optString("savedAtLabel", ""),
            )
          }
        } else defaultState.approvedMemories

      return defaultState.copy(
        voiceGender = voiceGender,
        speechLanguageMode = langMode,
        ttsEnabled = ttsEnabled,
        activeVariant = activeVariant,
        profileSettings = loadedProfile,
        shortlistedScreens = shortlisted,
        chatMessages = chatMessages,
        deviceOperator = devOp,
        responseMode = responseMode,
        aliases = loadedAliases,
        voiceSystem = loadedVoiceSystem,
        approvedMemories = loadedMemories,
      )
    }

    private fun parseVoiceProfile(
      obj: JSONObject?,
      fallback: VoiceProfile,
      providerId: String,
    ): VoiceProfile {
      if (obj == null) return fallback
      val style =
        EmotionalSpeechStyle.entries.firstOrNull { it.name == obj.optString("speakingStyle") }
          ?: fallback.speakingStyle
      val langPref =
        com.example.model.VoiceLanguagePreference.entries.firstOrNull {
          it.name == obj.optString("languagePreference")
        } ?: fallback.languagePreference
      val sampleStatus =
        com.example.model.VoiceSampleStatus.entries.firstOrNull {
          it.name == obj.optString("sampleStatus")
        } ?: fallback.sampleStatus
      val sampleQuality =
        com.example.model.VoiceSampleQuality.entries.firstOrNull {
          it.name == obj.optString("sampleQuality")
        } ?: fallback.sampleQuality
      val rawModelStatus =
        com.example.model.VoiceModelStatus.entries.firstOrNull {
          it.name == obj.optString("modelStatus")
        } ?: fallback.modelStatus
      val rawId = obj.optString("voiceId", "").trim()
      val validId = if (isValidAuthorizedVoiceId(rawId)) rawId else ""
      val origPath = obj.optString("originalSamplePath", fallback.originalSamplePath)
      val prepPath = obj.optString("preparedSamplePath", fallback.preparedSamplePath)
      val hasSample =
        origPath.isNotBlank() &&
          sampleStatus != com.example.model.VoiceSampleStatus.NOT_CONFIGURED &&
          sampleStatus != com.example.model.VoiceSampleStatus.MISSING_FILE &&
          sampleStatus != com.example.model.VoiceSampleStatus.INVALID_SAMPLE
      val safeModelStatus =
        when {
          validId.isNotBlank() && rawModelStatus == com.example.model.VoiceModelStatus.VERIFIED_READY ->
            com.example.model.VoiceModelStatus.VERIFIED_READY
          validId.isNotBlank() -> com.example.model.VoiceModelStatus.ENROLLED_UNVERIFIED
          hasSample -> com.example.model.VoiceModelStatus.SAMPLE_ONLY_NO_MODEL
          else -> com.example.model.VoiceModelStatus.NOT_CONFIGURED
        }
      return fallback.copy(
        profileId = obj.optString("profileId", fallback.profileId).ifBlank { fallback.profileId },
        displayName = obj.optString("displayName", fallback.displayName).ifBlank { fallback.displayName },
        providerId = providerId,
        voiceId = validId,
        modelId = obj.optString("modelId", fallback.modelId).ifBlank { fallback.modelId },
        languageTag = obj.optString("languageTag", fallback.languageTag).ifBlank { fallback.languageTag },
        languagePreference = langPref,
        pitch = obj.optDouble("pitch", fallback.pitch.toDouble()).toFloat().coerceIn(0.65f, 1.45f),
        speed = obj.optDouble("speed", fallback.speed.toDouble()).toFloat().coerceIn(0.6f, 1.6f),
        speakingStyle = style,
        lockedVoiceIdentity = true,
        authorizedSourceClipName = obj.optString("authorizedSourceClipName", fallback.authorizedSourceClipName),
        originalSamplePath = origPath,
        preparedSamplePath = prepPath,
        sampleFormat = obj.optString("sampleFormat", fallback.sampleFormat),
        sampleDurationSec = obj.optDouble("sampleDurationSec", fallback.sampleDurationSec),
        sampleRateHz = obj.optInt("sampleRateHz", fallback.sampleRateHz),
        sampleChannels = obj.optInt("sampleChannels", fallback.sampleChannels),
        sampleSizeBytes = obj.optLong("sampleSizeBytes", fallback.sampleSizeBytes),
        sampleStatus = sampleStatus,
        sampleQuality = sampleQuality,
        modelStatus = safeModelStatus,
        referenceClipAuditNote = obj.optString("referenceClipAuditNote", fallback.referenceClipAuditNote),
        lastTestSummary = obj.optString("lastTestSummary", ""),
        lastVerifiedAtLabel = obj.optString("lastVerifiedAtLabel", ""),
        enrollmentStatus =
          when {
            validId.isNotBlank() -> VoiceEnrollmentStatus.ENROLLED_CONFIGURED
            hasSample -> VoiceEnrollmentStatus.PENDING_CLEAN_AUDIO_AND_CONSENT
            else -> VoiceEnrollmentStatus.NOT_CONFIGURED
          },
      )
    }

    private fun voiceProfileToJson(p: VoiceProfile): JSONObject =
      JSONObject().apply {
        put("profileId", p.profileId)
        put("displayName", p.displayName)
        put("providerId", p.providerId)
        put("voiceId", if (isValidAuthorizedVoiceId(p.voiceId)) p.voiceId.trim() else "")
        put("modelId", p.modelId)
        put("languageTag", p.languageTag)
        put("languagePreference", p.languagePreference.name)
        put("pitch", p.pitch.toDouble())
        put("speed", p.speed.toDouble())
        put("speakingStyle", p.speakingStyle.name)
        put("lockedVoiceIdentity", true)
        put("authorizedSourceClipName", p.authorizedSourceClipName)
        put("originalSamplePath", p.originalSamplePath)
        put("preparedSamplePath", p.preparedSamplePath)
        put("sampleFormat", p.sampleFormat)
        put("sampleDurationSec", p.sampleDurationSec)
        put("sampleRateHz", p.sampleRateHz)
        put("sampleChannels", p.sampleChannels)
        put("sampleSizeBytes", p.sampleSizeBytes)
        put("sampleStatus", p.sampleStatus.name)
        put("sampleQuality", p.sampleQuality.name)
        put("modelStatus", p.modelStatus.name)
        put("referenceClipAuditNote", p.referenceClipAuditNote)
        put("lastTestSummary", p.lastTestSummary)
        put("lastVerifiedAtLabel", p.lastVerifiedAtLabel)
      }

    fun serializeToJsonString(state: ShowroomUiState): String {
      val root = JSONObject()
      root.put("voiceGender", state.voiceGender.name)
      root.put("speechLanguageMode", state.speechLanguageMode.name)
      root.put("ttsEnabled", state.ttsEnabled)
      root.put("activeVariant", state.activeVariant.name)

      val prof = state.profileSettings
      root.put(
        "profileSettings",
        JSONObject().apply {
          put("coreBrightness", prof.coreBrightness.toDouble())
          put("coreGlowIntensity", prof.coreGlowIntensity.toDouble())
          put("coreRotationSpeed", prof.coreRotationSpeed.toDouble())
          put("coreEnergyEffects", prof.coreEnergyEffects.toDouble())
          put("bgBrightness", prof.bgBrightness.toDouble())
          put("bgIntensity", prof.bgIntensity.toDouble())
          put("bgDarkness", prof.bgDarkness.toDouble())
          put("labTheme", prof.labTheme.name)
          put("voiceSpeed", prof.voiceSpeed.toDouble())
          put("voiceVolume", prof.voiceVolume.toDouble())
          put("personalityMode", prof.personalityMode.name)
          put("confirmBeforeSend", prof.confirmBeforeSend)
          put("confirmBeforeDelete", prof.confirmBeforeDelete)
          put("confirmBeforeSecurityOrPay", prof.confirmBeforeSecurityOrPay)
          put("saveConversationHistory", prof.saveConversationHistory)
          put("forceOfflineMode", prof.forceOfflineMode)
          put("onlineSearchEnabled", prof.onlineSearchEnabled)
          put("highPerformanceAnimations", prof.highPerformanceAnimations)
          put("personalSetupCompleted", prof.personalSetupCompleted)
          put("allowExternalGeminiAi", prof.allowExternalGeminiAi)
          put("shareTelemetryWithAi", prof.shareTelemetryWithAi)
          put("backgroundServiceEnabled", prof.backgroundServiceEnabled)
          put("alwaysListeningEnabled", prof.alwaysListeningEnabled)
          put("continuousCommandMode", prof.continuousCommandMode)
          put("listeningMode", prof.listeningMode.name)
          put("wakeWordConfidenceThreshold", prof.wakeWordConfidenceThreshold.toDouble())
          put("startOnBootEnabled", prof.startOnBootEnabled)
          put("handsFreeLoopEnabled", prof.handsFreeLoopEnabled)
        },
      )

      val shortlistArr = JSONArray()
      state.shortlistedScreens.forEach { shortlistArr.put(it.name) }
      root.put("shortlistedScreens", shortlistArr)

      val chatArr = JSONArray()
      if (prof.saveConversationHistory) {
        state.chatMessages.takeLast(40).filter { !it.isStreaming }.forEach { msg ->
          val mObj = JSONObject()
          mObj.put("id", msg.id)
          mObj.put("role", msg.role.name)
          mObj.put("text", msg.text)
          mObj.put("timestampLabel", msg.timestampLabel)
          mObj.put("isError", msg.isError)
          val pArr = JSONArray()
          msg.planSteps.forEach { pArr.put(it) }
          mObj.put("planSteps", pArr)
          val sArr = JSONArray()
          msg.sources.forEach { s ->
            sArr.put(
              JSONObject().apply {
                put("title", s.title)
                put("snippet", s.snippet)
                put("url", s.url)
                put("domain", s.domain)
              }
            )
          }
          mObj.put("sources", sArr)
          chatArr.put(mObj)
        }
      }
      root.put("chatMessages", chatArr)

      val opObj = JSONObject()
      val op = state.deviceOperator
      opObj.put("activeSection", op.activeSection.name)
      opObj.put("lastLaunchedApp", op.lastLaunchedApp)
      opObj.put("lastYouTubeQuery", op.lastYouTubeQuery)
      opObj.put("lastYouTubeStatus", op.lastYouTubeStatus)
      opObj.put("lastTelegramRecipient", op.lastTelegramRecipient)
      opObj.put("lastTelegramStatus", op.lastTelegramStatus)
      opObj.put("activeTermuxScript", op.activeTermuxScript)

      val termuxArr = JSONArray()
      op.termuxScripts.forEach { f ->
        termuxArr.put(
          JSONObject().apply {
            put("filename", f.filename)
            put("content", f.content)
            put("lastRunOutput", f.lastRunOutput)
          }
        )
      }
      opObj.put("termuxScripts", termuxArr)

      root.put("deviceOperator", opObj)
      root.put("responseMode", state.responseMode.name)

      val aliasArr = JSONArray()
      state.aliases.forEach { a ->
        aliasArr.put(
          JSONObject().apply {
            put("id", a.id)
            put("name", a.name)
            put("enabled", a.enabled)
            put("boundVoiceGender", a.boundVoiceGender?.name ?: "")
            put("createdAtEpochMs", a.createdAtEpochMs)
          }
        )
      }
      root.put("aliases", aliasArr)

      val vs = state.voiceSystem
      root.put(
        "voiceSystem",
        JSONObject().apply {
          put("providerId", vs.providerKind.providerId)
          put("geminiVoiceName", vs.geminiVoiceName)
          put("geminiMaleVoiceName", vs.geminiMaleVoiceName)
          put("proxyBaseUrl", vs.proxyBaseUrl)
          put("proxyClientToken", vs.proxyClientToken)
          put("maleInitialSeedConsumed", vs.maleInitialSeedConsumed)
          put("providerHealthSummary", vs.providerHealthSummary)
          put("allowSilentFallback", false)
          put("maleProfile", voiceProfileToJson(vs.maleProfile))
          put("femaleProfile", voiceProfileToJson(vs.femaleProfile))
        },
      )

      val memArr = JSONArray()
      state.approvedMemories.takeLast(50).forEach { m ->
        memArr.put(
          JSONObject().apply {
            put("id", m.id)
            put("key", m.key)
            put("value", m.value)
            put("savedAtLabel", m.savedAtLabel)
          }
        )
      }
      root.put("approvedMemories", memArr)

      return root.toString()
    }
  }
}
