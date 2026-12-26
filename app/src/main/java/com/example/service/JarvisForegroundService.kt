package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.audio.AudioTranscriptionResult
import com.example.audio.CapturedPcmUtterance
import com.example.audio.GeminiAudioTranscriber
import com.example.audio.JarvisSpeechEngine
import com.example.model.AssistantAlias
import com.example.model.SpeechLanguageMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

enum class MicrophoneUiState(val label: String, val bnLabel: String) {
  MICROPHONE_OFF("MICROPHONE OFF", "মাইক্রোফোন বন্ধ"),
  STARTING("STARTING", "চালু হচ্ছে..."),
  LISTENING("LISTENING", "শুনছি"),
  PROCESSING("PROCESSING", "প্রক্রিয়াকরণ হচ্ছে..."),
  SPEAKING("SPEAKING", "কথা বলছি..."),
  RECONNECTING("RECONNECTING", "পুনঃসংযোগ হচ্ছে..."),
}

enum class BackgroundListeningState(val label: String, val bnLabel: String) {
  STOPPED("Stopped", "বন্ধ"),
  STARTING("Starting Microphone...", "মাইক্রোফোন চালু হচ্ছে..."),
  LISTENING_VAD("Standby (Local Acoustic VAD)", "শুনছি • লোকাল VAD প্রি-গেট"),
  VERIFYING_WAKE_WORD("Verifying Wake Word (JARVIS)", "ওয়েক-ওয়ার্ড যাচাই হচ্ছে (JARVIS)..."),
  RECOGNIZING("Capturing Speech (bn-BD)", "কথা বুঝছি (bn-BD)..."),
  PAUSED_ECHO_GUARD("Paused (JARVIS Speaking)", "বিরতি • ইকো গার্ড সক্রিয়"),
  PAUSED_IN_APP_MIC("Paused (In-App Mic Active)", "বিরতি • অ্যাপ মাইক সক্রিয়"),
  PAUSED_NO_INTERNET("OFF (No Internet)", "বন্ধ • ইন্টারনেট সংযোগ নেই"),
  PAUSED_LOW_BATTERY("OFF (Battery ≤ 5%)", "বন্ধ • ব্যাটারি ৫% বা কম"),
  RECONNECTING("Reconnecting Microphone...", "মাইক্রোফোন পুনঃসংযোগ হচ্ছে..."),
  PERMISSION_REQUIRED("Microphone Permission Needed", "মাইক্রোফোন অনুমতি প্রয়োজন"),
  ERROR("Microphone Error", "মাইক্রোফোন সমস্যা"),
}

enum class ErrorRecoveryAction {
  RESUME_VAD_AFTER_SILENCE,
  PAUSE_FOR_NO_INTERNET,
  PERMISSION_REQUIRED,
  RECONNECT_WITH_BACKOFF,
}

/**
 * True Always-Listening Android Microphone Foreground Service (`foregroundServiceType="microphone"`).
 *
 * Zero-loss Continuous Architecture:
 * LocalAudioWakeEngine (SINGLE continuous AudioRecord 16kHz + 1000ms RAM pre-roll ring buffer)
 *   -> captures complete utterance WAV (pre-roll + speech + trailing silence) WITHOUT stopping AudioRecord
 *   -> GeminiAudioTranscriber (Firebase AI Logic multimodal audio/wav STT; bn-BD / en-US / mixed)
 *   -> WakeWordVerificationEngine (when in wake-word mode)
 *   -> emits complete verbatim transcript on [recognizedCommands]
 *   -> pauses transcription & clears pre-roll while Aoede speaks (Echo Guard + 650ms acoustic tail)
 *   -> continues uninterrupted on the same AudioRecord session until user taps OFF.
 *
 * Eliminates BOTH lost opening words AND Android SpeechRecognizer start/error beep loops.
 */
class JarvisForegroundService : Service() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val mainHandler = Handler(Looper.getMainLooper())

  private lateinit var wakeEngine: LocalAudioWakeEngine
  private lateinit var speechEngine: JarvisSpeechEngine
  private lateinit var audioTranscriber: GeminiAudioTranscriber
  private var connectivityManager: ConnectivityManager? = null
  private var networkCallback: ConnectivityManager.NetworkCallback? = null
  private var batteryReceiver: BroadcastReceiver? = null
  private var wakeLock: PowerManager.WakeLock? = null
  private var audioManager: AudioManager? = null
  private var audioFocusRequest: AudioFocusRequest? = null

  @Volatile private var userStopped = false
  @Volatile private var recognizingNow = false
  @Volatile private var activeLanguageMode = SpeechLanguageMode.BENGALI
  @Volatile private var recoveryAttempt = 0
  @Volatile private var awaitingFollowUpCommandUntilMs = 0L
  @Volatile private var nextAllowedTranscribeAtMs = 0L
  private var transcriptionJob: kotlinx.coroutines.Job? = null
  private var transitionJob: kotlinx.coroutines.Job? = null

  private fun cancelPendingTransitions() {
    transitionJob?.cancel()
    transitionJob = null
  }

  private fun scheduleTransition(delayMs: Long, block: suspend () -> Unit) {
    cancelPendingTransitions()
    transitionJob =
      serviceScope.launch {
        delay(delayMs)
        if (!userStopped && _isRunning.value) {
          block()
        }
      }
  }

  override fun onCreate() {
    super.onCreate()
    wakeEngine = LocalAudioWakeEngine(this)
    speechEngine = JarvisSpeechEngine(this)
    audioTranscriber = GeminiAudioTranscriber()
    audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    createNotificationChannel()
    registerNetworkObserver()
    registerBatteryObserver()

    // Mirror echo-suppression changes immediately inside the active VAD engine (skip initial default emission)
    serviceScope.launch {
      _assistantSpeakingGuard.drop(1).collect { speaking ->
        wakeEngine.setAssistantSpeaking(speaking)
        if (_isRunning.value) {
          if (speaking) {
            cancelPendingTransitions()
            transcriptionJob?.cancel()
            transcriptionJob = null
            recognizingNow = false
            speechEngine.stopListening()
            abandonAudioFocus()
            _listeningState.value = BackgroundListeningState.PAUSED_ECHO_GUARD
            publishMicUiState()
            refreshNotification()
          } else if (!userStopped && !recognizingNow && !_externalMicInUse.value) {
            if (_isLowBatteryPaused.value) {
              pauseForLowBattery()
            } else if (!_hasInternet.value) {
              pauseForNoInternet()
            } else if (wakeEngine.isHardwareCapturing) {
              // Exact same AudioRecord capture session is still alive — resume cleanly without restart!
              _liveMicActive.value = true
              _listeningState.value = BackgroundListeningState.LISTENING_VAD
              publishMicUiState()
              refreshNotification()
            } else {
              // Delay briefly for speaker reverb tail before resuming capture (single tracked job)
              scheduleTransition(ECHO_RESUME_DELAY_MS) {
                if (!_assistantSpeakingGuard.value && !_externalMicInUse.value && !recognizingNow &&
                  _hasInternet.value && !_isLowBatteryPaused.value && _userMicPreferenceOn.value &&
                  !wakeEngine.isHardwareCapturing
                ) {
                  beginLocalVadLoop()
                }
              }
            }
          }
        } else {
          publishMicUiState()
        }
      }
    }

    // Mirror AI/action processing state honestly on notification and UI state (skip initial default emission)
    serviceScope.launch {
      _processingActive.drop(1).collect {
        publishMicUiState()
        if (_isRunning.value) {
          refreshNotification()
        }
      }
    }

    // Yield hardware mic cleanly when the user taps a manual in-app voice action (skip initial default emission)
    serviceScope.launch {
      _externalMicInUse.drop(1).collect { inUse ->
        if (!_isRunning.value) return@collect
        if (inUse) {
          cancelPendingTransitions()
          transcriptionJob?.cancel()
          transcriptionJob = null
          wakeEngine.stop()
          if (recognizingNow) {
            speechEngine.stopListening()
            recognizingNow = false
            abandonAudioFocus()
          }
          _liveMicActive.value = false
          _listeningState.value = BackgroundListeningState.PAUSED_IN_APP_MIC
          publishMicUiState()
          refreshNotification()
        } else if (!userStopped && !recognizingNow && !_assistantSpeakingGuard.value) {
          if (_isLowBatteryPaused.value) {
            pauseForLowBattery()
          } else if (!_hasInternet.value) {
            pauseForNoInternet()
          } else {
            scheduleTransition(IN_APP_YIELD_RESUME_DELAY_MS) {
              if (!_externalMicInUse.value && !_assistantSpeakingGuard.value && !recognizingNow &&
                _hasInternet.value && !_isLowBatteryPaused.value && _userMicPreferenceOn.value
              ) {
                beginLocalVadLoop()
              }
            }
          }
        }
      }
    }

    // Track runtime language mode updates without restarting the foreground service
    serviceScope.launch {
      _activeLanguageModeFlow.collect { mode ->
        activeLanguageMode = mode
      }
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> {
        val stopSeq = intent.getLongExtra(EXTRA_STOP_SEQ, NOTIFICATION_STOP_SEQ)
        if (!shouldHonorStopSequence(stopSeq = stopSeq, latestStartSeq = latestStartSeq.get())) {
          return if (_isRunning.value) START_STICKY else START_NOT_STICKY
        }
        JarvisBootReceiver.setBackgroundServicePersisted(this, false)
        _lastServiceReason.value = "Stopped by user."
        _userStopEvents.tryEmit(Unit)
        shutdownCleanly()
        return START_NOT_STICKY
      }
      ACTION_PAUSE_FOR_SPEECH -> {
        _assistantSpeakingGuard.value = true
        return START_STICKY
      }
      ACTION_RESUME_AFTER_SPEECH -> {
        _assistantSpeakingGuard.value = false
        return START_STICKY
      }
    }

    val langName = intent?.getStringExtra(EXTRA_LANGUAGE_MODE)
    activeLanguageMode =
      SpeechLanguageMode.entries.firstOrNull { it.name == langName } ?: activeLanguageMode
    _activeLanguageModeFlow.value = activeLanguageMode
    val modeName = intent?.getStringExtra(EXTRA_OPERATING_MODE)
    val explicitMode = ListeningOperatingMode.entries.firstOrNull { it.name == modeName }
    val nextMode =
      when {
        explicitMode != null -> resolveBackgroundListeningMode(explicitMode)
        intent?.hasExtra(EXTRA_CONTINUOUS_MODE) == true ->
          if (intent.getBooleanExtra(EXTRA_CONTINUOUS_MODE, true)) ListeningOperatingMode.CONTINUOUS_COMMAND
          else ListeningOperatingMode.WAKE_WORD
        else -> resolveBackgroundListeningMode(JarvisBootReceiver.getPersistedOperatingMode(this))
      }
    _operatingMode.value = nextMode
    _continuousCommandMode.value = (nextMode == ListeningOperatingMode.CONTINUOUS_COMMAND)
    JarvisBootReceiver.setPersistedOperatingMode(this, nextMode)
    VoicePipelineDiagnostics.updateEnvironmentStatus(
      listeningModeLabel = nextMode.name,
      wakeWordRequired = nextMode.requiresWakeWord,
    )

    // Honest permission check BEFORE declaring microphone foreground service active!
    val hasMicPerm =
      ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    _hasMicPermission.value = hasMicPerm
    if (!hasMicPerm) {
      _isRunning.value = false
      _liveMicActive.value = false
      _listeningState.value = BackgroundListeningState.PERMISSION_REQUIRED
      _lastError.value = "RECORD_AUDIO পারমিশন ছাড়া মাইক্রোফোন চালু করা যাবে না।"
      _lastServiceReason.value = "Microphone permission missing."
      publishMicUiState()
      stopSelf()
      return START_NOT_STICKY
    }

    // Duplicate start while already active: update mode/language without resetting active capture to STARTING.
    if (!shouldStartNewServiceInstance(alreadyRunning = _isRunning.value, userStopped = userStopped)) {
      _lastError.value = null
      if (_isLowBatteryPaused.value) {
        pauseForLowBattery()
      } else if (!_hasInternet.value) {
        pauseForNoInternet()
      } else if (!wakeEngine.isHardwareCapturing && !recognizingNow && !_assistantSpeakingGuard.value && !_externalMicInUse.value) {
        beginLocalVadLoop()
      } else {
        refreshNotification()
      }
      return START_STICKY
    }

    userStopped = false
    recoveryAttempt = 0
    _userMicPreferenceOn.value = true
    _lastError.value = null
    _lastServiceReason.value = null
    val internetReady = readCurrentInternetConnected()
    _hasInternet.value = internetReady
    val initialBattery = readCurrentBatteryPercent()
    if (initialBattery != null) {
      _batteryPercent.value = initialBattery
    }
    val batteryCriticallyLow =
      initialBattery != null && MicrophoneStateController.isBatteryCriticallyLow(initialBattery)
    _isLowBatteryPaused.value = batteryCriticallyLow
    val initialState =
      when {
        batteryCriticallyLow -> BackgroundListeningState.PAUSED_LOW_BATTERY
        !internetReady -> BackgroundListeningState.PAUSED_NO_INTERNET
        else -> BackgroundListeningState.STARTING
      }
    _listeningState.value = initialState
    when {
      batteryCriticallyLow -> _lastServiceReason.value = MicrophoneStateController.LOW_BATTERY_REASON
      !internetReady -> _lastServiceReason.value = MicrophoneStateController.NO_INTERNET_REASON
    }
    publishMicUiState()
    JarvisBootReceiver.setBackgroundServicePersisted(this, true)
    val initialNotification = buildStatusNotification(initialState)
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        ServiceCompat.startForeground(
          this,
          NOTIFICATION_ID,
          initialNotification,
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
        )
      } else {
        startForeground(NOTIFICATION_ID, initialNotification)
      }
    } catch (e: Throwable) {
      _isRunning.value = false
      _liveMicActive.value = false
      _isLowBatteryPaused.value = false
      _listeningState.value = BackgroundListeningState.ERROR
      _lastError.value =
        "Android সিস্টেম ব্যাকগ্রাউন্ড মাইক্রোফোন চালু করতে দেয়নি: ${e.localizedMessage ?: e.javaClass.simpleName}"
      _lastServiceReason.value = e.localizedMessage ?: "Foreground service start blocked by Android OS."
      publishMicUiState()
      stopSelf()
      return START_NOT_STICKY
    }

    acquireSafeWakeLock()
    _isRunning.value = true
    when {
      batteryCriticallyLow -> pauseForLowBattery()
      !internetReady -> pauseForNoInternet()
      else -> {
        publishMicUiState()
        beginLocalVadLoop()
      }
    }
    return START_STICKY
  }

  private fun pauseForNoInternet() {
    cancelPendingTransitions()
    transcriptionJob?.cancel()
    transcriptionJob = null
    recoveryAttempt = 0
    wakeEngine.stop()
    if (recognizingNow) {
      speechEngine.stopListening()
      recognizingNow = false
      abandonAudioFocus()
    }
    _liveMicActive.value = false
    _liveMicAmplitude.value = 0f
    _liveMicDb.value = -60f
    _lastPartialText.value = ""
    _lastError.value = null
    _listeningState.value = BackgroundListeningState.PAUSED_NO_INTERNET
    _lastServiceReason.value = MicrophoneStateController.NO_INTERNET_REASON
    publishMicUiState()
    refreshNotification()
  }

  private fun pauseForLowBattery() {
    cancelPendingTransitions()
    transcriptionJob?.cancel()
    transcriptionJob = null
    recoveryAttempt = 0
    _isLowBatteryPaused.value = true
    wakeEngine.stop()
    if (recognizingNow) {
      speechEngine.stopListening()
      recognizingNow = false
      abandonAudioFocus()
    }
    _liveMicActive.value = false
    _liveMicAmplitude.value = 0f
    _liveMicDb.value = -60f
    _lastPartialText.value = ""
    _lastError.value = null
    _listeningState.value = BackgroundListeningState.PAUSED_LOW_BATTERY
    _lastServiceReason.value = MicrophoneStateController.LOW_BATTERY_REASON
    publishMicUiState()
    refreshNotification()
  }

  internal fun handleBatteryLevelChanged(percent: Int) {
    val clamped = percent.coerceIn(0, 100)
    _batteryPercent.value = clamped
    if (!_isRunning.value || userStopped || !_userMicPreferenceOn.value) {
      _isLowBatteryPaused.value = false
      publishMicUiState()
      return
    }
    if (MicrophoneStateController.isBatteryCriticallyLow(clamped)) {
      if (!_isLowBatteryPaused.value || _liveMicActive.value || recognizingNow ||
        _listeningState.value != BackgroundListeningState.PAUSED_LOW_BATTERY
      ) {
        pauseForLowBattery()
      }
      return
    }
    // Battery recovered above 5%
    if (!_isLowBatteryPaused.value) {
      return
    }
    _isLowBatteryPaused.value = false
    if (!_hasInternet.value) {
      pauseForNoInternet()
      return
    }
    if (!_assistantSpeakingGuard.value && !_externalMicInUse.value &&
      !wakeEngine.isHardwareCapturing && !recognizingNow
    ) {
      val hasMicPerm =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
          PackageManager.PERMISSION_GRANTED
      _hasMicPermission.value = hasMicPerm
      if (!hasMicPerm) {
        _listeningState.value = BackgroundListeningState.PERMISSION_REQUIRED
        _liveMicActive.value = false
        _lastServiceReason.value = "Microphone permission missing or revoked."
        publishMicUiState()
        refreshNotification()
        return
      }
      recoveryAttempt = 0
      _lastError.value = null
      _lastServiceReason.value = "Battery above 5% ($clamped%) — resuming listening."
      _listeningState.value = BackgroundListeningState.STARTING
      publishMicUiState()
      refreshNotification()
      beginLocalVadLoop()
    } else {
      publishMicUiState()
      refreshNotification()
    }
  }

  internal fun handleNetworkConnectivityChanged(connected: Boolean) {
    val wasConnected = _hasInternet.value
    _hasInternet.value = connected
    if (!_isRunning.value || userStopped || !_userMicPreferenceOn.value) {
      refreshNotification()
      return
    }
    if (_isLowBatteryPaused.value) {
      publishMicUiState()
      refreshNotification()
      return
    }
    if (!connected) {
      // Idempotent disconnect: release AudioRecord/SpeechRecognizer immediately, NO retry loops.
      if (wasConnected || _liveMicActive.value || recognizingNow ||
        _listeningState.value != BackgroundListeningState.PAUSED_NO_INTERNET
      ) {
        pauseForNoInternet()
      }
    } else {
      // Idempotent reconnect: NEVER restart a healthy already-capturing listening session.
      val alreadyHealthy =
        wasConnected &&
          (wakeEngine.isHardwareCapturing || recognizingNow) &&
          _listeningState.value != BackgroundListeningState.PAUSED_NO_INTERNET
      if (alreadyHealthy) {
        refreshNotification()
        return
      }
      if (!_assistantSpeakingGuard.value && !_externalMicInUse.value &&
        !wakeEngine.isHardwareCapturing && !recognizingNow
      ) {
        val hasMicPerm =
          ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        _hasMicPermission.value = hasMicPerm
        if (!hasMicPerm) {
          _listeningState.value = BackgroundListeningState.PERMISSION_REQUIRED
          _liveMicActive.value = false
          _lastServiceReason.value = "Microphone permission missing or revoked."
          publishMicUiState()
          refreshNotification()
          return
        }
        recoveryAttempt = 0
        _lastError.value = null
        _lastServiceReason.value = "Internet reconnected — resuming listening."
        _listeningState.value = BackgroundListeningState.STARTING
        publishMicUiState()
        refreshNotification()
        beginLocalVadLoop()
      }
    }
  }

  private fun beginLocalVadLoop() {
    if (userStopped || !_userMicPreferenceOn.value || recognizingNow || _assistantSpeakingGuard.value || _externalMicInUse.value) return
    if (_isLowBatteryPaused.value) {
      pauseForLowBattery()
      return
    }
    if (!_hasInternet.value) {
      pauseForNoInternet()
      return
    }
    if (_operatingMode.value == ListeningOperatingMode.MANUAL_MIC) {
      // One-tap permanent microphone listens directly in CONTINUOUS_COMMAND mode (no wake word required).
      _operatingMode.value = ListeningOperatingMode.CONTINUOUS_COMMAND
      _continuousCommandMode.value = true
      JarvisBootReceiver.setPersistedOperatingMode(this, ListeningOperatingMode.CONTINUOUS_COMMAND)
      VoicePipelineDiagnostics.updateEnvironmentStatus(
        listeningModeLabel = ListeningOperatingMode.CONTINUOUS_COMMAND.name,
        wakeWordRequired = false,
      )
    }
    cancelPendingTransitions()
    // Keep the single healthy continuous capture session alive; never tear down and recreate it.
    if (wakeEngine.isHardwareCapturing) {
      recoveryAttempt = 0
      _liveMicActive.value = true
      if (!recognizingNow && !_assistantSpeakingGuard.value) {
        _listeningState.value = BackgroundListeningState.LISTENING_VAD
      }
      publishMicUiState()
      refreshNotification()
      return
    }
    if (!_liveMicActive.value &&
      _listeningState.value != BackgroundListeningState.RECONNECTING &&
      _listeningState.value != BackgroundListeningState.LISTENING_VAD
    ) {
      _listeningState.value = BackgroundListeningState.STARTING
      publishMicUiState()
    }
    val started =
      wakeEngine.start(
        scope = serviceScope,
        onHardwareStateChanged = { active ->
          if (!_isRunning.value || userStopped || !_userMicPreferenceOn.value ||
            !_hasInternet.value || _isLowBatteryPaused.value
          ) {
            if (!active) {
              _liveMicActive.value = false
              publishMicUiState()
            }
            return@start
          }
          _liveMicActive.value = active || recognizingNow
          if (active) {
            recoveryAttempt = 0
            if (!recognizingNow && !_assistantSpeakingGuard.value) {
              _listeningState.value = BackgroundListeningState.LISTENING_VAD
            }
          }
          publishMicUiState()
          refreshNotification()
        },
        onLevel = { norm, db ->
          if (_isRunning.value && !userStopped && _hasInternet.value && !_isLowBatteryPaused.value) {
            _liveMicAmplitude.value = norm
            _liveMicDb.value = db
          }
        },
        onUtteranceCaptured = { utterance ->
          mainHandler.post {
            if (!userStopped && _isRunning.value && _userMicPreferenceOn.value &&
              _hasInternet.value && !_isLowBatteryPaused.value &&
              !_assistantSpeakingGuard.value && !_externalMicInUse.value
            ) {
              transcribeAndRouteUtterance(utterance)
            }
          }
        },
        onHardwareError = { msg ->
          if (userStopped || !_isRunning.value || !_userMicPreferenceOn.value) return@start
          _lastError.value = msg
          _liveMicActive.value = false
          val hasPerm =
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
              PackageManager.PERMISSION_GRANTED
          _hasMicPermission.value = hasPerm
          if (!hasPerm) {
            _listeningState.value = BackgroundListeningState.PERMISSION_REQUIRED
            _lastServiceReason.value = "Microphone permission was revoked."
            publishMicUiState()
            refreshNotification()
          } else if (_isLowBatteryPaused.value) {
            pauseForLowBattery()
          } else if (!_hasInternet.value) {
            pauseForNoInternet()
          } else {
            scheduleControlledRecovery(msg)
          }
        },
      )
    if (!started && !userStopped) {
      val hasPerm =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
          PackageManager.PERMISSION_GRANTED
      _hasMicPermission.value = hasPerm
      if (!hasPerm) {
        _listeningState.value = BackgroundListeningState.PERMISSION_REQUIRED
        _liveMicActive.value = false
        publishMicUiState()
        refreshNotification()
      } else {
        scheduleControlledRecovery(_lastError.value ?: "Microphone temporarily unavailable.")
      }
    }
  }

  private fun scheduleControlledRecovery(reason: String) {
    if (userStopped || !_isRunning.value || !_userMicPreferenceOn.value) return
    if (_isLowBatteryPaused.value) {
      pauseForLowBattery()
      return
    }
    if (!_hasInternet.value) {
      pauseForNoInternet()
      return
    }
    val delayMs = computeRecoveryBackoffMs(recoveryAttempt)
    recoveryAttempt = (recoveryAttempt + 1).coerceAtMost(MAX_RECOVERY_ATTEMPT_INDEX)
    _liveMicActive.value = false
    _listeningState.value = BackgroundListeningState.RECONNECTING
    _lastServiceReason.value = "$reason (retrying in ${delayMs / 1000.0}s)"
    publishMicUiState()
    refreshNotification()
    scheduleTransition(delayMs) {
      if (!recognizingNow && !_assistantSpeakingGuard.value && !_externalMicInUse.value &&
        _hasInternet.value && !_isLowBatteryPaused.value && _userMicPreferenceOn.value
      ) {
        beginLocalVadLoop()
      }
    }
  }

  private fun transcribeAndRouteUtterance(utterance: CapturedPcmUtterance) {
    val now = System.currentTimeMillis()
    if (userStopped || !_userMicPreferenceOn.value || !_hasInternet.value || _isLowBatteryPaused.value ||
      _assistantSpeakingGuard.value || _externalMicInUse.value
    ) return
    if (now < nextAllowedTranscribeAtMs) {
      VoicePipelineDiagnostics.record(
        VoicePipelineState.VOICE_PIPELINE_ERROR,
        "STT cooldown active; skipped utterance (${utterance.totalDurationMs}ms).",
      )
      return
    }
    if (recognizingNow) {
      VoicePipelineDiagnostics.record(
        VoicePipelineState.VOICE_PIPELINE_ERROR,
        "STT busy; skipped overlapping utterance (${utterance.totalDurationMs}ms).",
      )
      return
    }

    val verifyWakeWord =
      _operatingMode.value == ListeningOperatingMode.WAKE_WORD &&
        !_continuousCommandMode.value &&
        now > awaitingFollowUpCommandUntilMs

    recognizingNow = true
    _listeningState.value =
      if (verifyWakeWord) BackgroundListeningState.VERIFYING_WAKE_WORD
      else BackgroundListeningState.RECOGNIZING
    publishMicUiState()
    refreshNotification()

    transcriptionJob?.cancel()
    transcriptionJob =
      serviceScope.launch {
        try {
          val result =
            audioTranscriber.transcribe(
              wavBytes = utterance.wavBytes,
              languageMode = activeLanguageMode,
              preRollMs = (utterance.preRollSampleCount * 1000L) / utterance.sampleRateHz,
            )
          if (userStopped || !_isRunning.value || _assistantSpeakingGuard.value) {
            return@launch
          }
          when (result) {
            is AudioTranscriptionResult.Success -> {
              recoveryAttempt = 0
              val decision =
                evaluateTranscriptForEmit(
                  transcript = result.transcript,
                  verifyWakeWord = verifyWakeWord,
                  aliases = _activeAliases.value,
                  minConfidence = _wakeWordConfidenceThreshold.value,
                )
              when (decision) {
                is TranscriptRouteDecision.EmitCommand -> {
                  awaitingFollowUpCommandUntilMs = 0L
                  VoicePipelineDiagnostics.clearErrorForNextTurn()
                  if (decision.wakeVerifiedCountDelta > 0) {
                    _wakeEventsCount.value = _wakeEventsCount.value + decision.wakeVerifiedCountDelta
                    _lastWakeNote.value = decision.note
                  }
                  VoicePipelineDiagnostics.record(
                    VoicePipelineState.TRANSCRIPT_RECEIVED,
                    "pcm_stt(${utterance.preRollSampleCount}pr+${utterance.pcmSampleCount}s): ${decision.commandText}",
                  )
                  _recognizedCommands.emit(decision.commandText)
                }
                is TranscriptRouteDecision.AwaitFollowUpCommand -> {
                  _wakeEventsCount.value = _wakeEventsCount.value + 1
                  awaitingFollowUpCommandUntilMs = System.currentTimeMillis() + FOLLOW_UP_WINDOW_MS
                  _lastWakeNote.value = decision.note
                  VoicePipelineDiagnostics.clearErrorForNextTurn()
                  VoicePipelineDiagnostics.record(
                    VoicePipelineState.TRANSCRIPT_RECEIVED,
                    "pcm_wake_only: ${decision.triggeredName} (10s follow-up open)",
                  )
                }
                is TranscriptRouteDecision.Rejected -> {
                  val modeHint = "[mode=${_operatingMode.value.name}] ${decision.note}"
                  _lastWakeNote.value = modeHint
                  VoicePipelineDiagnostics.record(
                    VoicePipelineState.VOICE_PIPELINE_ERROR,
                    modeHint,
                  )
                  nextAllowedTranscribeAtMs = System.currentTimeMillis() + NO_WAKE_COOLDOWN_MS
                }
              }
            }
            is AudioTranscriptionResult.EmptySpeech -> {
              VoicePipelineDiagnostics.record(
                VoicePipelineState.VOICE_PIPELINE_ERROR,
                "Empty/unintelligible speech (${utterance.totalDurationMs}ms, rms=${"%.0f".format(utterance.rms)}, peak=${utterance.peakAmplitude}, model=${result.modelId}).",
              )
              nextAllowedTranscribeAtMs = System.currentTimeMillis() + NO_MATCH_COOLDOWN_MS
            }
            is AudioTranscriptionResult.Failed -> {
              _lastError.value = result.errorMessage
              VoicePipelineDiagnostics.record(
                VoicePipelineState.VOICE_PIPELINE_ERROR,
                "STT failed [${result.reasonCode}]: ${result.errorMessage}",
              )
              if (result.isNetworkError) {
                _hasInternet.value = false
                pauseForNoInternet()
              } else {
                nextAllowedTranscribeAtMs = System.currentTimeMillis() + BUSY_ERROR_BACKOFF_MS
              }
            }
          }
        } finally {
          recognizingNow = false
          if (!userStopped && _isRunning.value) {
            if (_assistantSpeakingGuard.value) {
              _listeningState.value = BackgroundListeningState.PAUSED_ECHO_GUARD
            } else if (_isLowBatteryPaused.value) {
              _listeningState.value = BackgroundListeningState.PAUSED_LOW_BATTERY
            } else if (!_hasInternet.value) {
              _listeningState.value = BackgroundListeningState.PAUSED_NO_INTERNET
            } else if (wakeEngine.isHardwareCapturing) {
              _liveMicActive.value = true
              _listeningState.value = BackgroundListeningState.LISTENING_VAD
            }
            publishMicUiState()
            refreshNotification()
          }
        }
      }
  }

  private fun scheduleVadResume(delayMs: Long) {
    // Only mark hardware inactive if neither AudioRecord VAD nor SpeechRecognizer is holding it.
    if (!wakeEngine.isHardwareCapturing && !recognizingNow) {
      _liveMicActive.value = false
    }
    publishMicUiState()
    scheduleTransition(delayMs) {
      if (!recognizingNow && !_assistantSpeakingGuard.value && !_externalMicInUse.value &&
        _hasInternet.value && !_isLowBatteryPaused.value && _userMicPreferenceOn.value &&
        !wakeEngine.isHardwareCapturing
      ) {
        beginLocalVadLoop()
      }
    }
  }

  private fun shutdownCleanly() {
    userStopped = true
    _userMicPreferenceOn.value = false
    _isLowBatteryPaused.value = false
    recognizingNow = false
    awaitingFollowUpCommandUntilMs = 0L
    nextAllowedTranscribeAtMs = 0L
    recoveryAttempt = 0
    cancelPendingTransitions()
    transcriptionJob?.cancel()
    transcriptionJob = null
    wakeEngine.stop()
    speechEngine.stopListening()
    abandonAudioFocus()
    releaseWakeLock()
    _liveMicActive.value = false
    _processingActive.value = false
    _liveMicAmplitude.value = 0f
    _liveMicDb.value = -60f
    _lastPartialText.value = ""
    _listeningState.value = BackgroundListeningState.STOPPED
    _isRunning.value = false
    publishMicUiState()
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    // Keep listening when user swipes JARVIS away from Recents as long as user did not press STOP.
    if (!userStopped && _isRunning.value) {
      _lastServiceReason.value = "Running in background after app task removed."
      refreshNotification()
    }
    super.onTaskRemoved(rootIntent)
  }

  override fun onLowMemory() {
    _lastServiceReason.value = "Android reported low memory; keeping lightweight VAD only."
    super.onLowMemory()
  }

  override fun onTrimMemory(level: Int) {
    if (level >= TRIM_MEMORY_BACKGROUND) {
      _lastServiceReason.value = "System memory pressure detected (level $level)."
    }
    super.onTrimMemory(level)
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    _lastError.value = "Android OS foreground microphone time limit reached."
    _lastServiceReason.value =
      "Android OS terminated foreground microphone service (timeout). Tap Microphone ON to restart."
    _userStopEvents.tryEmit(Unit)
    shutdownCleanly()
    super.onTimeout(startId, fgsType)
  }

  override fun onDestroy() {
    val wasUnexpected = !userStopped && _isRunning.value
    userStopped = true
    recognizingNow = false
    awaitingFollowUpCommandUntilMs = 0L
    nextAllowedTranscribeAtMs = 0L
    cancelPendingTransitions()
    transcriptionJob?.cancel()
    transcriptionJob = null
    wakeEngine.stop()
    speechEngine.release()
    abandonAudioFocus()
    releaseWakeLock()
    unregisterNetworkObserver()
    unregisterBatteryObserver()
    serviceScope.cancel()
    _liveMicActive.value = false
    _processingActive.value = false
    _liveMicAmplitude.value = 0f
    _liveMicDb.value = -60f
    _listeningState.value = BackgroundListeningState.STOPPED
    _isRunning.value = false
    if (wasUnexpected && _lastServiceReason.value == null) {
      _lastServiceReason.value = "Service destroyed by Android OS."
    }
    publishMicUiState()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun acquireSafeWakeLock() {
    try {
      if (wakeLock?.isHeld == true) return
      val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
      wakeLock =
        pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Jarvis::AlwaysListeningWakeLock").apply {
          setReferenceCounted(false)
          // Bounded 6-hour wake lock safety cap
          acquire(6L * 60L * 60L * 1000L)
        }
    } catch (_: Throwable) {
    }
  }

  private fun releaseWakeLock() {
    try {
      if (wakeLock?.isHeld == true) wakeLock?.release()
    } catch (_: Throwable) {
    } finally {
      wakeLock = null
    }
  }

  private fun requestShortAudioFocus() {
    val am = audioManager ?: return
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val req =
          AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
              AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            )
            .build()
        audioFocusRequest = req
        am.requestAudioFocus(req)
      } else {
        @Suppress("DEPRECATION")
        am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
      }
    } catch (_: Throwable) {
    }
  }

  private fun abandonAudioFocus() {
    val am = audioManager ?: return
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
        audioFocusRequest = null
      } else {
        @Suppress("DEPRECATION")
        am.abandonAudioFocus(null)
      }
    } catch (_: Throwable) {
    }
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel =
        NotificationChannel(
          CHANNEL_ID,
          "JARVIS Always Listening Microphone",
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = "Always visible whenever JARVIS microphone listening is active in the background."
          setShowBadge(false)
        }
      val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      nm?.createNotificationChannel(channel)
    }
  }

  private fun buildStatusNotification(state: BackgroundListeningState): Notification {
    val openIntent =
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
      }
    val openPending =
      PendingIntent.getActivity(
        this,
        101,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val stopIntent = Intent(this, JarvisForegroundService::class.java).apply { action = ACTION_STOP }
    val stopPending =
      PendingIntent.getService(
        this,
        102,
        stopIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val modeTag =
      when {
        _continuousCommandMode.value -> "Continuous"
        _operatingMode.value.requiresWakeWord -> "Wake-Word (${(_wakeWordConfidenceThreshold.value * 100).toInt()}%)"
        else -> _operatingMode.value.label
      }
    val contentText =
      when {
        state == BackgroundListeningState.PAUSED_LOW_BATTERY ->
          "OFF • Battery at 5% or lower — waiting to charge above 5%"
        state == BackgroundListeningState.PAUSED_NO_INTERNET ->
          "OFF • No internet — waiting to reconnect"
        state == BackgroundListeningState.PERMISSION_REQUIRED ->
          "OFF • Microphone permission required"
        state == BackgroundListeningState.ERROR ->
          _lastError.value ?: "Microphone error"
        _userVisibleMicOn.value ->
          "ON • Always listening active ($modeTag • ${_networkSummary.value})"
        else -> "MICROPHONE OFF"
      }

    val titleState = if (_userVisibleMicOn.value) "ON" else "OFF"
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_btn_speak_now)
      .setContentTitle("JARVIS • $titleState")
      .setContentText(contentText)
      .setOngoing(true)
      .setSilent(true)
      .setContentIntent(openPending)
      .addAction(android.R.drawable.ic_menu_close_clear_cancel, "STOP", stopPending)
      .addAction(android.R.drawable.ic_menu_view, "Open JARVIS", openPending)
      .build()
  }

  private fun refreshNotification() {
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    if (_isRunning.value) {
      nm.notify(NOTIFICATION_ID, buildStatusNotification(_listeningState.value))
    }
  }

  private fun registerNetworkObserver() {
    try {
      val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
      connectivityManager = cm
      val cb =
        object : ConnectivityManager.NetworkCallback() {
          override fun onAvailable(network: Network) {
            mainHandler.post {
              _networkSummary.value = describeActiveNetwork(cm)
              handleNetworkConnectivityChanged(readCurrentInternetConnected(cm))
            }
          }

          override fun onLost(network: Network) {
            mainHandler.post {
              _networkSummary.value = describeActiveNetwork(cm)
              handleNetworkConnectivityChanged(readCurrentInternetConnected(cm))
            }
          }

          override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            mainHandler.post {
              val hasInternetCap =
                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
              val isValidated =
                Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                  networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
              _networkSummary.value = describeActiveNetwork(cm)
              handleNetworkConnectivityChanged(
                MicrophoneStateController.hasUsableInternet(hasInternetCap, isValidated)
              )
            }
          }
        }
      cm.registerDefaultNetworkCallback(cb)
      networkCallback = cb
      _networkSummary.value = describeActiveNetwork(cm)
      _hasInternet.value = readCurrentInternetConnected(cm)
    } catch (_: Throwable) {
      _networkSummary.value = "Local Telemetry Active"
    }
  }

  private fun unregisterNetworkObserver() {
    try {
      val cb = networkCallback ?: return
      connectivityManager?.unregisterNetworkCallback(cb)
    } catch (_: Throwable) {
    } finally {
      networkCallback = null
    }
  }

  private fun registerBatteryObserver() {
    try {
      val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
      val receiver =
        object : BroadcastReceiver() {
          override fun onReceive(context: Context?, intent: Intent?) {
            val pct = extractBatteryPercent(intent) ?: return
            mainHandler.post { handleBatteryLevelChanged(pct) }
          }
        }
      val sticky =
        ContextCompat.registerReceiver(
          this,
          receiver,
          filter,
          ContextCompat.RECEIVER_NOT_EXPORTED,
        )
      batteryReceiver = receiver
      val initialPct = extractBatteryPercent(sticky)
      if (initialPct != null) {
        _batteryPercent.value = initialPct
      }
    } catch (_: Throwable) {
    }
  }

  private fun unregisterBatteryObserver() {
    try {
      val r = batteryReceiver ?: return
      unregisterReceiver(r)
    } catch (_: Throwable) {
    } finally {
      batteryReceiver = null
    }
  }

  private fun readCurrentBatteryPercent(): Int? =
    try {
      val sticky =
        ContextCompat.registerReceiver(
          this,
          null,
          IntentFilter(Intent.ACTION_BATTERY_CHANGED),
          ContextCompat.RECEIVER_NOT_EXPORTED,
        )
      extractBatteryPercent(sticky)
    } catch (_: Throwable) {
      null
    }

  private fun readCurrentInternetConnected(
    cm: ConnectivityManager? = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager,
  ): Boolean {
    cm ?: return false
    val net = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(net) ?: return false
    val hasInternetCap = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    val isValidated =
      Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    return MicrophoneStateController.hasUsableInternet(hasInternetCap, isValidated)
  }

  private fun describeActiveNetwork(cm: ConnectivityManager): String {
    val net = cm.activeNetwork ?: return "Offline"
    val caps = cm.getNetworkCapabilities(net) ?: return "Offline"
    return when {
      caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
      caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
      caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
      else -> "Online"
    }
  }

  companion object {
    const val CHANNEL_ID = "jarvis_background_channel"
    const val NOTIFICATION_ID = 7042
    const val ACTION_STOP = "com.example.service.ACTION_STOP_JARVIS_BG"
    const val ACTION_PAUSE_FOR_SPEECH = "com.example.service.ACTION_PAUSE_FOR_SPEECH"
    const val ACTION_RESUME_AFTER_SPEECH = "com.example.service.ACTION_RESUME_AFTER_SPEECH"
    const val EXTRA_LANGUAGE_MODE = "extra_language_mode"
    const val EXTRA_CONTINUOUS_MODE = "extra_continuous_mode"
    const val EXTRA_OPERATING_MODE = "extra_operating_mode"
    const val EXTRA_STOP_SEQ = "extra_stop_seq"
    const val NOTIFICATION_STOP_SEQ = -1L

    private const val ECHO_RESUME_DELAY_MS = 650L
    private const val IN_APP_YIELD_RESUME_DELAY_MS = 450L
    const val AFTER_COMMAND_RESUME_MS = 1100L
    const val NO_WAKE_COOLDOWN_MS = 1200L
    const val NO_MATCH_COOLDOWN_MS = 1400L
    const val BUSY_ERROR_BACKOFF_MS = 1800L
    const val FOLLOW_UP_WINDOW_MS = 10_000L

    private val commandSequence = java.util.concurrent.atomic.AtomicLong(0L)
    private val latestStartSeq = java.util.concurrent.atomic.AtomicLong(0L)

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _liveMicActive = MutableStateFlow(false)
    val liveMicActive: StateFlow<Boolean> = _liveMicActive.asStateFlow()

    private val _liveMicAmplitude = MutableStateFlow(0f)
    val liveMicAmplitude: StateFlow<Float> = _liveMicAmplitude.asStateFlow()

    private val _liveMicDb = MutableStateFlow(-60f)
    val liveMicDb: StateFlow<Float> = _liveMicDb.asStateFlow()

    private val _lastPartialText = MutableStateFlow("")
    val lastPartialText: StateFlow<String> = _lastPartialText.asStateFlow()

    private val _listeningState = MutableStateFlow(BackgroundListeningState.STOPPED)
    val listeningState: StateFlow<BackgroundListeningState> = _listeningState.asStateFlow()

    private val _micUiState = MutableStateFlow(MicrophoneUiState.MICROPHONE_OFF)
    val micUiState: StateFlow<MicrophoneUiState> = _micUiState.asStateFlow()

    private val _processingActive = MutableStateFlow(false)
    val processingActive: StateFlow<Boolean> = _processingActive.asStateFlow()

    private val _lastServiceReason = MutableStateFlow<String?>(null)
    val lastServiceReason: StateFlow<String?> = _lastServiceReason.asStateFlow()

    private val _userStopEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val userStopEvents: SharedFlow<Unit> = _userStopEvents.asSharedFlow()

    private val _continuousCommandMode = MutableStateFlow(true)
    val continuousCommandMode: StateFlow<Boolean> = _continuousCommandMode.asStateFlow()

    private val _operatingMode = MutableStateFlow(ListeningOperatingMode.CONTINUOUS_COMMAND)
    val operatingMode: StateFlow<ListeningOperatingMode> = _operatingMode.asStateFlow()

    private val _wakeWordConfidenceThreshold =
      MutableStateFlow(WakeWordVerificationEngine.DEFAULT_MIN_CONFIDENCE)
    val wakeWordConfidenceThreshold: StateFlow<Float> = _wakeWordConfidenceThreshold.asStateFlow()

    private val _activeAliases = MutableStateFlow<List<AssistantAlias>>(emptyList())

    private val _lastWakeNote = MutableStateFlow<String?>(null)
    val lastWakeNote: StateFlow<String?> = _lastWakeNote.asStateFlow()

    private val _wakeEventsCount = MutableStateFlow(0)
    val wakeEventsCount: StateFlow<Int> = _wakeEventsCount.asStateFlow()

    private val _assistantSpeakingGuard = MutableStateFlow(false)
    val assistantSpeakingGuard: StateFlow<Boolean> = _assistantSpeakingGuard.asStateFlow()

    private val _externalMicInUse = MutableStateFlow(false)
    val externalMicInUse: StateFlow<Boolean> = _externalMicInUse.asStateFlow()

    private val _activeLanguageModeFlow = MutableStateFlow(SpeechLanguageMode.BENGALI)

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _networkSummary = MutableStateFlow("Local")
    val networkSummary: StateFlow<String> = _networkSummary.asStateFlow()

    private val _hasInternet = MutableStateFlow(true)
    val hasInternet: StateFlow<Boolean> = _hasInternet.asStateFlow()

    private val _batteryPercent = MutableStateFlow(100)
    val batteryPercent: StateFlow<Int> = _batteryPercent.asStateFlow()

    private val _isLowBatteryPaused = MutableStateFlow(false)
    val isLowBatteryPaused: StateFlow<Boolean> = _isLowBatteryPaused.asStateFlow()

    private val _hasMicPermission = MutableStateFlow(true)

    private val _userMicPreferenceOn = MutableStateFlow(false)
    val userMicPreferenceOn: StateFlow<Boolean> = _userMicPreferenceOn.asStateFlow()

    private val _userVisibleMicOn = MutableStateFlow(false)
    val userVisibleMicOn: StateFlow<Boolean> = _userVisibleMicOn.asStateFlow()

    private val _recognizedCommands = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val recognizedCommands: SharedFlow<String> = _recognizedCommands.asSharedFlow()

    private const val MAX_RECOVERY_ATTEMPT_INDEX = 4
    private val BACKOFF_SCHEDULE_MS = longArrayOf(600L, 1200L, 2400L, 4000L, 5000L)

    fun computeRecoveryBackoffMs(attemptIndex: Int): Long =
      BACKOFF_SCHEDULE_MS[attemptIndex.coerceIn(0, BACKOFF_SCHEDULE_MS.lastIndex)]

    /**
     * Pure single-source-of-truth mapping for the 6 visible microphone states.
     * Guarantees [MicrophoneUiState.LISTENING] is NEVER returned unless hardware capture is truly active.
     */
    fun deriveMicrophoneUiState(
      serviceRunning: Boolean,
      liveMicActive: Boolean,
      listeningState: BackgroundListeningState,
      isProcessing: Boolean,
      isSpeaking: Boolean,
    ): MicrophoneUiState =
      MicrophoneStateController.deriveUiState(
        serviceRunning = serviceRunning,
        liveMicActive = liveMicActive,
        listeningState = listeningState,
        isProcessing = isProcessing,
        isSpeaking = isSpeaking,
      )

    fun shouldStartNewServiceInstance(alreadyRunning: Boolean, userStopped: Boolean): Boolean =
      !alreadyRunning || userStopped

    fun shouldHonorStopSequence(stopSeq: Long, latestStartSeq: Long): Boolean =
      stopSeq == NOTIFICATION_STOP_SEQ || stopSeq >= latestStartSeq

    fun shouldResumeAfterSilence(isHardwareCapturing: Boolean, isRecognizing: Boolean): Boolean =
      !isHardwareCapturing && !isRecognizing

    sealed class TranscriptRouteDecision {
      data class EmitCommand(
        val commandText: String,
        val wakeVerifiedCountDelta: Int = 0,
        val note: String? = null,
      ) : TranscriptRouteDecision()

      data class AwaitFollowUpCommand(
        val triggeredName: String,
        val note: String,
      ) : TranscriptRouteDecision()

      data class Rejected(val note: String) : TranscriptRouteDecision()
    }

    fun evaluateTranscriptForEmit(
      transcript: String,
      verifyWakeWord: Boolean,
      aliases: List<AssistantAlias>,
      minConfidence: Float,
    ): TranscriptRouteDecision {
      val clean = transcript.trim()
      if (clean.isBlank()) {
        return TranscriptRouteDecision.Rejected("Empty transcript ignored.")
      }
      if (!verifyWakeWord) {
        return TranscriptRouteDecision.EmitCommand(commandText = clean)
      }
      return when (
        val verdict =
          WakeWordVerificationEngine.verify(
            candidates = listOf(clean),
            confidenceScores = null,
            aliases = aliases,
            minConfidence = minConfidence,
          )
      ) {
        is WakeWordVerificationResult.Verified -> {
          val note =
            "Wake Verified: '${verdict.triggeredName}' (${(verdict.confidence * 100).toInt()}%${if (verdict.usedHeuristicScore) " heuristic" else ""})"
          if (verdict.remainingCommand.isNotBlank()) {
            TranscriptRouteDecision.EmitCommand(
              commandText = "${verdict.triggeredName} ${verdict.remainingCommand}",
              wakeVerifiedCountDelta = 1,
              note = note,
            )
          } else {
            TranscriptRouteDecision.AwaitFollowUpCommand(
              triggeredName = verdict.triggeredName,
              note = "$note — waiting for command",
            )
          }
        }
        is WakeWordVerificationResult.RejectedLowConfidence ->
          TranscriptRouteDecision.Rejected(
            "False Wake Blocked: '${verdict.candidateText}' (${(verdict.confidence * 100).toInt()}% < ${(verdict.threshold * 100).toInt()}%)",
          )
        is WakeWordVerificationResult.NoWakeWord ->
          TranscriptRouteDecision.Rejected("Ignored non-wake speech (Wake Word required): '${verdict.heardText}'")
      }
    }

    fun computeRecognitionCooldownMs(
      isNoMatch: Boolean,
      isBusyOrLangError: Boolean,
      defaultDelayMs: Long,
    ): Long =
      when {
        isBusyOrLangError -> BUSY_ERROR_BACKOFF_MS.coerceAtLeast(defaultDelayMs)
        isNoMatch -> NO_MATCH_COOLDOWN_MS.coerceAtLeast(defaultDelayMs)
        else -> defaultDelayMs.coerceAtLeast(AFTER_COMMAND_RESUME_MS)
      }

    internal fun isBusyOrLanguageUnavailableError(message: String): Boolean {
      val lower = message.lowercase()
      return "busy" in lower ||
        "ব্যস্ত" in lower ||
        "language" in lower ||
        "ভাষা" in lower ||
        "disconnected" in lower ||
        "বিচ্ছিন্ন" in lower
    }

    fun decideErrorRecoveryAction(
      isNoMatch: Boolean,
      isNetworkError: Boolean,
      hasMicPermission: Boolean,
    ): ErrorRecoveryAction =
      when {
        !hasMicPermission -> ErrorRecoveryAction.PERMISSION_REQUIRED
        isNoMatch -> ErrorRecoveryAction.RESUME_VAD_AFTER_SILENCE
        isNetworkError -> ErrorRecoveryAction.PAUSE_FOR_NO_INTERNET
        else -> ErrorRecoveryAction.RECONNECT_WITH_BACKOFF
      }

    internal fun isNetworkConnectivityError(message: String): Boolean {
      val lower = message.lowercase()
      return "network" in lower ||
        "internet" in lower ||
        "নেটওয়ার্ক" in lower ||
        "নেটওয়ার্ক" in lower ||
        "ইন্টারনেট" in lower ||
        "timeout" in lower && "audio" !in lower
    }

    internal fun extractBatteryPercent(intent: Intent?): Int? {
      intent ?: return null
      val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
      val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
      if (level < 0 || scale <= 0) return null
      return ((level * 100f) / scale.toFloat()).toInt().coerceIn(0, 100)
    }

    private fun publishMicUiState() {
      _micUiState.value =
        deriveMicrophoneUiState(
          serviceRunning = _isRunning.value,
          liveMicActive = _liveMicActive.value,
          listeningState = _listeningState.value,
          isProcessing = _processingActive.value,
          isSpeaking = _assistantSpeakingGuard.value,
        )
      _userVisibleMicOn.value =
        MicrophoneStateController.deriveUserVisibleMicOn(
          userPreferenceOn = _userMicPreferenceOn.value,
          serviceRunning = _isRunning.value,
          hasInternet = _hasInternet.value,
          lowBatteryPaused = _isLowBatteryPaused.value,
          hasPermission = _hasMicPermission.value,
        )
    }

    fun setProcessingState(processing: Boolean) {
      _processingActive.value = processing
      publishMicUiState()
    }

    fun setAssistantSpeaking(speaking: Boolean) {
      _assistantSpeakingGuard.value = speaking
      publishMicUiState()
    }

    fun setExternalMicInUse(inUse: Boolean) {
      _externalMicInUse.value = inUse
    }

    fun setLanguageMode(mode: SpeechLanguageMode) {
      _activeLanguageModeFlow.value = mode
    }

    /**
     * Resolves the effective background listening mode:
     * - MANUAL_MIC maps to CONTINUOUS_COMMAND (direct commands without wake word).
     * - CONTINUOUS_COMMAND stays CONTINUOUS_COMMAND.
     * - WAKE_WORD stays WAKE_WORD ONLY when explicitly requested by the user.
     */
    fun resolveBackgroundListeningMode(requested: ListeningOperatingMode): ListeningOperatingMode =
      when (requested) {
        ListeningOperatingMode.WAKE_WORD -> ListeningOperatingMode.WAKE_WORD
        ListeningOperatingMode.CONTINUOUS_COMMAND,
        ListeningOperatingMode.MANUAL_MIC,
        ListeningOperatingMode.ALWAYS_LISTENING -> ListeningOperatingMode.CONTINUOUS_COMMAND
      }

    fun setOperatingMode(mode: ListeningOperatingMode) {
      _operatingMode.value = mode
      _continuousCommandMode.value = (mode == ListeningOperatingMode.CONTINUOUS_COMMAND)
      VoicePipelineDiagnostics.updateEnvironmentStatus(
        listeningModeLabel = mode.name,
        wakeWordRequired = mode.requiresWakeWord,
      )
    }

    fun setWakeWordThreshold(threshold: Float) {
      _wakeWordConfidenceThreshold.value =
        threshold.coerceIn(
          WakeWordVerificationEngine.MIN_ALLOWED_THRESHOLD,
          WakeWordVerificationEngine.MAX_ALLOWED_THRESHOLD,
        )
    }

    fun setActiveAliases(aliases: List<AssistantAlias>) {
      _activeAliases.value = aliases
    }

    fun setContinuousCommandMode(enabled: Boolean) {
      _continuousCommandMode.value = enabled
      _operatingMode.value =
        if (enabled) ListeningOperatingMode.CONTINUOUS_COMMAND
        else ListeningOperatingMode.WAKE_WORD
      VoicePipelineDiagnostics.updateEnvironmentStatus(
        listeningModeLabel = _operatingMode.value.name,
        wakeWordRequired = _operatingMode.value.requiresWakeWord,
      )
    }

    fun start(
      context: Context,
      languageMode: SpeechLanguageMode = SpeechLanguageMode.BENGALI,
      continuousCommandMode: Boolean = true,
      operatingMode: ListeningOperatingMode =
        if (continuousCommandMode) ListeningOperatingMode.CONTINUOUS_COMMAND
        else ListeningOperatingMode.WAKE_WORD,
    ): Boolean {
      val hasMicPerm =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
          PackageManager.PERMISSION_GRANTED
      _hasMicPermission.value = hasMicPerm
      if (!hasMicPerm) {
        _lastError.value = "RECORD_AUDIO পারমিশন বাকি — Always Listening চালু করা যায়নি।"
        _listeningState.value = BackgroundListeningState.PERMISSION_REQUIRED
        _liveMicActive.value = false
        publishMicUiState()
        return false
      }
      val resolvedMode = resolveBackgroundListeningMode(operatingMode)
      _operatingMode.value = resolvedMode
      _continuousCommandMode.value = (resolvedMode == ListeningOperatingMode.CONTINUOUS_COMMAND)
      _activeLanguageModeFlow.value = languageMode
      _userMicPreferenceOn.value = true
      _lastError.value = null
      _lastServiceReason.value = null
      JarvisBootReceiver.setBackgroundServicePersisted(context, true)
      JarvisBootReceiver.setPersistedOperatingMode(context, resolvedMode)
      VoicePipelineDiagnostics.updateEnvironmentStatus(
        listeningModeLabel = resolvedMode.name,
        wakeWordRequired = resolvedMode.requiresWakeWord,
      )
      latestStartSeq.set(commandSequence.incrementAndGet())

      // Avoid flashing STARTING or sending duplicate startForegroundService when already running cleanly.
      if (_isRunning.value) {
        publishMicUiState()
        return true
      }

      _listeningState.value = BackgroundListeningState.STARTING
      publishMicUiState()
      return try {
        val intent =
          Intent(context, JarvisForegroundService::class.java).apply {
            putExtra(EXTRA_LANGUAGE_MODE, languageMode.name)
            putExtra(EXTRA_CONTINUOUS_MODE, resolvedMode == ListeningOperatingMode.CONTINUOUS_COMMAND)
            putExtra(EXTRA_OPERATING_MODE, resolvedMode.name)
          }
        ContextCompat.startForegroundService(context, intent)
        true
      } catch (e: Throwable) {
        JarvisBootReceiver.setBackgroundServicePersisted(context, false)
        _userMicPreferenceOn.value = false
        _lastError.value = e.localizedMessage ?: "Foreground microphone service blocked by Android OS."
        _lastServiceReason.value = _lastError.value
        _listeningState.value = BackgroundListeningState.ERROR
        _liveMicActive.value = false
        publishMicUiState()
        false
      }
    }

    fun stop(context: Context) {
      val stopSeq = commandSequence.incrementAndGet()
      _userMicPreferenceOn.value = false
      JarvisBootReceiver.setBackgroundServicePersisted(context, false)
      try {
        val stopIntent =
          Intent(context, JarvisForegroundService::class.java).apply {
            action = ACTION_STOP
            putExtra(EXTRA_STOP_SEQ, stopSeq)
          }
        context.startService(stopIntent)
      } catch (_: Throwable) {
        try {
          context.stopService(Intent(context, JarvisForegroundService::class.java))
        } catch (_: Throwable) {
        }
      }
      _isRunning.value = false
      _isLowBatteryPaused.value = false
      _liveMicActive.value = false
      _processingActive.value = false
      _liveMicAmplitude.value = 0f
      _listeningState.value = BackgroundListeningState.STOPPED
      publishMicUiState()
    }
  }
}
