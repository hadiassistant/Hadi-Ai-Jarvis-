package com.example.service

/**
 * Single authoritative, deterministic microphone state controller shared by
 * [JarvisForegroundService] and JVM/Robolectric tests.
 *
 * Guarantees:
 * - Manual OFF always clears [MicSnapshot.userPreferenceOn] and prevents auto-resume on reconnect.
 * - Internet disconnect stops capture cleanly without clearing [MicSnapshot.userPreferenceOn]
 *   and without scheduling retry loops.
 * - Internet reconnect resumes capture ONLY when [MicSnapshot.userPreferenceOn] is true,
 *   permission is granted, and capture is not already active (no restarts of healthy sessions).
 * - [MicrophoneUiState.LISTENING] is emitted ONLY when actual hardware capture is active.
 * - Silence is never treated as a fatal error.
 */
object MicrophoneStateController {

  data class MicSnapshot(
    val userPreferenceOn: Boolean = false,
    val serviceRunning: Boolean = false,
    val hasInternet: Boolean = true,
    val hasPermission: Boolean = true,
    val hardwareCapturing: Boolean = false,
    val isSpeaking: Boolean = false,
    val isProcessing: Boolean = false,
    val externalMicInUse: Boolean = false,
    val listeningState: BackgroundListeningState = BackgroundListeningState.STOPPED,
    val uiState: MicrophoneUiState = MicrophoneUiState.MICROPHONE_OFF,
    val reason: String? = null,
  )

  enum class MicSideEffect {
    NONE,
    START_CAPTURE,
    STOP_CAPTURE_NO_INTERNET,
    STOP_SERVICE_USER_OFF,
    PAUSE_FOR_ECHO_GUARD,
    PAUSE_FOR_IN_APP_MIC,
    SCHEDULE_VAD_RESUME_AFTER_SPEECH,
    SCHEDULE_VAD_RESUME_AFTER_SILENCE,
    SCHEDULE_CONTROLLED_RECONNECT,
    REPORT_PERMISSION_REQUIRED,
  }

  sealed interface MicControlEvent {
    data class ManualOn(val hasPermission: Boolean, val hasInternet: Boolean) : MicControlEvent
    data object ManualOff : MicControlEvent
    data object NetworkLost : MicControlEvent
    data object NetworkRestored : MicControlEvent
    data class HardwareCaptureChanged(val active: Boolean) : MicControlEvent
    data class AssistantSpeakingChanged(val speaking: Boolean) : MicControlEvent
    data class ExternalMicChanged(val inUse: Boolean) : MicControlEvent
    data object SilenceDetected : MicControlEvent
    data class HardwareError(val message: String) : MicControlEvent
    data object PermissionRevoked : MicControlEvent
  }

  fun deriveUiState(
    serviceRunning: Boolean,
    liveMicActive: Boolean,
    listeningState: BackgroundListeningState,
    isProcessing: Boolean,
    isSpeaking: Boolean,
  ): MicrophoneUiState =
    when {
      isSpeaking -> MicrophoneUiState.SPEAKING
      listeningState == BackgroundListeningState.PAUSED_ECHO_GUARD && serviceRunning -> MicrophoneUiState.SPEAKING
      !serviceRunning && !liveMicActive -> MicrophoneUiState.MICROPHONE_OFF
      listeningState == BackgroundListeningState.PAUSED_NO_INTERNET -> MicrophoneUiState.MICROPHONE_OFF
      listeningState == BackgroundListeningState.PERMISSION_REQUIRED -> MicrophoneUiState.MICROPHONE_OFF
      isProcessing -> MicrophoneUiState.PROCESSING
      listeningState == BackgroundListeningState.RECONNECTING ||
        listeningState == BackgroundListeningState.ERROR -> MicrophoneUiState.RECONNECTING
      liveMicActive &&
        listeningState in
        listOf(
          BackgroundListeningState.LISTENING_VAD,
          BackgroundListeningState.VERIFYING_WAKE_WORD,
          BackgroundListeningState.RECOGNIZING,
        ) -> MicrophoneUiState.LISTENING
      serviceRunning && listeningState == BackgroundListeningState.STARTING -> MicrophoneUiState.STARTING
      serviceRunning && !liveMicActive -> MicrophoneUiState.STARTING
      else -> MicrophoneUiState.MICROPHONE_OFF
    }

  fun hasUsableInternet(hasInternetCapability: Boolean, isValidated: Boolean): Boolean =
    hasInternetCapability && isValidated

  fun reduce(current: MicSnapshot, event: MicControlEvent): Pair<MicSnapshot, MicSideEffect> {
    return when (event) {
      is MicControlEvent.ManualOn -> {
        if (!event.hasPermission) {
          val next =
            current.copy(
              userPreferenceOn = false,
              serviceRunning = false,
              hasPermission = false,
              hardwareCapturing = false,
              listeningState = BackgroundListeningState.PERMISSION_REQUIRED,
              reason = "Microphone permission required.",
            )
          return next.withDerivedUi() to MicSideEffect.REPORT_PERMISSION_REQUIRED
        }
        if (!event.hasInternet) {
          val next =
            current.copy(
              userPreferenceOn = true,
              serviceRunning = true,
              hasPermission = true,
              hasInternet = false,
              hardwareCapturing = false,
              listeningState = BackgroundListeningState.PAUSED_NO_INTERNET,
              reason = NO_INTERNET_REASON,
            )
          return next.withDerivedUi() to MicSideEffect.STOP_CAPTURE_NO_INTERNET
        }
        // Already healthy and capturing: never restart an active session!
        if (current.serviceRunning && current.userPreferenceOn && current.hardwareCapturing) {
          val next = current.copy(hasPermission = true, hasInternet = true, reason = null)
          return next.withDerivedUi() to MicSideEffect.NONE
        }
        val next =
          current.copy(
            userPreferenceOn = true,
            serviceRunning = true,
            hasPermission = true,
            hasInternet = true,
            listeningState =
              if (current.hardwareCapturing) current.listeningState
              else BackgroundListeningState.STARTING,
            reason = null,
          )
        next.withDerivedUi() to MicSideEffect.START_CAPTURE
      }

      MicControlEvent.ManualOff -> {
        val next =
          current.copy(
            userPreferenceOn = false,
            serviceRunning = false,
            hardwareCapturing = false,
            isProcessing = false,
            listeningState = BackgroundListeningState.STOPPED,
            reason = "Stopped by user.",
          )
        next.withDerivedUi() to MicSideEffect.STOP_SERVICE_USER_OFF
      }

      MicControlEvent.NetworkLost -> {
        if (!current.hasInternet && !current.hardwareCapturing &&
          current.listeningState == BackgroundListeningState.PAUSED_NO_INTERNET
        ) {
          return current to MicSideEffect.NONE
        }
        if (!current.userPreferenceOn || !current.serviceRunning) {
          val next = current.copy(hasInternet = false)
          return next.withDerivedUi() to MicSideEffect.NONE
        }
        val next =
          current.copy(
            hasInternet = false,
            hardwareCapturing = false,
            listeningState = BackgroundListeningState.PAUSED_NO_INTERNET,
            reason = NO_INTERNET_REASON,
          )
        next.withDerivedUi() to MicSideEffect.STOP_CAPTURE_NO_INTERNET
      }

      MicControlEvent.NetworkRestored -> {
        // Never turn ON if user manually switched OFF!
        if (!current.userPreferenceOn) {
          val next = current.copy(hasInternet = true)
          return next.withDerivedUi() to MicSideEffect.NONE
        }
        if (!current.hasPermission) {
          val next =
            current.copy(
              hasInternet = true,
              hardwareCapturing = false,
              listeningState = BackgroundListeningState.PERMISSION_REQUIRED,
              reason = "Microphone permission required.",
            )
          return next.withDerivedUi() to MicSideEffect.REPORT_PERMISSION_REQUIRED
        }
        // Never restart a healthy listening session on redundant network callbacks!
        if (current.hasInternet && current.serviceRunning && current.hardwareCapturing) {
          return current to MicSideEffect.NONE
        }
        if (current.isSpeaking || current.externalMicInUse) {
          return current.copy(hasInternet = true).withDerivedUi() to MicSideEffect.NONE
        }
        val next =
          current.copy(
            hasInternet = true,
            serviceRunning = true,
            listeningState = BackgroundListeningState.STARTING,
            reason = "Internet reconnected — resuming listening.",
          )
        next.withDerivedUi() to MicSideEffect.START_CAPTURE
      }

      is MicControlEvent.HardwareCaptureChanged -> {
        val nextState =
          when {
            !current.serviceRunning || !current.userPreferenceOn -> BackgroundListeningState.STOPPED
            !current.hasInternet -> BackgroundListeningState.PAUSED_NO_INTERNET
            event.active && !current.isSpeaking -> BackgroundListeningState.LISTENING_VAD
            else -> current.listeningState
          }
        val next = current.copy(hardwareCapturing = event.active && current.hasInternet, listeningState = nextState)
        next.withDerivedUi() to MicSideEffect.NONE
      }

      is MicControlEvent.AssistantSpeakingChanged -> {
        if (!current.serviceRunning || !current.userPreferenceOn) {
          return current.copy(isSpeaking = event.speaking).withDerivedUi() to MicSideEffect.NONE
        }
        if (event.speaking) {
          val next =
            current.copy(
              isSpeaking = true,
              hardwareCapturing = false,
              listeningState = BackgroundListeningState.PAUSED_ECHO_GUARD,
            )
          next.withDerivedUi() to MicSideEffect.PAUSE_FOR_ECHO_GUARD
        } else {
          if (!current.hasInternet) {
            val next =
              current.copy(
                isSpeaking = false,
                hardwareCapturing = false,
                listeningState = BackgroundListeningState.PAUSED_NO_INTERNET,
                reason = NO_INTERNET_REASON,
              )
            next.withDerivedUi() to MicSideEffect.STOP_CAPTURE_NO_INTERNET
          } else {
            val next = current.copy(isSpeaking = false)
            next.withDerivedUi() to
              if (current.externalMicInUse) MicSideEffect.NONE
              else MicSideEffect.SCHEDULE_VAD_RESUME_AFTER_SPEECH
          }
        }
      }

      is MicControlEvent.ExternalMicChanged -> {
        if (!current.serviceRunning || !current.userPreferenceOn) {
          return current.copy(externalMicInUse = event.inUse).withDerivedUi() to MicSideEffect.NONE
        }
        if (event.inUse) {
          val next =
            current.copy(
              externalMicInUse = true,
              hardwareCapturing = false,
              listeningState = BackgroundListeningState.PAUSED_IN_APP_MIC,
            )
          next.withDerivedUi() to MicSideEffect.PAUSE_FOR_IN_APP_MIC
        } else {
          val next = current.copy(externalMicInUse = false)
          val effect =
            when {
              !current.hasInternet -> MicSideEffect.STOP_CAPTURE_NO_INTERNET
              current.isSpeaking -> MicSideEffect.NONE
              else -> MicSideEffect.SCHEDULE_VAD_RESUME_AFTER_SPEECH
            }
          next.withDerivedUi() to effect
        }
      }

      MicControlEvent.SilenceDetected -> {
        if (!current.userPreferenceOn || !current.serviceRunning) {
          return current to MicSideEffect.NONE
        }
        if (!current.hasInternet) {
          return current.copy(
            hardwareCapturing = false,
            listeningState = BackgroundListeningState.PAUSED_NO_INTERNET,
            reason = NO_INTERNET_REASON,
          ).withDerivedUi() to MicSideEffect.STOP_CAPTURE_NO_INTERNET
        }
        current.copy(hardwareCapturing = false).withDerivedUi() to
          MicSideEffect.SCHEDULE_VAD_RESUME_AFTER_SILENCE
      }

      is MicControlEvent.HardwareError -> {
        if (!current.userPreferenceOn || !current.serviceRunning) {
          return current to MicSideEffect.NONE
        }
        if (!current.hasInternet) {
          return current.copy(
            hardwareCapturing = false,
            listeningState = BackgroundListeningState.PAUSED_NO_INTERNET,
            reason = NO_INTERNET_REASON,
          ).withDerivedUi() to MicSideEffect.STOP_CAPTURE_NO_INTERNET
        }
        current.copy(
          hardwareCapturing = false,
          listeningState = BackgroundListeningState.RECONNECTING,
          reason = event.message,
        ).withDerivedUi() to MicSideEffect.SCHEDULE_CONTROLLED_RECONNECT
      }

      MicControlEvent.PermissionRevoked -> {
        val next =
          current.copy(
            hasPermission = false,
            hardwareCapturing = false,
            listeningState = BackgroundListeningState.PERMISSION_REQUIRED,
            reason = "Microphone permission was revoked.",
          )
        next.withDerivedUi() to MicSideEffect.REPORT_PERMISSION_REQUIRED
      }
    }
  }

  private fun MicSnapshot.withDerivedUi(): MicSnapshot =
    copy(
      uiState =
        deriveUiState(
          serviceRunning = serviceRunning,
          liveMicActive = hardwareCapturing,
          listeningState = listeningState,
          isProcessing = isProcessing,
          isSpeaking = isSpeaking,
        )
    )

  const val NO_INTERNET_REASON = "OFF • No internet — waiting to reconnect."
}
