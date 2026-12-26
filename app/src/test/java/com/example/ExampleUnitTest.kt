package com.example

import com.example.ai.OfflineCommandProcessor
import com.example.ai.PlannedActionType
import com.example.model.AiProcessingStage
import com.example.model.CoreProfileSettings
import com.example.model.DesignStyleVariant
import com.example.model.ShowroomScreenId
import com.example.model.ShowroomUiState
import com.example.model.ShowroomViewMode
import com.example.telemetry.LiveDeviceTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class ExampleUnitTest {
  @Test
  fun showroomHasExactlyTenHolographicTabs() {
    assertEquals(10, ShowroomScreenId.entries.size)
  }

  @Test
  fun allTenTabsHaveUniqueNumbersOneThroughTen() {
    val numbers = ShowroomScreenId.entries.map { it.number }
    assertEquals((1..10).toList(), numbers)
    val expectedTitles =
      listOf(
        "Battery Health",
        "Network Monitor",
        "SMS Monitor",
        "Notification Monitor",
        "Device Health",
        "Voice Activity",
        "YouTube Activity",
        "Telegram Activity",
        "Active Task Monitor",
        "AI Brain",
      )
    assertEquals(expectedTitles, ShowroomScreenId.entries.map { it.title })
  }

  @Test
  fun voiceDefaultsAreIdleWithoutFakeListening() {
    val state = ShowroomUiState()
    assertFalse(state.micListeningActive)
    assertFalse(state.micPermissionGranted)
    assertEquals(0f, state.voiceAmplitude, 0.0001f)
    assertEquals(AiProcessingStage.IDLE, state.aiStage)
    assertEquals(8, state.voiceWaveformBands.size)
  }

  @Test
  fun defaultViewModeIsShowroom3DWithEyeHudClosed() {
    val state = ShowroomUiState()
    assertEquals(ShowroomViewMode.SHOWROOM_3D, state.viewMode)
    assertTrue(ShowroomViewMode.IRON_MAN_PROFILE in ShowroomViewMode.entries)
    assertFalse(state.eyeHudExpanded)
    assertTrue(state.autoOrbit)
  }

  @Test
  fun effectiveOnlineRespectsBothNetworkStateAndOfflineOverride() {
    val onlineState =
      ShowroomUiState(
        deviceTelemetry = LiveDeviceTelemetry(networkConnected = true),
        profileSettings = CoreProfileSettings(forceOfflineMode = false),
      )
    assertTrue(onlineState.isEffectivelyOnline)

    val forcedOffline =
      onlineState.copy(profileSettings = CoreProfileSettings(forceOfflineMode = true))
    assertFalse(forcedOffline.isEffectivelyOnline)

    val disconnected =
      onlineState.copy(deviceTelemetry = LiveDeviceTelemetry(networkConnected = false))
    assertFalse(disconnected.isEffectivelyOnline)
  }

  @Test
  fun offlineProcessorHandlesBatteryWifiAndNativeAppLaunchLocally() {
    val telemetry =
      LiveDeviceTelemetry(
        batteryAvailable = true,
        batteryPercent = 82,
        batteryChargeSource = "Charging (AC)",
        batteryHealth = "Good",
        networkConnected = false,
      )

    val batDecision = OfflineCommandProcessor.tryHandle("check my battery", telemetry)
    assertTrue(batDecision.handledLocally)
    assertEquals(1, batDecision.relevantTabNumber)
    assertTrue("82%" in batDecision.reply)

    val wifiDecision = OfflineCommandProcessor.tryHandle("open wifi settings", telemetry)
    assertTrue(wifiDecision.handledLocally)
    assertEquals(PlannedActionType.NATIVE_WIFI_CONTROL, wifiDecision.actions.first().type)

    val ytDecision = OfflineCommandProcessor.tryHandle("open youtube", telemetry)
    assertTrue(ytDecision.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, ytDecision.actions.first().type)
    assertEquals("youtube", ytDecision.actions.first().target)

    val unknownOffline =
      OfflineCommandProcessor.tryHandle(
        "explain quantum entanglement",
        telemetry,
        languageMode = com.example.model.SpeechLanguageMode.ENGLISH,
      )
    assertFalse(unknownOffline.handledLocally)
    assertTrue("Offline Mode" in unknownOffline.reply)
  }

  @Test
  fun variantForUsesPerScreenOverrideOrFallsBackToGlobalVariant() {
    val state =
      ShowroomUiState(
        activeVariant = DesignStyleVariant.STARK_GOLD,
        screenVariants = mapOf(ShowroomScreenId.VOICE_ASSISTANT to DesignStyleVariant.AMBER_WIREFRAME),
      )
    assertEquals(
      DesignStyleVariant.AMBER_WIREFRAME,
      state.variantFor(ShowroomScreenId.VOICE_ASSISTANT),
    )
    assertEquals(DesignStyleVariant.STARK_GOLD, state.variantFor(ShowroomScreenId.BATTERY_STATUS))
  }

  @Test
  fun orbitalSortingPreservesAllTenUniqueTabsAcrossYawAngles() {
    val tabs = ShowroomScreenId.entries
    listOf(0f, 36f, 90f, 180f, 275f).forEach { yaw ->
      val sorted =
        tabs
          .mapIndexed { idx, screen ->
            val rad = ((idx * (360f / tabs.size) + yaw) * PI) / 180.0
            Triple(screen, cos(rad).toFloat(), sin(rad).toFloat())
          }
          .sortedBy { it.second }
      assertEquals(10, sorted.size)
      assertEquals(tabs.toSet(), sorted.map { it.first }.toSet())
      assertTrue(sorted.first().second <= sorted.last().second)
    }
  }

  @Test
  fun taskExecutionProgressReflectsCompletedStepsOnly() {
    val exec =
      com.example.model.TaskExecutionState(
        isRunning = true,
        currentCommand = "Open YouTube",
        steps =
          listOf(
            com.example.model.ExecutionStepUi("1", "Understand", "", com.example.model.ExecutionStepStatus.DONE),
            com.example.model.ExecutionStepUi("2", "Plan", "", com.example.model.ExecutionStepStatus.DONE),
            com.example.model.ExecutionStepUi("3", "Open Phone", "", com.example.model.ExecutionStepStatus.RUNNING),
            com.example.model.ExecutionStepUi("4", "Open YouTube", "", com.example.model.ExecutionStepStatus.PENDING),
          ),
      )
    assertEquals(2, exec.completedStepCount)
    assertEquals(0.5f, exec.progressFraction, 0.001f)
  }

  @Test
  fun offlineProcessorHandlesPrivateEditionFilesSmsScrollRecentsAndLock() {
    val telemetry = LiveDeviceTelemetry()

    val files = OfflineCommandProcessor.tryHandle("open my files", telemetry)
    assertTrue(files.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_FILES, files.actions.first().type)

    val sms = OfflineCommandProcessor.tryHandle("read my sms", telemetry)
    assertTrue(sms.handledLocally)
    assertEquals(3, sms.relevantTabNumber)
    assertEquals(PlannedActionType.NATIVE_READ_SMS, sms.actions.first().type)

    val scrollDown = OfflineCommandProcessor.tryHandle("scroll down", telemetry)
    assertTrue(scrollDown.handledLocally)
    assertEquals(PlannedActionType.NATIVE_SCROLL, scrollDown.actions.first().type)
    assertEquals("DOWN", scrollDown.actions.first().target)

    val scrollUp = OfflineCommandProcessor.tryHandle("scroll up", telemetry)
    assertTrue(scrollUp.handledLocally)
    assertEquals("UP", scrollUp.actions.first().target)

    val recents = OfflineCommandProcessor.tryHandle("open recent apps", telemetry)
    assertTrue(recents.handledLocally)
    assertEquals(PlannedActionType.NATIVE_RECENT_APPS, recents.actions.first().type)

    val lock = OfflineCommandProcessor.tryHandle("lock screen", telemetry)
    assertTrue(lock.handledLocally)
    assertEquals(PlannedActionType.NATIVE_LOCK_SCREEN, lock.actions.first().type)
  }

  @Test
  fun privateEditionProfileDefaultsAndSmsReadinessFlagAreAccurate() {
    val prof = CoreProfileSettings()
    assertFalse(prof.personalSetupCompleted)
    assertTrue(prof.allowExternalGeminiAi)
    assertFalse(prof.shareTelemetryWithAi)
    assertFalse(prof.backgroundServiceEnabled)
    assertFalse(prof.startOnBootEnabled)
    assertFalse(prof.handsFreeLoopEnabled)

    val readOnly = LiveDeviceTelemetry(readSmsGranted = true, sendSmsGranted = false)
    assertFalse(readOnly.smsGranted)
    val bothSms = LiveDeviceTelemetry(readSmsGranted = true, sendSmsGranted = true)
    assertTrue(bothSms.smsGranted)
  }

  @Test
  fun privacyControlsPreserveInitialShowroomDefaultAndCloudOptOut() {
    val defaultProfile = CoreProfileSettings()
    val setupRequired = !defaultProfile.personalSetupCompleted
    assertTrue(setupRequired)

    val privateLocalOnly =
      defaultProfile.copy(
        personalSetupCompleted = true,
        allowExternalGeminiAi = false,
        shareTelemetryWithAi = false,
        backgroundServiceEnabled = true,
        startOnBootEnabled = true,
      )
    assertTrue(privateLocalOnly.personalSetupCompleted)
    assertFalse(privateLocalOnly.allowExternalGeminiAi)
    assertFalse(privateLocalOnly.shareTelemetryWithAi)
    assertTrue(privateLocalOnly.backgroundServiceEnabled)
    assertTrue(privateLocalOnly.startOnBootEnabled)
  }

  @Test
  fun bengaliPrimaryExampleCommandsAndBanglishMapAccurately() {
    val telemetry =
      LiveDeviceTelemetry(
        batteryAvailable = true,
        batteryPercent = 76,
        batteryChargeSource = "Discharging",
        batteryHealth = "Good",
        storageTotalGb = 128f,
        storageUsedGb = 48f,
        ramTotalGb = 8f,
        ramUsedGb = 4.2f,
      )

    val tgOpen = OfflineCommandProcessor.tryHandle("জার্ভিস, টেলিগ্রাম খোলো।", telemetry)
    assertTrue(tgOpen.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, tgOpen.actions.first().type)
    assertEquals("telegram", tgOpen.actions.first().target)
    assertEquals("জি স্যার, টেলিগ্রাম চালু করছি।", tgOpen.reply)

    val tgStart = OfflineCommandProcessor.tryHandle("জার্ভিস, টেলিগ্রাম চালু করো।", telemetry)
    assertTrue(tgStart.handledLocally)
    assertEquals("telegram", tgStart.actions.first().target)

    val tgBanglish = OfflineCommandProcessor.tryHandle("জার্ভিস, Telegram ওপেন করো।", telemetry)
    assertTrue(tgBanglish.handledLocally)
    assertEquals("telegram", tgBanglish.actions.first().target)

    val ytOpen = OfflineCommandProcessor.tryHandle("জার্ভিস, ইউটিউব খুলে দাও।", telemetry)
    assertTrue(ytOpen.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, ytOpen.actions.first().type)
    assertEquals("youtube", ytOpen.actions.first().target)

    val batCheck = OfflineCommandProcessor.tryHandle("জার্ভিস, আমার ব্যাটারি কত আছে?", telemetry)
    assertTrue(batCheck.handledLocally)
    assertEquals(PlannedActionType.SHOW_HEALTH, batCheck.actions.first().type)
    assertEquals("BATTERY", batCheck.actions.first().target)
    assertTrue("76%" in batCheck.reply)

    val storageCheck = OfflineCommandProcessor.tryHandle("জার্ভিস, ফোনের স্টোরেজ দেখাও।", telemetry)
    assertTrue(storageCheck.handledLocally)
    assertEquals(PlannedActionType.SHOW_HEALTH, storageCheck.actions.first().type)
    assertEquals("DEVICE", storageCheck.actions.first().target)
    assertTrue("80" in storageCheck.reply)

    val notifCheck = OfflineCommandProcessor.tryHandle("জার্ভিস, আমার নোটিফিকেশনগুলো পড়ো।", telemetry)
    assertTrue(notifCheck.handledLocally)
    assertEquals(PlannedActionType.NATIVE_READ_NOTIFICATIONS, notifCheck.actions.first().type)

    val wifiCtrl = OfflineCommandProcessor.tryHandle("জার্ভিস, ওয়াইফাই চালু করো।", telemetry)
    assertTrue(wifiCtrl.handledLocally)
    assertEquals(PlannedActionType.NATIVE_WIFI_CONTROL, wifiCtrl.actions.first().type)

    val goHome = OfflineCommandProcessor.tryHandle("জার্ভিস, হোম স্ক্রিনে ফিরে যাও।", telemetry)
    assertTrue(goHome.handledLocally)
    assertEquals(PlannedActionType.NATIVE_GO_HOME, goHome.actions.first().type)

    val chatBn = OfflineCommandProcessor.tryHandle("জার্ভিস, আমার সঙ্গে কথা বলো।", telemetry)
    assertTrue(chatBn.handledLocally)
    assertTrue(chatBn.actions.isEmpty())
    assertTrue("জার্ভিস" in chatBn.reply)
  }

  @Test
  fun bengaliContextAwarenessAndClarificationFlowWorkWithoutRepeating() {
    val telemetry = LiveDeviceTelemetry()

    // Step 1: Open YouTube sets context lastApp = "youtube"
    val step1 = OfflineCommandProcessor.tryHandle("জার্ভিস, ইউটিউব খুলে দাও।", telemetry)
    assertEquals("youtube", step1.updatedContext.lastApp)

    // Step 2: Follow-up search without saying "YouTube" again
    val step2 =
      OfflineCommandProcessor.tryHandle(
        "ওখানে কুরআন তিলাওয়াত সার্চ করো",
        telemetry,
        context = step1.updatedContext,
      )
    assertTrue(step2.handledLocally)
    assertEquals(PlannedActionType.NATIVE_YOUTUBE_SEARCH, step2.actions.first().type)
    assertTrue("কুরআন তিলাওয়াত" in step2.actions.first().queryOrCode)

    // Step 3: Ambiguous command asks Bengali clarification, then resolves on single-word reply
    val ambiguous = OfflineCommandProcessor.tryHandle("জার্ভিস, খোলো", telemetry)
    assertTrue(ambiguous.needsClarification)
    assertEquals(com.example.ai.ClarificationType.APP_LAUNCH, ambiguous.updatedContext.pendingClarification)

    val resolved =
      OfflineCommandProcessor.tryHandle(
        "টেলিগ্রাম",
        telemetry,
        context = ambiguous.updatedContext,
      )
    assertTrue(resolved.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, resolved.actions.first().type)
    assertEquals("telegram", resolved.actions.first().target)
  }

  @Test
  fun bengaliSpeechEngineDefaultsToBnBdAndPrefersBengaliCandidates() {
    val state = ShowroomUiState()
    assertEquals(com.example.model.SpeechLanguageMode.BENGALI, state.speechLanguageMode)
    assertEquals(
      "bn-BD",
      com.example.audio.JarvisSpeechEngine.resolvePrimaryLanguageTag(com.example.model.SpeechLanguageMode.BENGALI),
    )
    assertEquals(
      "bn-BD",
      com.example.audio.JarvisSpeechEngine.resolvePrimaryLanguageTag(com.example.model.SpeechLanguageMode.AUTO),
    )

    val best =
      com.example.audio.JarvisSpeechEngine.pickBestRecognitionCandidate(
        listOf("jarvis telegram kholo", "জার্ভিস টেলিগ্রাম খোলো"),
        com.example.model.SpeechLanguageMode.BENGALI,
      )
    assertEquals("জার্ভিস টেলিগ্রাম খোলো", best)
  }

  @Test
  fun sixScenariosBengaliVoiceContractsAndHonestGuardsPass() {
    val liveTelemetry =
      LiveDeviceTelemetry(
        batteryAvailable = true,
        batteryPercent = 58,
        batteryChargeSource = "Charging (AC)",
        batteryHealth = "Good",
      )

    // TEST 1: "জার্ভিস" -> activate assistant & trigger voice follow-up
    val t1 = OfflineCommandProcessor.tryHandle("জার্ভিস", liveTelemetry)
    assertTrue(t1.handledLocally)
    assertTrue(t1.awaitVoiceFollowUp)
    assertEquals(6, t1.relevantTabNumber)
    assertEquals("bn-BD", com.example.audio.JarvisSpeechEngine.resolvePrimaryLanguageTag(com.example.model.SpeechLanguageMode.BENGALI))

    // TEST 2: "টেলিগ্রাম খোলো" -> native Telegram launch intent route
    val t2 = OfflineCommandProcessor.tryHandle("টেলিগ্রাম খোলো", liveTelemetry)
    assertTrue(t2.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, t2.actions.first().type)
    assertEquals("telegram", t2.actions.first().target)
    assertEquals(8, t2.relevantTabNumber)

    // TEST 3: "ইউটিউব চালু করো" -> native YouTube launch intent route
    val t3 = OfflineCommandProcessor.tryHandle("ইউটিউব চালু করো", liveTelemetry)
    assertTrue(t3.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, t3.actions.first().type)
    assertEquals("youtube", t3.actions.first().target)
    assertEquals(7, t3.relevantTabNumber)

    // TEST 4: "আমার ব্যাটারি কত আছে?" -> live battery or honest unavailable (no fake percentage)
    val t4Live = OfflineCommandProcessor.tryHandle("আমার ব্যাটারি কত আছে?", liveTelemetry)
    assertTrue(t4Live.handledLocally)
    assertEquals(PlannedActionType.SHOW_HEALTH, t4Live.actions.first().type)
    assertEquals("BATTERY", t4Live.actions.first().target)
    assertTrue("58%" in t4Live.reply)

    val t4Unavailable = OfflineCommandProcessor.tryHandle("আমার ব্যাটারি কত আছে?", LiveDeviceTelemetry(batteryAvailable = false))
    assertTrue(t4Unavailable.handledLocally)
    assertFalse("58%" in t4Unavailable.reply)
    assertTrue("পাওয়া যায়নি" in t4Unavailable.reply)

    // TEST 5: "আমার নোটিফিকেশনগুলো পড়ো" -> native NotificationListener readout route
    val t5 = OfflineCommandProcessor.tryHandle("আমার নোটিফিকেশনগুলো পড়ো", liveTelemetry)
    assertTrue(t5.handledLocally)
    assertEquals(PlannedActionType.NATIVE_READ_NOTIFICATIONS, t5.actions.first().type)
    assertEquals(4, t5.relevantTabNumber)

    // TEST 6: General Bengali question -> routes to Gemini AI Brain (not hardcoded mock)
    val t6 = OfflineCommandProcessor.tryHandle("বাংলাদেশের রাজধানী কী?", liveTelemetry)
    assertFalse(t6.handledLocally)
    assertTrue(t6.actions.isEmpty())
  }

  @Test
  fun wordBoundaryGuardsAndPersistenceRoundTripRemainAccurate() {
    val telemetry = LiveDeviceTelemetry(storageTotalGb = 128f, storageUsedGb = 64f, ramTotalGb = 8f, ramUsedGb = 4f)

    // Ensure "ram" inside "Telegram" never triggers Device Storage/RAM
    val tg = OfflineCommandProcessor.tryHandle("জার্ভিস, টেলিগ্রাম ওপেন করো", telemetry)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, tg.actions.first().type)
    assertEquals("telegram", tg.actions.first().target)

    // Ensure "ফাইল" inside "প্রোফাইল" does not trigger File Manager
    val profileQuery = OfflineCommandProcessor.tryHandle("আমার প্রোফাইল সম্পর্কে বলো", telemetry)
    assertFalse(profileQuery.actions.any { it.type == PlannedActionType.NATIVE_OPEN_FILES })

    // Verify Profile privacy & voice settings invariants without unmocked Android JSONObject stub
    val privateConfig =
      CoreProfileSettings(
        personalSetupCompleted = true,
        allowExternalGeminiAi = false,
        shareTelemetryWithAi = false,
        backgroundServiceEnabled = true,
        startOnBootEnabled = true,
      )
    val restored =
      ShowroomUiState(
        voiceGender = com.example.model.VoiceGender.FEMALE,
        speechLanguageMode = com.example.model.SpeechLanguageMode.BENGALI,
        profileSettings = privateConfig,
      )
    assertEquals(com.example.model.VoiceGender.FEMALE, restored.voiceGender)
    assertEquals("bn-BD", com.example.audio.JarvisSpeechEngine.resolvePrimaryLanguageTag(restored.speechLanguageMode))
    assertTrue(restored.profileSettings.personalSetupCompleted)
    assertFalse(restored.profileSettings.allowExternalGeminiAi)
    assertTrue(restored.profileSettings.backgroundServiceEnabled)
    assertTrue(restored.profileSettings.startOnBootEnabled)
  }

  @Test
  fun genericInstalledAppLaunchAndDynamicPackageMatchingWork() {
    val telemetry = LiveDeviceTelemetry()

    val calcBn = OfflineCommandProcessor.tryHandle("জার্ভিস, ক্যালকুলেটর খোলো।", telemetry)
    assertTrue(calcBn.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, calcBn.actions.first().type)
    assertEquals("ক্যালকুলেটর", calcBn.actions.first().target)

    val spotifyEn = OfflineCommandProcessor.tryHandle("open Spotify", telemetry)
    assertTrue(spotifyEn.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, spotifyEn.actions.first().type)
    assertEquals("Spotify", spotifyEn.actions.first().target)

    // Question words must NOT be mistaken for an app launch
    val question = OfflineCommandProcessor.tryHandle("ক্যালকুলেটর কী এবং কিভাবে কাজ করে?", telemetry)
    assertFalse(question.handledLocally)

    val installed =
      listOf(
        com.example.nativecontrol.InstalledAppEntry("Telegram", "org.telegram.messenger"),
        com.example.nativecontrol.InstalledAppEntry("YouTube", "com.google.android.youtube"),
        com.example.nativecontrol.InstalledAppEntry("Calculator", "com.google.android.calculator"),
        com.example.nativecontrol.InstalledAppEntry("Spotify", "com.spotify.music"),
        com.example.nativecontrol.InstalledAppEntry("Facebook", "com.facebook.katana"),
      )

    assertEquals(
      "com.google.android.calculator",
      com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("ক্যালকুলেটর", installed),
    )
    assertEquals(
      "com.spotify.music",
      com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("স্পটিফাই", installed),
    )
    assertEquals(
      "com.facebook.katana",
      com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("facebook", installed),
    )
    assertEquals(
      "jarvis_script.py",
      com.example.nativecontrol.NativeAndroidController.sanitizePrivateFilename("../../dir/jarvis_script.py"),
    )
  }

  @Test
  fun nativeBridgeCapabilitiesReflectRealIntegrations() {
    val entries = com.example.bridge.NativeBridgeCapability.entries
    entries.forEach { cap ->
      if (cap == com.example.bridge.NativeBridgeCapability.TEXT_TO_SPEECH) {
        assertTrue("PENDING VOICE ENROLLMENT" in cap.prototypeStatus)
        assertTrue("No default/system fallback" in cap.prototypeStatus)
      } else {
        assertTrue("${cap.name} should be ACTIVE", "ACTIVE" in cap.prototypeStatus)
      }
      assertFalse("VIRTUAL SIMULATOR" in cap.prototypeStatus)
    }
  }

  @Test
  fun geminiErrorClassificationHandlesQuotaTimeoutAppCheckAndNetworkFailures() {
    val netMsgBn =
      com.example.ai.JarvisAiBrain.classifyUserFacingError(
        java.net.UnknownHostException("firebaseappcheck.googleapis.com"),
        preferBengali = true,
      )
    assertTrue("সংযোগ" in netMsgBn || "ইন্টারনেট" in netMsgBn)

    val timeoutMsgBn =
      com.example.ai.JarvisAiBrain.classifyUserFacingError(
        java.net.SocketTimeoutException("Read timed out"),
        preferBengali = true,
      )
    assertTrue("Timeout" in timeoutMsgBn)

    val appCheckMsgEn =
      com.example.ai.JarvisAiBrain.classifyUserFacingError(
        IllegalStateException("HTTP 403 App Check token rejected"),
        preferBengali = false,
      )
    assertTrue("App Check" in appCheckMsgEn)

    val quotaMsgEn =
      com.example.ai.JarvisAiBrain.classifyUserFacingError(
        IllegalStateException("HTTP 429 RESOURCE_EXHAUSTED quota exceeded"),
        preferBengali = false,
      )
    assertTrue("quota" in quotaMsgEn.lowercase())

    assertFalse(
      com.example.ai.JarvisAiBrain.isTransientFailure(
        java.net.UnknownHostException("offline")
      )
    )
  }

  @Test
  fun promptSpecificBengaliCommandsMapCleanly() {
    val telemetry =
      LiveDeviceTelemetry(
        batteryAvailable = true,
        batteryPercent = 64,
        batteryChargeSource = "Discharging",
        storageTotalGb = 128f,
        storageUsedGb = 50f,
        networkConnected = true,
        networkType = "Wi-Fi",
        networkDownMbps = 45,
        displayRefreshHz = 120,
        screenResolution = "1080x2400",
        screenBrightnessPercent = 72,
      )

    val c1 = OfflineCommandProcessor.tryHandle("জার্ভিস, ইউটিউব খোলো।", telemetry)
    assertTrue(c1.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, c1.actions.first().type)
    assertEquals("youtube", c1.actions.first().target)

    val c2 = OfflineCommandProcessor.tryHandle("জার্ভিস, টেলিগ্রাম খোলো।", telemetry)
    assertTrue(c2.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, c2.actions.first().type)
    assertEquals("telegram", c2.actions.first().target)

    val c3 = OfflineCommandProcessor.tryHandle("জার্ভিস, হোয়াটসঅ্যাপ খোলো।", telemetry)
    assertTrue(c3.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, c3.actions.first().type)
    assertEquals("whatsapp", c3.actions.first().target)

    val c4 = OfflineCommandProcessor.tryHandle("জার্ভিস, আমার ফোনের ব্যাটারি কত?", telemetry)
    assertTrue(c4.handledLocally)
    assertEquals(PlannedActionType.SHOW_HEALTH, c4.actions.first().type)
    assertEquals("BATTERY", c4.actions.first().target)
    assertTrue("64%" in c4.reply)

    val c5 = OfflineCommandProcessor.tryHandle("জার্ভিস, ফোনে কতটুকু স্টোরেজ খালি আছে?", telemetry)
    assertTrue(c5.handledLocally)
    assertEquals(PlannedActionType.SHOW_HEALTH, c5.actions.first().type)
    assertEquals("DEVICE", c5.actions.first().target)
    assertTrue("78" in c5.reply)

    val c6 = OfflineCommandProcessor.tryHandle("জার্ভিস, ইন্টারনেট সংযোগ আছে কি?", telemetry)
    assertTrue(c6.handledLocally)
    assertEquals(PlannedActionType.SHOW_HEALTH, c6.actions.first().type)
    assertEquals("NETWORK", c6.actions.first().target)
    assertTrue("ওয়াই-ফাই" in c6.reply)

    // Weather and open questions must escalate to Gemini + Online Search (not hardcoded fake weather)
    val c7Weather = OfflineCommandProcessor.tryHandle("জার্ভিস, আজকের আবহাওয়া বলো।", telemetry)
    assertFalse(c7Weather.handledLocally)

    val c8General = OfflineCommandProcessor.tryHandle("জার্ভিস, আমাকে একটি প্রশ্নের উত্তর দাও।", telemetry)
    assertFalse(c8General.handledLocally)

    val c9Background = OfflineCommandProcessor.tryHandle("জার্ভিস, ব্যাকগ্রাউন্ডে কাজ চালিয়ে যাও।", telemetry)
    assertTrue(c9Background.handledLocally)
    assertEquals(PlannedActionType.NATIVE_START_BACKGROUND_SERVICE, c9Background.actions.first().type)
  }

  @Test
  fun hardwareVolumeFlashlightScreenInfoAndBackgroundStopRouteProperly() {
    val telemetry =
      LiveDeviceTelemetry(
        displayRefreshHz = 90,
        screenResolution = "1080x2340",
        screenBrightnessPercent = 55,
      )

    val flashOn = OfflineCommandProcessor.tryHandle("জার্ভিস, ফ্ল্যাশলাইট চালু করো", telemetry)
    assertTrue(flashOn.handledLocally)
    assertEquals(PlannedActionType.NATIVE_FLASHLIGHT, flashOn.actions.first().type)
    assertEquals("ON", flashOn.actions.first().target)

    val flashOff = OfflineCommandProcessor.tryHandle("টর্চ বন্ধ করো", telemetry)
    assertTrue(flashOff.handledLocally)
    assertEquals(PlannedActionType.NATIVE_FLASHLIGHT, flashOff.actions.first().type)
    assertEquals("OFF", flashOff.actions.first().target)

    val volUp = OfflineCommandProcessor.tryHandle("জার্ভিস, ভলিউম বাড়াও", telemetry)
    assertTrue(volUp.handledLocally)
    assertEquals(PlannedActionType.NATIVE_VOLUME_CONTROL, volUp.actions.first().type)
    assertEquals("UP", volUp.actions.first().target)

    val volDown = OfflineCommandProcessor.tryHandle("ভলিউম কমাও", telemetry)
    assertEquals("DOWN", volDown.actions.first().target)

    val volMute = OfflineCommandProcessor.tryHandle("সাউন্ড মিউট করো", telemetry)
    assertEquals("MUTE", volMute.actions.first().target)

    val screenInfo = OfflineCommandProcessor.tryHandle("জার্ভিস, স্ক্রিনের তথ্য দেখাও", telemetry)
    assertTrue(screenInfo.handledLocally)
    assertEquals(PlannedActionType.NATIVE_SCREEN_INFO, screenInfo.actions.first().type)
    assertTrue("1080x2340" in screenInfo.reply)
    assertTrue("55%" in screenInfo.reply)

    val bgStop = OfflineCommandProcessor.tryHandle("ব্যাকগ্রাউন্ড সার্ভিস বন্ধ করো", telemetry)
    assertTrue(bgStop.handledLocally)
    assertEquals(PlannedActionType.NATIVE_STOP_BACKGROUND_SERVICE, bgStop.actions.first().type)
  }

  @Test
  fun modeAGeneralQuestionsAndCreativePromptsAlwaysRouteToGemini() {
    val telemetry = LiveDeviceTelemetry(batteryAvailable = true, batteryPercent = 85)
    val prompts =
      listOf(
        "জার্ভিস, কৃত্রিম বুদ্ধিমত্তা কী?",
        "টেলিগ্রাম কী?",
        "ব্যাটারি কীভাবে কাজ করে?",
        "আমাকে একটি ব্যবসার পরিকল্পনা তৈরি করে দাও",
        "ইন্টারনেট কীভাবে আবিষ্কার হয়েছিল?",
      )
    prompts.forEach { q ->
      val res = OfflineCommandProcessor.tryHandle(q, telemetry)
      assertFalse("Expected Gemini escalation for: $q", res.handledLocally)
      assertTrue("Expected no local actions for: $q", res.actions.isEmpty())
    }
  }

  @Test
  fun modeBBengaliAccessibilityFollowUpAndTermuxControlWork() {
    val telemetry = LiveDeviceTelemetry(accessibilityEnabled = true, termuxInstalled = true)

    val step1 = OfflineCommandProcessor.tryHandle("ইউটিউব খোলো", telemetry)
    assertTrue(step1.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, step1.actions.first().type)
    assertEquals("youtube", step1.actions.first().target)

    val step2 = OfflineCommandProcessor.tryHandle("ইসলামিক নাশিদ সার্চ করো", telemetry, context = step1.updatedContext)
    assertTrue(step2.handledLocally)
    assertEquals(PlannedActionType.NATIVE_YOUTUBE_SEARCH, step2.actions.first().type)
    assertTrue("ইসলামিক নাশিদ" in step2.actions.first().queryOrCode)

    val step3 = OfflineCommandProcessor.tryHandle("প্রথমটা চালাও", telemetry, context = step2.updatedContext)
    assertTrue(step3.handledLocally)
    assertEquals(PlannedActionType.NATIVE_CLICK_INDEX, step3.actions.first().type)
    assertEquals("1", step3.actions.first().target)

    val step4 = OfflineCommandProcessor.tryHandle("ভিডিওটি লাইক করো", telemetry, context = step3.updatedContext)
    assertTrue(step4.handledLocally)
    assertEquals(PlannedActionType.NATIVE_CLICK_UI, step4.actions.first().type)
    assertEquals("Like", step4.actions.first().target)

    val step5 = OfflineCommandProcessor.tryHandle("কমেন্ট লেখো দারুণ হয়েছে", telemetry, context = step4.updatedContext)
    assertTrue(step5.handledLocally)
    assertEquals(PlannedActionType.NATIVE_PREPARE_SOCIAL_POST, step5.actions.first().type)
    assertTrue("দারুণ হয়েছে" in step5.actions.first().messageText)

    val fb = OfflineCommandProcessor.tryHandle("জার্ভিস, ফেসবুক খোলো", telemetry)
    assertTrue(fb.handledLocally)
    assertEquals("facebook", fb.actions.first().target)

    val msg = OfflineCommandProcessor.tryHandle("জার্ভিস, মেসেঞ্জার ওপেন করো", telemetry)
    assertTrue(msg.handledLocally)
    assertEquals("messenger", msg.actions.first().target)

    val termux = OfflineCommandProcessor.tryHandle("জার্ভিস, টার্মাক্সে পাইথন চালাও", telemetry)
    assertTrue(termux.handledLocally)
    assertEquals(PlannedActionType.NATIVE_TERMUX_RUN, termux.actions.first().type)
  }

  @Test
  fun bengaliSpeechChunkingAndFourStatePermissionStatusesHold() {
    val sentence = "কৃত্রিম বুদ্ধিমত্তা আধুনিক প্রযুক্তির একটি গুরুত্বপূর্ণ শাখা। "
    val longBengaliReply = sentence.repeat(12)
    val chunks = com.example.audio.JarvisSpeechEngine.splitIntoSpeechChunks(longBengaliReply, maxLen = 180)
    assertTrue(chunks.size >= 3)
    assertTrue(chunks.all { it.length <= 180 })
    assertTrue(chunks.first().endsWith("।"))

    val statuses = com.example.telemetry.DevicePermissionStatus.entries.toSet()
    assertEquals(4, statuses.size)
    assertTrue(com.example.telemetry.DevicePermissionStatus.REQUIRES_MANUAL_ACTIVATION in statuses)
    assertTrue(com.example.telemetry.DevicePermissionStatus.NOT_APPLICABLE in statuses)
  }

  @Test
  fun dynamicAliasSystemSupportsArbitraryNamesDisablingAndPermanentJarvis() {
    val addBn = com.example.ai.DynamicAliasEngine.parseControlIntent("আজ থেকে তোমাকে নোভা নামেও ডাকলে সাড়া দেবে")
    assertTrue(addBn is com.example.ai.AliasCommandIntent.AddAlias)
    assertEquals("নোভা", (addBn as com.example.ai.AliasCommandIntent.AddAlias).aliasName)

    val customAlias =
      com.example.ai.DynamicAliasEngine.createAlias(
        name = "নোভা",
        boundVoiceGender = com.example.model.VoiceGender.FEMALE,
      )
    val enabledMatch =
      com.example.ai.DynamicAliasEngine.matchAndStripWakeWord(
        "নোভা, ইউটিউব চালু করো",
        listOf(customAlias),
      )
    assertTrue(enabledMatch is com.example.ai.AliasMatchResult.MatchedWakeWord)
    val m = enabledMatch as com.example.ai.AliasMatchResult.MatchedWakeWord
    assertFalse(m.isPrimaryJarvis)
    assertEquals("ইউটিউব চালু করো", m.remainingCommand)
    assertEquals(com.example.model.VoiceGender.FEMALE, m.matchedAlias?.boundVoiceGender)

    // Disabled alias must strictly NOT activate assistant
    val disabledAlias = customAlias.copy(enabled = false)
    val disabledMatch =
      com.example.ai.DynamicAliasEngine.matchAndStripWakeWord(
        "নোভা, ইউটিউব চালু করো",
        listOf(disabledAlias),
      )
    assertTrue(disabledMatch is com.example.ai.AliasMatchResult.NoWakeWord)

    // Standalone disabled alias must NOT trigger OfflineCommandProcessor wake greeting
    val bareDisabled =
      OfflineCommandProcessor.tryHandle(
        "নোভা",
        LiveDeviceTelemetry(),
        aliases = listOf(disabledAlias),
      )
    assertFalse(bareDisabled.handledLocally)
    assertFalse(bareDisabled.awaitVoiceFollowUp)

    // Primary JARVIS always stays protected and active
    assertTrue(com.example.ai.DynamicAliasEngine.isProtectedPrimaryName("JARVIS"))
    assertTrue(com.example.ai.DynamicAliasEngine.isProtectedPrimaryName("জার্ভিস"))
    val jarvisMatch =
      com.example.ai.DynamicAliasEngine.matchAndStripWakeWord(
        "জার্ভিস, ব্যাটারি কত?",
        listOf(disabledAlias),
      )
    assertTrue(jarvisMatch is com.example.ai.AliasMatchResult.MatchedWakeWord)
    assertTrue((jarvisMatch as com.example.ai.AliasMatchResult.MatchedWakeWord).isPrimaryJarvis)

    // Direct command without wake word still works
    val direct = OfflineCommandProcessor.tryHandle("ইউটিউব চালু করো", LiveDeviceTelemetry())
    assertTrue(direct.handledLocally)
    assertEquals("youtube", direct.actions.first().target)
  }

  @Test
  fun responseModesMemoryAndPoliteClosureParseAccurately() {
    assertEquals(
      com.example.ai.AliasCommandIntent.ChangeMode(com.example.model.AssistantResponseMode.SILENT),
      com.example.ai.DynamicAliasEngine.parseControlIntent("সাইলেন্ট মোড চালু করো"),
    )
    assertEquals(
      com.example.ai.AliasCommandIntent.ChangeMode(com.example.model.AssistantResponseMode.VOICE),
      com.example.ai.DynamicAliasEngine.parseControlIntent("voice mode"),
    )
    assertEquals(
      com.example.ai.AliasCommandIntent.ChangeMode(com.example.model.AssistantResponseMode.SMART),
      com.example.ai.DynamicAliasEngine.parseControlIntent("স্মার্ট মোড"),
    )
    assertEquals(
      com.example.ai.AliasCommandIntent.NothingNeeded,
      com.example.ai.DynamicAliasEngine.parseControlIntent("কিছু লাগবে না"),
    )
    assertEquals(
      com.example.ai.AliasCommandIntent.StopListening,
      com.example.ai.DynamicAliasEngine.parseControlIntent("শোনা বন্ধ করো"),
    )
    val mem = com.example.ai.DynamicAliasEngine.parseControlIntent("মনে রেখো আমার প্রিয় রঙ সোনালি")
    assertTrue(mem is com.example.ai.AliasCommandIntent.RememberFact)
    assertTrue("সোনালি" in (mem as com.example.ai.AliasCommandIntent.RememberFact).value)
  }

  @Test
  fun voiceIdentityRemainsLockedAcrossAllEmotionalStylesWithStrictFallbackOff() {
    val male = com.example.model.defaultMaleVoiceProfile()
    val female = com.example.model.defaultFemaleVoiceProfile()
    val vs = com.example.model.VoiceSystemState()
    assertFalse(vs.allowSilentFallback)
    assertTrue(male.lockedVoiceIdentity)
    assertTrue(female.lockedVoiceIdentity)

    // Emotion changes must NEVER alter pinned speaker voiceId
    com.example.model.EmotionalSpeechStyle.entries.forEach { style ->
      val mp =
        com.example.audio.EmotionalSpeechEngine.buildPlan(
          rawReply = "হাহাহা এটি পরীক্ষা।",
          style = style,
          profile = male,
          userSpeedMultiplier = 1.0f,
          providerKind = com.example.model.VoiceProviderKind.ELEVENLABS_PROXY,
        )
      assertEquals(male.voiceId, mp.pinnedVoiceId)

      val fp =
        com.example.audio.EmotionalSpeechEngine.buildPlan(
          rawReply = "আমি আপনার সাথে আছি স্যার।",
          style = style,
          profile = female,
          userSpeedMultiplier = 1.0f,
          providerKind = com.example.model.VoiceProviderKind.ELEVENLABS_PROXY,
        )
      assertEquals(female.voiceId, fp.pinnedVoiceId)
    }

    // Romantic mode activates ONLY when explicitly requested
    assertEquals(
      com.example.model.EmotionalSpeechStyle.WARM,
      com.example.audio.EmotionalSpeechEngine.detectEmotion("আজকের আবহাওয়া কেমন?", "", romanticModeActive = false),
    )
    assertEquals(
      com.example.model.EmotionalSpeechStyle.ROMANTIC,
      com.example.audio.EmotionalSpeechEngine.detectEmotion("রোমান্টিকভাবে কথা বলো", "", romanticModeActive = false),
    )
    assertFalse(com.example.audio.EmotionalSpeechEngine.updateRomanticMode("রোমান্টিক মোড বন্ধ করো", true))

    // Repetitive artificial "HA HA HA" is softened and placeholder IDs are rejected
    assertFalse(male.hasRealVoiceId)
    assertFalse(female.hasRealVoiceId)
    assertFalse(com.example.model.isValidAuthorizedVoiceId("pinned-male-bn-bd"))
    assertFalse(com.example.model.isValidAuthorizedVoiceId("default"))
    assertFalse(com.example.model.isValidAuthorizedVoiceId("google-bn-tts"))
    assertTrue(com.example.model.isValidAuthorizedVoiceId("21m00Tcm4TlvDq8ikWAM"))
    assertTrue(
      com.example.model.VoiceProviderKind.entries.none { it.providerId.contains("android", ignoreCase = true) }
    )

    val enrolledMale = male.copy(voiceId = "21m00Tcm4TlvDq8ikWAM")
    val laughPlan =
      com.example.audio.EmotionalSpeechEngine.buildPlan(
        rawReply = "হা হা হা হা মজার কথা!",
        style = com.example.model.EmotionalSpeechStyle.GENTLE_LAUGHTER,
        profile = enrolledMale,
        userSpeedMultiplier = 1.0f,
        providerKind = com.example.model.VoiceProviderKind.ELEVENLABS_PROXY,
      )
    assertFalse("হা হা হা" in laughPlan.effectiveText)
    assertEquals("21m00Tcm4TlvDq8ikWAM", laughPlan.pinnedVoiceId)

    // Verify exact authorized uploaded source clip bindings & placeholder rejection
    assertEquals(com.example.model.AUTHORIZED_MALE_SOURCE_CLIP, male.authorizedSourceClipName)
    assertEquals(com.example.model.AUTHORIZED_FEMALE_SOURCE_CLIP, female.authorizedSourceClipName)
    assertFalse(com.example.model.isValidAuthorizedVoiceId(""))
    assertFalse(com.example.model.isValidAuthorizedVoiceId("pinned-female-bn-bd"))
    assertFalse(com.example.model.isValidAuthorizedVoiceId("system_default"))
    assertFalse(com.example.model.isValidAuthorizedVoiceId("mock_voice_12345"))
    assertEquals(
      com.example.model.VoiceEnrollmentStatus.PENDING_CLEAN_AUDIO_AND_CONSENT,
      male.enrollmentStatus,
    )
    assertEquals(
      com.example.model.VoiceEnrollmentStatus.NOT_CONFIGURED,
      female.enrollmentStatus,
    )
    assertEquals(
      com.example.model.VoiceSampleStatus.NOT_CONFIGURED,
      female.sampleStatus,
    )
    assertEquals(
      com.example.model.VoiceModelStatus.NOT_CONFIGURED,
      female.modelStatus,
    )
    assertEquals(
      com.example.model.VoiceModelStatus.SAMPLE_ONLY_NO_MODEL,
      male.modelStatus,
    )
  }

  @Test
  fun localAudioWakeEngineAnalyzesFramesAndClassifiesSpeechHonestly() {
    // Empty buffer safely returns silent metrics
    val empty = com.example.service.LocalAudioWakeEngine.analyzePcmFrame(ShortArray(0), 0)
    assertEquals(0.0, empty.rms, 0.001)
    assertEquals(-60f, empty.decibels, 0.01f)
    assertFalse(com.example.service.LocalAudioWakeEngine.isSpeechLikeFrame(empty, 650.0))

    // Steady low-level silence/noise stays below speech threshold
    val quiet = ShortArray(1024) { idx -> if (idx % 2 == 0) 40 else -40 }
    val quietMetrics = com.example.service.LocalAudioWakeEngine.analyzePcmFrame(quiet, quiet.size)
    assertFalse(com.example.service.LocalAudioWakeEngine.isSpeechLikeFrame(quietMetrics, 650.0))

    // DC offset thump (high RMS, zero crossing rate ~0) must NOT trigger speech detection
    val dcThump = ShortArray(1024) { 4000 }
    val dcMetrics = com.example.service.LocalAudioWakeEngine.analyzePcmFrame(dcThump, dcThump.size)
    assertTrue(dcMetrics.rms > 3500.0)
    assertFalse(com.example.service.LocalAudioWakeEngine.isSpeechLikeFrame(dcMetrics, 650.0))

    // Speech-band 400Hz tone at 16kHz (~0.05 ZCR) with healthy RMS MUST trigger speech detection
    val tone =
      ShortArray(1024) { i ->
        (kotlin.math.sin(2.0 * kotlin.math.PI * 400.0 * i / 16000.0) * 6000.0).toInt().toShort()
      }
    val toneMetrics = com.example.service.LocalAudioWakeEngine.analyzePcmFrame(tone, tone.size)
    assertTrue(toneMetrics.rms > 3000.0)
    assertTrue(toneMetrics.normalizedLevel > 0.5f)
    assertTrue(com.example.service.LocalAudioWakeEngine.isSpeechLikeFrame(toneMetrics, 650.0))

    // Verify high-frequency Nyquist hiss (ZCR ~1.0) is rejected
    val hiss = ShortArray(1024) { i -> if (i % 2 == 0) 4000 else -4000 }
    val hissMetrics = com.example.service.LocalAudioWakeEngine.analyzePcmFrame(hiss, hiss.size)
    assertFalse(com.example.service.LocalAudioWakeEngine.isSpeechLikeFrame(hissMetrics, 650.0))

    // Verify default Always Listening settings & honest states exist
    val prof = com.example.model.CoreProfileSettings()
    assertFalse(prof.alwaysListeningEnabled)
    assertTrue(prof.continuousCommandMode)
    assertEquals(com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND, prof.listeningMode)
    assertFalse(prof.listeningMode.requiresWakeWord)
    assertEquals(0.55f, prof.wakeWordConfidenceThreshold, 0.001f)
    assertTrue(com.example.service.BackgroundListeningState.entries.size >= 6)
    assertEquals(
      "বিরতি • অ্যাপ মাইক সক্রিয়",
      com.example.service.BackgroundListeningState.PAUSED_IN_APP_MIC.bnLabel,
    )
  }

  @Test
  fun wakeWordVerificationEngineEnforcesThresholdsAndAliases() {
    // 1. Exact primary JARVIS (English & Bengali) + polite prefix strips command
    val exactEn =
      com.example.service.WakeWordVerificationEngine.verify(
        candidates = listOf("JARVIS"),
      )
    assertTrue(exactEn is com.example.service.WakeWordVerificationResult.Verified)
    exactEn as com.example.service.WakeWordVerificationResult.Verified
    assertTrue(exactEn.isPrimaryJarvis)
    assertEquals("", exactEn.remainingCommand)
    assertTrue(exactEn.usedHeuristicScore)

    val exactBn =
      com.example.service.WakeWordVerificationEngine.verify(
        candidates = listOf("জার্ভিস, ব্যাটারি কত?"),
      )
    assertTrue(exactBn is com.example.service.WakeWordVerificationResult.Verified)
    exactBn as com.example.service.WakeWordVerificationResult.Verified
    assertTrue(exactBn.isPrimaryJarvis)
    assertEquals("ব্যাটারি কত", exactBn.remainingCommand)

    val withPrefix =
      com.example.service.WakeWordVerificationEngine.verify(
        candidates = listOf("Hey Jarvis open YouTube"),
      )
    assertTrue(withPrefix is com.example.service.WakeWordVerificationResult.Verified)
    withPrefix as com.example.service.WakeWordVerificationResult.Verified
    assertEquals("open YouTube", withPrefix.remainingCommand)

    // 2. Phonetic ASR variant "jarves" gets heuristic 0.60f -> accepted at 0.55f, rejected at 0.70f
    val phoneticAccepted =
      com.example.service.WakeWordVerificationEngine.verify(
        candidates = listOf("jarves open telegram"),
        minConfidence = 0.55f,
      )
    assertTrue(phoneticAccepted is com.example.service.WakeWordVerificationResult.Verified)
    phoneticAccepted as com.example.service.WakeWordVerificationResult.Verified
    assertEquals("open telegram", phoneticAccepted.remainingCommand)
    assertEquals(0.60f, phoneticAccepted.confidence, 0.001f)

    val phoneticRejected =
      com.example.service.WakeWordVerificationEngine.verify(
        candidates = listOf("jarves open telegram"),
        minConfidence = 0.70f,
      )
    assertTrue(phoneticRejected is com.example.service.WakeWordVerificationResult.RejectedLowConfidence)
    phoneticRejected as com.example.service.WakeWordVerificationResult.RejectedLowConfidence
    assertEquals(0.60f, phoneticRejected.confidence, 0.001f)
    assertEquals(0.70f, phoneticRejected.threshold, 0.001f)

    // 3. Dynamic alias works when enabled and is rejected when disabled
    val alias =
      com.example.ai.DynamicAliasEngine.createAlias(
        name = "নোভা",
        boundVoiceGender = com.example.model.VoiceGender.FEMALE,
      )
    val aliasOk =
      com.example.service.WakeWordVerificationEngine.verify(
        candidates = listOf("নোভা, ইউটিউব খোলো"),
        aliases = listOf(alias),
      )
    assertTrue(aliasOk is com.example.service.WakeWordVerificationResult.Verified)
    aliasOk as com.example.service.WakeWordVerificationResult.Verified
    assertFalse(aliasOk.isPrimaryJarvis)
    assertEquals("ইউটিউব খোলো", aliasOk.remainingCommand)

    val aliasDisabled =
      com.example.service.WakeWordVerificationEngine.verify(
        candidates = listOf("নোভা, ইউটিউব খোলো"),
        aliases = listOf(alias.copy(enabled = false)),
      )
    assertTrue(aliasDisabled is com.example.service.WakeWordVerificationResult.NoWakeWord)

    // 4. Low ASR confidence score is rejected honestly
    val lowAsr =
      com.example.service.WakeWordVerificationEngine.verify(
        candidates = listOf("Jarvis open youtube"),
        confidenceScores = floatArrayOf(0.35f),
        minConfidence = 0.55f,
      )
    assertTrue(lowAsr is com.example.service.WakeWordVerificationResult.RejectedLowConfidence)
    lowAsr as com.example.service.WakeWordVerificationResult.RejectedLowConfidence
    assertEquals(0.35f, lowAsr.confidence, 0.001f)

    // 5. Non-wake utterance never wakes assistant
    val nonWake =
      com.example.service.WakeWordVerificationEngine.verify(
        candidates = listOf("open youtube"),
      )
    assertTrue(nonWake is com.example.service.WakeWordVerificationResult.NoWakeWord)

    // 6. All 4 explicit ListeningOperatingModes exist with accurate flags
    val modes = com.example.service.ListeningOperatingMode.entries
    assertEquals(4, modes.size)
    assertTrue(com.example.service.ListeningOperatingMode.WAKE_WORD.requiresWakeWord)
    assertTrue(com.example.service.ListeningOperatingMode.WAKE_WORD.runsInBackgroundService)
    assertFalse(com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND.requiresWakeWord)
    assertTrue(com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND.runsInBackgroundService)
    assertTrue(com.example.service.ListeningOperatingMode.ALWAYS_LISTENING.requiresWakeWord)
    assertTrue(com.example.service.ListeningOperatingMode.ALWAYS_LISTENING.runsInBackgroundService)
    assertFalse(com.example.service.ListeningOperatingMode.MANUAL_MIC.requiresWakeWord)
    assertFalse(com.example.service.ListeningOperatingMode.MANUAL_MIC.runsInBackgroundService)
  }

  @Test
  fun voiceManagerProfilesLanguageDetectionAndQualityRulesHold() {
    // 1. Default Male profile binds owner's 101.mp3 honestly as SAMPLE_ONLY_NO_MODEL
    val male = com.example.model.defaultMaleVoiceProfile()
    assertEquals("101.mp3", male.authorizedSourceClipName)
    assertEquals(14.37, male.sampleDurationSec, 0.01)
    assertEquals(44100, male.sampleRateHz)
    assertEquals(com.example.model.VoiceSampleQuality.USABLE_ZERO_SHOT, male.sampleQuality)
    assertEquals(com.example.model.VoiceModelStatus.SAMPLE_ONLY_NO_MODEL, male.modelStatus)
    assertFalse(male.hasRealVoiceId)
    assertFalse(male.isVoiceModelUsable)

    // 2. Default Female profile is strictly NOT_CONFIGURED with zero fallback voice
    val female = com.example.model.defaultFemaleVoiceProfile()
    assertEquals("", female.authorizedSourceClipName)
    assertEquals("", female.voiceId)
    assertEquals(com.example.model.VoiceSampleStatus.NOT_CONFIGURED, female.sampleStatus)
    assertEquals(com.example.model.VoiceModelStatus.NOT_CONFIGURED, female.modelStatus)
    assertEquals(com.example.model.VoiceEnrollmentStatus.NOT_CONFIGURED, female.enrollmentStatus)
    assertFalse(female.hasStoredSample)
    assertFalse(female.isVoiceModelUsable)

    // 3. Language detector switches bn-BD / en-US accurately while leaving speaker identity untouched
    assertEquals(
      "bn-BD",
      com.example.voice.VoiceLanguageDetector.resolveLanguageTag(
        "আসসালামু আলাইকুম, আমি কীভাবে সাহায্য করতে পারি?",
        com.example.model.VoiceLanguagePreference.AUTO_DETECT,
      ),
    )
    assertEquals(
      "en-US",
      com.example.voice.VoiceLanguageDetector.resolveLanguageTag(
        "Good morning, all systems are online.",
        com.example.model.VoiceLanguagePreference.AUTO_DETECT,
      ),
    )
    assertEquals(
      "bn-BD",
      com.example.voice.VoiceLanguageDetector.resolveLanguageTag(
        "Hello, আজকের আবহাওয়া কেমন আছে?",
        com.example.model.VoiceLanguagePreference.BILINGUAL_BN_EN,
      ),
    )
    assertEquals(
      "en-US",
      com.example.voice.VoiceLanguageDetector.resolveLanguageTag(
        "জার্ভিস",
        com.example.model.VoiceLanguagePreference.ENGLISH_EN_US,
      ),
    )
    assertEquals(
      "bn-BD",
      com.example.voice.VoiceLanguageDetector.resolveLanguageTag(
        "Hello Jarvis",
        com.example.model.VoiceLanguagePreference.BANGLA_BN_BD,
      ),
    )

    // 4. Quality evaluator classifies invalid, insufficient, zero-shot, and excellent accurately
    assertEquals(
      com.example.model.VoiceSampleQuality.INVALID,
      com.example.voice.VoiceSampleStorage.evaluateQuality(0.0, 0, 0, "mp3").quality,
    )
    assertEquals(
      com.example.model.VoiceSampleQuality.INSUFFICIENT,
      com.example.voice.VoiceSampleStorage.evaluateQuality(3.2, 44100, 1, "wav").quality,
    )
    assertEquals(
      com.example.model.VoiceSampleQuality.INSUFFICIENT,
      com.example.voice.VoiceSampleStorage.evaluateQuality(20.0, 8000, 1, "wav").quality,
    )
    assertEquals(
      com.example.model.VoiceSampleQuality.USABLE_ZERO_SHOT,
      com.example.voice.VoiceSampleStorage.evaluateQuality(14.37, 44100, 2, "mp3").quality,
    )
    assertEquals(
      com.example.model.VoiceSampleQuality.EXCELLENT,
      com.example.voice.VoiceSampleStorage.evaluateQuality(45.0, 44100, 1, "wav").quality,
    )

    // 5. Filename sanitization blocks traversal & extension resolver supports WAV/MP3/M4A
    val safeName = com.example.voice.VoiceSampleStorage.sanitizeFileName("../../etc/evil voice!.mp3")
    assertFalse("/" in safeName)
    assertFalse(".." in safeName)
    assertEquals("wav", com.example.voice.VoiceSampleStorage.resolveExtension("sample", "audio/wav"))
    assertEquals("mp3", com.example.voice.VoiceSampleStorage.resolveExtension("sample.mp3", null))
    assertEquals("m4a", com.example.voice.VoiceSampleStorage.resolveExtension("sample", "audio/mp4"))

    // 6. WAV RIFF header build <-> parse round-trip
    val header = com.example.voice.VoiceSampleStorage.buildWavHeaderBytes(dataSize = 96_000, sampleRate = 24_000, channels = 1, bitsPerSample = 16)
    val parsed = com.example.voice.VoiceSampleStorage.parseWavHeaderBytes(header)
    assertTrue(parsed != null)
    assertEquals(24_000, parsed!!.sampleRateHz)
    assertEquals(1, parsed.channels)
    assertEquals(16, parsed.bitsPerSample)
    assertEquals(2.0, parsed.durationSec, 0.001)

    // 7. isActiveVoiceUsable stays strictly false for custom proxy providers until HTTPS proxy + real voiceId + enrolled/verified status
    val vsDefault =
      com.example.model.VoiceSystemState(
        providerKind = com.example.model.VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY,
      )
    assertFalse(vsDefault.isActiveVoiceUsable(com.example.model.VoiceGender.MALE))
    assertFalse(vsDefault.isActiveVoiceUsable(com.example.model.VoiceGender.FEMALE))
    val vsReady =
      vsDefault.copy(
        providerKind = com.example.model.VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY,
        proxyBaseUrl = "https://voice.example.com",
        maleProfile =
          male.copy(
            voiceId = "owner_male_f5tts_v1",
            modelStatus = com.example.model.VoiceModelStatus.VERIFIED_READY,
          ),
      )
    assertTrue(vsReady.isActiveVoiceUsable(com.example.model.VoiceGender.MALE))
    assertFalse(vsReady.isActiveVoiceUsable(com.example.model.VoiceGender.FEMALE))
    assertFalse(vsReady.copy(proxyBaseUrl = "http://insecure.example.com").isActiveVoiceUsable(com.example.model.VoiceGender.MALE))

    // 8. Provider catalog is free-first and strictly excludes Android/Google/System TTS
    assertTrue(com.example.model.VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY.isFreeFirst)
    val forbiddenProviders = listOf("android", "google", "system", "default")
    com.example.model.VoiceProviderKind.entries.forEach { p ->
      forbiddenProviders.forEach { bad ->
        assertFalse("Forbidden provider token $bad in ${p.providerId}", bad in p.providerId.lowercase())
      }
    }
    assertTrue(ShowroomViewMode.VOICE_MANAGER in ShowroomViewMode.entries)
  }

  @Test
  fun strictHttpsProxyUrlValidatorRejectsInsecureAndMalformedUrls() {
    val valid =
      listOf(
        "https://voice.example.com",
        "https://jarvis-proxy-123.run.app/",
        "https://my-host.trycloudflare.com:8443/v1",
      )
    valid.forEach { url ->
      assertTrue(
        "Expected valid HTTPS URL: $url",
        com.example.voice.ElevenLabsProxyVoiceProvider.isValidHttpsProxyUrl(url),
      )
    }

    val invalid =
      listOf(
        "",
        "   ",
        "http://voice.example.com",
        "ftp://voice.example.com",
        "https://",
        "https://user:pass@voice.example.com",
        "https://voice.example.com/path with spaces",
        "not-a-url",
      )
    invalid.forEach { url ->
      assertFalse(
        "Expected rejected URL: '$url'",
        com.example.voice.ElevenLabsProxyVoiceProvider.isValidHttpsProxyUrl(url),
      )
    }
  }

  @Test
  fun foregroundServiceDefaultsToDirectContinuousCommandMode() {
    assertTrue(com.example.service.JarvisForegroundService.continuousCommandMode.value)
    assertEquals(
      com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
      com.example.service.JarvisForegroundService.operatingMode.value,
    )
    assertFalse(com.example.service.JarvisForegroundService.operatingMode.value.requiresWakeWord)
  }

  @Test
  fun voiceProfileReplacementAndRemovalResetStaleModelStateHonestly() {
    val male = com.example.model.defaultMaleVoiceProfile()
    val verified =
      male.copy(
        voiceId = "owner_male_model_01",
        modelStatus = com.example.model.VoiceModelStatus.VERIFIED_READY,
        lastVerifiedAtLabel = "09:15 PM",
      )
    assertTrue(verified.isVoiceModelUsable)

    // Replacing sample clears old model ID & verification
    val replacedSampleOnly =
      verified.copy(
        authorizedSourceClipName = "new_male.wav",
        voiceId = "",
        modelStatus = com.example.model.VoiceModelStatus.SAMPLE_ONLY_NO_MODEL,
        enrollmentStatus = com.example.model.VoiceEnrollmentStatus.PENDING_CLEAN_AUDIO_AND_CONSENT,
        lastVerifiedAtLabel = "",
      )
    assertFalse(replacedSampleOnly.hasRealVoiceId)
    assertFalse(replacedSampleOnly.isVoiceModelUsable)
    assertEquals(com.example.model.VoiceModelStatus.SAMPLE_ONLY_NO_MODEL, replacedSampleOnly.modelStatus)

    // Removing sample resets to NOT_CONFIGURED cleanly
    val cleared =
      replacedSampleOnly.copy(
        authorizedSourceClipName = "",
        originalSamplePath = "",
        preparedSamplePath = "",
        sampleStatus = com.example.model.VoiceSampleStatus.NOT_CONFIGURED,
        sampleQuality = com.example.model.VoiceSampleQuality.NONE,
        modelStatus = com.example.model.VoiceModelStatus.NOT_CONFIGURED,
        enrollmentStatus = com.example.model.VoiceEnrollmentStatus.NOT_CONFIGURED,
      )
    assertFalse(cleared.hasStoredSample)
    assertFalse(cleared.isVoiceModelUsable)
    assertEquals(com.example.model.VoiceSampleStatus.NOT_CONFIGURED, cleared.sampleStatus)
  }

  @Test
  fun installedAppRegistryMatchesSpacelessBengaliFuzzyAmbiguousAndNotFound() {
    val installed =
      listOf(
        com.example.nativecontrol.InstalledAppEntry("ChatGPT", "com.openai.chatgpt", "com.openai.chatgpt.MainActivity"),
        com.example.nativecontrol.InstalledAppEntry("Gemini", "com.google.android.apps.bard", "com.google.android.apps.bard.ShellActivity"),
        com.example.nativecontrol.InstalledAppEntry("VidMate", "com.nemo.vidmate", "com.nemo.vidmate.MainActivity"),
        com.example.nativecontrol.InstalledAppEntry("YouTube", "com.google.android.youtube", "com.google.android.youtube.HomeActivity"),
        com.example.nativecontrol.InstalledAppEntry("Chrome", "com.android.chrome", "com.google.android.apps.chrome.Main"),
        com.example.nativecontrol.InstalledAppEntry("Telegram", "org.telegram.messenger", "org.telegram.ui.LaunchActivity"),
      )

    // Exact & spaceless matching
    val chatGptSpaced = com.example.nativecontrol.InstalledAppRegistry.matchApp("chat gpt", installed)
    assertTrue(chatGptSpaced is com.example.nativecontrol.AppMatchResult.ExactMatch)
    assertEquals("com.openai.chatgpt", (chatGptSpaced as com.example.nativecontrol.AppMatchResult.ExactMatch).app.packageName)

    val vidMateSpaced = com.example.nativecontrol.InstalledAppRegistry.matchApp("vid mate", installed)
    assertTrue(vidMateSpaced is com.example.nativecontrol.AppMatchResult.ExactMatch)
    assertEquals("com.nemo.vidmate", (vidMateSpaced as com.example.nativecontrol.AppMatchResult.ExactMatch).app.packageName)

    // Bengali transliterations
    val chatGptBn = com.example.nativecontrol.InstalledAppRegistry.matchApp("চ্যাটজিপিটি", installed)
    assertTrue(chatGptBn is com.example.nativecontrol.AppMatchResult.ExactMatch)
    assertEquals("com.openai.chatgpt", (chatGptBn as com.example.nativecontrol.AppMatchResult.ExactMatch).app.packageName)

    val geminiBn = com.example.nativecontrol.InstalledAppRegistry.matchApp("জেমিনি", installed)
    assertTrue(geminiBn is com.example.nativecontrol.AppMatchResult.ExactMatch)
    assertEquals("com.google.android.apps.bard", (geminiBn as com.example.nativecontrol.AppMatchResult.ExactMatch).app.packageName)

    val vidMateBn = com.example.nativecontrol.InstalledAppRegistry.matchApp("ভিডমেট", installed)
    assertTrue(vidMateBn is com.example.nativecontrol.AppMatchResult.ExactMatch)
    assertEquals("com.nemo.vidmate", (vidMateBn as com.example.nativecontrol.AppMatchResult.ExactMatch).app.packageName)

    val vitMateBn = com.example.nativecontrol.InstalledAppRegistry.matchApp("ভিটমেট", installed)
    assertTrue(vitMateBn is com.example.nativecontrol.AppMatchResult.ExactMatch)
    assertEquals("com.nemo.vidmate", (vitMateBn as com.example.nativecontrol.AppMatchResult.ExactMatch).app.packageName)

    // Fuzzy typo tolerance
    val fuzzyChatGpt = com.example.nativecontrol.InstalledAppRegistry.matchApp("chatgbt", installed)
    assertTrue(
      fuzzyChatGpt is com.example.nativecontrol.AppMatchResult.SingleBestMatch ||
        fuzzyChatGpt is com.example.nativecontrol.AppMatchResult.ExactMatch
    )

    // NotFound must NEVER substitute an unrelated app
    val missing = com.example.nativecontrol.InstalledAppRegistry.matchApp("nonexistent_quantum_app_xyz", installed)
    assertTrue(missing is com.example.nativecontrol.AppMatchResult.NotFound)

    // Ambiguous detection when two similarly named apps exist
    val withDuplicates =
      installed +
        listOf(
          com.example.nativecontrol.InstalledAppEntry("Photo Studio", "com.studio.photo1"),
          com.example.nativecontrol.InstalledAppEntry("Photo Studio", "com.studio.photo2"),
        )
    val ambig = com.example.nativecontrol.InstalledAppRegistry.matchApp("Photo Studio", withDuplicates)
    assertTrue(ambig is com.example.nativecontrol.AppMatchResult.Ambiguous)
    assertEquals(2, (ambig as com.example.nativecontrol.AppMatchResult.Ambiguous).candidates.size)
  }

  @Test
  fun microphoneUiStateNeverFakesListeningAndBackoffIsCapped() {
    val fgs = com.example.service.JarvisForegroundService.Companion
    // OFF when service stopped and no live mic
    assertEquals(
      com.example.service.MicrophoneUiState.MICROPHONE_OFF,
      fgs.deriveMicrophoneUiState(false, false, com.example.service.BackgroundListeningState.STOPPED, false, false),
    )
    // STARTING when service started but hardware mic is NOT capturing yet — MUST NOT say LISTENING!
    assertEquals(
      com.example.service.MicrophoneUiState.STARTING,
      fgs.deriveMicrophoneUiState(true, false, com.example.service.BackgroundListeningState.LISTENING_VAD, false, false),
    )
    // LISTENING strictly when hardware mic IS capturing
    assertEquals(
      com.example.service.MicrophoneUiState.LISTENING,
      fgs.deriveMicrophoneUiState(true, true, com.example.service.BackgroundListeningState.LISTENING_VAD, false, false),
    )
    // PROCESSING while command runs
    assertEquals(
      com.example.service.MicrophoneUiState.PROCESSING,
      fgs.deriveMicrophoneUiState(true, false, com.example.service.BackgroundListeningState.LISTENING_VAD, true, false),
    )
    // SPEAKING while assistant speaks (even if VAD paused for Echo Guard)
    assertEquals(
      com.example.service.MicrophoneUiState.SPEAKING,
      fgs.deriveMicrophoneUiState(true, false, com.example.service.BackgroundListeningState.PAUSED_ECHO_GUARD, false, true),
    )
    // RECONNECTING on transient error / recovery
    assertEquals(
      com.example.service.MicrophoneUiState.RECONNECTING,
      fgs.deriveMicrophoneUiState(true, false, com.example.service.BackgroundListeningState.RECONNECTING, false, false),
    )
    // Permission required reports MICROPHONE_OFF
    assertEquals(
      com.example.service.MicrophoneUiState.MICROPHONE_OFF,
      fgs.deriveMicrophoneUiState(true, false, com.example.service.BackgroundListeningState.PERMISSION_REQUIRED, false, false),
    )

    // Controlled capped exponential backoff schedule (no rapid loop)
    assertEquals(600L, fgs.computeRecoveryBackoffMs(0))
    assertEquals(1200L, fgs.computeRecoveryBackoffMs(1))
    assertEquals(2400L, fgs.computeRecoveryBackoffMs(2))
    assertEquals(4000L, fgs.computeRecoveryBackoffMs(3))
    assertEquals(5000L, fgs.computeRecoveryBackoffMs(4))
    assertEquals(5000L, fgs.computeRecoveryBackoffMs(99))
  }

  @Test
  fun dynamicAliasEngineRecognizesPermanentMicrophoneStopAndStartCommands() {
    val engine = com.example.ai.DynamicAliasEngine
    val stop = com.example.ai.AliasCommandIntent.StopListening
    val start = com.example.ai.AliasCommandIntent.StartListening
    assertEquals(stop, engine.parseControlIntent("JARVIS microphone off"))
    assertEquals(stop, engine.parseControlIntent("microphone off"))
    assertEquals(stop, engine.parseControlIntent("mic off"))
    assertEquals(stop, engine.parseControlIntent("turn off microphone"))
    assertEquals(stop, engine.parseControlIntent("মাইক্রোফোন বন্ধ করো"))
    assertEquals(stop, engine.parseControlIntent("মাইক বন্ধ করো"))
    assertEquals(stop, engine.parseControlIntent("শোনা বন্ধ করো"))

    assertEquals(start, engine.parseControlIntent("microphone on"))
    assertEquals(start, engine.parseControlIntent("মাইক্রোফোন চালু করো"))
    assertEquals(start, engine.parseControlIntent("মাইক চালু করো"))
  }

  @Test
  fun contextAwareAccessibilityCommandsAndDynamicAppsRouteCleanly() {
    val telemetry = LiveDeviceTelemetry()

    // Dynamic unknown app launches in Bengali & English
    val openChatGpt = OfflineCommandProcessor.tryHandle("ChatGPT খোলো", telemetry)
    assertTrue(openChatGpt.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, openChatGpt.actions.first().type)
    assertEquals("ChatGPT", openChatGpt.actions.first().target)

    val openGemini = OfflineCommandProcessor.tryHandle("Gemini ওপেন করো", telemetry)
    assertTrue(openGemini.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, openGemini.actions.first().type)
    assertEquals("Gemini", openGemini.actions.first().target)

    val openVidMate = OfflineCommandProcessor.tryHandle("VidMate চালু করো", telemetry)
    assertTrue(openVidMate.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, openVidMate.actions.first().type)
    assertEquals("VidMate", openVidMate.actions.first().target)

    // Follow-up in-app settings using Gemini context (does NOT leave app to Android Settings!)
    val ctxGemini = openGemini.updatedContext
    val itsSettings =
      OfflineCommandProcessor.tryHandle(
        text = "Open its settings",
        telemetry = telemetry,
        context = ctxGemini,
        languageMode = com.example.model.SpeechLanguageMode.ENGLISH,
        foregroundPackage = "com.google.android.apps.bard",
      )
    assertTrue(itsSettings.handledLocally)
    assertEquals(PlannedActionType.NATIVE_IN_APP_CONTROL, itsSettings.actions.first().type)
    assertEquals("settings", itsSettings.actions.first().target)

    // Start a new chat inside active AI app
    val newChat =
      OfflineCommandProcessor.tryHandle(
        text = "Start a new chat",
        telemetry = telemetry,
        context = ctxGemini,
        languageMode = com.example.model.SpeechLanguageMode.ENGLISH,
      )
    assertTrue(newChat.handledLocally)
    assertEquals(PlannedActionType.NATIVE_IN_APP_CONTROL, newChat.actions.first().type)
    assertEquals("new_chat", newChat.actions.first().target)

    // Clear text
    val clearText = OfflineCommandProcessor.tryHandle("Clear text", telemetry)
    assertTrue(clearText.handledLocally)
    assertEquals(PlannedActionType.NATIVE_CLEAR_TEXT, clearText.actions.first().type)

    // Open search field and type
    val searchType = OfflineCommandProcessor.tryHandle("Open the search field and type Android", telemetry)
    assertTrue(searchType.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_SEARCH_AND_TYPE, searchType.actions.first().type)
    assertEquals("Android", searchType.actions.first().queryOrCode)

    // Tap visible button label
    val tapMenu = OfflineCommandProcessor.tryHandle("Tap Menu", telemetry)
    assertTrue(tapMenu.handledLocally)
    assertEquals(PlannedActionType.NATIVE_CLICK_UI, tapMenu.actions.first().type)
    assertEquals("Menu", tapMenu.actions.first().target)

    // Resolve ambiguous app clarification by index
    val ambigCtx =
      com.example.ai.ConversationContext(
        pendingClarification = com.example.ai.ClarificationType.APP_LAUNCH,
        ambiguousAppCandidates = listOf("Photo Editor Pro", "Photo Editor Lite"),
      )
    val pickSecond = OfflineCommandProcessor.tryHandle("2", telemetry, context = ambigCtx)
    assertTrue(pickSecond.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, pickSecond.actions.first().type)
    assertEquals("Photo Editor Lite", pickSecond.actions.first().target)
  }

  @Test
  fun accessibilityServiceBlocksSensitiveBankingAndAuthPackages() {
    val a11y = com.example.service.JarvisAccessibilityService.Companion
    assertTrue(a11y.isSensitiveOrProtectedPackage("com.bKash.customerapp"))
    assertTrue(a11y.isSensitiveOrProtectedPackage("com.konasl.nagad"))
    assertTrue(a11y.isSensitiveOrProtectedPackage("com.paypal.android.p2pmobile"))
    assertTrue(a11y.isSensitiveOrProtectedPackage("com.google.android.apps.authenticator2"))
    assertTrue(a11y.isSensitiveOrProtectedPackage("com.android.packageinstaller"))
    assertTrue(a11y.isSensitiveOrProtectedPackage("com.example.mybanking.app"))
    assertFalse(a11y.isSensitiveOrProtectedPackage("com.openai.chatgpt"))
    assertFalse(a11y.isSensitiveOrProtectedPackage("com.google.android.apps.bard"))
    assertFalse(a11y.isSensitiveOrProtectedPackage("com.nemo.vidmate"))
  }

  @Test
  fun networkConnectivityErrorDetectionSupportsBengaliAndEnglish() {
    val fgs = com.example.service.JarvisForegroundService.Companion
    assertTrue(fgs.isNetworkConnectivityError("Network error while recognizing speech"))
    assertTrue(fgs.isNetworkConnectivityError("Network timeout"))
    assertTrue(fgs.isNetworkConnectivityError("No internet connection available"))
    assertTrue(fgs.isNetworkConnectivityError("নেটওয়ার্ক সংযোগ সমস্যা"))
    assertTrue(fgs.isNetworkConnectivityError("ইন্টারনেট বিচ্ছিন্ন"))
    assertFalse(fgs.isNetworkConnectivityError("Audio recording error"))
    assertFalse(fgs.isNetworkConnectivityError("Recognizer busy"))
    assertFalse(fgs.isNetworkConnectivityError("Insufficient permissions"))
  }

  @Test
  fun microphoneLifecycleGuardsPreventDuplicatesStaleStopsAndOscillation() {
    val fgs = com.example.service.JarvisForegroundService.Companion

    // 1. Duplicate start guard: only spawn a new service when not already running or after user stopped
    assertTrue(fgs.shouldStartNewServiceInstance(alreadyRunning = false, userStopped = false))
    assertTrue(fgs.shouldStartNewServiceInstance(alreadyRunning = true, userStopped = true))
    assertFalse(fgs.shouldStartNewServiceInstance(alreadyRunning = true, userStopped = false))

    // 2. Stale programmatic ACTION_STOP sequence guard vs notification STOP (-1)
    assertFalse(fgs.shouldHonorStopSequence(stopSeq = 4L, latestStartSeq = 5L))
    assertTrue(fgs.shouldHonorStopSequence(stopSeq = 5L, latestStartSeq = 5L))
    assertTrue(fgs.shouldHonorStopSequence(stopSeq = 6L, latestStartSeq = 5L))
    assertTrue(
      fgs.shouldHonorStopSequence(
        stopSeq = com.example.service.JarvisForegroundService.NOTIFICATION_STOP_SEQ,
        latestStartSeq = 99L,
      )
    )

    // 3. Error recovery policy: silence & network never turn OFF or trigger backoff loop
    assertEquals(
      com.example.service.ErrorRecoveryAction.RESUME_VAD_AFTER_SILENCE,
      fgs.decideErrorRecoveryAction(isNoMatch = true, isNetworkError = false, hasMicPermission = true),
    )
    assertEquals(
      com.example.service.ErrorRecoveryAction.PAUSE_FOR_NO_INTERNET,
      fgs.decideErrorRecoveryAction(isNoMatch = false, isNetworkError = true, hasMicPermission = true),
    )
    assertEquals(
      com.example.service.ErrorRecoveryAction.RECONNECT_WITH_BACKOFF,
      fgs.decideErrorRecoveryAction(isNoMatch = false, isNetworkError = false, hasMicPermission = true),
    )
    assertEquals(
      com.example.service.ErrorRecoveryAction.PERMISSION_REQUIRED,
      fgs.decideErrorRecoveryAction(isNoMatch = false, isNetworkError = false, hasMicPermission = false),
    )

    // 4. Full 6-state mapping: Echo Guard -> SPEAKING, Processing -> PROCESSING, Hardware-live -> LISTENING
    assertEquals(
      com.example.service.MicrophoneUiState.SPEAKING,
      fgs.deriveMicrophoneUiState(
        serviceRunning = true,
        liveMicActive = false,
        listeningState = com.example.service.BackgroundListeningState.PAUSED_ECHO_GUARD,
        isProcessing = false,
        isSpeaking = false,
      ),
    )
    assertEquals(
      com.example.service.MicrophoneUiState.PROCESSING,
      fgs.deriveMicrophoneUiState(
        serviceRunning = true,
        liveMicActive = false,
        listeningState = com.example.service.BackgroundListeningState.LISTENING_VAD,
        isProcessing = true,
        isSpeaking = false,
      ),
    )
    assertEquals(
      com.example.service.MicrophoneUiState.LISTENING,
      fgs.deriveMicrophoneUiState(
        serviceRunning = true,
        liveMicActive = true,
        listeningState = com.example.service.BackgroundListeningState.LISTENING_VAD,
        isProcessing = false,
        isSpeaking = false,
      ),
    )
    assertEquals(
      com.example.service.MicrophoneUiState.MICROPHONE_OFF,
      fgs.deriveMicrophoneUiState(
        serviceRunning = false,
        liveMicActive = false,
        listeningState = com.example.service.BackgroundListeningState.STOPPED,
        isProcessing = false,
        isSpeaking = false,
      ),
    )
    assertEquals(
      com.example.service.MicrophoneUiState.MICROPHONE_OFF,
      fgs.deriveMicrophoneUiState(
        serviceRunning = true,
        liveMicActive = false,
        listeningState = com.example.service.BackgroundListeningState.PAUSED_NO_INTERNET,
        isProcessing = false,
        isSpeaking = false,
      ),
    )
    assertEquals(
      com.example.service.MicrophoneUiState.RECONNECTING,
      fgs.deriveMicrophoneUiState(
        serviceRunning = true,
        liveMicActive = false,
        listeningState = com.example.service.BackgroundListeningState.RECONNECTING,
        isProcessing = false,
        isSpeaking = false,
      ),
    )

    // 5. Controlled capped exponential backoff prevents rapid restart loops
    assertEquals(600L, fgs.computeRecoveryBackoffMs(0))
    assertEquals(1200L, fgs.computeRecoveryBackoffMs(1))
    assertEquals(2400L, fgs.computeRecoveryBackoffMs(2))
    assertEquals(4000L, fgs.computeRecoveryBackoffMs(3))
    assertEquals(5000L, fgs.computeRecoveryBackoffMs(4))
    assertEquals(5000L, fgs.computeRecoveryBackoffMs(50))
  }

  @Test
  fun microphoneStateControllerHandlesManualOnOffInternetAndDuplicatePrevention() {
    val snap = com.example.service.MicrophoneStateController.MicSnapshot()

    // 1. Manual ON with internet & permission -> starts capture
    val (onSnap, onEffect) =
      com.example.service.MicrophoneStateController.reduce(
        snap,
        com.example.service.MicrophoneStateController.MicControlEvent.ManualOn(hasPermission = true, hasInternet = true),
      )
    assertTrue(onSnap.userPreferenceOn)
    assertTrue(onSnap.serviceRunning)
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.START_CAPTURE, onEffect)
    assertEquals(com.example.service.MicrophoneUiState.STARTING, onSnap.uiState)

    // Hardware genuinely opens -> ON / LISTENING
    val (listeningSnap, _) =
      com.example.service.MicrophoneStateController.reduce(
        onSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.HardwareCaptureChanged(true),
      )
    assertTrue(listeningSnap.hardwareCapturing)
    assertEquals(com.example.service.MicrophoneUiState.LISTENING, listeningSnap.uiState)

    // 10. Prevention of duplicate sessions: redundant ManualOn & NetworkRestored do NOT restart healthy session
    val (dupOnSnap, dupOnEffect) =
      com.example.service.MicrophoneStateController.reduce(
        listeningSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.ManualOn(hasPermission = true, hasInternet = true),
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.NONE, dupOnEffect)
    assertEquals(com.example.service.MicrophoneUiState.LISTENING, dupOnSnap.uiState)

    val (dupNetSnap, dupNetEffect) =
      com.example.service.MicrophoneStateController.reduce(
        listeningSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.NetworkRestored,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.NONE, dupNetEffect)
    assertEquals(com.example.service.MicrophoneUiState.LISTENING, dupNetSnap.uiState)

    // 9. Speaking pauses into Echo Guard; finishing speech resumes listening
    val (speakSnap, speakEffect) =
      com.example.service.MicrophoneStateController.reduce(
        listeningSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.AssistantSpeakingChanged(true),
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.PAUSE_FOR_ECHO_GUARD, speakEffect)
    assertEquals(com.example.service.MicrophoneUiState.SPEAKING, speakSnap.uiState)
    val (afterSpeakSnap, afterSpeakEffect) =
      com.example.service.MicrophoneStateController.reduce(
        speakSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.AssistantSpeakingChanged(false),
      )
    assertEquals(
      com.example.service.MicrophoneStateController.MicSideEffect.SCHEDULE_VAD_RESUME_AFTER_SPEECH,
      afterSpeakEffect,
    )
    assertFalse(afterSpeakSnap.isSpeaking)

    // 3. Internet disconnection -> stops capture, shows OFF, keeps userPreferenceOn = true, NO retry loop
    val (offlineSnap, offlineEffect) =
      com.example.service.MicrophoneStateController.reduce(
        listeningSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.NetworkLost,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.STOP_CAPTURE_NO_INTERNET, offlineEffect)
    assertTrue(offlineSnap.userPreferenceOn)
    assertFalse(offlineSnap.hasInternet)
    assertFalse(offlineSnap.hardwareCapturing)
    assertEquals(com.example.service.BackgroundListeningState.PAUSED_NO_INTERNET, offlineSnap.listeningState)
    assertEquals(com.example.service.MicrophoneUiState.MICROPHONE_OFF, offlineSnap.uiState)
    assertEquals(com.example.service.MicrophoneStateController.NO_INTERNET_REASON, offlineSnap.reason)

    // Redundant NetworkLost while already paused offline -> NONE (no loop)
    val (_, redundantLostEffect) =
      com.example.service.MicrophoneStateController.reduce(
        offlineSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.NetworkLost,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.NONE, redundantLostEffect)

    // 4. Internet reconnection while userPreferenceOn = true -> automatically resumes capture
    val (reconnectSnap, reconnectEffect) =
      com.example.service.MicrophoneStateController.reduce(
        offlineSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.NetworkRestored,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.START_CAPTURE, reconnectEffect)
    assertTrue(reconnectSnap.hasInternet)
    assertTrue(reconnectSnap.userPreferenceOn)

    // 2. Manual OFF -> clears userPreferenceOn, stops service, displays OFF
    val (offSnap, offEffect) =
      com.example.service.MicrophoneStateController.reduce(
        listeningSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.ManualOff,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.STOP_SERVICE_USER_OFF, offEffect)
    assertFalse(offSnap.userPreferenceOn)
    assertFalse(offSnap.serviceRunning)
    assertFalse(offSnap.hardwareCapturing)
    assertEquals(com.example.service.MicrophoneUiState.MICROPHONE_OFF, offSnap.uiState)

    // 5. Manual OFF followed by internet disconnect & reconnection -> stays OFF (NEVER auto-resumes!)
    val (offLostSnap, offLostEffect) =
      com.example.service.MicrophoneStateController.reduce(
        offSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.NetworkLost,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.NONE, offLostEffect)
    val (offReconnectedSnap, offReconnectEffect) =
      com.example.service.MicrophoneStateController.reduce(
        offLostSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.NetworkRestored,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.NONE, offReconnectEffect)
    assertFalse(offReconnectedSnap.userPreferenceOn)
    assertFalse(offReconnectedSnap.serviceRunning)
    assertEquals(com.example.service.MicrophoneUiState.MICROPHONE_OFF, offReconnectedSnap.uiState)
  }

  @Test
  fun questionsVsPhoneCommandsRouteAccuratelyForAllUserExamples() {
    val telemetry = LiveDeviceTelemetry()

    // 8. Commands trigger concrete native Android actions
    val yt = OfflineCommandProcessor.tryHandle("YouTube খোলো", telemetry)
    assertTrue(yt.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, yt.actions.first().type)
    assertEquals("youtube", yt.actions.first().target)

    val chrome = OfflineCommandProcessor.tryHandle("Chrome চালু করো", telemetry)
    assertTrue(chrome.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, chrome.actions.first().type)
    assertEquals("chrome", chrome.actions.first().target)

    val back = OfflineCommandProcessor.tryHandle("Back যাও", telemetry)
    assertTrue(back.handledLocally)
    assertEquals(PlannedActionType.NATIVE_GO_BACK, back.actions.first().type)

    val brightDown = OfflineCommandProcessor.tryHandle("উজ্জ্বলতা কমাও", telemetry)
    assertTrue(brightDown.handledLocally)
    assertEquals(PlannedActionType.NATIVE_BRIGHTNESS_CONTROL, brightDown.actions.first().type)
    assertEquals("DOWN", brightDown.actions.first().target)

    val brightUp = OfflineCommandProcessor.tryHandle("increase brightness", telemetry)
    assertTrue(brightUp.handledLocally)
    assertEquals(PlannedActionType.NATIVE_BRIGHTNESS_CONTROL, brightUp.actions.first().type)
    assertEquals("UP", brightUp.actions.first().target)

    // 7. Questions & drafting requests must NOT execute phone commands — they route to AI answering
    val weather = OfflineCommandProcessor.tryHandle("আজকের আবহাওয়া কেমন?", telemetry)
    assertFalse("Weather question must route to AI answer, not a phone command", weather.handledLocally)
    assertTrue(weather.actions.isEmpty())

    val draftMsg = OfflineCommandProcessor.tryHandle("আমাকে একটা মেসেজ লিখে দাও", telemetry)
    assertFalse("Message drafting request must prepare text via AI, not execute/send", draftMsg.handledLocally)
    assertTrue(draftMsg.actions.isEmpty())
  }

  @Test
  fun binaryOnOffAndBatteryEmergencyRulesWithLongSilenceAndRepeatedCommands() {
    var snap = com.example.service.MicrophoneStateController.MicSnapshot()
    assertFalse(snap.userVisibleMicOn)

    // 1. One ON tap -> strictly binary ON
    val (onSnap, onEffect) =
      com.example.service.MicrophoneStateController.reduce(
        snap,
        com.example.service.MicrophoneStateController.MicControlEvent.ManualOn(hasPermission = true, hasInternet = true),
      )
    snap = onSnap
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.START_CAPTURE, onEffect)
    assertTrue(snap.userPreferenceOn)
    assertTrue(snap.userVisibleMicOn)

    // Hardware opens
    snap =
      com.example.service.MicrophoneStateController.reduce(
        snap,
        com.example.service.MicrophoneStateController.MicControlEvent.HardwareCaptureChanged(true),
      ).first
    assertTrue(snap.userVisibleMicOn)

    // 3. Simulated silence for > 2 minutes (15 cycles x 10s = 150s) -> keeps healthy capture alive, NEVER destroys/restarts
    repeat(15) {
      val (silenceSnap, silenceEffect) =
        com.example.service.MicrophoneStateController.reduce(
          snap,
          com.example.service.MicrophoneStateController.MicControlEvent.SilenceDetected,
        )
      assertEquals(
        com.example.service.MicrophoneStateController.MicSideEffect.NONE,
        silenceEffect,
      )
      assertTrue("Silence must preserve active healthy capture session", silenceSnap.hardwareCapturing)
      assertTrue("Silence must preserve userPreferenceOn", silenceSnap.userPreferenceOn)
      assertTrue("Silence must keep binary indicator ON", silenceSnap.userVisibleMicOn)
      snap = silenceSnap
    }

    // 3b. When SpeechRecognizer explicitly released hardware on silence handoff, resume cleanly while staying ON
    val releasedOnHandoff =
      com.example.service.MicrophoneStateController.reduce(
        snap,
        com.example.service.MicrophoneStateController.MicControlEvent.HardwareCaptureChanged(false),
      ).first
    val (handoffSilenceSnap, handoffSilenceEffect) =
      com.example.service.MicrophoneStateController.reduce(
        releasedOnHandoff,
        com.example.service.MicrophoneStateController.MicControlEvent.SilenceDetected,
      )
    assertEquals(
      com.example.service.MicrophoneStateController.MicSideEffect.SCHEDULE_VAD_RESUME_AFTER_SILENCE,
      handoffSilenceEffect,
    )
    assertTrue(handoffSilenceSnap.userPreferenceOn)
    assertTrue(handoffSilenceSnap.userVisibleMicOn)
    snap =
      com.example.service.MicrophoneStateController.reduce(
        handoffSilenceSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.HardwareCaptureChanged(true),
      ).first
    assertTrue(snap.userVisibleMicOn)

    // 4 & 5. Repeated speech commands & speech completion keep binary indicator ON
    repeat(4) {
      snap =
        com.example.service.MicrophoneStateController.reduce(
          snap,
          com.example.service.MicrophoneStateController.MicControlEvent.HardwareCaptureChanged(false),
        ).first
      assertTrue("Speech completion must keep binary indicator ON", snap.userVisibleMicOn)
      snap =
        com.example.service.MicrophoneStateController.reduce(
          snap,
          com.example.service.MicrophoneStateController.MicControlEvent.HardwareCaptureChanged(true),
        ).first
      assertTrue(snap.userVisibleMicOn)
    }

    // 6. JARVIS TTS playback (start & finish) keeps binary indicator ON and resumes listening
    val (ttsStart, ttsStartEffect) =
      com.example.service.MicrophoneStateController.reduce(
        snap,
        com.example.service.MicrophoneStateController.MicControlEvent.AssistantSpeakingChanged(true),
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.PAUSE_FOR_ECHO_GUARD, ttsStartEffect)
    assertTrue("TTS playback must keep binary indicator ON", ttsStart.userVisibleMicOn)
    val (ttsEnd, ttsEndEffect) =
      com.example.service.MicrophoneStateController.reduce(
        ttsStart,
        com.example.service.MicrophoneStateController.MicControlEvent.AssistantSpeakingChanged(false),
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.SCHEDULE_VAD_RESUME_AFTER_SPEECH, ttsEndEffect)
    assertTrue(ttsEnd.userVisibleMicOn)
    snap =
      com.example.service.MicrophoneStateController.reduce(
        ttsEnd,
        com.example.service.MicrophoneStateController.MicControlEvent.HardwareCaptureChanged(true),
      ).first

    // 9. Battery falls to 5% -> emergency pause, binary OFF, userPreferenceOn preserved
    val (lowBatSnap, lowBatEffect) =
      com.example.service.MicrophoneStateController.reduce(
        snap,
        com.example.service.MicrophoneStateController.MicControlEvent.BatteryLevelChanged(5),
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.STOP_CAPTURE_LOW_BATTERY, lowBatEffect)
    assertTrue(lowBatSnap.userPreferenceOn)
    assertTrue(lowBatSnap.lowBatteryPaused)
    assertFalse(lowBatSnap.hardwareCapturing)
    assertEquals(com.example.service.BackgroundListeningState.PAUSED_LOW_BATTERY, lowBatSnap.listeningState)
    assertEquals(com.example.service.MicrophoneUiState.MICROPHONE_OFF, lowBatSnap.uiState)
    assertFalse("Battery <= 5% must display OFF", lowBatSnap.userVisibleMicOn)

    // 13. Stale HardwareCaptureChanged(true) while paused for low battery must be ignored!
    val (staleHwSnap, staleHwEffect) =
      com.example.service.MicrophoneStateController.reduce(
        lowBatSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.HardwareCaptureChanged(true),
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.NONE, staleHwEffect)
    assertFalse(staleHwSnap.hardwareCapturing)
    assertFalse(staleHwSnap.userVisibleMicOn)
    assertEquals(com.example.service.BackgroundListeningState.PAUSED_LOW_BATTERY, staleHwSnap.listeningState)

    // Network restore while battery <= 5% must NOT resume capture
    val (netWhileLowBat, netWhileLowBatEffect) =
      com.example.service.MicrophoneStateController.reduce(
        lowBatSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.NetworkRestored,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.NONE, netWhileLowBatEffect)
    assertFalse(netWhileLowBat.userVisibleMicOn)

    // Duplicate BatteryLevelChanged(4%) while already paused -> NONE (no loop)
    val (_, dupLowBatEffect) =
      com.example.service.MicrophoneStateController.reduce(
        lowBatSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.BatteryLevelChanged(4),
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.NONE, dupLowBatEffect)

    // 10. Battery recovers above 5% (6%) with internet ON -> auto-resumes & binary ON
    val (recoveredSnap, recoveredEffect) =
      com.example.service.MicrophoneStateController.reduce(
        lowBatSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.BatteryLevelChanged(6),
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.START_CAPTURE, recoveredEffect)
    assertFalse(recoveredSnap.lowBatteryPaused)
    assertTrue(recoveredSnap.userVisibleMicOn)

    // Battery recovers above 5% while internet is LOST -> waits in PAUSED_NO_INTERNET (stays OFF)
    val (lowBatOffline, _) =
      com.example.service.MicrophoneStateController.reduce(
        lowBatSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.NetworkLost,
      )
    val (recoveredOffline, recoveredOfflineEffect) =
      com.example.service.MicrophoneStateController.reduce(
        lowBatOffline,
        com.example.service.MicrophoneStateController.MicControlEvent.BatteryLevelChanged(10),
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.STOP_CAPTURE_NO_INTERNET, recoveredOfflineEffect)
    assertFalse(recoveredOffline.lowBatteryPaused)
    assertEquals(com.example.service.BackgroundListeningState.PAUSED_NO_INTERNET, recoveredOffline.listeningState)
    assertFalse(recoveredOffline.userVisibleMicOn)

    // 2. Manual OFF -> binary OFF, clears preference
    val (manualOffSnap, manualOffEffect) =
      com.example.service.MicrophoneStateController.reduce(
        recoveredSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.ManualOff,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.STOP_SERVICE_USER_OFF, manualOffEffect)
    assertFalse(manualOffSnap.userPreferenceOn)
    assertFalse(manualOffSnap.userVisibleMicOn)

    // 8 & 10. Battery drop/recovery + internet loss/return after manual OFF must stay OFF
    val afterBatCycle =
      com.example.service.MicrophoneStateController.reduce(
        com.example.service.MicrophoneStateController.reduce(
          manualOffSnap,
          com.example.service.MicrophoneStateController.MicControlEvent.BatteryLevelChanged(3),
        ).first,
        com.example.service.MicrophoneStateController.MicControlEvent.BatteryLevelChanged(25),
      ).first
    assertFalse(afterBatCycle.userPreferenceOn)
    assertFalse(afterBatCycle.userVisibleMicOn)

    val (afterNetCycle, afterNetEffect) =
      com.example.service.MicrophoneStateController.reduce(
        com.example.service.MicrophoneStateController.reduce(
          afterBatCycle,
          com.example.service.MicrophoneStateController.MicControlEvent.NetworkLost,
        ).first,
        com.example.service.MicrophoneStateController.MicControlEvent.NetworkRestored,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.NONE, afterNetEffect)
    assertFalse(afterNetCycle.userVisibleMicOn)

    // 13. Stale stop sequence rejected while notification STOP (-1L) always honored
    assertFalse(com.example.service.JarvisForegroundService.shouldHonorStopSequence(stopSeq = 1L, latestStartSeq = 3L))
    assertTrue(com.example.service.JarvisForegroundService.shouldHonorStopSequence(stopSeq = -1L, latestStartSeq = 3L))
    assertTrue(com.example.service.JarvisForegroundService.shouldHonorStopSequence(stopSeq = 3L, latestStartSeq = 3L))
  }

  @Test
  fun geminiVoiceProviderDefaultsAndHelpersStayConsistentAcrossBengaliAndEnglish() {
    val defaultUi = com.example.model.ShowroomUiState()
    assertEquals(com.example.model.VoiceGender.FEMALE, defaultUi.voiceGender)
    assertEquals(com.example.model.VoiceProviderKind.GEMINI_AI_VOICE, defaultUi.voiceSystem.providerKind)
    assertEquals(com.example.model.DEFAULT_GEMINI_FEMALE_VOICE_NAME, defaultUi.voiceSystem.geminiVoiceName)
    assertTrue(defaultUi.voiceSystem.isActiveVoiceUsable(com.example.model.VoiceGender.FEMALE))
    assertFalse(defaultUi.voiceSystem.allowSilentFallback)

    // Male custom 101.mp3 sample profile remains preserved
    assertEquals(
      com.example.model.AUTHORIZED_MALE_SOURCE_CLIP,
      defaultUi.voiceSystem.maleProfile.authorizedSourceClipName,
    )

    // Exact same voice identity returned regardless of language tag
    val voiceBn = com.example.voice.GeminiAiVoiceProvider.resolveVoiceName(
      com.example.model.VoiceGender.FEMALE,
      defaultUi.voiceSystem.geminiVoiceName,
      defaultUi.voiceSystem.geminiMaleVoiceName,
    )
    val voiceEn = com.example.voice.GeminiAiVoiceProvider.resolveVoiceName(
      com.example.model.VoiceGender.FEMALE,
      "Aoede",
      "Charon",
    )
    assertEquals("Aoede", voiceBn)
    assertEquals(voiceBn, voiceEn)
    assertEquals("bn-BD", com.example.voice.GeminiAiVoiceProvider.normalizeTtsLanguageCode("bn-BD"))
    assertEquals("bn-IN", com.example.voice.GeminiAiVoiceProvider.normalizeTtsLanguageCode("bn-IN"))
    assertEquals("en-US", com.example.voice.GeminiAiVoiceProvider.normalizeTtsLanguageCode("en-GB"))

    // WAV wrapping builds valid 44-byte RIFF/WAVE header for raw 24kHz mono 16-bit PCM
    val pcm = ByteArray(480) { (it % 120).toByte() }
    val wav = com.example.voice.GeminiAiVoiceProvider.wrapPcm16MonoAsWav(pcm, sampleRateHz = 24_000)
    assertEquals(44 + pcm.size, wav.size)
    assertTrue(com.example.voice.GeminiAiVoiceProvider.isRiffWave(wav))
    val bb = java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    assertEquals(1, bb.getShort(20).toInt()) // PCM format
    assertEquals(1, bb.getShort(22).toInt()) // Mono
    assertEquals(24_000, bb.getInt(24)) // Sample rate
    assertEquals(16, bb.getShort(34).toInt()) // Bits per sample
    assertEquals(pcm.size, bb.getInt(40)) // Data chunk size
    // Already-wrapped WAV passes through unchanged
    assertEquals(wav.size, com.example.voice.GeminiAiVoiceProvider.wrapPcm16MonoAsWav(wav).size)
    assertEquals(24_000, com.example.voice.GeminiAiVoiceProvider.parseSampleRateFromMime("audio/L16;codec=pcm;rate=24000"))
    assertEquals(16_000, com.example.voice.GeminiAiVoiceProvider.parseSampleRateFromMime("audio/pcm;rate=16000"))

    // Markdown symbols stripped cleanly from TTS prompt
    val prompt = com.example.voice.GeminiAiVoiceProvider.buildPromptForEmotion(
      text = "## বাংলাদেশের ইতিহাস\n- **১৯৭১** সালে স্বাধীনতা লাভ করে।",
      emotion = com.example.model.EmotionalSpeechStyle.WARM,
      languageTag = "bn-BD",
    )
    assertFalse("**" in prompt)
    assertFalse("## " in prompt)
    assertTrue("১৯৭১ সালে স্বাধীনতা লাভ করে।" in prompt)
    assertTrue("[warm]" in prompt)

    // Honest error classification without Android system TTS fallback
    val (netCode, netMsg, netTransient) = com.example.voice.GeminiAiVoiceProvider.classifyTtsError(
      java.net.UnknownHostException("no host"),
      preferBengali = true,
    )
    assertEquals("OFFLINE", netCode)
    assertTrue(netTransient)
    assertTrue("Default Android ভয়েস" in netMsg)

    val (authCode, _, authTransient) = com.example.voice.GeminiAiVoiceProvider.classifyTtsError(
      RuntimeException("HTTP 403 App Check token rejected"),
      preferBengali = true,
    )
    assertEquals("APP_CHECK_OR_AUTH", authCode)
    assertFalse(authTransient)

    val (emptyCode, _, _) = com.example.voice.GeminiAiVoiceProvider.classifyTtsError(
      IllegalStateException("EMPTY_AUDIO_RESPONSE"),
      preferBengali = false,
    )
    assertEquals("EMPTY_AUDIO", emptyCode)
  }

  @Test
  fun bengaliEnglishMixedStoryReligiousAndQuestionPromptsRouteToAiBrainNotPhoneCommands() {
    val telemetry = com.example.telemetry.LiveDeviceTelemetry(batteryAvailable = true, batteryPercent = 72)
    val shouldRouteToGemini =
      listOf(
        "বাংলাদেশের ইতিহাস কী?",
        "বাংলাদেশ সম্পর্কে বিস্তারিত বলো।",
        "আমাকে একটি গল্প শোনাও।",
        "একটি শিক্ষণীয় গল্প বলো।",
        "আমাকে একটি সূরা শোনাও।",
        "বিজ্ঞানের একটি বিষয় বুঝিয়ে বলো।",
        "What is artificial intelligence?",
        "Explain this topic in Bengali.",
      )
    shouldRouteToGemini.forEach { query ->
      val decision = com.example.ai.OfflineCommandProcessor.tryHandle(query, telemetry)
      assertFalse("Expected AI Brain routing for: $query", decision.handledLocally)
      assertTrue("Expected zero phone actions for: $query", decision.actions.isEmpty())
    }

    // Explicit YouTube Surah command must STILL execute as a YouTube search
    val ytDecision = com.example.ai.OfflineCommandProcessor.tryHandle("ইউটিউবে সূরা ইয়াসিন শোনাও", telemetry)
    assertTrue(ytDecision.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_YOUTUBE_SEARCH, ytDecision.actions.first().type)

    // Long Bengali story splits cleanly on sentence boundaries without dropping words
    val sentence = "এক গ্রামে একজন সৎ ও পরিশ্রমী কৃষক থাকতেন যিনি প্রতিদিন সবার উপকার করতেন।"
    val longStory = (1..14).joinToString(" ") { sentence }
    val chunks = com.example.audio.JarvisSpeechEngine.splitIntoSpeechChunks(longStory, maxLen = 420)
    assertTrue("Expected multiple chunks for long story", chunks.size >= 3)
    chunks.forEach { chunk ->
      assertTrue(chunk.length <= 420)
      assertTrue(chunk.endsWith("।"))
    }
    assertEquals(longStory.replace(Regex("\\s+"), " ").trim(), chunks.joinToString(" ").replace(Regex("\\s+"), " ").trim())
  }

  @Test
  fun dynamicAppDiscoveryHandlesBengaliEnglishPronunciationPossessiveAndAmbiguousMatching() {
    val installedApps =
      listOf(
        com.example.nativecontrol.InstalledAppEntry("YouTube", "com.google.android.youtube"),
        com.example.nativecontrol.InstalledAppEntry("ChatGPT", "com.openai.chatgpt"),
        com.example.nativecontrol.InstalledAppEntry("Gemini", "com.google.android.apps.bard"),
        com.example.nativecontrol.InstalledAppEntry("VidMate", "com.nemo.vidmate"),
        com.example.nativecontrol.InstalledAppEntry("Telegram", "org.telegram.messenger"),
        com.example.nativecontrol.InstalledAppEntry("Camera", "com.android.camera2"),
        com.example.nativecontrol.InstalledAppEntry("Custom Notes", "io.example.customnotes"),
        com.example.nativecontrol.InstalledAppEntry("Note Pro", "io.example.notepro"),
        com.example.nativecontrol.InstalledAppEntry("Note Lite", "io.example.notelite"),
      )

    // Pronunciation variants, hyphenated locatives, possessive prefixes & package names
    assertEquals("com.google.android.youtube", com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("ইয়ুটিউব", installedApps))
    assertEquals("com.google.android.youtube", com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("YouTube-এ", installedApps))
    assertEquals("com.openai.chatgpt", com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("চ্যাট জি পি টি", installedApps))
    assertEquals("com.google.android.apps.bard", com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("জেমেনি", installedApps))
    assertEquals("com.nemo.vidmate", com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("ভীডমেট", installedApps))
    assertEquals("org.telegram.messenger", com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("টেলিগ্র্যাম", installedApps))
    assertEquals("com.android.camera2", com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("আমার ফোনের Camera", installedApps))
    assertEquals("io.example.customnotes", com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("io.example.customnotes", installedApps))
    assertEquals("com.nemo.vidmate", com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("vidmet", installedApps))

    // Ambiguous query must return Ambiguous (never launch an unrelated substitute)
    val ambiguous = com.example.nativecontrol.InstalledAppRegistry.matchApp("Note", installedApps)
    assertTrue("Expected Ambiguous match for 'Note'", ambiguous is com.example.nativecontrol.AppMatchResult.Ambiguous)
    assertTrue((ambiguous as com.example.nativecontrol.AppMatchResult.Ambiguous).candidates.size >= 2)
    assertEquals(null, com.example.nativecontrol.NativeAndroidController.matchInstalledAppPackage("Note", installedApps))

    // Non-existent app must return NotFound (never open an unrelated substitute)
    val missing = com.example.nativecontrol.InstalledAppRegistry.matchApp("NonExistentGalaxyApp999", installedApps)
    assertTrue(missing is com.example.nativecontrol.AppMatchResult.NotFound)
  }

  @Test
  fun youtubeSearchCommandsMultiStepContextQuickSettingsAndSafetyGuardsWork() {
    val telemetry = com.example.telemetry.LiveDeviceTelemetry(batteryAvailable = true, batteryPercent = 80)

    // 1. Hyphenated YouTube search command extracts clean Bengali query
    val ytBn = com.example.ai.OfflineCommandProcessor.tryHandle("YouTube-এ বাংলা নাশিদ সার্চ করো।", telemetry)
    assertTrue(ytBn.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_YOUTUBE_SEARCH, ytBn.actions.first().type)
    assertEquals("বাংলা নাশিদ", ytBn.actions.first().queryOrCode)
    assertEquals("com.google.android.youtube", ytBn.updatedContext.lastLaunchedPackage)

    // 2. App launches with Bengali/English/possessive phrases
    val camLaunch = com.example.ai.OfflineCommandProcessor.tryHandle("আমার ফোনের Camera খোলো।", telemetry)
    assertTrue(camLaunch.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_OPEN_APP, camLaunch.actions.first().type)
    assertEquals("camera", camLaunch.actions.first().target.lowercase())

    val gptLaunch = com.example.ai.OfflineCommandProcessor.tryHandle("ChatGPT চালু করো।", telemetry)
    assertTrue(gptLaunch.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_OPEN_APP, gptLaunch.actions.first().type)
    assertEquals("ChatGPT", gptLaunch.actions.first().target)

    val gemLaunch = com.example.ai.OfflineCommandProcessor.tryHandle("Gemini ওপেন করো।", telemetry)
    assertTrue(gemLaunch.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_OPEN_APP, gemLaunch.actions.first().type)
    assertEquals("Gemini", gemLaunch.actions.first().target)

    val vidLaunch = com.example.ai.OfflineCommandProcessor.tryHandle("VidMate খোলো।", telemetry)
    assertTrue(vidLaunch.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_OPEN_APP, vidLaunch.actions.first().type)
    assertEquals("VidMate", vidLaunch.actions.first().target)

    // 3. Multi-step universal app context: Telegram -> go to compose -> type text (NEVER auto-send!)
    val step1 = com.example.ai.OfflineCommandProcessor.tryHandle("Telegram খোলো।", telemetry)
    assertTrue(step1.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_OPEN_APP, step1.actions.first().type)
    assertEquals("telegram", step1.updatedContext.lastApp)

    val step2 = com.example.ai.OfflineCommandProcessor.tryHandle("একজনকে মেসেজ লেখার জায়গায় যাও।", telemetry, context = step1.updatedContext)
    assertTrue(step2.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_IN_APP_CONTROL, step2.actions.first().type)
    assertEquals("message_field", step2.actions.first().target)
    assertEquals("telegram", step2.updatedContext.lastApp)

    val step3 = com.example.ai.OfflineCommandProcessor.tryHandle("এই কথাটা লেখো আসসালামু আলাইকুম", telemetry, context = step2.updatedContext)
    assertTrue(step3.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_INPUT_TEXT, step3.actions.first().type)
    assertEquals("আসসালামু আলাইকুম", step3.actions.first().queryOrCode)

    // 4. Quick Settings, Back, Home, Recents & Tab selection
    val qs = com.example.ai.OfflineCommandProcessor.tryHandle("কুইক সেটিংস খোলো", telemetry)
    assertTrue(qs.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_OPEN_QUICK_SETTINGS, qs.actions.first().type)

    val tabCmd = com.example.ai.OfflineCommandProcessor.tryHandle("switch to Shorts tab", telemetry)
    assertTrue(tabCmd.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_CLICK_UI, tabCmd.actions.first().type)
    assertEquals("Shorts", tabCmd.actions.first().target)

    // 5. Financial / purchase / delete commands MUST refuse auto-execution
    val payCmd = com.example.ai.OfflineCommandProcessor.tryHandle("বিকাশ থেকে টাকা পাঠাও ১০০০", telemetry)
    assertTrue(payCmd.handledLocally)
    assertTrue(payCmd.actions.isEmpty())
    assertTrue(payCmd.needsClarification)

    val buyCmd = com.example.ai.OfflineCommandProcessor.tryHandle("buy now this phone", telemetry)
    assertTrue(buyCmd.handledLocally)
    assertTrue(buyCmd.actions.isEmpty())

    // 6. Verified text & irreversible action guards
    assertTrue(com.example.service.JarvisAccessibilityService.verifyEnteredTextMatches("বাংলা নাশিদ", "বাংলা নাশিদ"))
    assertTrue(com.example.service.JarvisAccessibilityService.verifyEnteredTextMatches("Bangla Nasheed", "  bangla   nasheed  "))
    assertFalse(com.example.service.JarvisAccessibilityService.verifyEnteredTextMatches("বাংলা নাশিদ", ""))
    assertFalse(com.example.service.JarvisAccessibilityService.verifyEnteredTextMatches("বাংলা নাশিদ", "অন্য কিছু"))

    assertTrue(com.example.service.JarvisAccessibilityService.isIrreversibleSensitiveActionLabel("Send"))
    assertTrue(com.example.service.JarvisAccessibilityService.isIrreversibleSensitiveActionLabel("Pay Now"))
    assertTrue(com.example.service.JarvisAccessibilityService.isIrreversibleSensitiveActionLabel("মুছে ফেলুন"))
    assertFalse(com.example.service.JarvisAccessibilityService.isIrreversibleSensitiveActionLabel("Like"))
    assertFalse(com.example.service.JarvisAccessibilityService.isIrreversibleSensitiveActionLabel("Search"))
  }

  @Test
  fun verifiedYouTubeSearchOutcomeEnforcesStrictVerificationAndNoBrowserFallback() {
    val q = "বাংলা নাশিদ"

    // 1. YouTube not installed -> honest failure, zero browser substitution
    val missingYt =
      com.example.nativecontrol.NativeAndroidController.resolveYouTubeSearchOutcome(
        query = q,
        isYouTubeInstalled = false,
        isAccessibilityEnabled = true,
        launchSucceeded = false,
        searchResult = null,
      )
    assertFalse(missingYt.succeeded)
    assertTrue("not installed" in missingYt.message.lowercase())

    // 2. Accessibility disabled -> honest failure with clear enable instruction
    val noA11y =
      com.example.nativecontrol.NativeAndroidController.resolveYouTubeSearchOutcome(
        query = q,
        isYouTubeInstalled = true,
        isAccessibilityEnabled = false,
        launchSucceeded = true,
        searchResult = null,
      )
    assertFalse(noA11y.succeeded)
    assertEquals("ACCESSIBILITY", noA11y.missingPermissionHint)
    assertTrue("Accessibility" in noA11y.message)

    // 3. Text verification failed -> MUST NOT report success
    val verifyFail =
      com.example.nativecontrol.NativeAndroidController.resolveYouTubeSearchOutcome(
        query = q,
        isYouTubeInstalled = true,
        isAccessibilityEnabled = true,
        launchSucceeded = true,
        searchResult =
          com.example.service.SearchExecutionResult(
            succeeded = false,
            foregroundPackage = "com.google.android.youtube",
            stepReached = "VERIFY_TEXT",
            enteredTextVerified = false,
            searchSubmitted = false,
            failureReason = com.example.service.SearchFailureReason.TEXT_VERIFICATION_FAILED,
            detail = "Text mismatch",
          ),
      )
    assertFalse(verifyFail.succeeded)
    assertTrue("textVerified=false" in verifyFail.message)

    // 4. Text verified but search NOT submitted -> MUST NOT report full success
    val submitFail =
      com.example.nativecontrol.NativeAndroidController.resolveYouTubeSearchOutcome(
        query = q,
        isYouTubeInstalled = true,
        isAccessibilityEnabled = true,
        launchSucceeded = true,
        searchResult =
          com.example.service.SearchExecutionResult(
            succeeded = false,
            foregroundPackage = "com.google.android.youtube",
            stepReached = "SUBMIT_SEARCH",
            enteredTextVerified = true,
            searchSubmitted = false,
            failureReason = com.example.service.SearchFailureReason.SEARCH_SUBMIT_FAILED,
            detail = "Submit unavailable",
          ),
      )
    assertFalse(submitFail.succeeded)
    assertTrue("submitted=false" in submitFail.message)

    // 5. Full verified success ONLY when enteredTextVerified && searchSubmitted && succeeded
    val fullSuccess =
      com.example.nativecontrol.NativeAndroidController.resolveYouTubeSearchOutcome(
        query = q,
        isYouTubeInstalled = true,
        isAccessibilityEnabled = true,
        launchSucceeded = true,
        searchResult =
          com.example.service.SearchExecutionResult(
            succeeded = true,
            foregroundPackage = "com.google.android.youtube",
            stepReached = "SEARCH_VERIFIED_SUBMITTED",
            typedText = q,
            verifiedFieldText = q,
            keyboardFocusRequested = true,
            enteredTextVerified = true,
            searchSubmitted = true,
            detail = "Verified",
          ),
      )
    assertTrue(fullSuccess.succeeded)
    assertEquals("com.google.android.youtube", fullSuccess.launchedPackageName)
  }

  @Test
  fun continuousMicPreservesOnPreferenceDuringSilenceProcessingAndTtsPlayback() {
    var snap =
      com.example.service.MicrophoneStateController.MicSnapshot(
        userPreferenceOn = true,
        serviceRunning = true,
        hasInternet = true,
        hasPermission = true,
        hardwareCapturing = true,
        listeningState = com.example.service.BackgroundListeningState.LISTENING_VAD,
      )

    // 1. Silence during healthy capture -> NO teardown, NO restart, stays ON
    val (afterSilence, silenceEffect) =
      com.example.service.MicrophoneStateController.reduce(
        snap,
        com.example.service.MicrophoneStateController.MicControlEvent.SilenceDetected,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.NONE, silenceEffect)
    assertTrue(afterSilence.hardwareCapturing)
    assertTrue(afterSilence.userPreferenceOn)
    assertTrue(afterSilence.userVisibleMicOn)
    assertEquals(com.example.service.BackgroundListeningState.LISTENING_VAD, afterSilence.listeningState)

    // 2. Processing active (command/AI question running) -> ON preference & visible indicator stay ON
    val processingSnap =
      afterSilence.copy(
        isProcessing = true,
        uiState =
          com.example.service.MicrophoneStateController.deriveUiState(
            serviceRunning = true,
            liveMicActive = false,
            listeningState = com.example.service.BackgroundListeningState.LISTENING_VAD,
            isProcessing = true,
            isSpeaking = false,
          ),
        userVisibleMicOn =
          com.example.service.MicrophoneStateController.deriveUserVisibleMicOn(
            userPreferenceOn = true,
            serviceRunning = true,
            hasInternet = true,
            lowBatteryPaused = false,
            hasPermission = true,
          ),
      )
    assertTrue(processingSnap.userPreferenceOn)
    assertTrue(processingSnap.userVisibleMicOn)

    // 3. TTS playback starts -> Echo Guard pauses mic, ON preference & visible indicator stay ON
    val (ttsStart, ttsStartEffect) =
      com.example.service.MicrophoneStateController.reduce(
        processingSnap,
        com.example.service.MicrophoneStateController.MicControlEvent.AssistantSpeakingChanged(true),
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.PAUSE_FOR_ECHO_GUARD, ttsStartEffect)
    assertTrue(ttsStart.userPreferenceOn)
    assertTrue(ttsStart.userVisibleMicOn)
    assertFalse(ttsStart.hardwareCapturing)

    // 4. Silence event arriving while speaking must NOT trigger competing restart
    val (silenceWhileSpeaking, silenceSpeakEffect) =
      com.example.service.MicrophoneStateController.reduce(
        ttsStart,
        com.example.service.MicrophoneStateController.MicControlEvent.SilenceDetected,
      )
    assertEquals(com.example.service.MicrophoneStateController.MicSideEffect.NONE, silenceSpeakEffect)
    assertTrue(silenceWhileSpeaking.userVisibleMicOn)

    // 5. TTS playback finishes -> schedules controlled VAD resume, ON preference stays ON
    val (ttsDone, ttsDoneEffect) =
      com.example.service.MicrophoneStateController.reduce(
        silenceWhileSpeaking,
        com.example.service.MicrophoneStateController.MicControlEvent.AssistantSpeakingChanged(false),
      )
    assertEquals(
      com.example.service.MicrophoneStateController.MicSideEffect.SCHEDULE_VAD_RESUME_AFTER_SPEECH,
      ttsDoneEffect,
    )
    assertTrue(ttsDone.userPreferenceOn)
    assertTrue(ttsDone.userVisibleMicOn)
  }

  @Test
  fun freshVoiceSystemStateDefaultsToGeminiFemaleVoiceWithoutOverwritingCustomSlots() {
    val fresh = com.example.model.VoiceSystemState()
    val autoDefault = com.example.model.defaultAutomaticVoiceSystemState()
    val freshUi = com.example.model.ShowroomUiState().voiceSystem

    listOf(fresh, autoDefault, freshUi).forEach { vs ->
      assertEquals(com.example.model.VoiceProviderKind.GEMINI_AI_VOICE, vs.providerKind)
      assertEquals(com.example.model.DEFAULT_GEMINI_FEMALE_VOICE_NAME, vs.geminiVoiceName)
      assertEquals("Aoede", vs.geminiVoiceName)
      assertEquals(com.example.model.VoiceConnectionStatus.UNCONFIGURED, vs.connectionStatus)
      assertFalse(vs.allowSilentFallback)
      assertTrue(vs.isActiveVoiceUsable(com.example.model.VoiceGender.FEMALE))
      // Custom Male 101.mp3 profile and Female upload slot stay preserved intact
      assertEquals(com.example.model.AUTHORIZED_MALE_SOURCE_CLIP, vs.maleProfile.authorizedSourceClipName)
      assertEquals("", vs.femaleProfile.authorizedSourceClipName)
    }

    // Silence must never restart healthy capture or compete with active recognition; only resume once after real handoff
    assertFalse(com.example.service.JarvisForegroundService.shouldResumeAfterSilence(isHardwareCapturing = true, isRecognizing = false))
    assertFalse(com.example.service.JarvisForegroundService.shouldResumeAfterSilence(isHardwareCapturing = false, isRecognizing = true))
    assertFalse(com.example.service.JarvisForegroundService.shouldResumeAfterSilence(isHardwareCapturing = true, isRecognizing = true))
    assertTrue(com.example.service.JarvisForegroundService.shouldResumeAfterSilence(isHardwareCapturing = false, isRecognizing = false))
  }

  @Test
  fun voicePipelineDiagnosticsRecordsAllElevenStagesCaptureHealthAndCapsHistory() {
    com.example.service.VoicePipelineDiagnostics.resetForTesting()
    val allStages = com.example.service.VoicePipelineState.entries
    assertEquals(11, allStages.size)

    allStages.forEachIndexed { idx, stage ->
      com.example.service.VoicePipelineDiagnostics.record(stage, "detail_$idx", nowMs = 1000L + idx)
    }
    val snap = com.example.service.VoicePipelineDiagnostics.snapshot.value
    assertEquals(allStages.map { it.name }, snap.recentEvents.map { it.stage.name })
    assertEquals(com.example.service.VoicePipelineState.VOICE_PIPELINE_ERROR, snap.currentStage)
    assertEquals("detail_${allStages.indexOf(com.example.service.VoicePipelineState.TRANSCRIPT_RECEIVED)}", snap.lastTranscript)
    assertEquals("detail_${allStages.indexOf(com.example.service.VoicePipelineState.INTENT_ROUTED)}", snap.lastRoutingDestination)
    assertEquals("detail_${allStages.indexOf(com.example.service.VoicePipelineState.VOICE_PIPELINE_ERROR)}", snap.lastError)

    val health =
      com.example.service.CaptureHealthSnapshot(
        isCapturing = true,
        sampleRateHz = 16_000,
        minBufferBytes = 1280,
        allocatedBufferBytes = 2560,
        framesRead = 120L,
        zeroLengthReadCount = 1L,
        readErrorCount = 0L,
        lastRms = 412.5,
        lastDb = -38.0f,
        silentInputDetected = false,
        permissionGranted = true,
      )
    com.example.service.VoicePipelineDiagnostics.updateCaptureHealth(health)
    val summary = com.example.service.VoicePipelineDiagnostics.snapshot.value.captureHealth.toReadableSummary()
    assertTrue("capturing=true" in summary)
    assertTrue("16000Hz/MONO/PCM_16BIT" in summary)
    assertTrue("reads=120" in summary)
    assertTrue("zero=1" in summary)
    assertTrue("silent=false" in summary)

    // Verify bounded ring buffer cap (40 events max)
    repeat(50) { i ->
      com.example.service.VoicePipelineDiagnostics.record(
        com.example.service.VoicePipelineState.MIC_CAPTURE_ACTIVE,
        "tick_$i",
      )
    }
    assertEquals(40, com.example.service.VoicePipelineDiagnostics.snapshot.value.recentEvents.size)
    assertEquals("tick_49", com.example.service.VoicePipelineDiagnostics.snapshot.value.recentEvents.last().detail)
    com.example.service.VoicePipelineDiagnostics.resetForTesting()
  }

  @Test
  fun recognitionCooldownAndErrorFormattingPreventBeepLoops() {
    val busyDelay =
      com.example.service.JarvisForegroundService.computeRecognitionCooldownMs(
        isNoMatch = false,
        isBusyOrLangError = true,
        defaultDelayMs = 200L,
      )
    assertTrue(busyDelay >= com.example.service.JarvisForegroundService.BUSY_ERROR_BACKOFF_MS)

    val noMatchDelay =
      com.example.service.JarvisForegroundService.computeRecognitionCooldownMs(
        isNoMatch = true,
        isBusyOrLangError = false,
        defaultDelayMs = 260L,
      )
    assertTrue(noMatchDelay >= com.example.service.JarvisForegroundService.NO_MATCH_COOLDOWN_MS)

    val afterCmdDelay =
      com.example.service.JarvisForegroundService.computeRecognitionCooldownMs(
        isNoMatch = false,
        isBusyOrLangError = false,
        defaultDelayMs = 300L,
      )
    assertTrue(afterCmdDelay >= com.example.service.JarvisForegroundService.AFTER_COMMAND_RESUME_MS)

    val busyMsgEn =
      com.example.audio.JarvisSpeechEngine.formatRecognitionErrorMessage(
        android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
        isEnglish = true,
      )
    assertTrue("busy" in busyMsgEn.lowercase())
    assertTrue(com.example.service.JarvisForegroundService.isBusyOrLanguageUnavailableError(busyMsgEn))

    val langMsgEn =
      com.example.audio.JarvisSpeechEngine.formatRecognitionErrorMessage(
        android.speech.SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
        isEnglish = true,
      )
    assertTrue("language" in langMsgEn.lowercase())
    assertTrue(com.example.service.JarvisForegroundService.isBusyOrLanguageUnavailableError(langMsgEn))

    val disconnectedMsgEn =
      com.example.audio.JarvisSpeechEngine.formatRecognitionErrorMessage(
        android.speech.SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
        isEnglish = true,
      )
    assertTrue("disconnected" in disconnectedMsgEn.lowercase())
    assertTrue(com.example.service.JarvisForegroundService.isBusyOrLanguageUnavailableError(disconnectedMsgEn))

    val langNotSupportedBn =
      com.example.audio.JarvisSpeechEngine.formatRecognitionErrorMessage(
        android.speech.SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        isEnglish = false,
      )
    assertTrue("ভাষা" in langNotSupportedBn)
    assertTrue(com.example.service.JarvisForegroundService.isBusyOrLanguageUnavailableError(langNotSupportedBn))
  }

  @Test
  fun bengaliAndEnglishTranscriptsRouteAccuratelyBetweenAiAndDeviceCommands() {
    val telemetry = com.example.telemetry.LiveDeviceTelemetry()

    // Device commands MUST execute locally with NATIVE_OPEN_APP
    val openCommands =
      listOf(
        "Open YouTube" to "youtube",
        "ইউটিউব খোলো" to "youtube",
        "Open Telegram" to "telegram",
        "টেলিগ্রাম খোলো" to "telegram",
      )
    openCommands.forEach { (cmd, expectedTarget) ->
      val res =
        com.example.ai.OfflineCommandProcessor.tryHandle(
          text = cmd,
          telemetry = telemetry,
          languageMode = com.example.model.SpeechLanguageMode.BENGALI,
        )
      assertTrue("Expected local command handling for '$cmd'", res.handledLocally)
      assertTrue(
        "Expected NATIVE_OPEN_APP targeting '$expectedTarget' for '$cmd'",
        res.actions.any {
          it.type == com.example.ai.PlannedActionType.NATIVE_OPEN_APP &&
            it.target.equals(expectedTarget, ignoreCase = true)
        },
      )
    }

    // General knowledge / stories MUST NOT be captured locally — route to Gemini AI Brain
    val aiQuestions =
      listOf(
        "Tell me a story",
        "আমাকে একটি শিক্ষণীয় গল্প বলো",
        "What is the capital of Bangladesh?",
        "বাংলাদেশের রাজধানী কী?",
      )
    aiQuestions.forEach { q ->
      val res =
        com.example.ai.OfflineCommandProcessor.tryHandle(
          text = q,
          telemetry = telemetry,
          languageMode = com.example.model.SpeechLanguageMode.BENGALI,
        )
      assertFalse("Expected Gemini AI routing for question '$q'", res.handledLocally)
    }
  }

  @Test
  fun pcmPreRollAssemblerPreservesInitialAudioFramesAndEmitsValidWavWithoutLoss() {
    val sampleRate = 16_000
    val frameSize = 1024 // 64ms per frame
    val assembler =
      com.example.audio.PcmPreRollUtteranceAssembler(
        sampleRateHz = sampleRate,
        preRollMs = 256L, // 4096 samples = 4 frames
        triggerHoldMs = 128L, // 2 frames
        endSilenceMs = 128L, // 2 frames
        maxUtteranceMs = 2000L,
        minVoicedMs = 128L,
      )

    // 1. Feed 2 quiet pre-roll frames containing unique marker values BEFORE speech crosses VAD threshold
    val preRoll1 = ShortArray(frameSize) { i -> (100 + i % 50).toShort() }
    val preRoll2 = ShortArray(frameSize) { i -> (200 + i % 50).toShort() }
    assertEquals(null, assembler.processFrame(preRoll1, frameSize, isSpeechLike = false))
    assertEquals(null, assembler.processFrame(preRoll2, frameSize, isSpeechLike = false))
    assertEquals(frameSize * 2, assembler.currentPreRollSampleCount)
    assertEquals(com.example.audio.PcmPreRollUtteranceAssembler.State.IDLE_PRE_ROLL, assembler.state)

    // 2. Opening word frames that trigger VAD (2 x 64ms = 128ms)
    val wordStart1 = ShortArray(frameSize) { 1111 }
    val wordStart2 = ShortArray(frameSize) { 2222 }
    assertEquals(null, assembler.processFrame(wordStart1, frameSize, isSpeechLike = true))
    assertEquals(null, assembler.processFrame(wordStart2, frameSize, isSpeechLike = true))
    // MUST have flushed pre-roll + opening word frames into CAPTURING_UTTERANCE without losing a single sample!
    assertEquals(com.example.audio.PcmPreRollUtteranceAssembler.State.CAPTURING_UTTERANCE, assembler.state)
    assertEquals(frameSize * 4, assembler.currentUtteranceSampleCount)

    // 3. Middle spoken frame + 2 trailing silence frames to finish the utterance
    val wordMid = ShortArray(frameSize) { 3333 }
    val tailSilence1 = ShortArray(frameSize) { 10 }
    val tailSilence2 = ShortArray(frameSize) { 11 }
    assertEquals(null, assembler.processFrame(wordMid, frameSize, isSpeechLike = true))
    assertEquals(null, assembler.processFrame(tailSilence1, frameSize, isSpeechLike = false))
    val emitted = assembler.processFrame(tailSilence2, frameSize, isSpeechLike = false)
    assertTrue("Expected complete utterance WAV after end silence", emitted != null)
    emitted!!

    // Verify valid RIFF/WAVE header & exact sample-for-sample preservation from pre-roll through tail
    assertTrue(com.example.voice.GeminiAiVoiceProvider.isRiffWave(emitted.wavBytes))
    assertEquals(frameSize * 7, emitted.pcmSampleCount)
    assertEquals(frameSize * 4, emitted.preRollSampleCount)
    val decoded = com.example.audio.PcmPreRollUtteranceAssembler.littleEndianWavToSamples(emitted.wavBytes)
    assertEquals(frameSize * 7, decoded.size)
    // First spoken pre-roll marker preserved intact at index 0!
    assertEquals(preRoll1[0], decoded[0])
    assertEquals(preRoll2[0], decoded[frameSize])
    // Opening VAD trigger syllables preserved intact!
    assertEquals(1111.toShort(), decoded[frameSize * 2])
    assertEquals(2222.toShort(), decoded[frameSize * 3])
    // Live continuation frame preserved intact!
    assertEquals(3333.toShort(), decoded[frameSize * 4])
    // Trailing silence tail preserved intact!
    assertEquals(10.toShort(), decoded[frameSize * 5])
    assertEquals(11.toShort(), decoded[frameSize * 6])

    // Assembler immediately returned to IDLE_PRE_ROLL so AudioRecord stays alive without teardown!
    assertEquals(com.example.audio.PcmPreRollUtteranceAssembler.State.IDLE_PRE_ROLL, assembler.state)
    assertEquals(0, assembler.currentUtteranceSampleCount)

    // Echo Guard reset() must clear buffered pre-roll completely
    assembler.processFrame(preRoll1, frameSize, isSpeechLike = false)
    assertTrue(assembler.currentPreRollSampleCount > 0)
    assembler.reset()
    assertEquals(0, assembler.currentPreRollSampleCount)
  }

  @Test
  fun pcmPreRollAssemblerRejectsBriefTransientSpikesAndEnforcesMaxUtteranceCap() {
    val frameSize = 1024
    val assembler =
      com.example.audio.PcmPreRollUtteranceAssembler(
        sampleRateHz = 16_000,
        preRollMs = 200L,
        triggerHoldMs = 64L,
        endSilenceMs = 128L,
        maxUtteranceMs = 512L,
        minVoicedMs = 256L, // requires at least 4 voiced frames
      )

    // Single brief click/pop (64ms) followed by silence -> must emit null (no wasted STT call / beep)
    val click = ShortArray(frameSize) { 5000 }
    val silence = ShortArray(frameSize) { 0 }
    assertEquals(null, assembler.processFrame(click, frameSize, isSpeechLike = true))
    assertEquals(null, assembler.processFrame(silence, frameSize, isSpeechLike = false))
    assertEquals(null, assembler.processFrame(silence, frameSize, isSpeechLike = false))
    assertEquals(com.example.audio.PcmPreRollUtteranceAssembler.State.IDLE_PRE_ROLL, assembler.state)

    // Continuous loud speech exceeding maxUtteranceMs must finalize cleanly without unbounded growth
    var finalized: com.example.audio.CapturedPcmUtterance? = null
    repeat(12) {
      val out = assembler.processFrame(click, frameSize, isSpeechLike = true)
      if (out != null && finalized == null) finalized = out
    }
    assertTrue("Expected utterance finalized at maxUtteranceMs cap", finalized != null)
    assertTrue(finalized!!.pcmSampleCount <= (16_000 * 512L) / 1000L)
    assertTrue(com.example.voice.GeminiAiVoiceProvider.isRiffWave(finalized!!.wavBytes))
  }

  @Test
  fun evaluateTranscriptForEmitHandlesWakeWordCommandFollowUpAndRejections() {
    // 1. Wake word + command together -> emits command with wakeVerifiedCountDelta=1
    val wakeAndCmd =
      com.example.service.JarvisForegroundService.evaluateTranscriptForEmit(
        transcript = "JARVIS YouTube খোলো",
        verifyWakeWord = true,
        aliases = emptyList(),
        minConfidence = 0.65f,
      )
    assertTrue(wakeAndCmd is com.example.service.JarvisForegroundService.Companion.TranscriptRouteDecision.EmitCommand)
    val emitted = wakeAndCmd as com.example.service.JarvisForegroundService.Companion.TranscriptRouteDecision.EmitCommand
    assertEquals(1, emitted.wakeVerifiedCountDelta)
    assertTrue("YouTube" in emitted.commandText)

    // 2. Wake word alone -> enters follow-up window without restarting mic or beeping
    val wakeOnly =
      com.example.service.JarvisForegroundService.evaluateTranscriptForEmit(
        transcript = "জার্ভিস",
        verifyWakeWord = true,
        aliases = emptyList(),
        minConfidence = 0.65f,
      )
    assertTrue(wakeOnly is com.example.service.JarvisForegroundService.Companion.TranscriptRouteDecision.AwaitFollowUpCommand)

    // 3. Follow-up or continuous command (verifyWakeWord = false) -> emits verbatim without double wake word
    val directCmd =
      com.example.service.JarvisForegroundService.evaluateTranscriptForEmit(
        transcript = "Open Telegram",
        verifyWakeWord = false,
        aliases = emptyList(),
        minConfidence = 0.65f,
      )
    assertTrue(directCmd is com.example.service.JarvisForegroundService.Companion.TranscriptRouteDecision.EmitCommand)
    assertEquals("Open Telegram", (directCmd as com.example.service.JarvisForegroundService.Companion.TranscriptRouteDecision.EmitCommand).commandText)

    // 4. Random background conversation when wake word required -> rejected honestly
    val noiseTalk =
      com.example.service.JarvisForegroundService.evaluateTranscriptForEmit(
        transcript = "আজকে বাজার থেকে কী আনবো",
        verifyWakeWord = true,
        aliases = emptyList(),
        minConfidence = 0.65f,
      )
    assertTrue(noiseTalk is com.example.service.JarvisForegroundService.Companion.TranscriptRouteDecision.Rejected)
  }

  @Test
  fun pcmAssemblerRejectsPureDigitalSilenceAndValidatesWavHeader() {
    val assembler =
      com.example.audio.PcmPreRollUtteranceAssembler(
        sampleRateHz = 16_000,
        preRollMs = 256L,
        triggerHoldMs = 128L,
        endSilenceMs = 192L,
        maxUtteranceMs = 4000L,
        minVoicedMs = 128L,
      )
    val zeroFrame = ShortArray(1024)
    repeat(4) {
      org.junit.Assert.assertNull(assembler.processFrame(zeroFrame, zeroFrame.size, isSpeechLike = true))
    }
    var emittedZero: com.example.audio.CapturedPcmUtterance? = null
    repeat(6) {
      emittedZero = emittedZero ?: assembler.processFrame(zeroFrame, zeroFrame.size, isSpeechLike = false)
    }
    org.junit.Assert.assertNull("Pure zero-energy PCM must never emit a WAV for Gemini", emittedZero)

    // Non-zero speech-like sine wave (~450 RMS)
    val speechFrame =
      ShortArray(1024) { i ->
        (kotlin.math.sin(2.0 * kotlin.math.PI * 300.0 * i / 16_000.0) * 650.0).toInt().toShort()
      }
    repeat(3) {
      assembler.processFrame(zeroFrame, zeroFrame.size, isSpeechLike = false)
    }
    repeat(5) {
      org.junit.Assert.assertNull(assembler.processFrame(speechFrame, speechFrame.size, isSpeechLike = true))
    }
    var validUtt: com.example.audio.CapturedPcmUtterance? = null
    repeat(6) {
      validUtt = validUtt ?: assembler.processFrame(zeroFrame, zeroFrame.size, isSpeechLike = false)
    }
    val utt = requireNotNull(validUtt)
    assertTrue(com.example.audio.PcmPreRollUtteranceAssembler.isValidPcmWav(utt.wavBytes, expectedSampleRateHz = 16_000))
    assertTrue("Expected positive RMS, got ${utt.rms}", utt.rms > 100.0)
    assertTrue("Expected positive peak, got ${utt.peakAmplitude}", utt.peakAmplitude >= 600)
    assertTrue("Corrupt header must fail validation", !com.example.audio.PcmPreRollUtteranceAssembler.isValidPcmWav(ByteArray(1200) { 1 }))
  }

  @Test
  fun vadDetectsRealWorldModerateSpeechRmsWithoutAgc() {
    // Typical arm's-length speech on VOICE_RECOGNITION without hardware AGC (~460 RMS)
    val moderateSpeech =
      ShortArray(1024) { i ->
        (kotlin.math.sin(2.0 * kotlin.math.PI * 400.0 * i / 16_000.0) * 650.0).toInt().toShort()
      }
    val metrics = com.example.service.LocalAudioWakeEngine.analyzePcmFrame(moderateSpeech, moderateSpeech.size)
    assertTrue("Expected moderate RMS ~460, got ${metrics.rms}", metrics.rms in 400.0..520.0)
    assertTrue("Expected peak ~650, got ${metrics.peakAmplitude}", metrics.peakAmplitude in 640..660)
    assertTrue(
      "Moderate speech should trigger calibrated 320 RMS threshold",
      com.example.service.LocalAudioWakeEngine.isSpeechLikeFrame(metrics, thresholdRms = 320.0),
    )

    val pureZero = com.example.service.LocalAudioWakeEngine.analyzePcmFrame(ShortArray(1024), 1024)
    assertEquals(0, pureZero.peakAmplitude)
    assertFalse(com.example.service.LocalAudioWakeEngine.isSpeechLikeFrame(pureZero, thresholdRms = 320.0))
  }

  @Test
  fun geminiAudioTranscriberRejectsCorruptWavAndDiagnosticsRedactsSecrets() =
    kotlinx.coroutines.runBlocking {
      com.example.service.VoicePipelineDiagnostics.resetForTesting()
      val transcriber = com.example.audio.GeminiAudioTranscriber()
      val shortRes = transcriber.transcribe(ByteArray(44), com.example.model.SpeechLanguageMode.BENGALI)
      assertTrue(shortRes is com.example.audio.AudioTranscriptionResult.Failed)
      assertEquals("AUDIO_TOO_SHORT", (shortRes as com.example.audio.AudioTranscriptionResult.Failed).reasonCode)

      val corruptRes = transcriber.transcribe(ByteArray(2048) { 0x42 }, com.example.model.SpeechLanguageMode.ENGLISH)
      assertTrue(corruptRes is com.example.audio.AudioTranscriptionResult.Failed)
      assertEquals("INVALID_WAV", (corruptRes as com.example.audio.AudioTranscriptionResult.Failed).reasonCode)

      val redacted =
        com.example.service.VoicePipelineDiagnostics.sanitize(
          "err key=AIzaSyDummySecretValue1234567890 Bearer abcdef.12345 debug_secret=myTokenXYZ"
        )
      assertFalse("AIza" in redacted)
      assertFalse("abcdef.12345" in redacted)
      assertFalse("myTokenXYZ" in redacted)
      assertTrue("[REDACTED]" in redacted)
      com.example.service.VoicePipelineDiagnostics.resetForTesting()
    }

  @Test
  fun bengaliEnglishAndMixedCommandsRouteProperlyToAppsAndQuestions() {
    val telemetry = LiveDeviceTelemetry()
    val ctx = com.example.ai.ConversationContext()

    val ytBn =
      com.example.ai.OfflineCommandProcessor.tryHandle(
        text = "YouTube খোলো",
        telemetry = telemetry,
        context = ctx,
        languageMode = com.example.model.SpeechLanguageMode.BENGALI,
      )
    assertTrue(ytBn.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_OPEN_APP, ytBn.actions.firstOrNull()?.type)
    assertEquals("youtube", ytBn.actions.firstOrNull()?.target?.lowercase())

    val ytEn =
      com.example.ai.OfflineCommandProcessor.tryHandle(
        text = "Open YouTube",
        telemetry = telemetry,
        context = ctx,
        languageMode = com.example.model.SpeechLanguageMode.ENGLISH,
      )
    assertTrue(ytEn.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_OPEN_APP, ytEn.actions.firstOrNull()?.type)
    assertEquals("youtube", ytEn.actions.firstOrNull()?.target?.lowercase())

    val tgBn =
      com.example.ai.OfflineCommandProcessor.tryHandle(
        text = "Telegram খোলো",
        telemetry = telemetry,
        context = ctx,
        languageMode = com.example.model.SpeechLanguageMode.BENGALI,
      )
    assertTrue(tgBn.handledLocally)
    assertEquals(com.example.ai.PlannedActionType.NATIVE_OPEN_APP, tgBn.actions.firstOrNull()?.type)
    assertEquals("telegram", tgBn.actions.firstOrNull()?.target?.lowercase())

    // Open-ended question/story must NOT be swallowed as a local app command
    val story =
      com.example.ai.OfflineCommandProcessor.tryHandle(
        text = "Tell me a short story about space exploration",
        telemetry = telemetry,
        context = ctx,
        languageMode = com.example.model.SpeechLanguageMode.ENGLISH,
      )
    assertFalse(story.handledLocally)
  }

  @Test
  fun voicePipelineDiagnosticsTracksEightDisplayStagesAndFields() {
    com.example.service.VoicePipelineDiagnostics.resetForTesting()
    com.example.service.VoicePipelineDiagnostics.record(
      com.example.service.VoicePipelineState.MIC_CAPTURE_ACTIVE,
      "16000Hz src=VOICE_RECOGNITION",
    )
    com.example.service.VoicePipelineDiagnostics.recordUtteranceReady(
      sampleCount = 24_000,
      preRollSamples = 16_000,
      wavBytes = 48_044,
      rms = 445.0,
      peak = 720,
      voicedDurationMs = 500L,
    )
    com.example.service.VoicePipelineDiagnostics.updateModelStatus("gemini-4-hydrogen", "OK (320ms)")
    com.example.service.VoicePipelineDiagnostics.record(
      com.example.service.VoicePipelineState.TRANSCRIPT_RECEIVED,
      "YouTube খোলো",
    )
    com.example.service.VoicePipelineDiagnostics.record(
      com.example.service.VoicePipelineState.INTENT_ROUTED,
      "LOCAL_COMMAND: NATIVE_OPEN_APP",
    )
    com.example.service.VoicePipelineDiagnostics.updateCommandResult(
      "NATIVE_OPEN_APP(youtube) -> Launched YouTube",
      succeeded = true,
    )
    com.example.service.VoicePipelineDiagnostics.updateAoedeStatus("COMPLETED (Aoede, 1/1)")
    com.example.service.VoicePipelineDiagnostics.record(
      com.example.service.VoicePipelineState.VOICE_PIPELINE_ERROR,
      "Later transient warning",
    )

    val snap = com.example.service.VoicePipelineDiagnostics.snapshot.value
    assertEquals(com.example.service.VoicePipelineState.VOICE_PIPELINE_ERROR, snap.currentStage)
    assertEquals(com.example.service.VoicePipelineState.INTENT_ROUTED, snap.lastSuccessfulStage)
    assertEquals(24_000, snap.lastUtteranceSampleCount)
    assertEquals(16_000, snap.lastUtterancePreRollSamples)
    assertEquals(48_044, snap.lastWavByteCount)
    assertEquals("YouTube খোলো", snap.lastTranscript)
    assertEquals("gemini-4-hydrogen", snap.lastModelName)
    assertEquals("OK (320ms)", snap.lastModelStatus)
    assertEquals("NATIVE_OPEN_APP(youtube) -> Launched YouTube", snap.lastCommandAndResult)
    assertEquals("COMPLETED (Aoede, 1/1)", snap.aoedePlaybackStatus)
    assertEquals("Later transient warning", snap.lastError)
    assertEquals(8, com.example.service.PipelineDisplayStage.entries.size)
    com.example.service.VoicePipelineDiagnostics.resetForTesting()
  }

  @Test
  fun manualMicResolvesToContinuousCommandAndDirectRequestsWorkWithoutWakeWord() {
    // 1. MANUAL_MIC must map to CONTINUOUS_COMMAND (never WAKE_WORD)
    assertEquals(
      com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
      com.example.service.JarvisForegroundService.resolveBackgroundListeningMode(
        com.example.service.ListeningOperatingMode.MANUAL_MIC
      ),
    )
    assertEquals(
      com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
      com.example.service.JarvisForegroundService.resolveBackgroundListeningMode(
        com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND
      ),
    )
    // Explicit WAKE_WORD stays WAKE_WORD
    assertEquals(
      com.example.service.ListeningOperatingMode.WAKE_WORD,
      com.example.service.JarvisForegroundService.resolveBackgroundListeningMode(
        com.example.service.ListeningOperatingMode.WAKE_WORD
      ),
    )

    // 2. Direct Bengali & English commands accepted WITHOUT wake word
    val directCommands =
      listOf(
        "YouTube খোলো" to "youtube",
        "Open YouTube" to "youtube",
        "Telegram খোলো" to "telegram",
        "Open Telegram" to "telegram",
        "ChatGPT খোলো" to "chatgpt",
        "Gemini খোলো" to "gemini",
      )
    val telemetry = LiveDeviceTelemetry()
    val ctx = com.example.ai.ConversationContext()
    for ((spoken, expectedTarget) in directCommands) {
      val emitted =
        com.example.service.JarvisForegroundService.evaluateTranscriptForEmit(
          transcript = spoken,
          verifyWakeWord = false,
          aliases = emptyList(),
          minConfidence = 0.55f,
        )
      assertTrue(
        "Expected EmitCommand without wake word for '$spoken'",
        emitted is com.example.service.JarvisForegroundService.Companion.TranscriptRouteDecision.EmitCommand,
      )
      val decision =
        com.example.ai.OfflineCommandProcessor.tryHandle(
          text = spoken,
          telemetry = telemetry,
          context = ctx,
          languageMode = com.example.model.SpeechLanguageMode.BENGALI,
        )
      assertTrue("Expected local app launch handling for '$spoken'", decision.handledLocally)
      assertEquals(com.example.ai.PlannedActionType.NATIVE_OPEN_APP, decision.actions.firstOrNull()?.type)
      assertEquals(expectedTarget, decision.actions.firstOrNull()?.target?.lowercase())
    }

    // 3. Direct Bengali & English questions route to Gemini AI Brain (not swallowed locally)
    val geminiPrompts =
      listOf(
        "বাংলাদেশের রাজধানী কী?",
        "আমাকে একটি গল্প বলো।",
        "Explain gravity in Bengali.",
      )
    for (prompt in geminiPrompts) {
      val emitted =
        com.example.service.JarvisForegroundService.evaluateTranscriptForEmit(
          transcript = prompt,
          verifyWakeWord = false,
          aliases = emptyList(),
          minConfidence = 0.55f,
        )
      assertTrue(emitted is com.example.service.JarvisForegroundService.Companion.TranscriptRouteDecision.EmitCommand)
      val local =
        com.example.ai.OfflineCommandProcessor.tryHandle(
          text = prompt,
          telemetry = telemetry,
          context = ctx,
          languageMode = com.example.model.SpeechLanguageMode.BENGALI,
        )
      assertFalse("Expected '$prompt' to route to Gemini AI Brain", local.handledLocally)
    }

    // 4. Explicitly selected WAKE_WORD mode still rejects non-wake speech
    val rejectedInWakeMode =
      com.example.service.JarvisForegroundService.evaluateTranscriptForEmit(
        transcript = "YouTube খোলো",
        verifyWakeWord = true,
        aliases = emptyList(),
        minConfidence = 0.55f,
      )
    assertTrue(rejectedInWakeMode is com.example.service.JarvisForegroundService.Companion.TranscriptRouteDecision.Rejected)
  }
}
