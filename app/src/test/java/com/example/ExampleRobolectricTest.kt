package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.JarvisStateStore
import com.example.data.StoreEncryptionStatus
import com.example.model.ShowroomUiState
import com.example.model.VoiceConnectionStatus
import com.example.model.VoiceGender
import com.example.model.VoiceLanguagePreference
import com.example.model.VoiceModelStatus
import com.example.model.VoiceProviderKind
import com.example.model.VoiceSampleStatus
import com.example.model.defaultFemaleVoiceProfile
import com.example.model.defaultMaleVoiceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `aes256 gcm envelope encrypts decrypts and rejects tampered payload`() {
    val kg = KeyGenerator.getInstance("AES").apply { init(256) }
    val key = kg.generateKey()
    val wrongKey = kg.generateKey()
    val sampleJson = """{"secret":"token_abc_123","voice":"bn-BD"}"""

    val encrypted =
      JarvisStateStore.encryptWithKey(
        plainJson = sampleJson,
        secretKey = key,
        base64Encode = { bytes -> android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP) },
      )
    assertFalse("Plaintext secret must not appear on disk", sampleJson in encrypted)
    assertFalse("Token must not appear in encrypted envelope", "token_abc_123" in encrypted)
    assertTrue(JarvisStateStore.isEncryptedPayload(encrypted))

    val decrypted =
      JarvisStateStore.decryptWithKey(
        rawOnDisk = encrypted,
        secretKey = key,
        base64Decode = { b64 -> android.util.Base64.decode(b64, android.util.Base64.NO_WRAP) },
      )
    assertEquals(sampleJson, decrypted)

    // Wrong key must fail GCM tag verification
    var wrongKeyFailed = false
    try {
      JarvisStateStore.decryptWithKey(
        rawOnDisk = encrypted,
        secretKey = wrongKey,
        base64Decode = { b64 -> android.util.Base64.decode(b64, android.util.Base64.NO_WRAP) },
      )
    } catch (_: Throwable) {
      wrongKeyFailed = true
    }
    assertTrue("Wrong AES key must fail GCM decryption", wrongKeyFailed)

    // Truncated / invalid IV length header must be rejected safely
    var truncatedFailed = false
    try {
      JarvisStateStore.decryptWithKey(
        rawOnDisk = """{"enc":"AQID"}""",
        secretKey = key,
        base64Decode = { b64 -> android.util.Base64.decode(b64, android.util.Base64.NO_WRAP) },
      )
    } catch (_: Throwable) {
      truncatedFailed = true
    }
    assertTrue("Truncated GCM envelope must be rejected", truncatedFailed)
  }

  @Test
  fun `state store backs up corrupt file and reports encryption status honestly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val stateFile = File(context.filesDir, JarvisStateStore.STATE_FILENAME)
    val backupFile = File(context.filesDir, JarvisStateStore.CORRUPT_BACKUP_FILENAME)
    stateFile.delete()
    backupFile.delete()

    val (initialStatus, _) = JarvisStateStore.inspectEncryptionStatus(context)
    assertEquals(StoreEncryptionStatus.NOT_CREATED, initialStatus)

    stateFile.writeText("{corrupted-json!!!")
    val store = JarvisStateStore(context)
    val loaded = store.loadInto(ShowroomUiState())
    assertEquals(StoreEncryptionStatus.CORRUPTED_RECOVERED, store.lastStoreStatus)
    assertTrue("Corrupt file should be moved to backup", backupFile.exists())
    assertFalse("Corrupt active file should be removed", stateFile.exists())
    assertEquals(VoiceGender.FEMALE, loaded.voiceGender)

    val (afterRecovery, _) = JarvisStateStore.inspectEncryptionStatus(context)
    assertEquals(StoreEncryptionStatus.CORRUPTED_RECOVERED, afterRecovery)

    // Clean up test files
    backupFile.delete()
    stateFile.delete()
  }

  @Test
  fun `state store json round trip preserves voice manager profiles and blocks missing sample status`() {
    val male =
      defaultMaleVoiceProfile().copy(
        voiceId = "owner_male_local_01",
        languagePreference = VoiceLanguagePreference.BILINGUAL_BN_EN,
        modelStatus = VoiceModelStatus.VERIFIED_READY,
        sampleStatus = VoiceSampleStatus.IMPORTED_VALID,
      )
    val femaleMissing =
      defaultFemaleVoiceProfile().copy(
        originalSamplePath = "/nonexistent/female.wav",
        sampleStatus = VoiceSampleStatus.MISSING_FILE,
        voiceId = "pinned-female-bn-bd", // placeholder must be stripped!
      )
    val original =
      ShowroomUiState(
        voiceGender = VoiceGender.FEMALE,
        voiceSystem =
          ShowroomUiState().voiceSystem.copy(
            providerKind = VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY,
            proxyBaseUrl = "http://insecure.example.com", // non-HTTPS must mark UNCONFIGURED!
            maleProfile = male,
            femaleProfile = femaleMissing,
          ),
      )

    val json = JarvisStateStore.serializeToJsonString(original)
    val restored = JarvisStateStore.deserializeFromJsonString(json)

    assertEquals(VoiceGender.FEMALE, restored.voiceGender)
    assertEquals("owner_male_local_01", restored.voiceSystem.maleProfile.voiceId)
    assertEquals(VoiceModelStatus.VERIFIED_READY, restored.voiceSystem.maleProfile.modelStatus)
    assertEquals(VoiceLanguagePreference.BILINGUAL_BN_EN, restored.voiceSystem.maleProfile.languagePreference)
    // Placeholder female ID stripped & MISSING_FILE must NOT promote to SAMPLE_ONLY_NO_MODEL
    assertEquals("", restored.voiceSystem.femaleProfile.voiceId)
    assertEquals(VoiceModelStatus.NOT_CONFIGURED, restored.voiceSystem.femaleProfile.modelStatus)
    // Non-HTTPS URL stays UNCONFIGURED and fallback permanently disabled
    assertEquals(VoiceConnectionStatus.UNCONFIGURED, restored.voiceSystem.connectionStatus)
    assertFalse(restored.voiceSystem.allowSilentFallback)
  }

  @Test
  fun `boot receiver persists and clears permanent microphone state and app registry unregisters cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    com.example.service.JarvisBootReceiver.setBackgroundServicePersisted(context, true)
    val prefs = context.getSharedPreferences(com.example.service.JarvisBootReceiver.PREFS_NAME, Context.MODE_PRIVATE)
    assertTrue(prefs.getBoolean(com.example.service.JarvisBootReceiver.KEY_BG_SERVICE_ENABLED, false))

    com.example.service.JarvisBootReceiver.setBackgroundServicePersisted(context, false)
    assertFalse(prefs.getBoolean(com.example.service.JarvisBootReceiver.KEY_BG_SERVICE_ENABLED, true))

    val registry = com.example.nativecontrol.InstalledAppRegistry(context)
    registry.registerPackageChangeReceiver()
    val apps = registry.refresh()
    assertEquals(apps, registry.apps.value)
    registry.unregister()
  }

  @Test
  fun `foreground service prevents duplicate starts honors echo guard survives task removal and stops cleanly`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val shadowApp = org.robolectric.Shadows.shadowOf(app)
    shadowApp.grantPermissions(android.Manifest.permission.RECORD_AUDIO)

    val controller = org.robolectric.Robolectric.buildService(com.example.service.JarvisForegroundService::class.java)
    val service = controller.create().get()

    try {
      // 1. One ON tap starts one service instance and persists enabled preference
      val startIntent =
        android.content.Intent(app, com.example.service.JarvisForegroundService::class.java).apply {
          putExtra(com.example.service.JarvisForegroundService.EXTRA_LANGUAGE_MODE, com.example.model.SpeechLanguageMode.BENGALI.name)
          putExtra(com.example.service.JarvisForegroundService.EXTRA_OPERATING_MODE, com.example.service.ListeningOperatingMode.WAKE_WORD.name)
        }
      service.onStartCommand(startIntent, 0, 1)
      assertTrue("Service should report running after ON", com.example.service.JarvisForegroundService.isRunning.value)
      val prefs = app.getSharedPreferences(com.example.service.JarvisBootReceiver.PREFS_NAME, Context.MODE_PRIVATE)
      assertTrue(prefs.getBoolean(com.example.service.JarvisBootReceiver.KEY_BG_SERVICE_ENABLED, false))

      // 2. Duplicate start() while already running must NOT emit another startForegroundService intent
      val beforeStartedService = shadowApp.nextStartedService
      val duplicateResult =
        com.example.service.JarvisForegroundService.start(
          context = app,
          languageMode = com.example.model.SpeechLanguageMode.ENGLISH,
          operatingMode = com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
        )
      assertTrue(duplicateResult)
      assertTrue("Service must stay running on duplicate start", com.example.service.JarvisForegroundService.isRunning.value)
      assertEquals(beforeStartedService, shadowApp.nextStartedService)
      assertEquals(
        com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
        com.example.service.JarvisForegroundService.operatingMode.value,
      )

      // 3. Echo Guard pauses recognition into SPEAKING and resumes without stopping service
      service.onStartCommand(
        android.content.Intent(app, com.example.service.JarvisForegroundService::class.java).apply {
          action = com.example.service.JarvisForegroundService.ACTION_PAUSE_FOR_SPEECH
        },
        0,
        2,
      )
      assertTrue(com.example.service.JarvisForegroundService.assistantSpeakingGuard.value)
      assertEquals(
        com.example.service.MicrophoneUiState.SPEAKING,
        com.example.service.JarvisForegroundService.micUiState.value,
      )
      assertTrue(com.example.service.JarvisForegroundService.isRunning.value)

      service.onStartCommand(
        android.content.Intent(app, com.example.service.JarvisForegroundService::class.java).apply {
          action = com.example.service.JarvisForegroundService.ACTION_RESUME_AFTER_SPEECH
        },
        0,
        3,
      )
      assertFalse(com.example.service.JarvisForegroundService.assistantSpeakingGuard.value)
      assertTrue(com.example.service.JarvisForegroundService.isRunning.value)

      // 4. Leaving / swiping app away (onTaskRemoved) must NOT stop the service
      service.onTaskRemoved(android.content.Intent(app, MainActivity::class.java))
      assertTrue("Service must remain alive after task removal", com.example.service.JarvisForegroundService.isRunning.value)
      assertTrue(prefs.getBoolean(com.example.service.JarvisBootReceiver.KEY_BG_SERVICE_ENABLED, false))

      // 5. Stale programmatic ACTION_STOP must NOT kill the newer running session
      service.onStartCommand(
        android.content.Intent(app, com.example.service.JarvisForegroundService::class.java).apply {
          action = com.example.service.JarvisForegroundService.ACTION_STOP
          putExtra(com.example.service.JarvisForegroundService.EXTRA_STOP_SEQ, 0L)
        },
        0,
        4,
      )
      assertTrue("Stale ACTION_STOP must be ignored", com.example.service.JarvisForegroundService.isRunning.value)

      // 6. Explicit notification ACTION_STOP stops cleanly, clears persisted flag, and sets MICROPHONE_OFF
      service.onStartCommand(
        android.content.Intent(app, com.example.service.JarvisForegroundService::class.java).apply {
          action = com.example.service.JarvisForegroundService.ACTION_STOP
        },
        0,
        5,
      )
      assertFalse("Notification STOP must stop service", com.example.service.JarvisForegroundService.isRunning.value)
      assertFalse(com.example.service.JarvisForegroundService.liveMicActive.value)
      assertEquals(
        com.example.service.MicrophoneUiState.MICROPHONE_OFF,
        com.example.service.JarvisForegroundService.micUiState.value,
      )
      assertFalse(prefs.getBoolean(com.example.service.JarvisBootReceiver.KEY_BG_SERVICE_ENABLED, true))
    } finally {
      controller.destroy()
      com.example.service.JarvisForegroundService.stop(app)
    }
  }

  @Test
  fun `foreground service pauses on internet loss resumes on reconnect and respects manual off`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val shadowApp = org.robolectric.Shadows.shadowOf(app)
    shadowApp.grantPermissions(android.Manifest.permission.RECORD_AUDIO)

    val controller = org.robolectric.Robolectric.buildService(com.example.service.JarvisForegroundService::class.java)
    val service = controller.create().get()
    val prefs = app.getSharedPreferences(com.example.service.JarvisBootReceiver.PREFS_NAME, Context.MODE_PRIVATE)

    try {
      val startIntent =
        android.content.Intent(app, com.example.service.JarvisForegroundService::class.java).apply {
          putExtra(com.example.service.JarvisForegroundService.EXTRA_LANGUAGE_MODE, com.example.model.SpeechLanguageMode.BENGALI.name)
          putExtra(com.example.service.JarvisForegroundService.EXTRA_OPERATING_MODE, com.example.service.ListeningOperatingMode.WAKE_WORD.name)
        }
      service.onStartCommand(startIntent, 0, 1)
      assertTrue(com.example.service.JarvisForegroundService.isRunning.value)
      assertTrue(com.example.service.JarvisForegroundService.userMicPreferenceOn.value)

      // Internet disconnect -> stops capture, shows OFF, preserves userMicPreferenceOn and persisted pref
      service.handleNetworkConnectivityChanged(false)
      assertFalse(com.example.service.JarvisForegroundService.hasInternet.value)
      assertFalse(com.example.service.JarvisForegroundService.liveMicActive.value)
      assertEquals(
        com.example.service.BackgroundListeningState.PAUSED_NO_INTERNET,
        com.example.service.JarvisForegroundService.listeningState.value,
      )
      assertEquals(
        com.example.service.MicrophoneUiState.MICROPHONE_OFF,
        com.example.service.JarvisForegroundService.micUiState.value,
      )
      assertTrue(com.example.service.JarvisForegroundService.userMicPreferenceOn.value)
      assertTrue(prefs.getBoolean(com.example.service.JarvisBootReceiver.KEY_BG_SERVICE_ENABLED, false))

      // Internet reconnect -> automatically resumes (exits PAUSED_NO_INTERNET) because user preference is ON
      service.handleNetworkConnectivityChanged(true)
      assertTrue(com.example.service.JarvisForegroundService.hasInternet.value)
      assertTrue(com.example.service.JarvisForegroundService.isRunning.value)
      assertTrue(
        com.example.service.JarvisForegroundService.listeningState.value !=
          com.example.service.BackgroundListeningState.PAUSED_NO_INTERNET
      )

      // Manual OFF -> clears preference, stops service, displays OFF
      service.onStartCommand(
        android.content.Intent(app, com.example.service.JarvisForegroundService::class.java).apply {
          action = com.example.service.JarvisForegroundService.ACTION_STOP
        },
        0,
        2,
      )
      assertFalse(com.example.service.JarvisForegroundService.isRunning.value)
      assertFalse(com.example.service.JarvisForegroundService.userMicPreferenceOn.value)
      assertFalse(prefs.getBoolean(com.example.service.JarvisBootReceiver.KEY_BG_SERVICE_ENABLED, true))

      // Internet loss + return after manual OFF must NEVER auto-resume microphone
      service.handleNetworkConnectivityChanged(false)
      service.handleNetworkConnectivityChanged(true)
      assertFalse(com.example.service.JarvisForegroundService.isRunning.value)
      assertFalse(com.example.service.JarvisForegroundService.userMicPreferenceOn.value)
      assertEquals(
        com.example.service.MicrophoneUiState.MICROPHONE_OFF,
        com.example.service.JarvisForegroundService.micUiState.value,
      )
    } finally {
      controller.destroy()
      com.example.service.JarvisForegroundService.stop(app)
    }
  }

  @Test
  fun `foreground service enforces binary ON OFF battery 5 percent rule screen off and notification stop`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val shadowApp = org.robolectric.Shadows.shadowOf(app)
    shadowApp.grantPermissions(android.Manifest.permission.RECORD_AUDIO)

    val controller = org.robolectric.Robolectric.buildService(com.example.service.JarvisForegroundService::class.java)
    val service = controller.create().get()
    val prefs = app.getSharedPreferences(com.example.service.JarvisBootReceiver.PREFS_NAME, Context.MODE_PRIVATE)
    val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    val activeNet = cm.activeNetwork
    val shadowCaps = org.robolectric.Shadows.shadowOf(cm.getNetworkCapabilities(activeNet))
    shadowCaps.addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    shadowCaps.addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    try {
      // 1. One ON tap with validated internet -> userVisibleMicOn is strictly true
      val startIntent =
        android.content.Intent(app, com.example.service.JarvisForegroundService::class.java).apply {
          putExtra(com.example.service.JarvisForegroundService.EXTRA_LANGUAGE_MODE, com.example.model.SpeechLanguageMode.BENGALI.name)
          putExtra(com.example.service.JarvisForegroundService.EXTRA_OPERATING_MODE, com.example.service.ListeningOperatingMode.WAKE_WORD.name)
        }
      service.onStartCommand(startIntent, 0, 1)
      assertTrue(com.example.service.JarvisForegroundService.isRunning.value)
      assertTrue(com.example.service.JarvisForegroundService.hasInternet.value)
      assertTrue(com.example.service.JarvisForegroundService.userMicPreferenceOn.value)
      assertTrue(com.example.service.JarvisForegroundService.userVisibleMicOn.value)

      // 11. Backgrounding (onTaskRemoved) & simulated screen-off memory trim keep binary ON
      service.onTaskRemoved(android.content.Intent(app, MainActivity::class.java))
      service.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
      assertTrue(com.example.service.JarvisForegroundService.isRunning.value)
      assertTrue(com.example.service.JarvisForegroundService.userVisibleMicOn.value)

      // 9. Battery drops to 5% -> pauses cleanly, displays OFF, preserves user preference
      service.handleBatteryLevelChanged(5)
      assertEquals(5, com.example.service.JarvisForegroundService.batteryPercent.value)
      assertTrue(com.example.service.JarvisForegroundService.isLowBatteryPaused.value)
      assertEquals(
        com.example.service.BackgroundListeningState.PAUSED_LOW_BATTERY,
        com.example.service.JarvisForegroundService.listeningState.value,
      )
      assertFalse(com.example.service.JarvisForegroundService.liveMicActive.value)
      assertFalse(com.example.service.JarvisForegroundService.userVisibleMicOn.value)
      assertTrue(com.example.service.JarvisForegroundService.userMicPreferenceOn.value)
      assertTrue(prefs.getBoolean(com.example.service.JarvisBootReceiver.KEY_BG_SERVICE_ENABLED, false))

      // Duplicate battery update at 4% keeps paused cleanly without toggling ON
      service.handleBatteryLevelChanged(4)
      assertTrue(com.example.service.JarvisForegroundService.isLowBatteryPaused.value)
      assertFalse(com.example.service.JarvisForegroundService.userVisibleMicOn.value)

      // Network reconnect while battery <= 5% must NOT resume microphone
      service.handleNetworkConnectivityChanged(true)
      assertTrue(com.example.service.JarvisForegroundService.isLowBatteryPaused.value)
      assertFalse(com.example.service.JarvisForegroundService.userVisibleMicOn.value)

      // 10. Battery recovers to 6% while internet available & user ON -> resumes cleanly
      service.handleBatteryLevelChanged(6)
      assertFalse(com.example.service.JarvisForegroundService.isLowBatteryPaused.value)
      assertTrue(com.example.service.JarvisForegroundService.userVisibleMicOn.value)
      assertTrue(
        com.example.service.JarvisForegroundService.listeningState.value !=
          com.example.service.BackgroundListeningState.PAUSED_LOW_BATTERY
      )

      // Notification ACTION_STOP shares the exact same manual OFF path
      service.onStartCommand(
        android.content.Intent(app, com.example.service.JarvisForegroundService::class.java).apply {
          action = com.example.service.JarvisForegroundService.ACTION_STOP
        },
        0,
        2,
      )
      assertFalse(com.example.service.JarvisForegroundService.isRunning.value)
      assertFalse(com.example.service.JarvisForegroundService.userMicPreferenceOn.value)
      assertFalse(com.example.service.JarvisForegroundService.userVisibleMicOn.value)
      assertFalse(com.example.service.JarvisForegroundService.isLowBatteryPaused.value)
      assertFalse(prefs.getBoolean(com.example.service.JarvisBootReceiver.KEY_BG_SERVICE_ENABLED, true))

      // Subsequent battery recovery & internet reconnect after manual OFF must stay OFF
      service.handleBatteryLevelChanged(3)
      service.handleBatteryLevelChanged(40)
      service.handleNetworkConnectivityChanged(false)
      service.handleNetworkConnectivityChanged(true)
      assertFalse(com.example.service.JarvisForegroundService.isRunning.value)
      assertFalse(com.example.service.JarvisForegroundService.userVisibleMicOn.value)
      assertFalse(com.example.service.JarvisForegroundService.userMicPreferenceOn.value)
    } finally {
      controller.destroy()
      com.example.service.JarvisForegroundService.stop(app)
    }
  }

  @Test
  fun `speech engine neural handler delegates cleanly and returns false when unconfigured without system tts fallback`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val engine = com.example.audio.JarvisSpeechEngine(context)

    // Unconfigured handler honestly returns false (no Android Default TTS fallback)
    var unconfiguredStatus = ""
    val unconfiguredOk =
      engine.speak(
        text = "পরীক্ষা",
        gender = VoiceGender.FEMALE,
        languageMode = com.example.model.SpeechLanguageMode.BENGALI,
        onStatus = { unconfiguredStatus = it },
      )
    assertFalse(unconfiguredOk)
    assertTrue("System TTS" in unconfiguredStatus)

    // Once wired to neural handler, speak() and speakWithProfile() genuinely dispatch
    var dispatchedText = ""
    var dispatchedGender: VoiceGender? = null
    var stopCount = 0
    engine.setNeuralSpeechHandler(
      isReady = true,
      onStop = { stopCount++ },
    ) { text, gender, _, _, _, _, onStatus ->
      dispatchedText = text
      dispatchedGender = gender
      onStatus("Gemini AI Female Voice (Aoede)")
      true
    }

    val ok1 = engine.speak("বাংলাদেশ একটি সুন্দর দেশ।", VoiceGender.FEMALE, com.example.model.SpeechLanguageMode.BENGALI) {}
    assertTrue(ok1)
    assertEquals("বাংলাদেশ একটি সুন্দর দেশ।", dispatchedText)
    assertEquals(VoiceGender.FEMALE, dispatchedGender)

    val ok2 =
      engine.speakWithProfile(
        text = "Artificial intelligence helps people learn faster.",
        profile = defaultFemaleVoiceProfile(),
        emotion = com.example.model.EmotionalSpeechStyle.WARM,
        languageMode = com.example.model.SpeechLanguageMode.ENGLISH,
        onStatus = {},
      )
    assertTrue(ok2)
    assertEquals("Artificial intelligence helps people learn faster.", dispatchedText)

    engine.stopSpeaking()
    assertEquals(1, stopCount)
  }

  @Test
  fun `voice coordinator routes gemini female voice consistently offline check refuses fallback and interrupt resets speaking state`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val engine = com.example.audio.JarvisSpeechEngine(context)
    var vs = com.example.model.VoiceSystemState(providerKind = VoiceProviderKind.GEMINI_AI_VOICE, geminiVoiceName = "Aoede")
    var isOnline = false
    val speakingEvents = mutableListOf<Boolean>()
    val capturedVoices = mutableListOf<String>()

    val fakeGeminiProvider =
      com.example.voice.GeminiAiVoiceProvider(
        context = context,
        femaleVoiceNameProvider = { vs.geminiVoiceName },
        maleVoiceNameProvider = { vs.geminiMaleVoiceName },
        onSpeakingChanged = { speakingEvents.add(it) },
        synthesizerOverride = { _, voiceName, _ ->
          capturedVoices.add(voiceName)
          com.example.voice.SynthesizedAudioClip(
            audioBytes = ByteArray(100) { 1 },
            mimeType = "audio/L16;rate=24000",
          )
        },
      )

    val coordinator =
      com.example.voice.VoiceSystemCoordinator(
        context = context,
        speechEngine = engine,
        initialStateProvider = { vs },
        onVoiceStateChanged = { vs = it },
        onStatusNote = {},
        onSpeakingChanged = { speakingEvents.add(it) },
        geminiProviderOverride = fakeGeminiProvider,
        hasInternetOverride = { isOnline },
      )

    assertFalse(coordinator.allowSilentFallback)
    assertEquals(VoiceProviderKind.GEMINI_AI_VOICE, coordinator.activeProviderKind)
    assertEquals("Aoede", coordinator.activeVoiceId)

    // Offline must return OFFLINE with NO silent fallback to Android TTS
    val (_, offlineOutcome) =
      kotlinx.coroutines.runBlocking {
        coordinator.speakWithLockedIdentity(
          rawReply = "বাংলাদেশের ইতিহাস অনেক সমৃদ্ধ।",
          userText = "বাংলাদেশের ইতিহাস কী?",
          gender = VoiceGender.FEMALE,
          speedMultiplier = 1.0f,
          volume = 1.0f,
        )
      }
    assertTrue(offlineOutcome is com.example.voice.SynthesisOutcome.Failed)
    val offlineFail = offlineOutcome as com.example.voice.SynthesisOutcome.Failed
    assertEquals("OFFLINE", offlineFail.reasonCode)
    assertEquals("Aoede", offlineFail.preservedVoiceId)
    assertTrue(capturedVoices.isEmpty())

    // Health check reports Gemini AI Voice ready without proxy URL
    val (healthy, healthDetail) = kotlinx.coroutines.runBlocking {
      coordinator.checkProviderHealth(VoiceProviderKind.GEMINI_AI_VOICE)
    }
    assertTrue(healthy)
    assertTrue("Aoede" in healthDetail)

    // Switching to unconfigured custom proxy honestly fails without fallback
    coordinator.updateProvider(VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY, "", "")
    assertEquals(VoiceConnectionStatus.UNCONFIGURED, vs.connectionStatus)
    val (_, proxyFailOutcome) =
      kotlinx.coroutines.runBlocking {
        coordinator.speakWithLockedIdentity(
          rawReply = "Hello",
          userText = "Hello",
          gender = VoiceGender.MALE,
          speedMultiplier = 1.0f,
          volume = 1.0f,
        )
      }
    assertTrue(proxyFailOutcome is com.example.voice.SynthesisOutcome.Failed)
    assertEquals("VOICE_NOT_ENROLLED", (proxyFailOutcome as com.example.voice.SynthesisOutcome.Failed).reasonCode)

    // Interrupt resets assistant speaking state cleanly
    coordinator.interruptAssistant()
    assertFalse(coordinator.isAssistantSpeaking.value)
    assertEquals(0f, coordinator.assistantAmplitude.value, 0.001f)
  }

  @Test
  fun `state store round trip preserves gemini automatic female voice configuration`() {
    val original =
      ShowroomUiState(
        voiceGender = VoiceGender.FEMALE,
        voiceSystem =
          com.example.model.VoiceSystemState(
            providerKind = VoiceProviderKind.GEMINI_AI_VOICE,
            geminiVoiceName = "Kore",
            geminiMaleVoiceName = "Puck",
          ),
      )
    val json = JarvisStateStore.serializeToJsonString(original)
    val restored = JarvisStateStore.deserializeFromJsonString(json)

    assertEquals(VoiceGender.FEMALE, restored.voiceGender)
    assertEquals(VoiceProviderKind.GEMINI_AI_VOICE, restored.voiceSystem.providerKind)
    assertEquals("Kore", restored.voiceSystem.geminiVoiceName)
    assertEquals("Puck", restored.voiceSystem.geminiMaleVoiceName)
    assertEquals(VoiceConnectionStatus.UNCONFIGURED, restored.voiceSystem.connectionStatus)
    assertFalse(restored.voiceSystem.allowSilentFallback)
  }

  @Test
  fun `native controller reports honest accessibility instructions when disabled and never falls back to browser for youtube`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val controller = com.example.nativecontrol.NativeAndroidController(context)

    // Back, Recents, Notifications, Quick Settings must all honestly fail & report ACCESSIBILITY hint when disabled
    val backRes = controller.performGlobalBack()
    assertFalse(backRes.succeeded)
    assertEquals("ACCESSIBILITY", backRes.missingPermissionHint)

    val recentsRes = controller.performRecents()
    assertFalse(recentsRes.succeeded)
    assertEquals("ACCESSIBILITY", recentsRes.missingPermissionHint)

    val notifRes = controller.openNotificationsShade()
    assertFalse(notifRes.succeeded)
    assertEquals("ACCESSIBILITY", notifRes.missingPermissionHint)
    assertTrue("Settings > Accessibility" in notifRes.message)

    val qsRes = controller.openQuickSettings()
    assertFalse(qsRes.succeeded)
    assertEquals("ACCESSIBILITY", qsRes.missingPermissionHint)
    assertTrue("Settings > Accessibility" in qsRes.message)

    // Missing YouTube in test environment must fail honestly without opening a browser URL intent
    val shadowApp = org.robolectric.Shadows.shadowOf(context as android.app.Application)
    val ytRes = controller.searchYouTubeOnDevice("বাংলা নাশিদ")
    assertFalse(ytRes.succeeded)
    assertEquals(null, shadowApp.nextStartedActivity)
    assertTrue("browser" in ytRes.message.lowercase() || "not installed" in ytRes.message.lowercase())
  }

  @Test
  fun `gemini voice pipeline plays all chunks of long answer reports playback errors honestly and resumes listening via echo guard`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val engine = com.example.audio.JarvisSpeechEngine(context)
    var vs = com.example.model.VoiceSystemState()
    assertEquals(VoiceProviderKind.GEMINI_AI_VOICE, vs.providerKind)
    assertEquals("Aoede", vs.geminiVoiceName)
    assertEquals(VoiceConnectionStatus.UNCONFIGURED, vs.connectionStatus)

    val speakingEvents = mutableListOf<Boolean>()
    val playedChunks = mutableListOf<ByteArray>()
    val synthesizedVoices = mutableListOf<String>()
    var shouldFailSynthesis = false
    var shouldFailPlayback = false

    val provider =
      com.example.voice.GeminiAiVoiceProvider(
        context = context,
        femaleVoiceNameProvider = { vs.geminiVoiceName },
        maleVoiceNameProvider = { vs.geminiMaleVoiceName },
        onSpeakingChanged = { speakingEvents.add(it) },
        synthesizerOverride = { _, voiceName, _ ->
          if (shouldFailSynthesis) {
            throw java.io.IOException("Simulated Firebase AI Logic synthesis error")
          }
          synthesizedVoices.add(voiceName)
          com.example.voice.SynthesizedAudioClip(
            audioBytes = ByteArray(128) { 2 },
            mimeType = "audio/L16;rate=24000",
          )
        },
        chunkPlayerOverride = { bytes, _, _ ->
          playedChunks.add(bytes)
          !shouldFailPlayback
        },
      )

    val coordinator =
      com.example.voice.VoiceSystemCoordinator(
        context = context,
        speechEngine = engine,
        initialStateProvider = { vs },
        onVoiceStateChanged = { vs = it },
        onStatusNote = {},
        onSpeakingChanged = { speakingEvents.add(it) },
        geminiProviderOverride = provider,
        hasInternetOverride = { true },
      )

    // 1. Successful multi-chunk long answer playback -> all parts played, CONNECTED verified, Echo Guard true -> false
    val longStory =
      List(8) { idx -> "এটি একটি শিক্ষণীয় বাংলা গল্পের অংশ নম্বর ${idx + 1}, যেখানে সততা ও ধৈর্যের গুরুত্ব বর্ণনা করা হয়েছে।" }
        .joinToString(" ")
    val (_, okOutcome) =
      kotlinx.coroutines.runBlocking {
        coordinator.speakWithLockedIdentity(
          rawReply = longStory,
          userText = "আমাকে একটি বড় গল্প বলো",
          gender = VoiceGender.FEMALE,
          speedMultiplier = 1.0f,
          volume = 1.0f,
        )
      }
    assertTrue(okOutcome is com.example.voice.SynthesisOutcome.Started)
    val started = okOutcome as com.example.voice.SynthesisOutcome.Started
    assertEquals("Aoede", started.usedVoiceId)
    assertTrue(playedChunks.size >= 2)
    assertEquals(playedChunks.size, synthesizedVoices.size)
    assertTrue("${playedChunks.size}/${playedChunks.size} part(s)" in started.detail)
    assertTrue(synthesizedVoices.all { it == "Aoede" })
    assertEquals(VoiceConnectionStatus.CONNECTED, vs.connectionStatus)
    assertEquals(listOf(true, false), speakingEvents)

    // 2. Partial multi-chunk playback failure (chunk 1 plays, chunk 2 fails) -> MUST return PLAYBACK_ERROR, never Started
    speakingEvents.clear()
    playedChunks.clear()
    shouldFailPlayback = false
    var chunkAttempt = 0
    val partialFailProvider =
      com.example.voice.GeminiAiVoiceProvider(
        context = context,
        femaleVoiceNameProvider = { vs.geminiVoiceName },
        maleVoiceNameProvider = { vs.geminiMaleVoiceName },
        onSpeakingChanged = { speakingEvents.add(it) },
        synthesizerOverride = { _, _, _ ->
          com.example.voice.SynthesizedAudioClip(
            audioBytes = ByteArray(128) { 3 },
            mimeType = "audio/L16;rate=24000",
          )
        },
        chunkPlayerOverride = { bytes, _, _ ->
          chunkAttempt++
          playedChunks.add(bytes)
          chunkAttempt == 1 // chunk 1 succeeds, chunk 2 fails!
        },
      )
    val partialFailCoordinator =
      com.example.voice.VoiceSystemCoordinator(
        context = context,
        speechEngine = engine,
        initialStateProvider = { vs },
        onVoiceStateChanged = { vs = it },
        onStatusNote = {},
        onSpeakingChanged = { speakingEvents.add(it) },
        geminiProviderOverride = partialFailProvider,
        hasInternetOverride = { true },
      )
    val (_, playbackFailOutcome) =
      kotlinx.coroutines.runBlocking {
        partialFailCoordinator.speakWithLockedIdentity(
          rawReply = longStory,
          userText = "আরেকটি বড় গল্প",
          gender = VoiceGender.FEMALE,
          speedMultiplier = 1.0f,
          volume = 1.0f,
        )
      }
    assertTrue(playbackFailOutcome is com.example.voice.SynthesisOutcome.Failed)
    val playbackFail = playbackFailOutcome as com.example.voice.SynthesisOutcome.Failed
    assertEquals("PLAYBACK_ERROR", playbackFail.reasonCode)
    assertEquals("Aoede", playbackFail.preservedVoiceId)
    assertTrue("1/" in playbackFail.errorMessage)
    assertEquals(VoiceConnectionStatus.DEGRADED, vs.connectionStatus)
    org.junit.Assert.assertNotNull(vs.lastProviderError)
    assertFalse(vs.allowSilentFallback)
    // Echo Guard still resets cleanly back to false so microphone can resume
    assertEquals(listOf(true, false), speakingEvents)

    // 3. Switching/re-selecting provider without playback confirmation must NOT claim CONNECTED
    coordinator.updateProvider(VoiceProviderKind.GEMINI_AI_VOICE, "", "")
    assertEquals(VoiceConnectionStatus.UNCONFIGURED, vs.connectionStatus)

    // 4. Synthesis failure -> MUST report real error & DEGRADED with zero silent Android TTS fallback
    speakingEvents.clear()
    shouldFailPlayback = false
    shouldFailSynthesis = true
    val (_, synthFailOutcome) =
      kotlinx.coroutines.runBlocking {
        coordinator.speakWithLockedIdentity(
          rawReply = "আরেকটি প্রশ্ন।",
          userText = "প্রশ্ন",
          gender = VoiceGender.FEMALE,
          speedMultiplier = 1.0f,
          volume = 1.0f,
        )
      }
    assertTrue(synthFailOutcome is com.example.voice.SynthesisOutcome.Failed)
    val synthFail = synthFailOutcome as com.example.voice.SynthesisOutcome.Failed
    assertEquals("Aoede", synthFail.preservedVoiceId)
    assertEquals(VoiceConnectionStatus.DEGRADED, vs.connectionStatus)
    org.junit.Assert.assertNotNull(vs.lastProviderError)
    assertFalse(vs.allowSilentFallback)
    assertTrue(speakingEvents.isEmpty())
  }
}
