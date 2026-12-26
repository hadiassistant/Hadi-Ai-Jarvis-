package com.example.viewmodel

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AliasCommandIntent
import com.example.ai.AliasMatchResult
import com.example.ai.ConversationContext
import com.example.ai.DynamicAliasEngine
import com.example.ai.JarvisAiBrain
import com.example.ai.JarvisAndroidFunctionExecutor
import com.example.ai.JarvisFunctionCallingRegistry
import com.example.ai.JarvisPlannedAction
import com.example.ai.OfflineCommandProcessor
import com.example.ai.PlannedActionType
import com.example.audio.EmotionalSpeechEngine
import com.example.audio.JarvisSpeechEngine
import com.example.audio.VoiceAmplitudeAnalyzer
import com.example.data.JarvisStateStore
import com.example.diagnostics.SelfDiagnosticEngine
import com.example.model.AiProcessingStage
import com.example.model.AssistantAlias
import com.example.model.AssistantResponseMode
import com.example.model.ChatMessageRole
import com.example.model.ChatMessageUi
import com.example.model.CoreProfileSettings
import com.example.model.DesignStyleVariant
import com.example.model.DeviceOperatorSection
import com.example.model.ExecutionStepStatus
import com.example.model.ExecutionStepUi
import com.example.model.InstalledAppSummary
import com.example.model.PendingSensitiveAction
import com.example.model.SearchSourceResult
import com.example.model.ShowroomScreenId
import com.example.model.ShowroomUiState
import com.example.model.ShowroomViewMode
import com.example.model.SpeechLanguageMode
import com.example.model.TermuxScriptFile
import com.example.model.UserApprovedMemory
import com.example.model.VoiceGender
import com.example.model.VoiceProfile
import com.example.model.VoiceProviderKind
import com.example.nativecontrol.InstalledAppRegistry
import com.example.nativecontrol.NativeActionResult
import com.example.nativecontrol.NativeAndroidController
import com.example.nativecontrol.TermuxResultReceiver
import com.example.search.OnlineSearchEngine
import com.example.service.JarvisAccessibilityService
import com.example.service.JarvisBootReceiver
import com.example.service.JarvisForegroundService
import com.example.service.JarvisNotificationListenerService
import com.example.service.ListeningOperatingMode
import com.example.service.MicrophoneUiState
import com.example.service.VoicePipelineDiagnostics
import com.example.service.VoicePipelineState
import com.example.telemetry.AndroidDeviceTelemetryReader
import com.example.voice.VoiceSystemCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

private const val TAG = "ShowroomViewModel"

class ShowroomViewModel(application: Application) : AndroidViewModel(application) {
  private val stateStore = JarvisStateStore(application)
  private val aiBrain = JarvisAiBrain()
  private val speechEngine = JarvisSpeechEngine(application)
  private val voiceAmplitudeAnalyzer = VoiceAmplitudeAnalyzer()
  private val voiceSampleStorage = com.example.voice.VoiceSampleStorage(application)
  private val voiceSampleRecorder = com.example.voice.VoiceSampleRecorder()
  private val appRegistry = InstalledAppRegistry(application)
  private val nativeController = NativeAndroidController(application, appRegistry)
  private val searchEngine = OnlineSearchEngine()
  private var lastMicToggleEpochMs: Long = 0L
  private val voiceCoordinator: VoiceSystemCoordinator by lazy {
    VoiceSystemCoordinator(
      context = getApplication(),
      speechEngine = speechEngine,
      initialStateProvider = { _uiState.value.voiceSystem },
      onVoiceStateChanged = { updatedVs ->
        _uiState.update { it.copy(voiceSystem = updatedVs.copy(allowSilentFallback = false)) }
      },
      onStatusNote = { status ->
        _uiState.update { it.copy(ttsStatusNote = status) }
      },
      onSpeakingChanged = { speaking ->
        JarvisForegroundService.setAssistantSpeaking(speaking)
        _uiState.update {
          it.copy(
            isSpeaking = speaking,
            voiceAmplitude =
              if (speaking) 0.45f else if (!it.micListeningActive) 0f else it.voiceAmplitude,
          )
        }
        if (!speaking) {
          handleAssistantFinishedSpeaking()
        }
      },
    )
  }

  private val _uiState =
    MutableStateFlow(
      run {
        val loaded = stateStore.loadInto(ShowroomUiState())
        val envProxy = com.example.BuildConfig.VOICE_PROXY_BASE_URL.trim()
        val effectiveProxy =
          loaded.voiceSystem.proxyBaseUrl.ifBlank {
            if (envProxy.startsWith("https://")) envProxy else ""
          }
        val startMode =
          if (loaded.profileSettings.personalSetupCompleted) ShowroomViewMode.SHOWROOM_3D
          else ShowroomViewMode.PERSONAL_SETUP
        syncDerivedTabMirrors(
          loaded.copy(
            viewMode = startMode,
            speechRecognitionAvailable = speechEngine.isRecognitionSupported,
            voiceSystem =
              loaded.voiceSystem.copy(
                proxyBaseUrl = effectiveProxy,
                allowSilentFallback = false,
              ),
          )
        )
      }
    )
  val uiState: StateFlow<ShowroomUiState> = _uiState.asStateFlow()

  private var angularVelocityDegPerSec: Float = 0f
  private var targetFocusYawDeg: Float? = null
  private var lastPulseRingTimestampMs: Long = 0L
  private var conversationContext = ConversationContext()
  private var pendingFollowUpListenAfterSpeech: Boolean = false
  private var lastSubmittedCommand: String = ""
  private var lastSubmittedAtMs: Long = 0L

  private val _vmPreviewGender = MutableStateFlow<VoiceGender?>(null)
  val vmPreviewGender: StateFlow<VoiceGender?> = _vmPreviewGender.asStateFlow()

  private val _vmRecordingGender = MutableStateFlow<VoiceGender?>(null)
  val vmRecordingGender: StateFlow<VoiceGender?> = _vmRecordingGender.asStateFlow()

  private val _vmRecordingElapsedSec = MutableStateFlow(0)
  val vmRecordingElapsedSec: StateFlow<Int> = _vmRecordingElapsedSec.asStateFlow()

  private val _vmRecordingAmplitude = MutableStateFlow(0f)
  val vmRecordingAmplitude: StateFlow<Float> = _vmRecordingAmplitude.asStateFlow()

  private val _vmStatusBanner = MutableStateFlow<Pair<Boolean, String>?>(null)
  val vmStatusBanner: StateFlow<Pair<Boolean, String>?> = _vmStatusBanner.asStateFlow()

  private val _vmBusy = MutableStateFlow(false)
  val vmBusy: StateFlow<Boolean> = _vmBusy.asStateFlow()

  init {
    // Wire JarvisSpeechEngine speech methods directly to the real AI Voice pipeline
    // (Gemini 3.1 Flash TTS via Firebase AI Logic or configured HTTPS voice proxy).
    // Android Default / System TTS remains strictly disabled.
    speechEngine.setNeuralSpeechHandler(
      isReady = true,
      onStop = { voiceCoordinator.interruptAssistant() },
    ) { text, gender, _, speed, volume, queueAdd, onStatus ->
      val cur = _uiState.value
      if (!cur.ttsEnabled || !cur.voiceSystem.isActiveVoiceUsable(gender)) {
        onStatus("AI ভয়েস এই মুহূর্তে প্রস্তুত নয়। কোনো Default Android ভয়েস ব্যবহার করা হয়নি।")
        false
      } else {
        viewModelScope.launch {
          val (_, outcome) =
            voiceCoordinator.speakWithLockedIdentity(
              rawReply = text,
              userText = "",
              gender = gender,
              speedMultiplier = speed,
              volume = volume,
              queueAdd = queueAdd,
            )
          when (outcome) {
            is com.example.voice.SynthesisOutcome.Started -> onStatus(outcome.detail)
            is com.example.voice.SynthesisOutcome.Failed -> onStatus(outcome.errorMessage)
          }
        }
        true
      }
    }

    refreshAllPermissionsAndSms()

    // Seed initial owner Male Voice reference (101.mp3) into private app storage on first launch
    viewModelScope.launch {
      val vs = _uiState.value.voiceSystem
      val needsSeed = !vs.maleInitialSeedConsumed ||
        (vs.maleProfile.authorizedSourceClipName == com.example.model.AUTHORIZED_MALE_SOURCE_CLIP &&
          !voiceSampleStorage.sampleFileExists(vs.maleProfile.originalSamplePath) &&
          vs.maleProfile.sampleStatus != com.example.model.VoiceSampleStatus.NOT_CONFIGURED)
      if (needsSeed) {
        val analysis = voiceSampleStorage.seedInitialMaleSampleIfNeeded(alreadySeeded = vs.maleInitialSeedConsumed)
        if (analysis != null) {
          _uiState.update { s ->
            val updatedMale =
              s.voiceSystem.maleProfile.copy(
                authorizedSourceClipName = analysis.fileName,
                originalSamplePath = analysis.originalPath,
                preparedSamplePath = analysis.preparedPath,
                sampleFormat = analysis.format,
                sampleDurationSec = analysis.durationSec,
                sampleRateHz = analysis.sampleRateHz,
                sampleChannels = analysis.channels,
                sampleSizeBytes = analysis.sizeBytes,
                sampleStatus = analysis.sampleStatus,
                sampleQuality = analysis.quality,
                modelStatus =
                  if (s.voiceSystem.maleProfile.hasRealVoiceId) s.voiceSystem.maleProfile.modelStatus
                  else com.example.model.VoiceModelStatus.SAMPLE_ONLY_NO_MODEL,
                referenceClipAuditNote =
                  "অডিট (101.mp3): ১৪.৩৭ সেকেন্ড, ৪৪.১ kHz, ৩২০ kbps MP3 (ডুয়াল-মনো, গড় -২০.৯ dB, মূল পিক ০.০ dB ক্লিপিং, নয়েজ ফ্লোর -৩৮.৩ dB)। আপনার নিজের বাংলা কণ্ঠ স্পষ্ট আছে। জিরো-শট রেফারেন্সের জন্য ব্যবহারযোগ্য, তবে উচ্চমানের ক্লোনিংয়ের জন্য ৩০–১৮০ সেকেন্ডের নয়েজ-মুক্ত ও ক্লিপিং-মুক্ত বাংলা ও ইংরেজি রেকর্ডিং যুক্ত করুন। প্রস্তুতকৃত কপি: 24 kHz mono WAV (-1.5 dB পিক)। এখনো কোনো ভয়েস মডেল তৈরি হয়নি।",
              )
            s.copy(
              voiceSystem =
                s.voiceSystem.copy(
                  maleProfile = updatedMale,
                  maleInitialSeedConsumed = true,
                )
            )
          }
          persistAsync()
        }
      }
    }

    val pendingBootResume = JarvisBootReceiver.consumePendingResumeAfterBoot(application)
    val initProf = _uiState.value.profileSettings
    val initBgMode =
      JarvisForegroundService.resolveBackgroundListeningMode(initProf.listeningMode)
    JarvisForegroundService.setActiveAliases(_uiState.value.aliases)
    JarvisForegroundService.setOperatingMode(initBgMode)
    JarvisBootReceiver.setPersistedOperatingMode(application, initBgMode)
    JarvisForegroundService.setWakeWordThreshold(initProf.wakeWordConfidenceThreshold)
    if ((initProf.backgroundServiceEnabled || pendingBootResume) &&
      _uiState.value.micPermissionGranted
    ) {
      JarvisForegroundService.start(
        context = application,
        languageMode = _uiState.value.speechLanguageMode,
        continuousCommandMode = initBgMode == ListeningOperatingMode.CONTINUOUS_COMMAND,
        operatingMode = initBgMode,
      )
    }

    // Observe foreground service live state (single source of truth for the 6 mic states)
    viewModelScope.launch {
      JarvisForegroundService.isRunning.collect { running ->
        _uiState.update {
          it.copy(deviceTelemetry = it.deviceTelemetry.copy(foregroundServiceActive = running))
        }
      }
    }
    viewModelScope.launch {
      JarvisForegroundService.liveMicActive.collect { hwLive ->
        _uiState.update { s ->
          s.copy(isMicHardwareLive = hwLive)
        }
      }
    }
    viewModelScope.launch {
      JarvisForegroundService.userVisibleMicOn.collect { visibleOn ->
        _uiState.update { s -> s.copy(userVisibleMicOn = visibleOn) }
      }
    }
    viewModelScope.launch {
      JarvisForegroundService.micUiState.collect { uiState6 ->
        _uiState.update { s ->
          s.copy(
            micUiState = uiState6,
            micListeningActive = (uiState6 == MicrophoneUiState.LISTENING),
          )
        }
      }
    }
    viewModelScope.launch {
      JarvisForegroundService.lastServiceReason.collect { reason ->
        _uiState.update { it.copy(micStatusReason = reason) }
      }
    }
    // Sync immediate persistent OFF when user taps STOP in notification or OS times out FGS
    viewModelScope.launch {
      JarvisForegroundService.userStopEvents.collect {
        stopVoiceListening(keepMessage = false)
        _uiState.update { s ->
          s.copy(
            micUiState = MicrophoneUiState.MICROPHONE_OFF,
            micListeningActive = false,
            isMicHardwareLive = false,
            userVisibleMicOn = false,
            profileSettings =
              s.profileSettings.copy(
                backgroundServiceEnabled = false,
                alwaysListeningEnabled = false,
              ),
          )
        }
        persistAsync()
      }
    }

    // Route real background Always Listening voice utterances into the unified command bus
    viewModelScope.launch {
      JarvisForegroundService.recognizedCommands.collect { recognizedText ->
        val clean = recognizedText.trim()
        if (clean.isNotBlank()) {
          submitUserCommand(clean, fromVoice = true)
        }
      }
    }

    // Drive Golden Core beam subtly from real background VAD amplitude when idle
    viewModelScope.launch {
      JarvisForegroundService.liveMicAmplitude.collect { bgAmp ->
        _uiState.update { s ->
          if (!s.isSpeaking && JarvisForegroundService.isRunning.value) {
            s.copy(voiceAmplitude = (bgAmp * 0.72f).coerceIn(0f, 0.85f))
          } else s
        }
      }
    }

    // Register dynamic package-change receiver so newly installed/updated/removed apps are discovered live
    appRegistry.registerPackageChangeReceiver()
    viewModelScope.launch {
      appRegistry.apps.collect { discovered ->
        val summaries =
          discovered
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .map { InstalledAppSummary(label = it.label, packageName = it.packageName) }
        _uiState.update { s ->
          s.copy(deviceOperator = s.deviceOperator.copy(installedApps = summaries))
        }
      }
    }
    refreshInstalledApps()

    // Collect real incoming notifications when Android Notification Listener is authorized
    viewModelScope.launch {
      JarvisNotificationListenerService.notifications.collect { list ->
        _uiState.update { it.copy(capturedNotifications = list) }
      }
    }

    // Collect real asynchronous Termux RUN_COMMAND output callbacks
    viewModelScope.launch {
      var lastHandledId: String? = null
      TermuxResultReceiver.latestResult.collect { outcome ->
        if (outcome != null && outcome.id != lastHandledId) {
          lastHandledId = outcome.id
          val summary = outcome.formatLogSummary()
          _uiState.update { s ->
            val updatedScripts =
              s.deviceOperator.termuxScripts.map { script ->
                if (script.filename == s.deviceOperator.activeTermuxScript) {
                  script.copy(lastRunOutput = summary)
                } else script
              }
            s.copy(
              deviceOperator =
                s.deviceOperator.copy(
                  termuxScripts = updatedScripts,
                  termuxLogs = (s.deviceOperator.termuxLogs + summary).takeLast(25),
                )
            )
          }
          persistAsync()
        }
      }
    }

    // Sync authorized voice playback amplitude pulses into the Golden Core beam
    viewModelScope.launch {
      voiceCoordinator.assistantAmplitude.collect { amp ->
        _uiState.update { s ->
          if (!s.micListeningActive && s.isSpeaking) s.copy(voiceAmplitude = amp) else s
        }
      }
    }

    // 60fps orbital inertia, auto-orbit & smooth tab-to-front rotation loop
    viewModelScope.launch {
      val frameMs = 16L
      val dtSec = frameMs / 1000f
      while (true) {
        delay(frameMs)
        val s = _uiState.value
        if (s.viewMode == ShowroomViewMode.SHOWROOM_3D && !s.isDraggingOrbit) {
          val targetYaw = targetFocusYawDeg
          if (targetYaw != null) {
            val diff = shortestAngleDiffDeg(s.orbitYawDeg, targetYaw)
            if (abs(diff) < 0.8f) {
              targetFocusYawDeg = null
              _uiState.update { it.copy(orbitYawDeg = normalizeDeg(targetYaw)) }
            } else {
              val step = diff * 0.14f
              _uiState.update { it.copy(orbitYawDeg = normalizeDeg(it.orbitYawDeg + step)) }
            }
          } else {
            val hasInertia = abs(angularVelocityDegPerSec) > 2.5f
            if (hasInertia) {
              val deltaYaw = angularVelocityDegPerSec * dtSec
              angularVelocityDegPerSec *= 0.935f
              _uiState.update { it.copy(orbitYawDeg = normalizeDeg(it.orbitYawDeg + deltaYaw)) }
            } else {
              angularVelocityDegPerSec = 0f
              if (s.autoOrbit && !s.centerSphereFocused && s.startupCompleted && !s.taskExecution.isRunning) {
                val baseSpeedDegPerSec = 16f * s.orbitSpeedMultiplier
                _uiState.update {
                  it.copy(orbitYawDeg = normalizeDeg(it.orbitYawDeg + baseSpeedDegPerSec * dtSec))
                }
              }
            }
          }
        }
      }
    }

    // Periodic real Android hardware telemetry refresh
    viewModelScope.launch {
      while (true) {
        refreshDeviceTelemetryOnce()
        delay(4000L)
      }
    }
  }

  private fun normalizeDeg(deg: Float): Float = ((deg % 360f) + 360f) % 360f

  private fun shortestAngleDiffDeg(fromDeg: Float, toDeg: Float): Float {
    val diff = normalizeDeg(toDeg) - normalizeDeg(fromDeg)
    return when {
      diff > 180f -> diff - 360f
      diff < -180f -> diff + 360f
      else -> diff
    }
  }

  private fun focusTabToFront(tab: ShowroomScreenId) {
    val tabIndex = tab.number - 1
    targetFocusYawDeg = normalizeDeg(-tabIndex * 36f)
    angularVelocityDegPerSec = 0f
    _uiState.update { it.copy(activeHoloTab = tab) }
  }

  private fun persistAsync() {
    val snapshot = _uiState.value
    viewModelScope.launch(Dispatchers.IO) { stateStore.save(snapshot) }
  }

  private fun syncDerivedTabMirrors(state: ShowroomUiState): ShowroomUiState {
    val op = state.deviceOperator
    val ytLabel =
      when {
        op.lastYouTubeQuery.isNotBlank() -> op.lastYouTubeStatus.ifBlank { "Search: ${op.lastYouTubeQuery}" }
        else -> op.lastYouTubeStatus.ifBlank { "Standby" }
      }
    val tgDispatched = "Prepared" in op.lastTelegramStatus || "Opened" in op.lastTelegramStatus
    val taskLabel =
      state.taskExecution.currentCommand.ifBlank {
        if (state.micListeningActive) "Listening (${state.speechLanguageMode.label})"
        else "Standby — Ready for Command"
      }
    val taskProg =
      if (state.taskExecution.steps.isNotEmpty()) state.taskExecution.progressFraction
      else 0f

    return state.copy(
      liveSmsCount = state.liveSmsInbox.size,
      previewYouTubeAction = ytLabel,
      previewTelegramSent = tgDispatched,
      activeTaskName = taskLabel,
      activeTaskProgress = taskProg,
    )
  }

  fun refreshMicPermissionStatus(): Boolean {
    val granted =
      ContextCompat.checkSelfPermission(
        getApplication(),
        Manifest.permission.RECORD_AUDIO,
      ) == PackageManager.PERMISSION_GRANTED
    _uiState.update { it.copy(micPermissionGranted = granted) }
    return granted
  }

  fun onContactsPermissionResult(granted: Boolean) {
    refreshAllPermissionsAndSms()
    if (!granted) {
      _uiState.update {
        it.copy(micStatusMessage = "Contacts permission declined; contact SMS lookup unavailable.")
      }
    }
  }

  fun onMultiPermissionsResult(results: Map<String, Boolean>) {
    refreshAllPermissionsAndSms()
    if (results[Manifest.permission.RECORD_AUDIO] == true) {
      _uiState.update { it.copy(micPermissionGranted = true, micStatusMessage = null) }
    }
  }

  fun refreshAllPermissionsAndSms() {
    refreshMicPermissionStatus()
    viewModelScope.launch {
      val (snapshot, smsList) =
        withContext(Dispatchers.IO) {
          val snap = AndroidDeviceTelemetryReader.readSnapshot(getApplication())
          val sms = if (snap.readSmsGranted) nativeController.readRecentSmsInbox(5) else emptyList()
          snap to sms
        }
      _uiState.update {
        it.copy(
          deviceTelemetry = snapshot,
          liveSmsInbox = smsList,
        )
      }
    }
  }

  fun openAccessibilitySettings() {
    nativeController.openAccessibilitySettings()
  }

  fun openNotificationListenerSettings() {
    nativeController.openNotificationListenerSettings()
  }

  fun openManageAllFilesSettings() {
    nativeController.openManageAllFilesSettings()
  }

  fun openBatteryOptimizationSettings() {
    nativeController.openBatteryOptimizationSettings()
  }

  fun setBackgroundServiceEnabled(enabled: Boolean) {
    setPermanentMicrophoneEnabled(enabled)
  }

  /**
   * Single unified One-Tap Permanent Microphone + Background Foreground Service switch.
   * - ON: starts persistent foreground service (FOREGROUND_SERVICE_MICROPHONE) + continuous mic listening,
   *   shows persistent notification with STOP, saves enabled state, and survives leaving the app.
   * - OFF: stops BOTH the foreground service and any active speech recognition session, clears persisted state.
   */
  fun setPermanentMicrophoneEnabled(enabled: Boolean) {
    val actuallyEnabled: Boolean
    if (enabled) {
      val hasMic = refreshMicPermissionStatus()
      if (!hasMic) {
        _uiState.update {
          it.copy(
            micStatusMessage = "মাইক্রোফোন অনুমতি ছাড়া স্থায়ী মাইক্রোফোন ও ব্যাকগ্রাউন্ড লিসেনিং চালু করা যাবে না।",
            micUiState = MicrophoneUiState.MICROPHONE_OFF,
            micListeningActive = false,
            userVisibleMicOn = false,
            profileSettings =
              it.profileSettings.copy(
                backgroundServiceEnabled = false,
                alwaysListeningEnabled = false,
              ),
          )
        }
        persistAsync()
        return
      }
      val desiredMode =
        JarvisForegroundService.resolveBackgroundListeningMode(_uiState.value.profileSettings.listeningMode)
      JarvisForegroundService.setExternalMicInUse(false)
      actuallyEnabled =
        JarvisForegroundService.start(
          context = getApplication(),
          languageMode = _uiState.value.speechLanguageMode,
          continuousCommandMode = desiredMode == ListeningOperatingMode.CONTINUOUS_COMMAND,
          operatingMode = desiredMode,
        )
    } else {
      stopVoiceListening(keepMessage = false)
      JarvisForegroundService.setProcessingState(false)
      JarvisForegroundService.stop(getApplication())
      actuallyEnabled = false
    }
    val syncedUiState =
      if (actuallyEnabled) JarvisForegroundService.micUiState.value else MicrophoneUiState.MICROPHONE_OFF
    val syncedVisibleOn =
      if (actuallyEnabled) JarvisForegroundService.userVisibleMicOn.value else false
    _uiState.update {
      val resolvedOnMode =
        if (actuallyEnabled) {
          JarvisForegroundService.resolveBackgroundListeningMode(it.profileSettings.listeningMode)
        } else {
          it.profileSettings.listeningMode
        }
      it.copy(
        micStatusMessage =
          if (!enabled) null
          else if (!actuallyEnabled) JarvisForegroundService.lastError.value
          else null,
        micUiState = syncedUiState,
        userVisibleMicOn = syncedVisibleOn,
        micListeningActive = (syncedUiState == MicrophoneUiState.LISTENING),
        profileSettings =
          it.profileSettings.copy(
            backgroundServiceEnabled = actuallyEnabled,
            alwaysListeningEnabled = actuallyEnabled,
            startOnBootEnabled = if (!actuallyEnabled) false else it.profileSettings.startOnBootEnabled,
            listeningMode = resolvedOnMode,
            continuousCommandMode =
              if (actuallyEnabled) resolvedOnMode == ListeningOperatingMode.CONTINUOUS_COMMAND
              else it.profileSettings.continuousCommandMode,
          )
      )
    }
    refreshDeviceTelemetryOnce()
    persistAsync()
  }

  fun setContinuousCommandMode(enabled: Boolean) {
    val nextMode =
      if (enabled) com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND
      else com.example.service.ListeningOperatingMode.WAKE_WORD
    setListeningOperatingMode(nextMode)
  }

  fun setListeningOperatingMode(mode: com.example.service.ListeningOperatingMode) {
    JarvisForegroundService.setOperatingMode(mode)
    JarvisBootReceiver.setPersistedOperatingMode(getApplication(), mode)
    JarvisForegroundService.setActiveAliases(_uiState.value.aliases)
    val isContinuous = mode == com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND
    if (!mode.runsInBackgroundService) {
      JarvisForegroundService.stop(getApplication())
    }
    _uiState.update {
      it.copy(
        profileSettings =
          it.profileSettings.copy(
            listeningMode = mode,
            continuousCommandMode = isContinuous,
            backgroundServiceEnabled =
              if (!mode.runsInBackgroundService) false else it.profileSettings.backgroundServiceEnabled,
            alwaysListeningEnabled =
              if (!mode.runsInBackgroundService) false else it.profileSettings.alwaysListeningEnabled,
          )
      )
    }
    persistAsync()
  }

  fun setWakeWordConfidenceThreshold(threshold: Float) {
    val clamped = threshold.coerceIn(0.30f, 0.90f)
    JarvisForegroundService.setWakeWordThreshold(clamped)
    _uiState.update {
      it.copy(profileSettings = it.profileSettings.copy(wakeWordConfidenceThreshold = clamped))
    }
    persistAsync()
  }

  fun completePersonalSetup() {
    _uiState.update {
      it.copy(
        profileSettings = it.profileSettings.copy(personalSetupCompleted = true),
        viewMode = ShowroomViewMode.SHOWROOM_3D,
        startupCompleted = false,
        startupPlayId = it.startupPlayId + 1,
      )
    }
    refreshAllPermissionsAndSms()
    persistAsync()
  }

  fun skipPersonalSetupForNow() {
    _uiState.update {
      it.copy(
        profileSettings = it.profileSettings.copy(personalSetupCompleted = true),
        viewMode = ShowroomViewMode.SHOWROOM_3D,
      )
    }
    persistAsync()
  }

  fun reopenPersonalSetupWizard() {
    refreshAllPermissionsAndSms()
    _uiState.update { it.copy(viewMode = ShowroomViewMode.PERSONAL_SETUP, eyeHudExpanded = false) }
  }

  fun refreshDeviceTelemetryOnce() {
    viewModelScope.launch {
      val snapshot =
        withContext(Dispatchers.IO) {
          AndroidDeviceTelemetryReader.readSnapshot(getApplication())
        }
      _uiState.update { it.copy(deviceTelemetry = snapshot) }
    }
  }

  fun onMicPermissionResult(granted: Boolean) {
    _uiState.update {
      it.copy(
        micPermissionGranted = granted,
        micStatusMessage =
          if (granted) null
          else "Microphone permission is required for continuous voice listening.",
      )
    }
    if (granted) {
      setPermanentMicrophoneEnabled(true)
    } else {
      setPermanentMicrophoneEnabled(false)
    }
  }

  fun toggleMicListening(onNeedPermission: () -> Unit) {
    val now = System.currentTimeMillis()
    if (now - lastMicToggleEpochMs < 350L) return
    lastMicToggleEpochMs = now
    val isCurrentlyOn =
      _uiState.value.profileSettings.backgroundServiceEnabled ||
        JarvisForegroundService.isRunning.value ||
        JarvisForegroundService.userMicPreferenceOn.value ||
        _uiState.value.userVisibleMicOn ||
        _uiState.value.micListeningActive
    if (isCurrentlyOn) {
      setPermanentMicrophoneEnabled(false)
      return
    }
    val hasPerm = refreshMicPermissionStatus()
    if (!hasPerm) {
      _uiState.update {
        it.copy(micStatusMessage = "Grant microphone access to turn ON permanent background listening.")
      }
      onNeedPermission()
      return
    }
    setPermanentMicrophoneEnabled(true)
  }

  private fun handleAssistantFinishedSpeaking() {
    val shouldAutoFollowUp = pendingFollowUpListenAfterSpeech
    pendingFollowUpListenAfterSpeech = false
    val cur = _uiState.value
    val activeVoiceSurface =
      cur.viewMode == ShowroomViewMode.SHOWROOM_3D ||
        cur.viewMode == ShowroomViewMode.AI_CHAT ||
        cur.viewMode == ShowroomViewMode.DEVICE_OPERATOR
    if ((shouldAutoFollowUp || cur.profileSettings.handsFreeLoopEnabled) &&
      activeVoiceSurface &&
      cur.micPermissionGranted &&
      !cur.micListeningActive &&
      !JarvisForegroundService.isRunning.value &&
      !cur.profileSettings.backgroundServiceEnabled &&
      !cur.aiLoading &&
      cur.pendingConfirmation == null
    ) {
      viewModelScope.launch {
        delay(420L)
        val latest = _uiState.value
        val stillVoiceSurface =
          latest.viewMode == ShowroomViewMode.SHOWROOM_3D ||
            latest.viewMode == ShowroomViewMode.AI_CHAT ||
            latest.viewMode == ShowroomViewMode.DEVICE_OPERATOR
        if ((shouldAutoFollowUp || latest.profileSettings.handsFreeLoopEnabled) &&
          stillVoiceSurface &&
          !latest.micListeningActive &&
          !JarvisForegroundService.isRunning.value &&
          !latest.profileSettings.backgroundServiceEnabled &&
          !latest.aiLoading &&
          !latest.isSpeaking &&
          latest.pendingConfirmation == null
        ) {
          startVoiceListening()
        }
      }
    }
  }

  private fun startVoiceListening() {
    // Yield Always Listening hardware AudioRecord cleanly so only one mic session runs
    JarvisForegroundService.setExternalMicInUse(true)
    // True real-time interruption: cancel in-flight authorized voice request & playback immediately
    voiceCoordinator.interruptAssistant()
    voiceCoordinator.startTurn(_uiState.value.speechLanguageMode)
    focusTabToFront(ShowroomScreenId.VOICE_ASSISTANT)

    if (speechEngine.isRecognitionSupported) {
      _uiState.update {
        it.copy(
          micListeningActive = true,
          speechRecognitionAvailable = true,
          micStatusMessage = null,
          partialTranscript = "",
          aiStage = AiProcessingStage.LISTENING,
          corePulseBurstId = it.corePulseBurstId + 1,
        )
      }

      speechEngine.startListening(
        languageMode = _uiState.value.speechLanguageMode,
        onReady = {
          _uiState.update { it.copy(micStatusMessage = null) }
        },
        onAudioLevel = { sample ->
          val now = System.currentTimeMillis()
          val triggerWave =
            sample.normalizedLevel >= 0.42f && (now - lastPulseRingTimestampMs > 520L)
          if (triggerWave) lastPulseRingTimestampMs = now

          _uiState.update { state ->
            if (!state.micListeningActive) state
            else {
              state.copy(
                voiceAmplitude = sample.normalizedLevel,
                voiceDecibels = sample.decibels,
                voiceWaveformBands = sample.waveformBands,
                voicePulseRingTriggerId =
                  if (triggerWave) state.voicePulseRingTriggerId + 1
                  else state.voicePulseRingTriggerId,
              )
            }
          }
        },
        onPartialText = { partial ->
          _uiState.update { it.copy(partialTranscript = partial) }
        },
        onFinalText = { finalText ->
          JarvisForegroundService.setExternalMicInUse(false)
          _uiState.update {
            it.copy(
              micListeningActive = false,
              partialTranscript = "",
              lastTranscript = finalText,
              voiceAmplitude = 0f,
              voiceWaveformBands = List(8) { 0f },
            )
          }
          submitUserCommand(finalText, fromVoice = true)
        },
        onError = { message, _ ->
          JarvisForegroundService.setExternalMicInUse(false)
          _uiState.update {
            it.copy(
              micListeningActive = false,
              partialTranscript = "",
              voiceAmplitude = 0f,
              voiceWaveformBands = List(8) { 0f },
              aiStage = if (it.aiLoading) it.aiStage else AiProcessingStage.IDLE,
              micStatusMessage = message,
            )
          }
        },
      )
    } else {
      _uiState.update {
        it.copy(
          micListeningActive = true,
          speechRecognitionAvailable = false,
          micStatusMessage =
            "Speech recognition service unavailable on this device; audio energy meter active. Use Chat input for commands.",
          aiStage = AiProcessingStage.LISTENING,
        )
      }
      voiceAmplitudeAnalyzer.start(
        scope = viewModelScope,
        onSample = { sample ->
          _uiState.update { state ->
            if (!state.micListeningActive) state
            else {
              state.copy(
                voiceAmplitude = sample.normalizedLevel,
                voiceDecibels = sample.decibels,
                voiceWaveformBands = sample.waveformBands,
              )
            }
          }
        },
        onError = { err ->
          _uiState.update {
            it.copy(
              micListeningActive = false,
              voiceAmplitude = 0f,
              micStatusMessage = err,
              aiStage = AiProcessingStage.IDLE,
            )
          }
        },
      )
    }
  }

  private fun stopVoiceListening(keepMessage: Boolean) {
    voiceCoordinator.stopTurn()
    speechEngine.stopListening()
    voiceAmplitudeAnalyzer.stop()
    JarvisForegroundService.setExternalMicInUse(false)
    _uiState.update {
      it.copy(
        micListeningActive = false,
        partialTranscript = "",
        voiceAmplitude = 0f,
        voiceDecibels = -60f,
        voiceWaveformBands = List(8) { 0f },
        aiStage = if (it.aiLoading) it.aiStage else AiProcessingStage.IDLE,
        micStatusMessage = if (keepMessage) it.micStatusMessage else null,
      )
    }
  }

  fun dismissMicStatusMessage() {
    _uiState.update { it.copy(micStatusMessage = null) }
  }

  // =====================================================================
  // IRON MAN PROFILE SETTINGS & PERSISTENCE
  // =====================================================================

  fun updateProfileSettings(updated: CoreProfileSettings) {
    _uiState.update { it.copy(profileSettings = updated) }
    persistAsync()
  }

  fun clearConversationHistory() {
    _uiState.update {
      it.copy(
        chatMessages = emptyList(),
        taskExecution = it.taskExecution.copy(completedActions = emptyList(), failedActions = emptyList()),
      )
    }
    persistAsync()
  }

  fun resetProfileDefaults() {
    _uiState.update { it.copy(profileSettings = CoreProfileSettings()) }
    persistAsync()
  }

  fun setVoiceGender(gender: VoiceGender) {
    _uiState.update { it.copy(voiceGender = gender) }
    persistAsync()
  }

  fun setSpeechLanguageMode(mode: SpeechLanguageMode) {
    JarvisForegroundService.setLanguageMode(mode)
    _uiState.update { it.copy(speechLanguageMode = mode) }
    persistAsync()
  }

  fun setTtsEnabled(enabled: Boolean) {
    if (!enabled) voiceCoordinator.interruptAssistant()
    _uiState.update { it.copy(ttsEnabled = enabled) }
    persistAsync()
  }

  fun setResponseMode(mode: AssistantResponseMode) {
    _uiState.update { it.copy(responseMode = mode) }
    persistAsync()
  }

  fun addAlias(name: String, boundGender: VoiceGender? = null): Boolean {
    val clean = DynamicAliasEngine.sanitizeAliasName(name)
    if (clean.isBlank() || DynamicAliasEngine.isProtectedPrimaryName(clean)) return false
    val cur = _uiState.value.aliases
    if (cur.any { it.name.equals(clean, ignoreCase = true) }) return false
    val created = DynamicAliasEngine.createAlias(clean, boundGender)
    val next = _uiState.value.aliases + created
    JarvisForegroundService.setActiveAliases(next)
    _uiState.update { it.copy(aliases = next) }
    persistAsync()
    return true
  }

  fun removeAlias(idOrName: String) {
    val next =
      _uiState.value.aliases.filterNot {
        it.id == idOrName || it.name.equals(idOrName, ignoreCase = true)
      }
    JarvisForegroundService.setActiveAliases(next)
    _uiState.update { s -> s.copy(aliases = next) }
    persistAsync()
  }

  fun toggleAliasEnabled(aliasId: String, enabled: Boolean) {
    val next =
      _uiState.value.aliases.map { a ->
        if (a.id == aliasId) a.copy(enabled = enabled) else a
      }
    JarvisForegroundService.setActiveAliases(next)
    _uiState.update { s -> s.copy(aliases = next) }
    persistAsync()
  }

  fun setAliasVoiceGender(aliasId: String, gender: VoiceGender?) {
    _uiState.update { s ->
      s.copy(
        aliases =
          s.aliases.map { a ->
            if (a.id == aliasId) a.copy(boundVoiceGender = gender) else a
          }
      )
    }
    persistAsync()
  }

  fun updateVoiceProfile(profile: VoiceProfile) {
    voiceCoordinator.updateVoiceProfile(profile)
    persistAsync()
  }

  fun setVoiceProvider(kind: VoiceProviderKind, proxyBaseUrl: String, clientToken: String = _uiState.value.voiceSystem.proxyClientToken) {
    voiceCoordinator.updateProvider(kind, proxyBaseUrl, clientToken)
    persistAsync()
  }

  fun openVoiceManager() {
    _vmStatusBanner.value = null
    _uiState.update { it.copy(viewMode = ShowroomViewMode.VOICE_MANAGER, eyeHudExpanded = false) }
  }

  fun clearVoiceManagerBanner() {
    _vmStatusBanner.value = null
  }

  fun setGeminiVoiceName(gender: VoiceGender, voiceName: String) {
    voiceCoordinator.updateGeminiVoiceName(gender, voiceName)
    _vmStatusBanner.value =
      true to
        "${if (gender == VoiceGender.FEMALE) "নারী" else "পুরুষ"} AI ভয়েস নির্ধারণ করা হয়েছে: $voiceName (Gemini 3.1 Flash TTS)"
    persistAsync()
  }

  fun activateVoiceProfile(gender: VoiceGender) {
    _uiState.update { it.copy(voiceGender = gender) }
    val vs = _uiState.value.voiceSystem
    val p = vs.profileFor(gender)
    val usable = vs.isActiveVoiceUsable(gender)
    val genderBn = if (gender == VoiceGender.MALE) "পুরুষ" else "নারী"
    val activeLabel =
      if (vs.providerKind == VoiceProviderKind.GEMINI_AI_VOICE) {
        val gName =
          if (gender == VoiceGender.FEMALE) vs.geminiVoiceName else vs.geminiMaleVoiceName
        "Gemini 3.1 Flash TTS • $gName"
      } else {
        p.displayName
      }
    _vmStatusBanner.value =
      if (usable) {
        true to "$genderBn প্রোফাইল নির্বাচন ও সক্রিয় করা হয়েছে ($activeLabel)।"
      } else {
        false to "$genderBn প্রোফাইল নির্বাচিত হয়েছে, তবে ভয়েস মডেল এখনো প্রস্তুত নয় (${p.modelStatus.bnLabel})। কোনো ডিফল্ট ভয়েস ব্যবহার করা হবে না।"
      }
    persistAsync()
  }

  fun setVoiceLanguagePreference(
    gender: VoiceGender,
    preference: com.example.model.VoiceLanguagePreference,
  ) {
    val curProfile = _uiState.value.voiceSystem.profileFor(gender)
    val defaultTag =
      when (preference) {
        com.example.model.VoiceLanguagePreference.ENGLISH_EN_US -> "en-US"
        else -> "bn-BD"
      }
    voiceCoordinator.updateVoiceProfile(
      curProfile.copy(
        languagePreference = preference,
        languageTag = defaultTag,
      )
    )
    persistAsync()
  }

  fun saveAndVerifyVoiceProvider(
    kind: VoiceProviderKind,
    proxyBaseUrl: String,
    clientToken: String,
  ) {
    voiceCoordinator.updateProvider(kind, proxyBaseUrl, clientToken)
    persistAsync()
    viewModelScope.launch {
      _vmBusy.value = true
      val (ok, detail) = voiceCoordinator.checkProviderHealth(kind)
      _uiState.update { s ->
        s.copy(
          voiceSystem =
            s.voiceSystem.copy(
              providerHealthSummary = detail,
              connectionStatus =
                when {
                  kind == VoiceProviderKind.GEMINI_AI_VOICE ->
                    when {
                      !ok -> com.example.model.VoiceConnectionStatus.DEGRADED
                      s.voiceSystem.connectionStatus == com.example.model.VoiceConnectionStatus.CONNECTED &&
                        s.voiceSystem.lastProviderError == null ->
                        com.example.model.VoiceConnectionStatus.CONNECTED
                      else -> com.example.model.VoiceConnectionStatus.UNCONFIGURED
                    }
                  kind == VoiceProviderKind.GEMINI_LIVE_AUDIO_RESERVED ->
                    com.example.model.VoiceConnectionStatus.UNCONFIGURED
                  proxyBaseUrl.trim().isBlank() || !proxyBaseUrl.trim().startsWith("https://") ->
                    com.example.model.VoiceConnectionStatus.UNCONFIGURED
                  !ok -> com.example.model.VoiceConnectionStatus.DEGRADED
                  !s.voiceSystem.maleProfile.hasRealVoiceId && !s.voiceSystem.femaleProfile.hasRealVoiceId ->
                    com.example.model.VoiceConnectionStatus.ENROLLMENT_REQUIRED
                  else -> com.example.model.VoiceConnectionStatus.CONNECTED
                },
            )
        )
      }
      _vmStatusBanner.value = ok to detail
      _vmBusy.value = false
      persistAsync()
    }
  }

  fun importVoiceSampleFromUri(gender: VoiceGender, uri: android.net.Uri) {
    val app = getApplication<Application>()
    val genderBn = if (gender == VoiceGender.MALE) "পুরুষ" else "নারী"
    val resolver = app.contentResolver
    val mimeType = try { resolver.getType(uri) } catch (_: Throwable) { null }
    var displayName = "voice_sample"
    try {
      resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
          val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
          if (idx >= 0) displayName = c.getString(idx) ?: displayName
        }
      }
    } catch (_: Throwable) {}

    viewModelScope.launch {
      _vmBusy.value = true
      _vmStatusBanner.value = true to "$genderBn অডিও স্যাম্পল যাচাই ও সংরক্ষণ করা হচ্ছে..."
      val result = voiceSampleStorage.importFromDocumentUri(gender, uri, displayName, mimeType)
      result
        .onSuccess { analysis ->
          applyImportedSampleAnalysis(gender, analysis, isReplacement = true)
          _vmStatusBanner.value =
            true to
              "$genderBn রেফারেন্স স্যাম্পল সংরক্ষিত (${analysis.fileName}, ${String.format(Locale.ROOT, "%.1f", analysis.durationSec)}s)। নোট: এটি এখনো তৈরি ভয়েস মডেল নয়।"
        }
        .onFailure { err ->
          _vmStatusBanner.value =
            false to (err.localizedMessage ?: "অডিও ফাইল ইম্পোর্ট করা যায়নি।")
        }
      _vmBusy.value = false
    }
  }

  fun startRecordingVoiceSample(gender: VoiceGender) {
    if (_vmRecordingGender.value != null) {
      stopAndSaveVoiceRecording()
      return
    }
    if (!refreshMicPermissionStatus()) {
      _vmStatusBanner.value = false to "ভয়েস রেকর্ড করতে আগে মাইক্রোফোন (RECORD_AUDIO) অনুমতি দিন।"
      return
    }
    // Pause background Always Listening & preview cleanly so mic never clashes
    JarvisForegroundService.setExternalMicInUse(true)
    voiceCoordinator.interruptAssistant()
    voiceSampleStorage.stopPreview()
    _vmPreviewGender.value = null

    val dest = voiceSampleStorage.newRecordingDestination(gender)
    _vmRecordingGender.value = gender
    _vmRecordingElapsedSec.value = 0
    _vmRecordingAmplitude.value = 0f
    _vmStatusBanner.value = true to "রেকর্ডিং চলছে... স্পষ্টভাবে বাংলা ও ইংরেজিতে কমপক্ষে ১৫–৩০ সেকেন্ড বলুন।"

    voiceSampleRecorder.startRecording(
      scope = viewModelScope,
      destFile = dest,
      onAmplitude = { amp -> _vmRecordingAmplitude.value = amp },
      onElapsedSec = { sec -> _vmRecordingElapsedSec.value = sec },
      onCompleted = { recordedFile ->
        viewModelScope.launch {
          _vmRecordingGender.value = null
          _vmRecordingAmplitude.value = 0f
          JarvisForegroundService.setExternalMicInUse(false)
          _vmBusy.value = true
          voiceSampleStorage.registerRecordedWav(gender, recordedFile)
            .onSuccess { analysis ->
              applyImportedSampleAnalysis(gender, analysis, isReplacement = true)
              _vmStatusBanner.value =
                true to
                  "রেকর্ডিং সংরক্ষিত (${String.format(Locale.ROOT, "%.1f", analysis.durationSec)}s, ${analysis.sampleRateHz} Hz)। নোট: ভয়েস ক্লোনিং সম্পন্ন করতে প্রোভাইডার মডেল তৈরি করুন।"
            }
            .onFailure { err ->
              _vmStatusBanner.value = false to (err.localizedMessage ?: "রেকর্ডিং সংরক্ষণ ব্যর্থ হয়েছে।")
            }
          _vmBusy.value = false
        }
      },
      onError = { msg ->
        viewModelScope.launch {
          _vmRecordingGender.value = null
          _vmRecordingAmplitude.value = 0f
          JarvisForegroundService.setExternalMicInUse(false)
          _vmStatusBanner.value = false to msg
        }
      },
    )
  }

  fun stopAndSaveVoiceRecording() {
    voiceSampleRecorder.stopRecording()
  }

  private fun applyImportedSampleAnalysis(
    gender: VoiceGender,
    analysis: com.example.voice.VoiceSampleAnalysis,
    isReplacement: Boolean,
  ) {
    val cur = _uiState.value.voiceSystem.profileFor(gender)
    val genderLabel = if (gender == VoiceGender.MALE) "Male Voice" else "Female Voice"
    val nextProfile =
      cur.copy(
        displayName = "$genderLabel (${analysis.fileName.substringBeforeLast('.')})",
        authorizedSourceClipName = analysis.fileName,
        originalSamplePath = analysis.originalPath,
        preparedSamplePath = analysis.preparedPath,
        sampleFormat = analysis.format,
        sampleDurationSec = analysis.durationSec,
        sampleRateHz = analysis.sampleRateHz,
        sampleChannels = analysis.channels,
        sampleSizeBytes = analysis.sizeBytes,
        sampleStatus = analysis.sampleStatus,
        sampleQuality = analysis.quality,
        // Uploading a new sample resets modelId honestly because a new recording requires a new clone/model
        voiceId = if (isReplacement) "" else cur.voiceId,
        modelStatus = com.example.model.VoiceModelStatus.SAMPLE_ONLY_NO_MODEL,
        enrollmentStatus = com.example.model.VoiceEnrollmentStatus.PENDING_CLEAN_AUDIO_AND_CONSENT,
        referenceClipAuditNote = analysis.qualityNote,
        lastTestSummary = "নতুন রেফারেন্স স্যাম্পল যুক্ত হয়েছে — এখনো কোনো ভয়েস মডেল যাচাই হয়নি।",
      )
    _uiState.update { s ->
      s.copy(
        voiceSystem =
          s.voiceSystem.copy(
            maleProfile = if (gender == VoiceGender.MALE) nextProfile else s.voiceSystem.maleProfile,
            femaleProfile = if (gender == VoiceGender.FEMALE) nextProfile else s.voiceSystem.femaleProfile,
            maleInitialSeedConsumed = if (gender == VoiceGender.MALE) true else s.voiceSystem.maleInitialSeedConsumed,
            connectionStatus = com.example.model.VoiceConnectionStatus.ENROLLMENT_REQUIRED,
          )
      )
    }
    persistAsync()
  }

  fun previewVoiceSample(gender: VoiceGender) {
    if (_vmPreviewGender.value == gender) {
      stopVoiceSamplePreview()
      return
    }
    val profile = _uiState.value.voiceSystem.profileFor(gender)
    val pathToPlay =
      when {
        voiceSampleStorage.sampleFileExists(profile.originalSamplePath) -> profile.originalSamplePath
        voiceSampleStorage.sampleFileExists(profile.preparedSamplePath) -> profile.preparedSamplePath
        else -> ""
      }
    if (pathToPlay.isBlank()) {
      _vmStatusBanner.value = false to "প্রিভিউ করার জন্য কোনো সংরক্ষিত অডিও স্যাম্পল পাওয়া যায়নি।"
      return
    }
    voiceCoordinator.interruptAssistant()
    voiceSampleStorage.previewLocalSample(
      filePath = pathToPlay,
      volume = _uiState.value.profileSettings.voiceVolume,
      onPlayingChanged = { playing ->
        _vmPreviewGender.value = if (playing) gender else null
      },
      onError = { err ->
        _vmPreviewGender.value = null
        _vmStatusBanner.value = false to err
      },
    )
    _vmStatusBanner.value = true to "স্যাম্পল প্রিভিউ চলছে (এটি মূল/রেকর্ডেড রেফারেন্স অডিও, AI ক্লোন নয়)।"
  }

  fun stopVoiceSamplePreview() {
    voiceSampleStorage.stopPreview()
    _vmPreviewGender.value = null
  }

  fun removeVoiceSample(gender: VoiceGender) {
    stopVoiceSamplePreview()
    viewModelScope.launch {
      voiceSampleStorage.removeSampleFiles(gender)
      val emptyProfile =
        if (gender == VoiceGender.MALE) {
          com.example.model.defaultMaleVoiceProfile().copy(
            displayName = "Male Voice (Not configured)",
            authorizedSourceClipName = "",
            originalSamplePath = "",
            preparedSamplePath = "",
            sampleFormat = "",
            sampleDurationSec = 0.0,
            sampleRateHz = 0,
            sampleChannels = 0,
            sampleSizeBytes = 0L,
            sampleStatus = com.example.model.VoiceSampleStatus.NOT_CONFIGURED,
            sampleQuality = com.example.model.VoiceSampleQuality.NONE,
            modelStatus = com.example.model.VoiceModelStatus.NOT_CONFIGURED,
            enrollmentStatus = com.example.model.VoiceEnrollmentStatus.NOT_CONFIGURED,
            voiceId = "",
            referenceClipAuditNote =
              "মুছে ফেলা হয়েছে। File Manager থেকে নতুন WAV/MP3/M4A আপলোড করুন অথবা সরাসরি রেকর্ড করুন।",
            lastTestSummary = "",
            lastVerifiedAtLabel = "",
          )
        } else {
          com.example.model.defaultFemaleVoiceProfile()
        }
      _uiState.update { s ->
        s.copy(
          voiceSystem =
            s.voiceSystem.copy(
              maleProfile = if (gender == VoiceGender.MALE) emptyProfile else s.voiceSystem.maleProfile,
              femaleProfile = if (gender == VoiceGender.FEMALE) emptyProfile else s.voiceSystem.femaleProfile,
              maleInitialSeedConsumed = if (gender == VoiceGender.MALE) true else s.voiceSystem.maleInitialSeedConsumed,
            )
        )
      }
      _vmStatusBanner.value =
        true to "${if (gender == VoiceGender.MALE) "পুরুষ" else "নারী"} ভয়েস প্রোফাইল ও সংরক্ষিত অডিও মুছে ফেলা হয়েছে।"
      persistAsync()
    }
  }

  fun enrollVoiceSampleToProxy(
    gender: VoiceGender,
    consentConfirmed: Boolean,
    authorizationNote: String,
  ) {
    val profile = _uiState.value.voiceSystem.profileFor(gender)
    val fileToUpload =
      when {
        voiceSampleStorage.sampleFileExists(profile.preparedSamplePath) -> java.io.File(profile.preparedSamplePath)
        voiceSampleStorage.sampleFileExists(profile.originalSamplePath) -> java.io.File(profile.originalSamplePath)
        else -> null
      }
    if (fileToUpload == null) {
      _vmStatusBanner.value = false to "এনরোলমেন্টের আগে একটি বৈধ অডিও স্যাম্পল আপলোড বা রেকর্ড করুন।"
      return
    }
    viewModelScope.launch {
      _vmBusy.value = true
      when (val out = voiceCoordinator.enrollSampleViaProxy(gender, fileToUpload, consentConfirmed, authorizationNote)) {
        is com.example.voice.VoiceEnrollmentOutcome.Enrolled -> {
          voiceCoordinator.updateVoiceProfile(
            profile.copy(
              voiceId = out.voiceId,
              modelStatus = com.example.model.VoiceModelStatus.ENROLLED_UNVERIFIED,
            )
          )
          _vmStatusBanner.value = true to "Voice ID লক হয়েছে (${out.voiceId})। এখন Test Voice চালিয়ে যাচাই করুন।"
          persistAsync()
        }
        is com.example.voice.VoiceEnrollmentOutcome.Failed -> {
          _vmStatusBanner.value = false to out.errorMessage
        }
      }
      _vmBusy.value = false
    }
  }

  fun testVoiceIdentity(gender: VoiceGender) {
    val vs = _uiState.value.voiceSystem
    val profile = vs.profileFor(gender)
    val genderBn = if (gender == VoiceGender.MALE) "পুরুষ" else "নারী"
    val targetTag =
      com.example.voice.VoiceLanguageDetector.resolveLanguageTag(
        text = if (profile.languagePreference == com.example.model.VoiceLanguagePreference.ENGLISH_EN_US) "hello" else "আসসালামু আলাইকুম",
        preference = profile.languagePreference,
      )
    val sampleText =
      com.example.voice.VoiceLanguageDetector.shortTestSentenceFor(
        genderLabelBn = genderBn,
        languageTag = targetTag,
        profileName = profile.displayName,
      )
    _uiState.update { it.copy(voiceGender = gender) }
    viewModelScope.launch {
      _vmBusy.value = true
      val (_, outcome) =
        voiceCoordinator.speakWithLockedIdentity(
          rawReply = sampleText,
          userText = "ভয়েস টেস্ট",
          gender = gender,
          speedMultiplier = _uiState.value.profileSettings.voiceSpeed,
          volume = _uiState.value.profileSettings.voiceVolume,
        )
      _vmStatusBanner.value =
        when (outcome) {
          is com.example.voice.SynthesisOutcome.Started ->
            true to "সফল • ${profile.displayName} • ${vs.providerKind.label} • $targetTag"
          is com.example.voice.SynthesisOutcome.Failed ->
            false to outcome.errorMessage
        }
      _vmBusy.value = false
      persistAsync()
    }
  }

  fun deleteMemory(memoryId: String) {
    _uiState.update { s -> s.copy(approvedMemories = s.approvedMemories.filterNot { it.id == memoryId }) }
    persistAsync()
  }

  fun clearAllMemories() {
    _uiState.update { it.copy(approvedMemories = emptyList()) }
    persistAsync()
  }

  fun runSelfDiagnostics() {
    viewModelScope.launch {
      val report =
        SelfDiagnosticEngine.runFullDiagnostics(
          context = getApplication(),
          state = _uiState.value,
          voiceCoordinator = voiceCoordinator,
          attemptSafeRecovery = true,
        )
      _uiState.update { it.copy(diagnosticReport = report) }
    }
  }

  private fun speakJarvisReply(
    replyText: String,
    userText: String = "",
    isCommandExecution: Boolean = false,
    overrideGender: VoiceGender? = null,
    queueAdd: Boolean = false,
  ): Boolean {
    val s = _uiState.value
    if (!s.ttsEnabled || replyText.isBlank()) {
      VoicePipelineDiagnostics.updateAoedeStatus(if (!s.ttsEnabled) "DISABLED (TTS toggle OFF)" else "SKIPPED (empty reply)")
      return false
    }
    // Respect SMART / VOICE / SILENT response modes
    when (s.responseMode) {
      AssistantResponseMode.SILENT -> {
        VoicePipelineDiagnostics.updateAoedeStatus("SKIPPED (SILENT response mode)")
        return false
      }
      AssistantResponseMode.SMART -> if (isCommandExecution && replyText.length < 42) {
        VoicePipelineDiagnostics.updateAoedeStatus("SKIPPED (SMART mode short confirmation)")
        return false
      }
      AssistantResponseMode.VOICE -> Unit
    }
    val chosenGender = overrideGender ?: s.voiceGender
    val nextRomantic = EmotionalSpeechEngine.updateRomanticMode(userText, s.voiceSystem.romanticModeActive)
    if (nextRomantic != s.voiceSystem.romanticModeActive) {
      _uiState.update { it.copy(voiceSystem = it.voiceSystem.copy(romanticModeActive = nextRomantic)) }
    }
    viewModelScope.launch {
      voiceCoordinator.speakWithLockedIdentity(
        rawReply = replyText,
        userText = userText,
        gender = chosenGender,
        speedMultiplier = s.profileSettings.voiceSpeed,
        volume = s.profileSettings.voiceVolume,
        queueAdd = queueAdd,
      )
    }
    return true
  }

  // =====================================================================
  // AI BRAIN, INTERNET SEARCH, OFFLINE MODE & TASK EXECUTION ENGINE
  // =====================================================================

  fun submitUserCommand(rawText: String, fromVoice: Boolean = false) {
    val text = rawText.trim()
    if (text.isBlank()) return
    if (_uiState.value.aiLoading) {
      VoicePipelineDiagnostics.record(
        VoicePipelineState.VOICE_PIPELINE_ERROR,
        "Request busy (aiLoading=true); could not process: $text",
      )
      _uiState.update { it.copy(micStatusMessage = "আগের প্রশ্নের উত্তর তৈরি হচ্ছে — একটু অপেক্ষা করে আবার বলুন।") }
      return
    }
    val nowMs = System.currentTimeMillis()
    val normalizedDuplicateKey = text.lowercase()
    if (normalizedDuplicateKey == lastSubmittedCommand && (nowMs - lastSubmittedAtMs) < 1500L) {
      return
    }
    lastSubmittedCommand = normalizedDuplicateKey
    lastSubmittedAtMs = nowMs

    val lastEvent = VoicePipelineDiagnostics.snapshot.value.recentEvents.lastOrNull()
    val alreadyLoggedSameTranscript =
      lastEvent?.stage == VoicePipelineState.TRANSCRIPT_RECEIVED &&
        lastEvent.detail.endsWith(text)
    if (!alreadyLoggedSameTranscript) {
      VoicePipelineDiagnostics.record(
        VoicePipelineState.TRANSCRIPT_RECEIVED,
        "${if (fromVoice) "voice" else "text"}: $text",
      )
    }
    val traceId = UUID.randomUUID().toString()
    VoicePipelineDiagnostics.startTrace(traceId = traceId, transcript = text)

    // Refresh genuine Android hardware/permission snapshot synchronously before routing
    val freshTelemetry = AndroidDeviceTelemetryReader.readSnapshot(getApplication())
    _uiState.update { it.copy(deviceTelemetry = freshTelemetry) }

    val timeStr = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
    val userMsg =
      ChatMessageUi(
        id = UUID.randomUUID().toString(),
        role = ChatMessageRole.USER,
        text = text,
        timestampLabel = timeStr,
      )

    val current = _uiState.value
    val isOnline = current.isEffectivelyOnline
    val cloudAiAllowed = current.profileSettings.allowExternalGeminiAi
    val preferBengali =
      current.speechLanguageMode != SpeechLanguageMode.ENGLISH || text.any { it in '\u0980'..'\u09FF' }

    // 0. Check dynamic alias wake-word + bound voice gender
    val aliasMatch = DynamicAliasEngine.matchAndStripWakeWord(text, current.aliases)
    val boundAliasGender = (aliasMatch as? AliasMatchResult.MatchedWakeWord)?.matchedAlias?.boundVoiceGender
    val effectiveUserText =
      (aliasMatch as? AliasMatchResult.MatchedWakeWord)?.remainingCommand?.ifBlank { text } ?: text

    // 0.5 Dynamic Aliases, Response Mode, Language, Memory, Listening & "Nothing needed" intents
    val controlIntent = DynamicAliasEngine.parseControlIntent(effectiveUserText)
    if (controlIntent != AliasCommandIntent.None) {
      VoicePipelineDiagnostics.record(
        VoicePipelineState.INTENT_ROUTED,
        "CONTROL_INTENT: ${controlIntent::class.simpleName}",
      )
      val controlReply = handleControlIntent(controlIntent, timeStr, preferBengali)
      if (controlReply != null) {
        val replyMsg =
          ChatMessageUi(
            id = UUID.randomUUID().toString(),
            role = ChatMessageRole.JARVIS,
            text = controlReply,
            timestampLabel = timeStr,
          )
        _uiState.update { s ->
          syncDerivedTabMirrors(
            s.copy(
              chatMessages = s.chatMessages + userMsg + replyMsg,
              aiStage = AiProcessingStage.RESPONDING,
              lastTranscript = text,
            )
          )
        }
        speakJarvisReply(
          replyText = controlReply,
          userText = text,
          overrideGender = boundAliasGender,
        )
        persistAsync()
        return
      }
    }

    // 1. Offline Mode, External AI Disabled, OR Instant Local/Bengali Command Fast-Path
    val fgPkg = JarvisAccessibilityService.currentForegroundPackage.value
    val ownPkg = getApplication<Application>().packageName
    val localDecision =
      OfflineCommandProcessor.tryHandle(
        text = text,
        telemetry = freshTelemetry,
        context = conversationContext,
        languageMode = current.speechLanguageMode,
        aliases = current.aliases,
        foregroundPackage = fgPkg,
        ownPackageName = ownPkg,
      )
    val isOnlineConversationGreeting =
      isOnline &&
        cloudAiAllowed &&
        localDecision.handledLocally &&
        localDecision.actions.isEmpty() &&
        !localDecision.awaitVoiceFollowUp &&
        !localDecision.needsClarification
    if (!isOnline || !cloudAiAllowed || (localDecision.handledLocally && !isOnlineConversationGreeting)) {
      val localRoute =
        when {
          localDecision.handledLocally ->
            "LOCAL_COMMAND: ${localDecision.actions.firstOrNull()?.type?.name ?: "REPLY"}"
          !cloudAiAllowed -> "CLOUD_AI_DISABLED"
          else -> "OFFLINE_LOCAL"
        }
      VoicePipelineDiagnostics.record(VoicePipelineState.INTENT_ROUTED, localRoute)
      VoicePipelineDiagnostics.updateTrace(
        traceId = traceId,
        selectedModel = "LOCAL_ROUTER",
        apiRequestStatus = if (localDecision.handledLocally) "LOCAL" else "OFFLINE",
        responseStatus = "OK",
        commandClassification = if (localDecision.actions.isNotEmpty()) "COMMAND" else "LOCAL_REPLY",
        selectedFunction = localDecision.actions.firstOrNull()?.type?.name ?: "",
        functionArgs = localDecision.actions.firstOrNull()?.target.orEmpty(),
      )
      conversationContext = localDecision.updatedContext
      val effectiveReply =
        if (!localDecision.handledLocally && !cloudAiAllowed) {
          if (preferBengali) {
            "জি স্যার, প্রাইভেট সেটিংসে ক্লাউড এআই (Gemini) বন্ধ রাখা হয়েছে। তবে আপনি বাংলায় অ্যাপ খোলা, ব্যাটারি/স্টোরেজ, ফাইল, এসএমএস বা হোম-ব্যাক কমান্ডগুলো অফলাইনেই ব্যবহার করতে পারবেন।"
          } else {
            "External Cloud AI (Gemini) is disabled in your Private Settings, Sir. Local device commands remain active."
          }
        } else {
          localDecision.reply
        }
      val localSteps =
        localDecision.actions.mapIndexed { idx, act ->
          ExecutionStepUi(
            id = "local_$idx",
            label = describeActionStep(act),
            detail = act.target.ifBlank { "On-Device Execution" },
            status = ExecutionStepStatus.PENDING,
          )
        }
      val replyMsg =
        ChatMessageUi(
          id = UUID.randomUUID().toString(),
          role = ChatMessageRole.JARVIS,
          text = effectiveReply,
          timestampLabel = timeStr,
          planSteps = localSteps.map { it.label },
        )
      val targetTab =
        ShowroomScreenId.entries.firstOrNull { it.number == localDecision.relevantTabNumber }
          ?: ShowroomScreenId.AI_PROCESSING

      _uiState.update { state ->
        syncDerivedTabMirrors(
          state.copy(
            chatMessages = state.chatMessages + userMsg + replyMsg,
            aiStage = AiProcessingStage.RESPONDING,
            corePulseBurstId = state.corePulseBurstId + 1,
            voicePulseRingTriggerId = state.voicePulseRingTriggerId + 1,
            lastTranscript = text,
            taskExecution =
              state.taskExecution.copy(
                isRunning = localDecision.actions.isNotEmpty(),
                currentCommand = text,
                currentPhaseLabel =
                  when {
                    localDecision.handledLocally -> "স্থানীয় কমান্ড কার্যকর হচ্ছে"
                    !cloudAiAllowed -> "প্রাইভেট লোকাল মোড"
                    else -> "অফলাইন মোড"
                  },
                steps = localSteps,
              ),
          )
        )
      }
      focusTabToFront(targetTab)
      // For direct app launches, execute FIRST and report the truthful real Android outcome
      // so JARVIS never falsely claims "Launching X" when X is not installed.
      val isSingleDirectAppLaunch =
        localDecision.actions.size == 1 &&
          localDecision.actions.first().type == PlannedActionType.NATIVE_OPEN_APP
      if (isSingleDirectAppLaunch) {
        viewModelScope.launch {
          val launchAct = localDecision.actions.first()
          JarvisForegroundService.setProcessingState(true)
          updateExecutionStep("local_0", ExecutionStepStatus.RUNNING, describeActionStep(launchAct))
          val outcome = executePlannedAction(launchAct)
          VoicePipelineDiagnostics.updateCommandResult(
            "${launchAct.type.name}(${launchAct.target}) -> ${outcome.summary}",
            succeeded = outcome.succeeded,
          )
          VoicePipelineDiagnostics.updateTrace(
            traceId = traceId,
            executionResult = "${if (outcome.succeeded) "OK" else "FAILED"}: ${outcome.summary}",
          )
          VoicePipelineDiagnostics.record(
            if (outcome.succeeded) VoicePipelineState.APP_COMMAND_EXECUTED else VoicePipelineState.VOICE_PIPELINE_ERROR,
            "${if (outcome.succeeded) "OK" else "Action FAILED"} ${launchAct.type.name}: ${outcome.summary}",
          )
          updateExecutionStep(
            "local_0",
            if (outcome.succeeded) ExecutionStepStatus.DONE else ExecutionStepStatus.FAILED,
            outcome.summary,
          )
          val truthfulReply =
            if (outcome.succeeded) {
              effectiveReply
            } else {
              outcome.spokenFeedback ?: outcome.summary
            }
          val truthfulMsg =
            ChatMessageUi(
              id = UUID.randomUUID().toString(),
              role = ChatMessageRole.JARVIS,
              text = truthfulReply,
              timestampLabel = timeStr,
              planSteps = localSteps.map { it.label },
            )
          _uiState.update { state ->
            syncDerivedTabMirrors(
              state.copy(
                chatMessages = state.chatMessages.dropLast(1) + truthfulMsg,
                aiStage = AiProcessingStage.RESPONDING,
                taskExecution =
                  state.taskExecution.copy(
                    isRunning = false,
                    currentPhaseLabel = if (outcome.succeeded) "সম্পন্ন হয়েছে" else "অ্যাপ খোলা যায়নি",
                    completedActions =
                      if (outcome.succeeded) (state.taskExecution.completedActions + outcome.summary).takeLast(12)
                      else state.taskExecution.completedActions,
                    failedActions =
                      if (!outcome.succeeded) (state.taskExecution.failedActions + outcome.summary).takeLast(12)
                      else state.taskExecution.failedActions,
                  ),
              )
            )
          }
          JarvisForegroundService.setProcessingState(false)
          speakJarvisReply(
            replyText = truthfulReply,
            userText = text,
            isCommandExecution = true,
            overrideGender = boundAliasGender,
          )
          persistAsync()
        }
        return
      }

      val wantsFollowUp =
        fromVoice && (localDecision.awaitVoiceFollowUp || localDecision.needsClarification) && current.micPermissionGranted
      pendingFollowUpListenAfterSpeech = wantsFollowUp
      val queued =
        speakJarvisReply(
          replyText = effectiveReply,
          userText = text,
          isCommandExecution = localDecision.actions.isNotEmpty(),
          overrideGender = boundAliasGender,
        )
      if (wantsFollowUp && !queued) {
        pendingFollowUpListenAfterSpeech = false
        if (!JarvisForegroundService.isRunning.value && !_uiState.value.profileSettings.backgroundServiceEnabled) {
          viewModelScope.launch {
            delay(450L)
            val latest = _uiState.value
            if (!latest.micListeningActive &&
              !latest.isSpeaking &&
              !JarvisForegroundService.isRunning.value &&
              !latest.profileSettings.backgroundServiceEnabled
            ) {
              startVoiceListening()
            }
          }
        }
      }

      if (localDecision.actions.isNotEmpty()) {
        viewModelScope.launch {
          runActionSequence(localDecision.actions, prefix = "local", traceId = traceId)
          persistAsync()
        }
      } else {
        persistAsync()
      }
      return
    }

    // 2. Online Gemini AI + Live Internet Search + Execution Pipeline
    val initialSteps =
      listOf(
        ExecutionStepUi("understand", "Understanding Command", "\"$text\"", ExecutionStepStatus.RUNNING),
        ExecutionStepUi("plan", "Preparing Action Plan", "Evaluating target & permissions", ExecutionStepStatus.PENDING),
      )

    _uiState.update { state ->
      syncDerivedTabMirrors(
        state.copy(
          chatMessages = state.chatMessages + userMsg,
          aiLoading = true,
          aiLastError = null,
          aiStage = AiProcessingStage.THINKING,
          lastTranscript = text,
          taskExecution =
            state.taskExecution.copy(
              isRunning = true,
              currentCommand = text,
              currentPhaseLabel = "Understanding Command",
              steps = initialSteps,
            ),
        )
      )
    }
    VoicePipelineDiagnostics.record(VoicePipelineState.INTENT_ROUTED, "GEMINI_AI: $text")
    JarvisForegroundService.setProcessingState(true)
    focusTabToFront(ShowroomScreenId.AI_PROCESSING)

    viewModelScope.launch {
      try {
        val snap = _uiState.value
        VoicePipelineDiagnostics.updateModelStatus(
          JarvisAiBrain.PRIMARY_MODEL_NAME,
          "REQUESTING (${snap.speechLanguageMode.name}, fn-tools)",
          isRequestStage = true,
        )
        VoicePipelineDiagnostics.updateTrace(
          traceId = traceId,
          selectedModel = JarvisAiBrain.PRIMARY_MODEL_NAME,
          apiRequestStatus = "SENT",
          commandClassification = "AI_ROUTING",
        )
        VoicePipelineDiagnostics.record(
          VoicePipelineState.GEMINI_REQUEST_STARTED,
          "model=${JarvisAiBrain.PRIMARY_MODEL_NAME} lang=${snap.speechLanguageMode.name} text=$text",
        )
        val fnExecutor = createAndroidFunctionExecutor()
        val fcResult =
          aiBrain.processInputWithFunctionCalling(
            userText = text,
            history = snap.chatMessages.dropLast(1),
            telemetry = snap.deviceTelemetry,
            deviceOperator = snap.deviceOperator,
            profile = snap.profileSettings,
            capturedNotifications = snap.capturedNotifications,
            conversationContext = conversationContext,
            languageMode = snap.speechLanguageMode,
            approvedMemories = snap.approvedMemories,
            activeAliases = snap.aliases,
            responseMode = snap.responseMode,
            romanticModeActive = snap.voiceSystem.romanticModeActive,
            functionExecutor = fnExecutor,
            onStreamingHint = { hint ->
              _uiState.update { s ->
                s.copy(taskExecution = s.taskExecution.copy(currentPhaseLabel = hint))
              }
            },
            onFunctionExecuted = { exec ->
              val callSummary = JarvisFunctionCallingRegistry.formatCallSummary(exec.functionName, exec.args)
              VoicePipelineDiagnostics.updateCommandResult(
                "$callSummary -> ${exec.summary}",
                succeeded = exec.succeeded,
              )
              VoicePipelineDiagnostics.updateTrace(
                traceId = traceId,
                selectedFunction = exec.functionName,
                functionArgs = exec.args.entries.joinToString(",") { "${it.key}=${it.value.take(28)}" },
                executionResult = "${if (exec.succeeded) "OK" else "FAILED"}: ${exec.summary}",
              )
              VoicePipelineDiagnostics.record(
                if (exec.succeeded) VoicePipelineState.APP_COMMAND_EXECUTED else VoicePipelineState.VOICE_PIPELINE_ERROR,
                "${if (exec.succeeded) "OK" else "FAILED"} $callSummary: ${exec.summary}",
              )
            },
          )

        VoicePipelineDiagnostics.updateModelStatus(
          fcResult.modelName,
          "OK (calls=${fcResult.executedCalls.size}, reply=${fcResult.spokenReply.length}ch)",
          isRequestStage = false,
        )
        VoicePipelineDiagnostics.updateTrace(
          traceId = traceId,
          selectedModel = fcResult.modelName,
          apiRequestStatus = "OK",
          responseStatus = "OK (${fcResult.spokenReply.length}ch)",
          commandClassification = fcResult.classification,
        )
        VoicePipelineDiagnostics.record(
          VoicePipelineState.GEMINI_RESPONSE_RECEIVED,
          "model=${fcResult.modelName} calls=${fcResult.executedCalls.size} replyLen=${fcResult.spokenReply.length}",
        )

        conversationContext = conversationContext.copy(pendingClarification = null)
        val targetTab =
          ShowroomScreenId.entries.firstOrNull { it.number == fcResult.relevantTabNumber }
            ?: ShowroomScreenId.AI_PROCESSING
        focusTabToFront(targetTab)

        val executedSteps =
          fcResult.executedCalls.mapIndexed { idx, exec ->
            ExecutionStepUi(
              id = "fn_$idx",
              label = "Function: ${exec.functionName}",
              detail = exec.summary,
              status =
                when {
                  exec.requiresConfirmation -> ExecutionStepStatus.PENDING
                  exec.succeeded -> ExecutionStepStatus.DONE
                  else -> ExecutionStepStatus.FAILED
                },
            )
          }
        val allSteps =
          listOf(
            ExecutionStepUi("understand", "Understanding Request", "Model: ${fcResult.modelName}", ExecutionStepStatus.DONE),
            ExecutionStepUi("plan", "Function Calling", "${fcResult.executedCalls.size} function(s) executed", ExecutionStepStatus.DONE),
          ) + executedSteps

        val jarvisReplyMsg =
          ChatMessageUi(
            id = UUID.randomUUID().toString(),
            role = ChatMessageRole.JARVIS,
            text = fcResult.spokenReply,
            timestampLabel = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date()),
            planSteps = executedSteps.map { "${it.label}: ${it.detail}" },
          )

        _uiState.update { s ->
          syncDerivedTabMirrors(
            s.copy(
              aiLoading = false,
              aiStage = AiProcessingStage.RESPONDING,
              chatMessages = s.chatMessages + jarvisReplyMsg,
              taskExecution =
                s.taskExecution.copy(
                  isRunning = false,
                  currentPhaseLabel = "Completed",
                  steps = allSteps,
                  completedActions =
                    (s.taskExecution.completedActions + fcResult.executedCalls.filter { it.succeeded }.map { it.summary })
                      .takeLast(12),
                  failedActions =
                    (s.taskExecution.failedActions + fcResult.executedCalls.filter { !it.succeeded }.map { it.summary })
                      .takeLast(12),
                ),
            )
          )
        }

        val wantsOnlineFollowUp =
          fromVoice &&
            fcResult.needsClarification &&
            _uiState.value.micPermissionGranted &&
            _uiState.value.pendingConfirmation == null
        pendingFollowUpListenAfterSpeech = wantsOnlineFollowUp
        val queued =
          speakJarvisReply(
            replyText = fcResult.spokenReply,
            userText = text,
            isCommandExecution = fcResult.executedCalls.isNotEmpty(),
            overrideGender = boundAliasGender,
          )
        if (wantsOnlineFollowUp && !queued) {
          pendingFollowUpListenAfterSpeech = false
          if (!JarvisForegroundService.isRunning.value && !_uiState.value.profileSettings.backgroundServiceEnabled) {
            viewModelScope.launch {
              delay(450L)
              val latest = _uiState.value
              if (!latest.micListeningActive &&
                !latest.isSpeaking &&
                !JarvisForegroundService.isRunning.value &&
                !latest.profileSettings.backgroundServiceEnabled
              ) {
                startVoiceListening()
              }
            }
          }
        }

        JarvisForegroundService.setProcessingState(false)
        _uiState.update { s ->
          syncDerivedTabMirrors(
            s.copy(
              aiStage = if (s.isSpeaking) AiProcessingStage.RESPONDING else AiProcessingStage.IDLE,
              taskExecution = s.taskExecution.copy(isRunning = false, currentPhaseLabel = "Completed"),
            )
          )
        }
        persistAsync()
      } catch (e: TimeoutCancellationException) {
        Log.e(TAG, "AI request timed out", e)
        val userErr = JarvisAiBrain.classifyUserFacingError(e, preferBengali)
        VoicePipelineDiagnostics.updateTrace(
          traceId = traceId,
          apiRequestStatus = "TIMEOUT",
          responseStatus = "ERROR",
          errorDetail = userErr,
        )
        handleAiError(text, userErr)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "AI brain execution failed", e)
        val userErr = JarvisAiBrain.classifyUserFacingError(e, preferBengali)
        VoicePipelineDiagnostics.updateTrace(
          traceId = traceId,
          apiRequestStatus = "ERROR",
          responseStatus = "ERROR",
          errorDetail = userErr,
        )
        handleAiError(text, userErr)
      }
    }
  }

  private fun createAndroidFunctionExecutor(): JarvisAndroidFunctionExecutor =
    JarvisAndroidFunctionExecutor(
      nativeController = nativeController,
      telemetryProvider = { _uiState.value.deviceTelemetry },
      onAppLaunched = { label, pkg ->
        conversationContext =
          conversationContext.copy(
            lastApp = label,
            lastLaunchedPackage = pkg,
            lastTopic = label,
            pendingClarification = null,
            ambiguousAppCandidates = emptyList(),
          )
        _uiState.update { s ->
          syncDerivedTabMirrors(
            s.copy(
              deviceOperator =
                s.deviceOperator.copy(
                  lastLaunchedApp = label,
                  lastTelegramStatus =
                    if (label.equals("telegram", ignoreCase = true)) "Launched on Device"
                    else s.deviceOperator.lastTelegramStatus,
                )
            )
          )
        }
      },
      onAmbiguousApps = { names ->
        conversationContext =
          conversationContext.copy(
            pendingClarification = com.example.ai.ClarificationType.APP_LAUNCH,
            ambiguousAppCandidates = names,
          )
      },
      onYouTubeSearched = { query, label, pkg, status ->
        conversationContext =
          conversationContext.copy(
            lastApp = if (pkg != null) "youtube" else conversationContext.lastApp,
            lastLaunchedPackage = pkg ?: conversationContext.lastLaunchedPackage,
            lastTopic = "youtube",
            lastYouTubeQuery = query,
            pendingClarification = null,
          )
        _uiState.update { s ->
          syncDerivedTabMirrors(
            s.copy(
              deviceOperator =
                s.deviceOperator.copy(
                  lastLaunchedApp = label ?: s.deviceOperator.lastLaunchedApp,
                  lastYouTubeQuery = query,
                  lastYouTubeStatus = status,
                )
            )
          )
        }
      },
      onScreenSnapshot = { snap ->
        _uiState.update { s ->
          s.copy(deviceOperator = s.deviceOperator.copy(screenSnapshot = snap))
        }
      },
      onRequestConfirmation = { pending ->
        _uiState.update { s ->
          s.copy(pendingConfirmation = pending)
        }
      },
      onReadNotifications = {
        val outcome = executePlannedAction(JarvisPlannedAction(PlannedActionType.NATIVE_READ_NOTIFICATIONS))
        com.example.ai.FunctionExecutionResult(
          functionName = JarvisFunctionCallingRegistry.FN_READ_DEVICE_STATUS,
          args = mapOf("section" to "NOTIFICATIONS"),
          succeeded = outcome.succeeded,
          summary = outcome.summary,
        )
      },
      onReadSms = {
        val outcome = executePlannedAction(JarvisPlannedAction(PlannedActionType.NATIVE_READ_SMS))
        com.example.ai.FunctionExecutionResult(
          functionName = JarvisFunctionCallingRegistry.FN_READ_DEVICE_STATUS,
          args = mapOf("section" to "SMS"),
          succeeded = outcome.succeeded,
          summary = outcome.summary,
        )
      },
      onStopListening = { setPermanentMicrophoneEnabled(false) },
    )

  private fun handleControlIntent(
    intent: AliasCommandIntent,
    timeStr: String,
    preferBengali: Boolean,
  ): String? {
    return when (intent) {
      is AliasCommandIntent.AddAlias -> {
        if (DynamicAliasEngine.isProtectedPrimaryName(intent.aliasName)) {
          "স্যার, 'JARVIS' আপনার স্থায়ী মূল নাম এবং এটি সবসময় সক্রিয় থাকে।"
        } else if (addAlias(intent.aliasName, intent.boundGender)) {
          "ঠিক আছে স্যার। এখন থেকে JARVIS অথবা ${intent.aliasName}—দুই নামেই সাড়া দেব।"
        } else {
          "স্যার, '${intent.aliasName}' নামটি ইতিমধ্যেই সক্রিয় এলিয়াস তালিকায় রয়েছে।"
        }
      }
      is AliasCommandIntent.DisableAlias -> {
        if (DynamicAliasEngine.isProtectedPrimaryName(intent.aliasName)) {
          "স্যার, মূল নাম 'JARVIS' কখনোই নিষ্ক্রিয় করা যাবে না।"
        } else {
          val match = _uiState.value.aliases.firstOrNull { it.name.equals(intent.aliasName, ignoreCase = true) }
          if (match != null) {
            toggleAliasEnabled(match.id, false)
            "ঠিক আছে স্যার, '${match.name}' নামটি নিষ্ক্রিয় করা হয়েছে। এখন এটি ডাকলে সাড়া দেব না। তবে JARVIS সবসময় সক্রিয় থাকবে।"
          } else {
            "স্যার, '${intent.aliasName}' নামে কোনো এলিয়াস খুঁজে পাইনি।"
          }
        }
      }
      is AliasCommandIntent.EnableAlias -> {
        val match = _uiState.value.aliases.firstOrNull { it.name.equals(intent.aliasName, ignoreCase = true) }
        if (match != null) {
          toggleAliasEnabled(match.id, true)
          "ঠিক আছে স্যার, '${match.name}' নামটি পুনরায় সক্রিয় করা হয়েছে।"
        } else {
          "স্যার, '${intent.aliasName}' নামে কোনো এলিয়াস খুঁজে পাইনি।"
        }
      }
      is AliasCommandIntent.RemoveAlias -> {
        if (DynamicAliasEngine.isProtectedPrimaryName(intent.aliasName)) {
          "স্যার, মূল নাম 'JARVIS' মুছে ফেলা যাবে না।"
        } else {
          val match = _uiState.value.aliases.firstOrNull { it.name.equals(intent.aliasName, ignoreCase = true) }
          if (match != null) {
            removeAlias(match.id)
            "ঠিক আছে স্যার, '${match.name}' এলিয়াসটি মুছে ফেলা হয়েছে।"
          } else {
            "স্যার, '${intent.aliasName}' নামে কোনো এলিয়াস তালিকায় নেই।"
          }
        }
      }
      AliasCommandIntent.ListAliases -> {
        val active = _uiState.value.aliases.filter { it.enabled }.map { it.name }
        val disabled = _uiState.value.aliases.filter { !it.enabled }.map { it.name }
        buildString {
          append("স্যার, স্থায়ী মূল নাম: JARVIS। ")
          if (active.isNotEmpty()) append("সক্রিয় এলিয়াস: ${active.joinToString(", ")}। ")
          if (disabled.isNotEmpty()) append("নিষ্ক্রিয় এলিয়াস: ${disabled.joinToString(", ")}।")
          if (active.isEmpty() && disabled.isEmpty()) append("এখনো কোনো অতিরিক্ত এলিয়াস যোগ করা হয়নি।")
        }
      }
      is AliasCommandIntent.ChangeMode -> {
        setResponseMode(intent.mode)
        if (preferBengali) "ঠিক আছে স্যার, ${intent.mode.bnLabel} চালু করা হয়েছে।"
        else "Switched to ${intent.mode.label}, Sir."
      }
      is AliasCommandIntent.ChangeLanguage -> {
        setSpeechLanguageMode(intent.languageMode)
        if (intent.languageMode == SpeechLanguageMode.ENGLISH) "Switched to English conversation mode, Sir."
        else "ঠিক আছে স্যার, বাংলা ভাষায় কথা বলছি।"
      }
      AliasCommandIntent.NothingNeeded -> {
        if (preferBengali) "ঠিক আছে স্যার। কোনো কিছু লাগলে আমাকে জানাবেন। আমি সাহায্যের জন্য প্রস্তুত আছি।"
        else "Very well, Sir. Let me know whenever you need anything. I am ready."
      }
      AliasCommandIntent.StartListening -> {
        setPermanentMicrophoneEnabled(true)
        if (JarvisForegroundService.isRunning.value || _uiState.value.profileSettings.backgroundServiceEnabled) {
          if (preferBengali) "ঠিক আছে স্যার, স্থায়ী মাইক্রোফোন ও ব্যাকগ্রাউন্ড লিসেনিং চালু করা হয়েছে।"
          else "Permanent microphone and background listening are ON, Sir."
        } else {
          if (preferBengali) "স্যার, মাইক্রোফোন চালু করতে আগে RECORD_AUDIO অনুমতি দিন।"
          else "Please grant microphone permission first, Sir."
        }
      }
      AliasCommandIntent.StopListening -> {
        setPermanentMicrophoneEnabled(false)
        if (preferBengali) "ঠিক আছে স্যার, মাইক্রোফোন এবং ব্যাকগ্রাউন্ড লিসেনিং সম্পূর্ণ বন্ধ করা হয়েছে।"
        else "Microphone and background listening are now OFF, Sir."
      }
      is AliasCommandIntent.RememberFact -> {
        val mem =
          UserApprovedMemory(
            id = UUID.randomUUID().toString(),
            key = intent.key,
            value = intent.value,
            savedAtLabel = timeStr,
          )
        _uiState.update { it.copy(approvedMemories = (it.approvedMemories + mem).takeLast(50)) }
        "ঠিক আছে স্যার, আপনার অনুমতি নিয়ে তথ্যটি নিরাপদ লোকাল মেমোরিতে সংরক্ষণ করেছি।"
      }
      AliasCommandIntent.ForgetMemory -> {
        clearAllMemories()
        "ঠিক আছে স্যার, সব সংরক্ষিত মেমোরি মুছে ফেলা হয়েছে।"
      }
      AliasCommandIntent.None -> null
    }
  }

  private suspend fun runActionSequence(
    actions: List<JarvisPlannedAction>,
    prefix: String,
    traceId: String? = null,
  ) {
    JarvisForegroundService.setProcessingState(true)
    val followUpSpeechParts = mutableListOf<String>()
    for ((idx, action) in actions.withIndex()) {
      val stepId = "${prefix}_$idx"
      updateExecutionStep(stepId, ExecutionStepStatus.RUNNING, describeActionStep(action))
      delay(280L)
      val outcome = executePlannedAction(action)
      if (!outcome.spokenFeedback.isNullOrBlank()) {
        followUpSpeechParts.add(outcome.spokenFeedback)
      }
      if (traceId != null) {
        VoicePipelineDiagnostics.updateTrace(
          traceId = traceId,
          selectedFunction = action.type.name,
          functionArgs = action.target.ifBlank { action.queryOrCode },
          executionResult = "${if (outcome.succeeded) "OK" else "FAILED"}: ${outcome.summary}",
        )
      }
      if (outcome.succeeded) {
        VoicePipelineDiagnostics.updateCommandResult(
          "${action.type.name}(${action.target}) -> ${outcome.summary}",
          succeeded = true,
        )
        VoicePipelineDiagnostics.record(
          VoicePipelineState.APP_COMMAND_EXECUTED,
          "OK ${action.type.name}: ${outcome.summary}",
        )
        updateExecutionStep(stepId, ExecutionStepStatus.DONE, outcome.summary)
        _uiState.update { s ->
          syncDerivedTabMirrors(
            s.copy(
              taskExecution =
                s.taskExecution.copy(
                  completedActions = (s.taskExecution.completedActions + outcome.summary).takeLast(12)
                )
            )
          )
        }
      } else {
        VoicePipelineDiagnostics.updateCommandResult(
          "${action.type.name}(${action.target}) -> ${outcome.summary}",
          succeeded = false,
        )
        VoicePipelineDiagnostics.record(
          VoicePipelineState.VOICE_PIPELINE_ERROR,
          "Action FAILED ${action.type.name}: ${outcome.summary}",
        )
        updateExecutionStep(stepId, ExecutionStepStatus.FAILED, outcome.summary)
        _uiState.update { s ->
          syncDerivedTabMirrors(
            s.copy(
              taskExecution =
                s.taskExecution.copy(
                  failedActions = (s.taskExecution.failedActions + outcome.summary).takeLast(12)
                )
            )
          )
        }
      }
      delay(180L)
    }

    if (followUpSpeechParts.isNotEmpty()) {
      val combinedFeedback = followUpSpeechParts.joinToString(" ")
      val timeStr = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
      _uiState.update { s ->
        s.copy(
          chatMessages =
            s.chatMessages +
              ChatMessageUi(
                id = UUID.randomUUID().toString(),
                role = ChatMessageRole.JARVIS,
                text = combinedFeedback,
                timestampLabel = timeStr,
              )
        )
      }
      speakJarvisReply(combinedFeedback, queueAdd = true)
    }

    JarvisForegroundService.setProcessingState(false)
    _uiState.update { s ->
      syncDerivedTabMirrors(
        s.copy(
          aiStage = if (s.isSpeaking) AiProcessingStage.RESPONDING else AiProcessingStage.IDLE,
          taskExecution =
            s.taskExecution.copy(
              isRunning = false,
              currentPhaseLabel = "সম্পন্ন হয়েছে (${actions.size}টি ধাপ)",
            ),
        )
      )
    }
  }

  private fun handleAiError(command: String, message: String) {
    JarvisForegroundService.setProcessingState(false)
    VoicePipelineDiagnostics.updateModelStatus("gemini-brain", "ERROR: $message", isRequestStage = false)
    VoicePipelineDiagnostics.record(
      VoicePipelineState.VOICE_PIPELINE_ERROR,
      "AI error for '$command': $message",
    )
    val preferBn = _uiState.value.speechLanguageMode != SpeechLanguageMode.ENGLISH
    val friendlyText =
      if (preferBn) "স্যার, অনুরোধটি প্রক্রিয়া করতে সমস্যা হয়েছে: $message"
      else "I encountered an error processing your request: $message"
    val errMsg =
      ChatMessageUi(
        id = UUID.randomUUID().toString(),
        role = ChatMessageRole.JARVIS,
        text = friendlyText,
        timestampLabel = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date()),
        isError = true,
      )
    _uiState.update { s ->
      syncDerivedTabMirrors(
        s.copy(
          aiLoading = false,
          aiLastError = message,
          aiStage = AiProcessingStage.IDLE,
          chatMessages = s.chatMessages + errMsg,
          taskExecution =
            s.taskExecution.copy(
              isRunning = false,
              currentPhaseLabel = "Error",
              steps =
                s.taskExecution.steps.map {
                  if (it.status == ExecutionStepStatus.RUNNING) it.copy(status = ExecutionStepStatus.FAILED)
                  else it
                },
              failedActions = (s.taskExecution.failedActions + "$command: $message").takeLast(10),
            ),
        )
      )
    }
    speakJarvisReply(friendlyText)
  }

  private fun updateExecutionStep(stepId: String, status: ExecutionStepStatus, phaseLabel: String) {
    _uiState.update { s ->
      syncDerivedTabMirrors(
        s.copy(
          taskExecution =
            s.taskExecution.copy(
              currentPhaseLabel = phaseLabel,
              steps = s.taskExecution.steps.map { if (it.id == stepId) it.copy(status = status) else it },
            )
        )
      )
    }
  }

  private fun describeActionStep(action: JarvisPlannedAction): String =
    when (action.type) {
      PlannedActionType.NATIVE_OPEN_APP -> "Launch Android App: ${action.target.ifBlank { "App" }}"
      PlannedActionType.NATIVE_OPEN_FILES -> "Open Android Files / Private Workspace"
      PlannedActionType.NATIVE_OPEN_URL -> "Open URL: ${action.queryOrCode.take(40)}"
      PlannedActionType.NATIVE_YOUTUBE_SEARCH -> "Search YouTube on Device: \"${action.queryOrCode}\""
      PlannedActionType.NATIVE_WIFI_CONTROL -> "Open Android Wi-Fi & Network Panel"
      PlannedActionType.NATIVE_GO_BACK -> "Android Back Navigation"
      PlannedActionType.NATIVE_GO_HOME -> "Return to Android Home Screen"
      PlannedActionType.NATIVE_RECENT_APPS -> "Open Android Recent Apps"
      PlannedActionType.NATIVE_SCROLL -> "Scroll Android Screen (${action.target.ifBlank { "DOWN" }})"
      PlannedActionType.NATIVE_SWIPE -> "Swipe Screen (${action.target.ifBlank { "DOWN" }})"
      PlannedActionType.NATIVE_CLICK_UI -> "Click UI Element: \"${action.target}\""
      PlannedActionType.NATIVE_LONG_PRESS_UI -> "Long-Press UI Element: \"${action.target}\""
      PlannedActionType.NATIVE_CLICK_INDEX -> "Select Screen Item #${action.target.ifBlank { "1" }}"
      PlannedActionType.NATIVE_INPUT_TEXT -> "Enter Text on Screen"
      PlannedActionType.NATIVE_CLEAR_TEXT -> "Clear Active Text Field"
      PlannedActionType.NATIVE_OPEN_SEARCH_AND_TYPE -> "Open Search Field & Type \"${action.queryOrCode}\""
      PlannedActionType.NATIVE_IN_APP_CONTROL -> "Operate In-App Control: ${action.target.ifBlank { "control" }}"
      PlannedActionType.NATIVE_READ_SCREEN -> "Inspect Active Screen Content"
      PlannedActionType.NATIVE_LOCK_SCREEN -> "Confirm Screen Lock"
      PlannedActionType.NATIVE_OPEN_NOTIFICATIONS -> "Open Android Notification Shade"
      PlannedActionType.NATIVE_OPEN_QUICK_SETTINGS -> "Open Android Quick Settings Panel"
      PlannedActionType.NATIVE_READ_NOTIFICATIONS -> "Read Live Android Notifications"
      PlannedActionType.NATIVE_READ_SMS -> "Read Authorized SMS Inbox"
      PlannedActionType.NATIVE_READ_CLIPBOARD -> "Read Android Clipboard"
      PlannedActionType.NATIVE_COPY_CLIPBOARD -> "Copy to Android Clipboard"
      PlannedActionType.NATIVE_CONTACT_SMS_CONFIRM -> "Confirm Real SMS Dispatch"
      PlannedActionType.NATIVE_PREPARE_CHAT_MESSAGE -> "Confirm Chat Message (${action.target.ifBlank { "App" }})"
      PlannedActionType.NATIVE_PREPARE_SOCIAL_POST -> "Confirm Comment / Social Post"
      PlannedActionType.NATIVE_VOLUME_CONTROL -> "Control Device Volume (${action.target.ifBlank { "STATUS" }})"
      PlannedActionType.NATIVE_FLASHLIGHT -> "Control Camera Flashlight (${action.target.ifBlank { "ON" }})"
      PlannedActionType.NATIVE_BRIGHTNESS_CONTROL -> "Adjust Screen Brightness (${action.target.ifBlank { "DOWN" }})"
      PlannedActionType.NATIVE_SCREEN_INFO -> "Read Display Resolution & Brightness"
      PlannedActionType.NATIVE_TERMUX_RUN -> "Run Python in Termux (${action.target.ifBlank { "jarvis_hello.py" }})"
      PlannedActionType.NATIVE_TERMUX_REQUEST_DELETE -> "Confirm Script Deletion"
      PlannedActionType.NATIVE_START_BACKGROUND_SERVICE -> "Start JARVIS Background Service"
      PlannedActionType.NATIVE_STOP_BACKGROUND_SERVICE -> "Stop JARVIS Background Service"
      PlannedActionType.ONLINE_SEARCH -> "Search Web: \"${action.queryOrCode}\""
      PlannedActionType.OPEN_OPERATOR -> "Open Real Android Operator Console"
      PlannedActionType.SHOW_HEALTH -> "Open Phone Health Diagnostics"
      PlannedActionType.SHOW_SHOWROOM -> "Return to 3D JARVIS Core Showroom"
      PlannedActionType.NONE -> "Respond"
    }

  private data class StepOutcome(
    val succeeded: Boolean,
    val summary: String,
    val spokenFeedback: String? = null,
  )

  private suspend fun executePlannedAction(action: JarvisPlannedAction): StepOutcome {
    val preferBn = _uiState.value.speechLanguageMode != SpeechLanguageMode.ENGLISH
    return when (action.type) {
      PlannedActionType.NATIVE_OPEN_APP -> {
        val res = nativeController.launchApp(action.target)
        if (res.succeeded) {
          val resolvedName = res.launchedAppLabel ?: action.target
          val resolvedPkg = res.launchedPackageName.orEmpty()
          conversationContext =
            conversationContext.copy(
              lastApp = resolvedName,
              lastLaunchedPackage = resolvedPkg,
              lastTopic = resolvedName,
              pendingClarification = null,
              ambiguousAppCandidates = emptyList(),
            )
          _uiState.update { s ->
            syncDerivedTabMirrors(
              s.copy(
                deviceOperator =
                  s.deviceOperator.copy(
                    lastLaunchedApp = resolvedName,
                    lastTelegramStatus =
                      if (resolvedName.equals("telegram", ignoreCase = true)) "Launched on Device"
                      else s.deviceOperator.lastTelegramStatus,
                  )
              )
            )
          }
        } else if (res.ambiguousCandidates.isNotEmpty()) {
          val names = res.ambiguousCandidates.map { it.label }
          conversationContext =
            conversationContext.copy(
              pendingClarification = com.example.ai.ClarificationType.APP_LAUNCH,
              ambiguousAppCandidates = names,
            )
          val askMsg =
            if (preferBn) {
              "স্যার, \"${action.target}\"-এর সাথে একাধিক অ্যাপ মিলে গেছে: ${names.joinToString(", ")}। কোনটি খুলবো?"
            } else {
              "I found multiple matching apps for \"${action.target}\": ${names.joinToString(", ")}. Which one should I open, Sir?"
            }
          return StepOutcome(false, res.message, spokenFeedback = askMsg)
        }
        val appBn =
          when (action.target.lowercase()) {
            "telegram" -> "টেলিগ্রাম"
            "youtube" -> "ইউটিউব"
            "whatsapp" -> "হোয়াটসঅ্যাপ"
            "facebook" -> "ফেসবুক"
            "messenger" -> "মেসেঞ্জার"
            "termux" -> "টার্মাক্স"
            "chrome" -> "ক্রোম"
            "settings" -> "সেটিংস"
            "camera" -> "ক্যামেরা"
            else -> action.target
          }
        val failFeedback =
          if (!res.succeeded && preferBn) "স্যার, $appBn অ্যাপটি আপনার ফোনে ইনস্টল করা নেই বা খোলা যায়নি।"
          else if (!res.succeeded) res.message
          else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_OPEN_FILES -> {
        val res = nativeController.openFileManager()
        StepOutcome(res.succeeded, res.message)
      }

      PlannedActionType.NATIVE_OPEN_URL -> {
        val url = action.queryOrCode.trim()
        if (url.isBlank()) {
          StepOutcome(false, "Empty URL provided.")
        } else {
          val safeUrl = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
          val res = nativeController.openUrl(safeUrl, action.target.ifBlank { "Web URL" })
          StepOutcome(res.succeeded, res.message)
        }
      }

      PlannedActionType.NATIVE_YOUTUBE_SEARCH -> {
        val q = action.queryOrCode.trim()
        val res = nativeController.executeVerifiedYouTubeSearch(q)
        conversationContext =
          conversationContext.copy(
            lastApp = if (res.launchedPackageName != null) "youtube" else conversationContext.lastApp,
            lastLaunchedPackage = res.launchedPackageName ?: conversationContext.lastLaunchedPackage,
            lastTopic = "youtube",
            lastYouTubeQuery = q,
            pendingClarification = null,
          )
        _uiState.update { s ->
          syncDerivedTabMirrors(
            s.copy(
              deviceOperator =
                s.deviceOperator.copy(
                  lastLaunchedApp = res.launchedAppLabel ?: s.deviceOperator.lastLaunchedApp,
                  lastYouTubeQuery = q,
                  lastYouTubeStatus =
                    when {
                      res.succeeded -> "Verified Search: \"$q\""
                      res.missingPermissionHint == "ACCESSIBILITY" -> "YouTube Opened — Accessibility Required"
                      else -> "Search Not Verified"
                    },
                )
            )
          )
        }
        val feedback =
          when {
            res.succeeded && preferBn ->
              "স্যার, ইউটিউব অ্যাপে \"$q\" সার্চ ফিল্ডে লিখে যাচাই করেছি এবং সার্চ সম্পন্ন করেছি।"
            res.succeeded -> res.message
            res.missingPermissionHint == "ACCESSIBILITY" && preferBn ->
              "স্যার, ইউটিউব অ্যাপ খুলেছি, তবে সার্চ বাটনে ট্যাপ করে কিবোর্ডে \"$q\" লিখে যাচাই ও সার্চ করতে অ্যাক্সেসিবিলিটি সার্ভিস চালু থাকতে হবে। ${com.example.service.JarvisAccessibilityService.ACCESSIBILITY_ENABLE_INSTRUCTIONS_BN} লেখাটি ক্লিপবোর্ডে কপি করে রেখেছি।"
            preferBn -> "স্যার, ইউটিউবে \"$q\" সার্চটি সম্পূর্ণভাবে যাচাই করা যায়নি। ${res.message}"
            else -> res.message
          }
        StepOutcome(res.succeeded, res.message, spokenFeedback = feedback)
      }

      PlannedActionType.NATIVE_WIFI_CONTROL -> {
        val res = nativeController.openWifiControls()
        StepOutcome(res.succeeded, res.message)
      }

      PlannedActionType.NATIVE_GO_BACK -> {
        val res = nativeController.performGlobalBack()
        val failFeedback =
          if (!res.succeeded && preferBn) "স্যার, ব্যাক করার জন্য অ্যাক্সেসিবিলিটি পারমিশন চালু করা প্রয়োজন।"
          else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_GO_HOME -> {
        val res = nativeController.performGlobalHome()
        StepOutcome(res.succeeded, res.message)
      }

      PlannedActionType.NATIVE_RECENT_APPS -> {
        val res = nativeController.performRecents()
        val failFeedback =
          if (!res.succeeded && preferBn) "স্যার, রিসেন্ট অ্যাপ দেখাতে অ্যাক্সেসিবিলিটি পারমিশন চালু করুন।"
          else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_SCROLL -> {
        val down = !action.target.equals("UP", ignoreCase = true)
        val res = nativeController.performScroll(down = down)
        val failFeedback =
          if (!res.succeeded && preferBn) "স্যার, স্ক্রল করার জন্য অ্যাক্সেসিবিলিটি পারমিশন চালু করা প্রয়োজন।"
          else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_SWIPE -> {
        val dir = action.target.ifBlank { "DOWN" }
        val res = nativeController.performSwipe(dir)
        val failFeedback =
          if (!res.succeeded && preferBn) "স্যার, সোয়াইপ করার জন্য অ্যাক্সেসিবিলিটি পারমিশন চালু করা প্রয়োজন।"
          else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_CLICK_UI -> {
        val label = action.target.ifBlank { action.queryOrCode }
        if (com.example.service.JarvisAccessibilityService.isIrreversibleSensitiveActionLabel(label)) {
          val msg =
            if (preferBn) {
              "স্যার, নিরাপত্তা কারণে \"$label\"-এর মতো সেনসিটিভ বা অপরিবর্তনীয় বাটনে আমি আপনার সরাসরি নিশ্চিতকরণ ছাড়া ট্যাপ করি না। অনুগ্রহ করে নিজে নিশ্চিত করুন।"
            } else {
              "For your security, I will not automatically tap \"$label\" without your direct confirmation, Sir."
            }
          return StepOutcome(false, "Blocked auto-tap on sensitive/irreversible control \"$label\".", spokenFeedback = msg)
        }
        val res = nativeController.clickUiText(label)
        if (res.succeeded && "like" in label.lowercase()) {
          _uiState.update { s ->
            syncDerivedTabMirrors(
              s.copy(deviceOperator = s.deviceOperator.copy(lastYouTubeStatus = "Liked Video"))
            )
          }
        }
        val failFeedback =
          if (!res.succeeded && preferBn) {
            if (res.missingPermissionHint == "ACCESSIBILITY") {
              "স্যার, \"$label\" বাটনে ট্যাপ করতে অ্যাক্সেসিবিলিটি সার্ভিস চালু করুন: ${com.example.service.JarvisAccessibilityService.ACCESSIBILITY_ENABLE_INSTRUCTIONS_BN}"
            } else {
              "স্যার, স্ক্রিনে \"$label\" বাটনটি খুঁজে পাওয়া যায়নি।"
            }
          } else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_LONG_PRESS_UI -> {
        val label = action.target.ifBlank { action.queryOrCode }
        val res = nativeController.longPressUiText(label)
        val failFeedback =
          if (!res.succeeded && preferBn) "স্যার, \"$label\"-এ লং-প্রেস করা যায়নি; অ্যাক্সেসিবিলিটি চালু আছে কি না দেখুন।"
          else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_CLICK_INDEX -> {
        val idx = action.target.trim().toIntOrNull()?.coerceIn(1, 20) ?: 1
        val res = nativeController.clickNthScreenItem(idx)
        if (res.succeeded && conversationContext.lastApp == "youtube") {
          _uiState.update { s ->
            syncDerivedTabMirrors(
              s.copy(deviceOperator = s.deviceOperator.copy(lastYouTubeStatus = "Playing #$idx"))
            )
          }
        }
        val failFeedback =
          if (!res.succeeded && preferBn) {
            "স্যার, স্ক্রিনের ${idx} নম্বর আইটেমটি ক্লিক করা যায়নি। অ্যাক্সেসিবিলিটি চালু আছে কি না পরীক্ষা করুন।"
          } else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_INPUT_TEXT -> {
        val textToType = action.queryOrCode.ifBlank { action.messageText }
        val res = nativeController.inputTextOnScreen(textToType, action.target)
        val failFeedback =
          if (!res.succeeded && preferBn) {
            "স্যার, টেক্সট ফিল্ডটি সরাসরি পাওয়া যায়নি; তবে লেখাটি ক্লিপবোর্ডে কপি করে দিয়েছি যেন পেস্ট করতে পারেন।"
          } else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_CLEAR_TEXT -> {
        val res = nativeController.clearTextOnScreen(action.target)
        val failFeedback =
          if (!res.succeeded && preferBn) "স্যার, টেক্সট পরিষ্কার করা যায়নি। ${res.message}"
          else if (!res.succeeded) res.message
          else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_OPEN_SEARCH_AND_TYPE -> {
        val q = action.queryOrCode.ifBlank { action.messageText }
        val res =
          nativeController.executeVerifiedInAppSearch(
            query = q,
            expectedPackage = conversationContext.lastLaunchedPackage,
            submitSearch = true,
          )
        val failFeedback =
          when {
            res.succeeded -> null
            res.missingPermissionHint == "ACCESSIBILITY" && preferBn ->
              "স্যার, অ্যাপের সার্চ ফিল্ডে \"$q\" লিখতে অ্যাক্সেসিবিলিটি সার্ভিস চালু করুন: ${com.example.service.JarvisAccessibilityService.ACCESSIBILITY_ENABLE_INSTRUCTIONS_BN} লেখাটি ক্লিপবোর্ডে কপি করেছি।"
            preferBn -> "স্যার, সার্চ ফিল্ডে \"$q\" লেখা ও যাচাই করা যায়নি; ক্লিপবোর্ডে কপি করে রেখেছি।"
            else -> res.message
          }
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_IN_APP_CONTROL -> {
        val control = action.target.ifBlank { "settings" }
        val res = nativeController.clickSmartControl(control)
        val failFeedback =
          when {
            res.succeeded -> null
            res.missingPermissionHint == "ACCESSIBILITY" && preferBn ->
              "স্যার, বর্তমান অ্যাপে \"$control\" নিয়ন্ত্রণ করতে অ্যাক্সেসিবিলিটি চালু করুন: ${com.example.service.JarvisAccessibilityService.ACCESSIBILITY_ENABLE_INSTRUCTIONS_BN}"
            preferBn -> "স্যার, বর্তমান অ্যাপে \"$control\" অপশনটি খুঁজে পাওয়া যায়নি।"
            else -> res.message
          }
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_READ_SCREEN -> {
        val snap = nativeController.readActiveScreenSnapshot()
        if (snap == null || !snap.hasContent) {
          StepOutcome(
            succeeded = false,
            summary = "No readable external screen snapshot available (enable Accessibility Service).",
            spokenFeedback =
              if (preferBn) "স্যার, স্ক্রিনের লেখা পড়ার জন্য অ্যাক্সেসিবিলিটি সার্ভিস চালু করুন।"
              else "Enable Accessibility Service so JARVIS can read the active screen, Sir.",
          )
        } else {
          _uiState.update { s ->
            s.copy(deviceOperator = s.deviceOperator.copy(screenSnapshot = snap))
          }
          val summary = snap.toAiContextString()
          val spoken =
            if (preferBn) {
              val pkg = snap.foregroundPackage.ifBlank { "অজানা অ্যাপ" }
              val preview = snap.visibleTexts.take(4).joinToString(", ").ifBlank { snap.clickableLabels.take(4).joinToString(", ") }
              "স্যার, এখন স্ক্রিনে $pkg খোলা আছে। দৃশ্যমান তথ্য: $preview"
            } else {
              summary
            }
          StepOutcome(true, summary, spokenFeedback = spoken)
        }
      }

      PlannedActionType.NATIVE_LOCK_SCREEN -> {
        if (_uiState.value.profileSettings.confirmBeforeSecurityOrPay) {
          _uiState.update { s ->
            s.copy(
              pendingConfirmation =
                PendingSensitiveAction(
                  id = UUID.randomUUID().toString(),
                  title = "স্ক্রিন লক নিশ্চিত করুন",
                  description = "আপনি কি এখন আপনার ফোনের স্ক্রিন লক করতে চান?",
                  actionKind = "NATIVE_LOCK_SCREEN",
                  target = "Device Screen",
                  payload = "GLOBAL_ACTION_LOCK_SCREEN",
                )
            )
          }
          StepOutcome(true, "Awaiting confirmation to lock screen")
        } else {
          val res = nativeController.performLockScreen()
          StepOutcome(res.succeeded, res.message)
        }
      }

      PlannedActionType.NATIVE_OPEN_NOTIFICATIONS -> {
        val res = nativeController.openNotificationsShade()
        val failFeedback =
          if (!res.succeeded && preferBn) {
            "স্যার, নোটিফিকেশন প্যানেল নামাতে অ্যাক্সেসিবিলিটি সার্ভিস চালু করুন: ${com.example.service.JarvisAccessibilityService.ACCESSIBILITY_ENABLE_INSTRUCTIONS_BN}"
          } else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_OPEN_QUICK_SETTINGS -> {
        val res = nativeController.openQuickSettings()
        val failFeedback =
          if (!res.succeeded && preferBn) {
            "স্যার, কুইক সেটিংস প্যানেল খুলতে অ্যাক্সেসিবিলিটি সার্ভিস চালু করুন: ${com.example.service.JarvisAccessibilityService.ACCESSIBILITY_ENABLE_INSTRUCTIONS_BN}"
          } else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_READ_NOTIFICATIONS -> {
        val freshSnap = AndroidDeviceTelemetryReader.readSnapshot(getApplication())
        JarvisNotificationListenerService.refreshNow()
        val ownPkg = getApplication<Application>().packageName
        val liveList =
          JarvisNotificationListenerService.notifications.value.filterNot { it.packageName == ownPkg }
        _uiState.update { it.copy(deviceTelemetry = freshSnap, capturedNotifications = liveList) }

        if (!freshSnap.notificationListenerEnabled) {
          StepOutcome(
            succeeded = false,
            summary = "Notification Access not enabled.",
            spokenFeedback =
              if (preferBn) "স্যার, ফোনের নোটিফিকেশন পড়ার জন্য ১২-ধাপের সেটআপ বা প্রোফাইল থেকে নোটিফিকেশন অ্যাক্সেস চালু করুন।"
              else "Notification Access is not enabled, Sir.",
          )
        } else if (liveList.isEmpty()) {
          StepOutcome(
            succeeded = true,
            summary = "Notification Listener active — no incoming notifications captured yet.",
            spokenFeedback =
              if (preferBn) "স্যার, নোটিফিকেশন সেবা চালু আছে, তবে এখন কোনো সক্রিয় নোটিফিকেশন নেই।"
              else "Notification access is active, but there are no active notifications right now.",
          )
        } else {
          val summary = liveList.take(3).joinToString("। ") { "${it.appLabel} থেকে ${it.title}: ${it.text}" }
          StepOutcome(
            succeeded = true,
            summary = "Captured notifications: $summary",
            spokenFeedback =
              if (preferBn) "স্যার, আপনার সাম্প্রতিক নোটিফিকেশনগুলো হলো— $summary"
              else "Your latest notifications are: $summary",
          )
        }
      }

      PlannedActionType.NATIVE_READ_SMS -> {
        val granted = _uiState.value.deviceTelemetry.readSmsGranted
        if (!granted) {
          StepOutcome(
            succeeded = false,
            summary = "READ_SMS permission not granted.",
            spokenFeedback =
              if (preferBn) "স্যার, এসএমএস পড়ার জন্য পার্সোনাল সেটআপ থেকে এসএমএস পারমিশন অনুমোদন করুন।"
              else "READ_SMS permission is not granted yet, Sir.",
          )
        } else {
          val smsList = withContext(Dispatchers.IO) { nativeController.readRecentSmsInbox(5) }
          _uiState.update { s -> syncDerivedTabMirrors(s.copy(liveSmsInbox = smsList)) }
          if (smsList.isEmpty()) {
            StepOutcome(
              succeeded = true,
              summary = "SMS Inbox is empty.",
              spokenFeedback = if (preferBn) "স্যার, আপনার এসএমএস ইনবক্সে কোনো বার্তা নেই।" else "Your SMS inbox is empty.",
            )
          } else {
            val summary = smsList.take(2).joinToString("। ") { "${it.sender} পাঠিয়েছেন: ${it.body.take(70)}" }
            StepOutcome(
              succeeded = true,
              summary = "Latest SMS: $summary",
              spokenFeedback = if (preferBn) "স্যার, সর্বশেষ এসএমএস: $summary" else "Latest SMS: $summary",
            )
          }
        }
      }

      PlannedActionType.NATIVE_READ_CLIPBOARD -> {
        val res = nativeController.readClipboard()
        StepOutcome(res.succeeded, res.message, spokenFeedback = res.message)
      }

      PlannedActionType.NATIVE_COPY_CLIPBOARD -> {
        val res = nativeController.copyToClipboard("JARVIS", action.queryOrCode)
        StepOutcome(res.succeeded, res.message)
      }

      PlannedActionType.NATIVE_CONTACT_SMS_CONFIRM -> {
        val recipient = action.recipient.ifBlank { "Recipient" }
        val body = action.messageText
        if (_uiState.value.profileSettings.confirmBeforeSend) {
          _uiState.update { s ->
            s.copy(
              pendingConfirmation =
                PendingSensitiveAction(
                  id = UUID.randomUUID().toString(),
                  title = "রিয়েল এসএমএস পাঠানো নিশ্চিত করুন",
                  description = "আপনার ফোন থেকে সরাসরি এই এসএমএস পাঠাতে নিশ্চিত করুন।",
                  actionKind = "NATIVE_SMS_SEND",
                  target = recipient,
                  payload = body,
                )
            )
          }
          StepOutcome(true, "Awaiting confirmation to send SMS to $recipient")
        } else {
          val res = nativeController.sendSmsConfirmed(recipient, body)
          StepOutcome(res.succeeded, res.message)
        }
      }

      PlannedActionType.NATIVE_PREPARE_CHAT_MESSAGE -> {
        val app = action.target.ifBlank { "telegram" }
        val recipient = action.recipient.ifBlank { "Contact" }
        val body = action.messageText.ifBlank { action.queryOrCode }
        if (_uiState.value.profileSettings.confirmBeforeSend) {
          _uiState.update { s ->
            syncDerivedTabMirrors(
              s.copy(
                deviceOperator =
                  s.deviceOperator.copy(
                    draftChannel = app.replaceFirstChar { it.uppercase() },
                    draftRecipient = recipient,
                    draftMessageText = body,
                    lastTelegramRecipient = if (app.equals("telegram", ignoreCase = true)) recipient else s.deviceOperator.lastTelegramRecipient,
                    lastTelegramStatus = if (app.equals("telegram", ignoreCase = true)) "Awaiting Confirmation" else s.deviceOperator.lastTelegramStatus,
                  ),
                pendingConfirmation =
                  PendingSensitiveAction(
                    id = UUID.randomUUID().toString(),
                    title = "${app.replaceFirstChar { it.uppercase() }} বার্তা প্রস্তুত নিশ্চিত করুন",
                    description = "নিশ্চিত করলে $app অ্যাপে বার্তা শেয়ার/কম্পোজ খোলা হবে (চূড়ান্ত Send অ্যাপের ভেতরেই করতে হবে)।",
                    actionKind = "NATIVE_CHAT_PREPARE",
                    target = "$app:$recipient",
                    payload = body,
                  ),
              )
            )
          }
          StepOutcome(true, "Awaiting confirmation to prepare $app message for $recipient")
        } else {
          val res = nativeController.prepareSocialOrChatAction(app, recipient, body)
          StepOutcome(res.succeeded, res.message)
        }
      }

      PlannedActionType.NATIVE_PREPARE_SOCIAL_POST -> {
        val app = action.target.ifBlank { "youtube" }
        val body = action.messageText.ifBlank { action.queryOrCode }
        _uiState.update { s ->
          s.copy(
            pendingConfirmation =
              PendingSensitiveAction(
                id = UUID.randomUUID().toString(),
                title = "কমেন্ট / পোস্ট নিশ্চিত করুন",
                description = "নিশ্চিত করলে \"$body\" লেখাটি অ্যাক্সেসিবিলিটি ইনপুট ও ক্লিপবোর্ডের মাধ্যমে প্রস্তুত করা হবে।",
                actionKind = "NATIVE_SOCIAL_POST",
                target = app,
                payload = body,
              )
          )
        }
        StepOutcome(true, "Awaiting confirmation to enter comment/post in $app")
      }

      PlannedActionType.NATIVE_VOLUME_CONTROL -> {
        val mode = action.target.ifBlank { "STATUS" }
        val res = nativeController.controlVolume(mode)
        val spoken =
          if (res.succeeded && preferBn) {
            when (mode.uppercase()) {
              "MUTE" -> "জি স্যার, মিডিয়া সাউন্ড মিউট করা হয়েছে।"
              "UNMUTE" -> "জি স্যার, সাউন্ড আনমিউট করা হয়েছে। ${res.message}"
              else -> "জি স্যার, ${res.message}"
            }
          } else res.message
        StepOutcome(res.succeeded, res.message, spokenFeedback = if (mode.uppercase() == "STATUS" || !res.succeeded) spoken else null)
      }

      PlannedActionType.NATIVE_FLASHLIGHT -> {
        val enable = !action.target.equals("OFF", ignoreCase = true)
        val res = nativeController.setFlashlight(enable)
        val failFeedback =
          if (!res.succeeded && preferBn) "স্যার, ফ্ল্যাশলাইট নিয়ন্ত্রণ করা যায়নি: ${res.message}"
          else if (!res.succeeded) res.message
          else null
        StepOutcome(res.succeeded, res.message, spokenFeedback = failFeedback)
      }

      PlannedActionType.NATIVE_BRIGHTNESS_CONTROL -> {
        val dir = action.target.ifBlank { "DOWN" }
        val res = nativeController.controlBrightness(dir)
        val spoken =
          if (preferBn) {
            if (res.succeeded) "জি স্যার, স্ক্রিনের উজ্জ্বলতা পরিবর্তন করা হয়েছে। ${res.message}"
            else "স্যার, উজ্জ্বলতা পরিবর্তন করা যায়নি: ${res.message}"
          } else res.message
        StepOutcome(res.succeeded, res.message, spokenFeedback = spoken)
      }

      PlannedActionType.NATIVE_SCREEN_INFO -> {
        refreshDeviceTelemetryOnce()
        val dev = _uiState.value.deviceTelemetry
        val summary =
          "Display ${dev.screenResolution.ifBlank { "unknown" }} • ${dev.displayRefreshHz} Hz • ${dev.screenDensityDpi} dpi" +
            if (dev.screenBrightnessPercent >= 0) " • Brightness ${dev.screenBrightnessPercent}%" else ""
        StepOutcome(true, summary)
      }

      PlannedActionType.NATIVE_TERMUX_RUN -> {
        val fname = NativeAndroidController.sanitizePrivateFilename(action.target.ifBlank { _uiState.value.deviceOperator.activeTermuxScript })
        if (action.queryOrCode.isNotBlank()) {
          val newScript = TermuxScriptFile(filename = fname, content = action.queryOrCode)
          _uiState.update { s ->
            val others = s.deviceOperator.termuxScripts.filterNot { it.filename == fname }
            s.copy(
              deviceOperator =
                s.deviceOperator.copy(
                  activeSection = DeviceOperatorSection.TERMUX,
                  termuxScripts = others + newScript,
                  activeTermuxScript = fname,
                )
            )
          }
        }
        val execRes = onTermuxRunCodeInternal()
        val spoken =
          if (!execRes.succeeded && preferBn) {
            "স্যার, Termux চালু বা রান করা যায়নি: ${execRes.message}"
          } else null
        StepOutcome(execRes.succeeded, execRes.message, spokenFeedback = spoken)
      }

      PlannedActionType.NATIVE_TERMUX_REQUEST_DELETE -> {
        val fname = action.target.ifBlank { _uiState.value.deviceOperator.activeTermuxScript }
        onTermuxRequestDelete(fname)
        StepOutcome(true, "Awaiting confirmation to delete $fname")
      }

      PlannedActionType.NATIVE_START_BACKGROUND_SERVICE -> {
        val prof = _uiState.value.profileSettings
        val resolvedMode = JarvisForegroundService.resolveBackgroundListeningMode(prof.listeningMode)
        val started =
          JarvisForegroundService.start(
            context = getApplication(),
            languageMode = _uiState.value.speechLanguageMode,
            continuousCommandMode = resolvedMode == ListeningOperatingMode.CONTINUOUS_COMMAND,
            operatingMode = resolvedMode,
          )
        if (started) {
          _uiState.update {
            it.copy(
              profileSettings = it.profileSettings.copy(backgroundServiceEnabled = true),
            )
          }
          refreshDeviceTelemetryOnce()
        }
        val notifOk = _uiState.value.deviceTelemetry.postNotificationsGranted
        val msg =
          when {
            !started -> "Unable to start background foreground service."
            !notifOk -> "Foreground service started, though Notification permission is not granted for status display."
            else -> "JARVIS Background Foreground Service active."
          }
        val spoken =
          if (!started && preferBn) "স্যার, ব্যাকগ্রাউন্ড সার্ভিস চালু করা যায়নি।"
          else if (started && !notifOk && preferBn) "জি স্যার, ব্যাকগ্রাউন্ড সার্ভিস চালু হয়েছে; নোটিফিকেশন দেখাতে পোস্ট-নোটিফিকেশন পারমিশন অনুমোদন করুন।"
          else null
        StepOutcome(started, msg, spokenFeedback = spoken)
      }

      PlannedActionType.NATIVE_STOP_BACKGROUND_SERVICE -> {
        setBackgroundServiceEnabled(false)
        StepOutcome(true, "JARVIS Background Foreground Service stopped.")
      }

      PlannedActionType.ONLINE_SEARCH -> StepOutcome(true, "Searched internet sources")

      PlannedActionType.OPEN_OPERATOR -> {
        refreshInstalledApps()
        _uiState.update { it.copy(viewMode = ShowroomViewMode.DEVICE_OPERATOR) }
        StepOutcome(true, "Opened Real Android Phone Operator Console")
      }

      PlannedActionType.SHOW_HEALTH -> {
        refreshDeviceTelemetryOnce()
        val tab =
          when (action.target.uppercase()) {
            "BATTERY" -> ShowroomScreenId.BATTERY_STATUS
            "NETWORK" -> ShowroomScreenId.NETWORK_STATUS
            "TASKS" -> ShowroomScreenId.ACTIVE_TASK_MONITOR
            else -> ShowroomScreenId.DEVICE_STATUS
          }
        _uiState.update { s ->
          syncDerivedTabMirrors(
            s.copy(
              viewMode = ShowroomViewMode.HEALTH_DASHBOARD,
              activeHoloTab = tab,
            )
          )
        }
        StepOutcome(true, "Displayed Phone Health Diagnostics")
      }

      PlannedActionType.SHOW_SHOWROOM -> {
        _uiState.update { it.copy(viewMode = ShowroomViewMode.SHOWROOM_3D) }
        StepOutcome(true, "Returned to 3D JARVIS Showroom")
      }

      PlannedActionType.NONE -> StepOutcome(true, "Responded")
    }
  }

  fun confirmPendingSensitiveAction() {
    val pending = _uiState.value.pendingConfirmation ?: return
    val preferBn = _uiState.value.speechLanguageMode != SpeechLanguageMode.ENGLISH
    when (pending.actionKind) {
      "NATIVE_SMS_SEND" -> {
        val res = nativeController.sendSmsConfirmed(pending.target, pending.payload)
        _uiState.update { s ->
          syncDerivedTabMirrors(
            s.copy(
              pendingConfirmation = null,
              deviceOperator = s.deviceOperator.copy(draftMessageText = ""),
              taskExecution =
                s.taskExecution.copy(
                  completedActions =
                    if (res.succeeded) (s.taskExecution.completedActions + res.message).takeLast(12)
                    else s.taskExecution.completedActions,
                  failedActions =
                    if (!res.succeeded) (s.taskExecution.failedActions + res.message).takeLast(12)
                    else s.taskExecution.failedActions,
                ),
            )
          )
        }
        speakJarvisReply(
          if (res.succeeded && preferBn) "জি স্যার, ${pending.target}-এর জন্য এসএমএস প্রক্রিয়া সম্পন্ন হয়েছে।"
          else res.message
        )
      }

      "NATIVE_CHAT_PREPARE" -> {
        val app = pending.target.substringBefore(":").ifBlank { "telegram" }
        val recipient = pending.target.substringAfter(":", "")
        val res = nativeController.prepareSocialOrChatAction(app, recipient, pending.payload)
        _uiState.update { s ->
          syncDerivedTabMirrors(
            s.copy(
              pendingConfirmation = null,
              deviceOperator =
                s.deviceOperator.copy(
                  draftMessageText = "",
                  lastTelegramStatus = if (app.equals("telegram", ignoreCase = true) && res.succeeded) "Prepared in Telegram" else s.deviceOperator.lastTelegramStatus,
                ),
              taskExecution =
                s.taskExecution.copy(
                  completedActions =
                    if (res.succeeded) (s.taskExecution.completedActions + res.message).takeLast(12)
                    else s.taskExecution.completedActions,
                  failedActions =
                    if (!res.succeeded) (s.taskExecution.failedActions + res.message).takeLast(12)
                    else s.taskExecution.failedActions,
                ),
            )
          )
        }
        speakJarvisReply(
          if (res.succeeded && preferBn) "জি স্যার, $app-এ বার্তাটি প্রস্তুত করে খুলে দেওয়া হয়েছে।"
          else res.message
        )
      }

      "NATIVE_SOCIAL_POST" -> {
        val res = nativeController.inputTextOnScreen(pending.payload, "comment")
        if (res.succeeded && pending.target.equals("youtube", ignoreCase = true)) {
          _uiState.update { s ->
            syncDerivedTabMirrors(
              s.copy(deviceOperator = s.deviceOperator.copy(lastYouTubeStatus = "Comment Entered"))
            )
          }
        }
        _uiState.update { s ->
          s.copy(
            pendingConfirmation = null,
            taskExecution =
              s.taskExecution.copy(
                completedActions =
                  if (res.succeeded) (s.taskExecution.completedActions + res.message).takeLast(12)
                  else s.taskExecution.completedActions,
                failedActions =
                  if (!res.succeeded) (s.taskExecution.failedActions + res.message).takeLast(12)
                  else s.taskExecution.failedActions,
              ),
          )
        }
        speakJarvisReply(
          if (res.succeeded && preferBn) "জি স্যার, লেখাটি ইনপুট ফিল্ডে বসিয়ে দিয়েছি।"
          else if (preferBn) "স্যার, ইনপুট ফিল্ড পাওয়া যায়নি; লেখাটি ক্লিপবোর্ডে কপি করে দিয়েছি।"
          else res.message
        )
      }

      "NATIVE_PHONE_DIAL" -> {
        val res = nativeController.openPhoneDialer(pending.target)
        _uiState.update { s ->
          s.copy(
            pendingConfirmation = null,
            taskExecution =
              s.taskExecution.copy(
                completedActions =
                  if (res.succeeded) (s.taskExecution.completedActions + res.message).takeLast(12)
                  else s.taskExecution.completedActions,
                failedActions =
                  if (!res.succeeded) (s.taskExecution.failedActions + res.message).takeLast(12)
                  else s.taskExecution.failedActions,
              ),
          )
        }
        speakJarvisReply(
          if (res.succeeded && preferBn) "জি স্যার, ${pending.target}-এর জন্য ডায়ালার খুলে দিয়েছি। কল বোতামে চাপ দিন।"
          else res.message
        )
      }

      "NATIVE_LOCK_SCREEN" -> {
        val res = nativeController.performLockScreen()
        _uiState.update { s ->
          s.copy(
            pendingConfirmation = null,
            taskExecution =
              s.taskExecution.copy(
                completedActions =
                  if (res.succeeded) (s.taskExecution.completedActions + res.message).takeLast(12)
                  else s.taskExecution.completedActions,
                failedActions =
                  if (!res.succeeded) (s.taskExecution.failedActions + res.message).takeLast(12)
                  else s.taskExecution.failedActions,
              ),
          )
        }
        if (!res.succeeded) {
          speakJarvisReply(
            if (preferBn) "স্যার, স্ক্রিন লক করার জন্য অ্যাক্সেসিবিলিটি পারমিশন চালু করা প্রয়োজন।"
            else res.message
          )
        }
      }

      "TERMUX_DELETE" -> {
        val deleted = nativeController.deleteFileConfirmed(pending.target)
        _uiState.update { s ->
          val remaining =
            s.deviceOperator.termuxScripts.filterNot { it.filename == pending.target }
              .ifEmpty { listOf(TermuxScriptFile("jarvis_hello.py", "# Empty workspace\n")) }
          val statusNote =
            if (deleted) "Deleted local script ${pending.target}"
            else "Removed script entry ${pending.target} from operator workspace"
          syncDerivedTabMirrors(
            s.copy(
              pendingConfirmation = null,
              deviceOperator =
                s.deviceOperator.copy(
                  termuxScripts = remaining,
                  activeTermuxScript = remaining.first().filename,
                  termuxLogs = (s.deviceOperator.termuxLogs + statusNote).takeLast(25),
                ),
              taskExecution =
                s.taskExecution.copy(
                  completedActions = (s.taskExecution.completedActions + statusNote).takeLast(12)
                ),
            )
          )
        }
      }
    }
    persistAsync()
  }

  fun cancelPendingSensitiveAction() {
    val pending = _uiState.value.pendingConfirmation ?: return
    _uiState.update { s ->
      s.copy(
        pendingConfirmation = null,
        taskExecution =
          s.taskExecution.copy(
            failedActions = (s.taskExecution.failedActions + "Cancelled: ${pending.title}").takeLast(10)
          ),
      )
    }
  }

  // =====================================================================
  // REAL ANDROID DEVICE OPERATOR CALLBACKS
  // =====================================================================

  fun refreshInstalledApps() {
    viewModelScope.launch {
      withContext(Dispatchers.IO) {
        appRegistry.refresh()
      }
    }
  }

  fun selectOperatorSection(section: DeviceOperatorSection) {
    if (section == DeviceOperatorSection.LAUNCHER && _uiState.value.deviceOperator.installedApps.isEmpty()) {
      refreshInstalledApps()
    }
    _uiState.update { s ->
      s.copy(deviceOperator = s.deviceOperator.copy(activeSection = section))
    }
  }

  fun launchRealInstalledApp(appNameOrPackage: String) {
    val res = nativeController.launchApp(appNameOrPackage)
    _uiState.update { s ->
      syncDerivedTabMirrors(
        s.copy(
          deviceOperator = s.deviceOperator.copy(lastLaunchedApp = appNameOrPackage),
          taskExecution =
            s.taskExecution.copy(
              completedActions =
                if (res.succeeded) (s.taskExecution.completedActions + res.message).takeLast(12)
                else s.taskExecution.completedActions,
              failedActions =
                if (!res.succeeded) (s.taskExecution.failedActions + res.message).takeLast(12)
                else s.taskExecution.failedActions,
            ),
        )
      )
    }
  }

  fun executeQuickSystemControl(actionType: PlannedActionType, target: String = "") {
    viewModelScope.launch {
      val outcome = executePlannedAction(JarvisPlannedAction(type = actionType, target = target))
      _uiState.update { s ->
        s.copy(
          taskExecution =
            s.taskExecution.copy(
              currentPhaseLabel = outcome.summary,
              completedActions =
                if (outcome.succeeded) (s.taskExecution.completedActions + outcome.summary).takeLast(12)
                else s.taskExecution.completedActions,
              failedActions =
                if (!outcome.succeeded) (s.taskExecution.failedActions + outcome.summary).takeLast(12)
                else s.taskExecution.failedActions,
            )
        )
      }
    }
  }

  fun captureAccessibilityScreen() {
    refreshDeviceTelemetryOnce()
    val snap = nativeController.readActiveScreenSnapshot()
    if (snap != null) {
      _uiState.update { s ->
        s.copy(deviceOperator = s.deviceOperator.copy(screenSnapshot = snap))
      }
    }
  }

  fun updateAccessibilityClickTarget(text: String) {
    _uiState.update { s ->
      s.copy(deviceOperator = s.deviceOperator.copy(accessibilityClickTarget = text))
    }
  }

  fun updateAccessibilityInputText(text: String) {
    _uiState.update { s ->
      s.copy(deviceOperator = s.deviceOperator.copy(accessibilityInputText = text))
    }
  }

  fun onOperatorDraftChannelChange(channel: String) {
    _uiState.update { s ->
      s.copy(deviceOperator = s.deviceOperator.copy(draftChannel = channel))
    }
  }

  fun onOperatorDraftRecipientChange(recipient: String) {
    _uiState.update { s ->
      s.copy(deviceOperator = s.deviceOperator.copy(draftRecipient = recipient))
    }
  }

  fun onOperatorDraftMessageChange(text: String) {
    _uiState.update { s ->
      s.copy(deviceOperator = s.deviceOperator.copy(draftMessageText = text))
    }
  }

  fun requestOperatorDraftDispatch() {
    val op = _uiState.value.deviceOperator
    val body = op.draftMessageText.trim()
    if (body.isBlank()) return
    val recipient = op.draftRecipient.trim().ifBlank { "Contact" }
    val channel = op.draftChannel.lowercase()
    val isSms = channel == "sms"
    _uiState.update { s ->
      s.copy(
        pendingConfirmation =
          PendingSensitiveAction(
            id = UUID.randomUUID().toString(),
            title = if (isSms) "রিয়েল এসএমএস পাঠানো নিশ্চিত করুন" else "${op.draftChannel} বার্তা নিশ্চিত করুন",
            description =
              if (isSms) "নিশ্চিত করলে ফোন থেকে এসএমএস পাঠানো বা মেসেজ অ্যাপে খোলা হবে।"
              else "নিশ্চিত করলে ${op.draftChannel} অ্যাপে বার্তা প্রস্তুত করে খোলা হবে।",
            actionKind = if (isSms) "NATIVE_SMS_SEND" else "NATIVE_CHAT_PREPARE",
            target = if (isSms) recipient else "$channel:$recipient",
            payload = body,
          )
      )
    }
  }

  fun onTermuxSelectScript(filename: String) {
    _uiState.update { s ->
      s.copy(deviceOperator = s.deviceOperator.copy(activeTermuxScript = filename))
    }
  }

  fun onTermuxCodeChange(code: String) {
    _uiState.update { s ->
      val target = s.deviceOperator.activeTermuxScript
      val updated =
        s.deviceOperator.termuxScripts.map {
          if (it.filename == target) it.copy(content = code) else it
        }
      s.copy(deviceOperator = s.deviceOperator.copy(termuxScripts = updated))
    }
  }

  fun onTermuxRunCode() {
    onTermuxRunCodeInternal()
  }

  private fun onTermuxRunCodeInternal(): NativeActionResult {
    val script = _uiState.value.deviceOperator.activeScriptObj()
    val result = nativeController.runPythonViaTermux(script.filename, script.content)
    val timeStr = SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).format(Date())
    val statusLine =
      if (result.succeeded) "[$timeStr] RUN_COMMAND -> ${result.message}"
      else "[$timeStr] UNSUPPORTED / PERMISSION NEEDED -> ${result.message}"

    _uiState.update { s ->
      val updatedScripts =
        s.deviceOperator.termuxScripts.map {
          if (it.filename == script.filename) it.copy(lastRunOutput = result.message) else it
        }
      s.copy(
        deviceOperator =
          s.deviceOperator.copy(
            termuxScripts = updatedScripts,
            termuxLogs = (s.deviceOperator.termuxLogs + statusLine).takeLast(25),
          )
      )
    }
    persistAsync()
    return result
  }

  fun onTermuxRequestDelete(filename: String) {
    _uiState.update { s ->
      s.copy(
        pendingConfirmation =
          PendingSensitiveAction(
            id = UUID.randomUUID().toString(),
            title = "ফাইল মুছে ফেলা নিশ্চিত করুন",
            description = "$filename স্ক্রিপ্টটি মুছে ফেলতে নিশ্চিত করুন।",
            actionKind = "TERMUX_DELETE",
            target = filename,
            payload = "rm $filename",
          )
      )
    }
  }

  // =====================================================================
  // SHOWROOM 3D & NAVIGATION CONTROLS
  // =====================================================================

  fun navigateMode(mode: ShowroomViewMode) {
    if (mode == ShowroomViewMode.DEVICE_OPERATOR) {
      refreshInstalledApps()
      refreshAllPermissionsAndSms()
    }
    _uiState.update { it.copy(viewMode = mode, eyeHudExpanded = false) }
  }

  fun onStartupSequenceFinished() {
    _uiState.update { it.copy(startupCompleted = true) }
  }

  fun replayStartupSequence() {
    angularVelocityDegPerSec = 0f
    targetFocusYawDeg = null
    _uiState.update {
      it.copy(
        viewMode = ShowroomViewMode.SHOWROOM_3D,
        eyeHudExpanded = false,
        startupCompleted = false,
        startupPlayId = it.startupPlayId + 1,
        orbitYawDeg = 0f,
        orbitPitchDeg = 4f,
      )
    }
  }

  fun startOrbitDrag() {
    angularVelocityDegPerSec = 0f
    targetFocusYawDeg = null
    _uiState.update { it.copy(isDraggingOrbit = true) }
  }

  fun dragShowroomOrbit(deltaX: Float, deltaY: Float) {
    val yawDelta = deltaX * 0.46f * _uiState.value.orbitSpeedMultiplier.coerceIn(0.6f, 2.4f)
    val instantVel = yawDelta * 58f
    angularVelocityDegPerSec =
      (angularVelocityDegPerSec * 0.50f + instantVel * 0.50f).coerceIn(-520f, 520f)

    _uiState.update { state ->
      state.copy(
        isDraggingOrbit = true,
        orbitYawDeg = normalizeDeg(state.orbitYawDeg + yawDelta),
        orbitPitchDeg = (state.orbitPitchDeg - deltaY * 0.11f).coerceIn(-16f, 20f),
      )
    }
  }

  fun endOrbitDrag() {
    _uiState.update { it.copy(isDraggingOrbit = false) }
  }

  fun toggleAutoOrbit() {
    _uiState.update { it.copy(autoOrbit = !it.autoOrbit) }
  }

  fun adjustOrbitSpeed(delta: Float) {
    _uiState.update {
      it.copy(orbitSpeedMultiplier = (it.orbitSpeedMultiplier + delta).coerceIn(0.4f, 3.0f))
    }
  }

  fun adjustZoom(delta: Float) {
    _uiState.update { it.copy(zoomScale = (it.zoomScale + delta).coerceIn(0.80f, 1.28f)) }
  }

  fun resetCamera() {
    angularVelocityDegPerSec = 0f
    targetFocusYawDeg = null
    _uiState.update {
      it.copy(
        orbitYawDeg = 0f,
        orbitPitchDeg = 4f,
        zoomScale = 1f,
        autoOrbit = true,
        centerSphereFocused = false,
        corePulseBurstId = it.corePulseBurstId + 1,
      )
    }
  }

  fun toggleEyeHud() {
    _uiState.update { it.copy(eyeHudExpanded = !it.eyeHudExpanded) }
  }

  fun toggleCenterSphereFocus() {
    _uiState.update {
      it.copy(
        centerSphereFocused = !it.centerSphereFocused,
        corePulseBurstId = it.corePulseBurstId + 1,
      )
    }
  }

  /** Iron Man Helmet opens the Personal Profile & Settings Center! */
  fun triggerHelmetHome() {
    refreshDeviceTelemetryOnce()
    _uiState.update {
      it.copy(
        viewMode = ShowroomViewMode.IRON_MAN_PROFILE,
        eyeHudExpanded = false,
      )
    }
  }

  fun selectAndInspectTab(screen: ShowroomScreenId) {
    focusTabToFront(screen)
    _uiState.update {
      it.copy(
        viewMode = ShowroomViewMode.ENLARGED_INSPECTOR,
        focusedScreen = screen,
        activeHoloTab = screen,
        inspectorTiltX = 0f,
        inspectorTiltY = -5f,
        centerSphereFocused = false,
        eyeHudExpanded = false,
      )
    }
  }

  fun stepEnlargedScreen(delta: Int) {
    val list = ShowroomScreenId.entries
    val curIdx = list.indexOf(_uiState.value.focusedScreen)
    val nextIdx = (curIdx + delta + list.size) % list.size
    val nextScreen = list[nextIdx]
    focusTabToFront(nextScreen)
    _uiState.update {
      it.copy(
        focusedScreen = nextScreen,
        activeHoloTab = nextScreen,
        inspectorTiltX = 0f,
        inspectorTiltY = -5f,
      )
    }
  }

  fun dragInspectorTilt(deltaX: Float, deltaY: Float) {
    _uiState.update { state ->
      state.copy(
        inspectorTiltY = (state.inspectorTiltY + deltaX * 0.28f).coerceIn(-40f, 40f),
        inspectorTiltX = (state.inspectorTiltX - deltaY * 0.28f).coerceIn(-30f, 30f),
      )
    }
  }

  fun resetInspectorTilt() {
    _uiState.update { it.copy(inspectorTiltX = 0f, inspectorTiltY = 0f) }
  }

  fun returnToShowroom() {
    _uiState.update { it.copy(viewMode = ShowroomViewMode.SHOWROOM_3D) }
  }

  fun openCompareMode(left: ShowroomScreenId = _uiState.value.focusedScreen) {
    val list = ShowroomScreenId.entries
    val right = list[(list.indexOf(left) + 1) % list.size]
    _uiState.update {
      it.copy(
        viewMode = ShowroomViewMode.COMPARE_DESIGNS,
        eyeHudExpanded = false,
        compareLeft = left,
        compareRight = if (it.compareRight == left) right else it.compareRight,
      )
    }
  }

  fun setGlobalVariant(variant: DesignStyleVariant) {
    _uiState.update { it.copy(activeVariant = variant) }
    persistAsync()
  }

  fun setScreenVariant(screen: ShowroomScreenId, variant: DesignStyleVariant) {
    _uiState.update { state ->
      state.copy(screenVariants = state.screenVariants + (screen to variant))
    }
  }

  fun toggleShortlist(screen: ShowroomScreenId) {
    _uiState.update { state ->
      val next =
        if (screen in state.shortlistedScreens) state.shortlistedScreens - screen
        else state.shortlistedScreens + screen
      state.copy(shortlistedScreens = next)
    }
    persistAsync()
  }

  fun setCompareLeft(screen: ShowroomScreenId) {
    _uiState.update { it.copy(compareLeft = screen) }
  }

  fun setCompareRight(screen: ShowroomScreenId) {
    _uiState.update { it.copy(compareRight = screen) }
  }

  fun setCompareLeftVariant(variant: DesignStyleVariant) {
    _uiState.update { it.copy(compareLeftVariant = variant) }
  }

  fun setCompareRightVariant(variant: DesignStyleVariant) {
    _uiState.update { it.copy(compareRightVariant = variant) }
  }

  fun toggleSmsPreviewRead() {
    refreshAllPermissionsAndSms()
  }

  fun setYouTubeAction(action: String) {
    val q = _uiState.value.deviceOperator.lastYouTubeQuery
    when (action) {
      "Search" -> {
        if (q.isNotBlank()) nativeController.searchYouTubeOnDevice(q)
        else nativeController.launchApp("youtube")
      }
      "Playing" -> executeQuickSystemControl(PlannedActionType.NATIVE_CLICK_INDEX, "1")
      "Liked" -> executeQuickSystemControl(PlannedActionType.NATIVE_CLICK_UI, "Like")
      "Comment" -> {
        _uiState.update {
          it.copy(
            viewMode = ShowroomViewMode.DEVICE_OPERATOR,
            deviceOperator = it.deviceOperator.copy(activeSection = DeviceOperatorSection.ACCESSIBILITY),
          )
        }
      }
    }
  }

  fun toggleTelegramSent() {
    _uiState.update { s ->
      s.copy(
        viewMode = ShowroomViewMode.DEVICE_OPERATOR,
        deviceOperator =
          s.deviceOperator.copy(
            activeSection = DeviceOperatorSection.MESSAGES,
            draftChannel = "Telegram",
          ),
      )
    }
  }

  override fun onCleared() {
    super.onCleared()
    appRegistry.unregister()
    JarvisForegroundService.setProcessingState(false)
    voiceSampleRecorder.cancelRecording()
    voiceSampleStorage.stopPreview()
    voiceCoordinator.interruptAssistant()
    speechEngine.release()
    voiceAmplitudeAnalyzer.stop()
  }
}
