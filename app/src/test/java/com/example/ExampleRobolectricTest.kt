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

  @Test
  fun `speech intent uses online asr when connected and sets silence endpointing extras`() {
    val onlineBnIntent =
      com.example.audio.JarvisSpeechEngine.buildSpeechIntent(
        languageMode = com.example.model.SpeechLanguageMode.BENGALI,
        preferOffline = false,
      )
    assertEquals("bn-BD", onlineBnIntent.getStringExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE))
    assertFalse(onlineBnIntent.getBooleanExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
    assertEquals(
      2200L,
      onlineBnIntent.getLongExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 0L),
    )
    assertEquals(
      1500L,
      onlineBnIntent.getLongExtra(
        android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
        0L,
      ),
    )
    assertEquals(
      2200L,
      onlineBnIntent.getLongExtra(
        android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
        0L,
      ),
    )

    val offlineEnIntent =
      com.example.audio.JarvisSpeechEngine.buildSpeechIntent(
        languageMode = com.example.model.SpeechLanguageMode.ENGLISH,
        preferOffline = true,
      )
    assertEquals("en-US", offlineEnIntent.getStringExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE))
    assertTrue(offlineEnIntent.getBooleanExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, false))
  }

  @Test
  fun `gemini tts pipeline records exact diagnostic stages on success and failure and echo guard resumes once`() {
    com.example.service.VoicePipelineDiagnostics.resetForTesting()
    val context = ApplicationProvider.getApplicationContext<Context>()
    val engine = com.example.audio.JarvisSpeechEngine(context)
    var vs = com.example.model.VoiceSystemState()
    val speakingEvents = mutableListOf<Boolean>()
    var failPlayback = false
    var failSynthesis = false

    val provider =
      com.example.voice.GeminiAiVoiceProvider(
        context = context,
        femaleVoiceNameProvider = { "Aoede" },
        maleVoiceNameProvider = { "Puck" },
        onSpeakingChanged = { speakingEvents.add(it) },
        synthesizerOverride = { _, _, _ ->
          if (failSynthesis) throw java.io.IOException("Simulated TTS network error")
          com.example.voice.SynthesizedAudioClip(
            audioBytes = ByteArray(128) { 5 },
            mimeType = "audio/L16;rate=24000",
          )
        },
        chunkPlayerOverride = { _, _, _ -> !failPlayback },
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

    // 1. Multi-chunk success -> TTS_SYNTHESIS_STARTED -> AUDIO_PLAYBACK_STARTED -> AUDIO_PLAYBACK_COMPLETED
    val text = List(6) { "বাক্য নম্বর ${it + 1} এখানে যুক্ত করা হলো বাংলা ভাষায়।" }.joinToString(" ")
    val (_, okOutcome) =
      kotlinx.coroutines.runBlocking {
        coordinator.speakWithLockedIdentity(
          rawReply = text,
          userText = "গল্প বলো",
          gender = VoiceGender.FEMALE,
          speedMultiplier = 1.0f,
          volume = 1.0f,
        )
      }
    assertTrue(okOutcome is com.example.voice.SynthesisOutcome.Started)
    val okStages = com.example.service.VoicePipelineDiagnostics.snapshot.value.recentEvents.map { it.stage }
    assertTrue(com.example.service.VoicePipelineState.TTS_SYNTHESIS_STARTED in okStages)
    assertTrue(com.example.service.VoicePipelineState.AUDIO_PLAYBACK_STARTED in okStages)
    assertTrue(com.example.service.VoicePipelineState.AUDIO_PLAYBACK_COMPLETED in okStages)
    assertFalse(com.example.service.VoicePipelineState.VOICE_PIPELINE_ERROR in okStages)
    assertEquals(listOf(true, false), speakingEvents)

    // Echo Guard resumes listening exactly once when speaking changes true -> false while ON
    val onState =
      com.example.service.MicrophoneStateController.MicSnapshot(
        userPreferenceOn = true,
        serviceRunning = true,
        hardwareCapturing = false,
        hasInternet = true,
        hasPermission = true,
        lowBatteryPaused = false,
        isSpeaking = false,
      )
    val (speakingState, speakEffect) =
      com.example.service.MicrophoneStateController.reduce(
        onState,
        com.example.service.MicrophoneStateController.MicControlEvent.AssistantSpeakingChanged(true),
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.PAUSE_FOR_ECHO_GUARD, speakEffect)
    val (afterSpeakState, resumeEffect) =
      com.example.service.MicrophoneStateController.reduce(
        speakingState,
        com.example.service.MicrophoneStateController.MicControlEvent.AssistantSpeakingChanged(false),
      )
    assertEquals(
      com.example.service.MicrophoneStateController.MicSideEffect.SCHEDULE_VAD_RESUME_AFTER_SPEECH,
      resumeEffect,
    )
    assertTrue(afterSpeakState.userVisibleMicOn)

    // 2. Playback failure -> VOICE_PIPELINE_ERROR, NO AUDIO_PLAYBACK_COMPLETED
    com.example.service.VoicePipelineDiagnostics.resetForTesting()
    failPlayback = true
    val (_, playFailOutcome) =
      kotlinx.coroutines.runBlocking {
        coordinator.speakWithLockedIdentity(
          rawReply = "হ্যালো",
          userText = "হ্যালো",
          gender = VoiceGender.FEMALE,
          speedMultiplier = 1.0f,
          volume = 1.0f,
        )
      }
    assertTrue(playFailOutcome is com.example.voice.SynthesisOutcome.Failed)
    val playFailStages = com.example.service.VoicePipelineDiagnostics.snapshot.value.recentEvents.map { it.stage }
    assertTrue(com.example.service.VoicePipelineState.TTS_SYNTHESIS_STARTED in playFailStages)
    assertTrue(com.example.service.VoicePipelineState.AUDIO_PLAYBACK_STARTED in playFailStages)
    assertFalse(com.example.service.VoicePipelineState.AUDIO_PLAYBACK_COMPLETED in playFailStages)
    assertTrue(com.example.service.VoicePipelineState.VOICE_PIPELINE_ERROR in playFailStages)

    // 3. Synthesis failure -> VOICE_PIPELINE_ERROR, NO AUDIO_PLAYBACK_STARTED or COMPLETED
    com.example.service.VoicePipelineDiagnostics.resetForTesting()
    failPlayback = false
    failSynthesis = true
    val (_, synthFailOutcome) =
      kotlinx.coroutines.runBlocking {
        coordinator.speakWithLockedIdentity(
          rawReply = "হ্যালো",
          userText = "হ্যালো",
          gender = VoiceGender.FEMALE,
          speedMultiplier = 1.0f,
          volume = 1.0f,
        )
      }
    assertTrue(synthFailOutcome is com.example.voice.SynthesisOutcome.Failed)
    val synthFailStages = com.example.service.VoicePipelineDiagnostics.snapshot.value.recentEvents.map { it.stage }
    assertTrue(com.example.service.VoicePipelineState.TTS_SYNTHESIS_STARTED in synthFailStages)
    assertFalse(com.example.service.VoicePipelineState.AUDIO_PLAYBACK_STARTED in synthFailStages)
    assertFalse(com.example.service.VoicePipelineState.AUDIO_PLAYBACK_COMPLETED in synthFailStages)
    assertTrue(com.example.service.VoicePipelineState.VOICE_PIPELINE_ERROR in synthFailStages)
    com.example.service.VoicePipelineDiagnostics.resetForTesting()
  }

  @Test
  fun `zero loss pre roll wav flows through gemini transcriber to app launcher and gemini brain`() {
    com.example.service.VoicePipelineDiagnostics.resetForTesting()
    val context = ApplicationProvider.getApplicationContext<Context>()
    val frameSize = 1024
    val assembler =
      com.example.audio.PcmPreRollUtteranceAssembler(
        sampleRateHz = 16_000,
        preRollMs = 256L,
        triggerHoldMs = 128L,
        endSilenceMs = 128L,
        maxUtteranceMs = 2000L,
        minVoicedMs = 128L,
      )

    // Assemble a REAL utterance WAV whose opening pre-roll frame holds marker 777
    assembler.processFrame(ShortArray(frameSize) { 777 }, frameSize, isSpeechLike = false)
    assembler.processFrame(ShortArray(frameSize) { 1500 }, frameSize, isSpeechLike = true)
    assembler.processFrame(ShortArray(frameSize) { 1600 }, frameSize, isSpeechLike = true)
    assembler.processFrame(ShortArray(frameSize) { 5 }, frameSize, isSpeechLike = false)
    val captured = assembler.processFrame(ShortArray(frameSize) { 5 }, frameSize, isSpeechLike = false)
    org.junit.Assert.assertNotNull(captured)
    captured!!

    val receivedWavs = mutableListOf<ByteArray>()
    var nextScriptedResponse: com.example.audio.AudioTranscriptionResult =
      com.example.audio.AudioTranscriptionResult.Success("YouTube খোলো", "test-model", 120L)
    val transcriber =
      com.example.audio.GeminiAudioTranscriber(
        transcriberOverride = { wav, _ ->
          receivedWavs.add(wav)
          nextScriptedResponse
        },
      )

    val telemetry = com.example.telemetry.LiveDeviceTelemetry()
    val commandCases =
      listOf(
        "YouTube খোলো" to "youtube",
        "Open YouTube" to "youtube",
        "Telegram খোলো" to "telegram",
      )
    commandCases.forEach { (spoken, expectedTarget) ->
      nextScriptedResponse = com.example.audio.AudioTranscriptionResult.Success(spoken, "test-model", 90L)
      val tr =
        kotlinx.coroutines.runBlocking {
          transcriber.transcribe(captured.wavBytes, com.example.model.SpeechLanguageMode.BENGALI)
        }
      assertTrue(tr is com.example.audio.AudioTranscriptionResult.Success)
      val emitDecision =
        com.example.service.JarvisForegroundService.evaluateTranscriptForEmit(
          transcript = (tr as com.example.audio.AudioTranscriptionResult.Success).transcript,
          verifyWakeWord = false,
          aliases = emptyList(),
          minConfidence = 0.65f,
        )
      assertTrue(emitDecision is com.example.service.JarvisForegroundService.Companion.TranscriptRouteDecision.EmitCommand)
      val route =
        com.example.ai.OfflineCommandProcessor.tryHandle(
          text = (emitDecision as com.example.service.JarvisForegroundService.Companion.TranscriptRouteDecision.EmitCommand).commandText,
          telemetry = telemetry,
          languageMode = com.example.model.SpeechLanguageMode.BENGALI,
        )
      assertTrue("Expected local app launch for '$spoken'", route.handledLocally)
      assertTrue(
        route.actions.any {
          it.type == com.example.ai.PlannedActionType.NATIVE_OPEN_APP &&
            it.target.equals(expectedTarget, ignoreCase = true)
        },
      )
    }

    // Confirm the exact pre-roll marker survived all the way into GeminiAudioTranscriber!
    assertEquals(3, receivedWavs.size)
    receivedWavs.forEach { wav ->
      assertTrue(com.example.voice.GeminiAiVoiceProvider.isRiffWave(wav))
      val decoded = com.example.audio.PcmPreRollUtteranceAssembler.littleEndianWavToSamples(wav)
      assertEquals(777.toShort(), decoded[0])
      assertEquals(1500.toShort(), decoded[frameSize])
    }

    // General Bengali & English questions must pass through to JarvisAiBrain (handledLocally == false)
    listOf("বাংলাদেশের রাজধানী কী?", "Explain gravity in Bengali").forEach { q ->
      nextScriptedResponse = com.example.audio.AudioTranscriptionResult.Success(q, "test-model", 100L)
      val tr =
        kotlinx.coroutines.runBlocking {
          transcriber.transcribe(captured.wavBytes, com.example.model.SpeechLanguageMode.BENGALI)
        }
      assertTrue(tr is com.example.audio.AudioTranscriptionResult.Success)
      val route =
        com.example.ai.OfflineCommandProcessor.tryHandle(
          text = (tr as com.example.audio.AudioTranscriptionResult.Success).transcript,
          telemetry = telemetry,
          languageMode = com.example.model.SpeechLanguageMode.BENGALI,
        )
      assertFalse("Expected Gemini AI routing for '$q'", route.handledLocally)
    }

    // Empty/noise normalization & truthful error classification (no silent faking!)
    assertEquals("", com.example.audio.GeminiAudioTranscriber.normalizeTranscript("[silence]"))
    assertEquals("", com.example.audio.GeminiAudioTranscriber.normalizeTranscript("No speech"))
    val authErr = com.example.audio.GeminiAudioTranscriber.classifyError(IllegalStateException("HTTP 403 App Check failed"))
    assertEquals("APP_CHECK_OR_AUTH", authErr.reasonCode)
    assertFalse(authErr.isTransient)
    val offlineErr = com.example.audio.GeminiAudioTranscriber.classifyError(java.net.UnknownHostException("offline"))
    assertEquals("OFFLINE", offlineErr.reasonCode)
    assertTrue(offlineErr.isNetworkError)

    // InstalledAppRegistry resolves dynamic Bengali & English entries; missing app returns honest failure
    val installed =
      listOf(
        com.example.nativecontrol.InstalledAppEntry("YouTube", "com.google.android.youtube", "HomeActivity"),
        com.example.nativecontrol.InstalledAppEntry("Telegram", "org.telegram.messenger", "LaunchActivity"),
      )
    assertTrue(com.example.nativecontrol.InstalledAppRegistry.matchApp("ইউটিউব", installed) is com.example.nativecontrol.AppMatchResult.ExactMatch)
    assertTrue(com.example.nativecontrol.InstalledAppRegistry.matchApp("Telegram", installed) is com.example.nativecontrol.AppMatchResult.ExactMatch)
    val missingLaunch = com.example.nativecontrol.NativeAndroidController(context).launchApp("NonExistentAppXYZ")
    assertFalse(missingLaunch.succeeded)

    // Diagnostics recorded SPEECH_RECOGNITION_ACTIVE from the real transcriber path
    val stages = com.example.service.VoicePipelineDiagnostics.snapshot.value.recentEvents.map { it.stage }
    assertTrue(com.example.service.VoicePipelineState.SPEECH_RECOGNITION_ACTIVE in stages)
    com.example.service.VoicePipelineDiagnostics.resetForTesting()
  }

  @Test
  fun mockedGeminiAudioTranscriberFailurePathsUpdateDiagnosticsHonestly() =
    kotlinx.coroutines.runBlocking {
      com.example.service.VoicePipelineDiagnostics.resetForTesting()
      val validSamples =
        ShortArray(1024) { i ->
          (kotlin.math.sin(2.0 * kotlin.math.PI * 350.0 * i / 16_000.0) * 650.0).toInt().toShort()
        }
      val validWav =
        com.example.voice.GeminiAiVoiceProvider.wrapPcm16MonoAsWav(
          com.example.audio.PcmPreRollUtteranceAssembler.shortsToLittleEndianBytes(validSamples, validSamples.size),
          sampleRateHz = 16_000,
        )

      val cases =
        listOf(
          RuntimeException("HTTP 403 App Check token rejected") to "APP_CHECK_OR_AUTH",
          RuntimeException("HTTP 429 RESOURCE_EXHAUSTED quota") to "QUOTA_EXCEEDED",
          java.net.SocketTimeoutException("timed out") to "TIMEOUT",
          java.net.UnknownHostException("unable to resolve host") to "OFFLINE",
        )
      for ((err, expectedCode) in cases) {
        val mockedTranscriber =
          com.example.audio.GeminiAudioTranscriber(
            transcriberOverride = { _, _ -> throw err }
          )
        val res = mockedTranscriber.transcribe(validWav, com.example.model.SpeechLanguageMode.BENGALI)
        assertTrue(res is com.example.audio.AudioTranscriptionResult.Failed)
        assertEquals(expectedCode, (res as com.example.audio.AudioTranscriptionResult.Failed).reasonCode)
        assertTrue(
          "Expected $expectedCode in lastModelStatus, got: ${com.example.service.VoicePipelineDiagnostics.snapshot.value.lastModelStatus}",
          expectedCode in com.example.service.VoicePipelineDiagnostics.snapshot.value.lastModelStatus,
        )
      }
      com.example.service.VoicePipelineDiagnostics.resetForTesting()
    }

  @Test
  fun mockedAoedePlaybackFailureAndSuccessTransitionsResetEchoGuard() =
    kotlinx.coroutines.runBlocking {
      val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
      val dummyPcm = ByteArray(1024) { (it % 127).toByte() }
      val request =
        com.example.voice.SynthesisRequest(
          text = "YouTube খোলা হয়েছে।",
          ssml = "YouTube খোলা হয়েছে।",
          profile = com.example.model.VoiceSystemState().femaleProfile.copy(voiceId = "Aoede", languageTag = "bn-BD"),
          emotion = com.example.model.EmotionalSpeechStyle.CALM,
          speedMultiplier = 1f,
          volume = 1f,
          languageTag = "bn-BD",
        )

      // 1. Mocked success -> COMPLETED and Echo Guard resets to false
      com.example.service.VoicePipelineDiagnostics.resetForTesting()
      val speakingEventsOk = mutableListOf<Boolean>()
      val okProvider =
        com.example.voice.GeminiAiVoiceProvider(
          context = context,
          onSpeakingChanged = { speakingEventsOk.add(it) },
          synthesizerOverride = { _, _, _ -> com.example.voice.SynthesizedAudioClip(dummyPcm, "audio/L16;rate=24000") },
          chunkPlayerOverride = { _, _, _ -> true },
        )
      val okOutcome = okProvider.speechSynthesis.synthesizeAndPlay(request)
      assertTrue(okOutcome is com.example.voice.SynthesisOutcome.Started)
      assertEquals(listOf(true, false), speakingEventsOk)
      assertTrue(com.example.service.VoicePipelineDiagnostics.snapshot.value.aoedePlaybackStatus.startsWith("COMPLETED"))

      // 2. Mocked MediaPlayer failure -> PLAYBACK_ERROR and Echo Guard still resets to false
      com.example.service.VoicePipelineDiagnostics.resetForTesting()
      val speakingEventsErr = mutableListOf<Boolean>()
      val errProvider =
        com.example.voice.GeminiAiVoiceProvider(
          context = context,
          onSpeakingChanged = { speakingEventsErr.add(it) },
          synthesizerOverride = { _, _, _ -> com.example.voice.SynthesizedAudioClip(dummyPcm, "audio/L16;rate=24000") },
          chunkPlayerOverride = { _, _, _ -> false },
        )
      val errOutcome = errProvider.speechSynthesis.synthesizeAndPlay(request)
      assertTrue(errOutcome is com.example.voice.SynthesisOutcome.Failed)
      assertEquals("PLAYBACK_ERROR", (errOutcome as com.example.voice.SynthesisOutcome.Failed).reasonCode)
      assertEquals(listOf(true, false), speakingEventsErr)
      assertTrue(com.example.service.VoicePipelineDiagnostics.snapshot.value.aoedePlaybackStatus.startsWith("PLAYBACK_ERROR"))

      // 3. Mocked synthesis failure -> ERROR and mic never locked in speaking state
      com.example.service.VoicePipelineDiagnostics.resetForTesting()
      val speakingEventsSynthErr = mutableListOf<Boolean>()
      val synthFailProvider =
        com.example.voice.GeminiAiVoiceProvider(
          context = context,
          onSpeakingChanged = { speakingEventsSynthErr.add(it) },
          synthesizerOverride = { _, _, _ -> throw RuntimeException("HTTP 403 App Check") },
          chunkPlayerOverride = { _, _, _ -> true },
        )
      val synthFailOutcome = synthFailProvider.speechSynthesis.synthesizeAndPlay(request)
      assertTrue(synthFailOutcome is com.example.voice.SynthesisOutcome.Failed)
      assertEquals("APP_CHECK_OR_AUTH", (synthFailOutcome as com.example.voice.SynthesisOutcome.Failed).reasonCode)
      assertTrue("Speaking must never remain stuck true", speakingEventsSynthErr.lastOrNull() != true)
      assertTrue(com.example.service.VoicePipelineDiagnostics.snapshot.value.aoedePlaybackStatus.contains("APP_CHECK_OR_AUTH"))
      com.example.service.VoicePipelineDiagnostics.resetForTesting()
    }

  @Test
  fun directCommandModePersistsAcrossRestartAndBootRestoreAndReachesExecutor() {
    val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    com.example.service.VoicePipelineDiagnostics.resetForTesting()

    // 1. Fresh install defaults to CONTINUOUS_COMMAND with Wake Word Required = NO
    context.getSharedPreferences(com.example.service.JarvisBootReceiver.PREFS_NAME, android.content.Context.MODE_PRIVATE)
      .edit()
      .clear()
      .commit()
    assertEquals(
      com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
      com.example.service.JarvisBootReceiver.getPersistedOperatingMode(context),
    )

    // 2. Persisting MANUAL_MIC stores CONTINUOUS_COMMAND (never WAKE_WORD)
    com.example.service.JarvisBootReceiver.setPersistedOperatingMode(
      context,
      com.example.service.ListeningOperatingMode.MANUAL_MIC,
    )
    assertEquals(
      com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
      com.example.service.JarvisBootReceiver.getPersistedOperatingMode(context),
    )

    // 3. Service start with null/empty mode intent preserves CONTINUOUS_COMMAND & updates diagnostics
    val svc =
      org.robolectric.Robolectric.buildService(com.example.service.JarvisForegroundService::class.java)
        .create()
        .get()
    org.robolectric.Shadows.shadowOf(context as android.app.Application)
      .grantPermissions(android.Manifest.permission.RECORD_AUDIO)
    svc.onStartCommand(android.content.Intent(context, com.example.service.JarvisForegroundService::class.java), 0, 1)
    assertEquals(
      com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
      com.example.service.JarvisForegroundService.operatingMode.value,
    )
    assertTrue(com.example.service.JarvisForegroundService.continuousCommandMode.value)
    assertEquals("CONTINUOUS_COMMAND", com.example.service.VoicePipelineDiagnostics.snapshot.value.listeningModeLabel)
    assertFalse(com.example.service.VoicePipelineDiagnostics.snapshot.value.wakeWordRequired)

    // Duplicate/OS null-intent restart must NOT revert CONTINUOUS_COMMAND back to WAKE_WORD
    svc.onStartCommand(null, 0, 2)
    assertEquals(
      com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
      com.example.service.JarvisForegroundService.operatingMode.value,
    )
    assertFalse(com.example.service.VoicePipelineDiagnostics.snapshot.value.wakeWordRequired)

    // 4. Explicit WAKE_WORD preference IS persisted and restored when explicitly chosen
    com.example.service.JarvisBootReceiver.setPersistedOperatingMode(
      context,
      com.example.service.ListeningOperatingMode.WAKE_WORD,
    )
    assertEquals(
      com.example.service.ListeningOperatingMode.WAKE_WORD,
      com.example.service.JarvisBootReceiver.getPersistedOperatingMode(context),
    )
    com.example.service.JarvisForegroundService.setOperatingMode(com.example.service.ListeningOperatingMode.WAKE_WORD)
    assertTrue(com.example.service.VoicePipelineDiagnostics.snapshot.value.wakeWordRequired)

    // Restore clean CONTINUOUS_COMMAND default
    com.example.service.JarvisBootReceiver.setPersistedOperatingMode(
      context,
      com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
    )
    com.example.service.JarvisForegroundService.setOperatingMode(com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND)
    com.example.service.JarvisForegroundService.stop(context)

    // 5. Direct Bengali/English app-launch commands reach the real NativeAndroidController executor
    val controller = com.example.nativecontrol.NativeAndroidController(context)
    val ytDecision =
      com.example.ai.OfflineCommandProcessor.tryHandle(
        text = "YouTube খোলো",
        telemetry = com.example.telemetry.LiveDeviceTelemetry(),
      )
    assertTrue(ytDecision.handledLocally)
    val launchAttempt = controller.launchApp(ytDecision.actions.first().target)
    // In Robolectric no real YouTube APK is installed, so executor must report honest Not Found (never fake success)
    assertFalse(launchAttempt.succeeded)
    assertTrue("Expected honest package/install failure message", launchAttempt.message.contains("not installed", ignoreCase = true))

    com.example.service.VoicePipelineDiagnostics.resetForTesting()
  }
}
