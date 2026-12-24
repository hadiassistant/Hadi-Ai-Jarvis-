package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.PlannedActionType
import com.example.model.AssistantResponseMode
import com.example.model.DeviceOperatorSection
import com.example.model.ShowroomViewMode
import com.example.model.VoiceGender
import com.example.model.VoiceLanguagePreference
import com.example.model.VoiceProfile
import com.example.model.VoiceProviderKind
import com.example.ui.components.PreviewInteractionCallbacks
import com.example.ui.components.SensitiveActionConfirmationOverlay
import com.example.ui.components.VoiceAliasDiagnosticsCallbacks
import com.example.ui.theme.JarvisTheme
import com.example.viewmodel.ShowroomViewModel

@Composable
fun JarvisAppRoot(viewModel: ShowroomViewModel = viewModel()) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()

  val micPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      viewModel.onMicPermissionResult(granted)
    }

  val contactsPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      viewModel.onContactsPermissionResult(granted)
    }

  val multiPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
      viewModel.onMultiPermissionsResult(results)
    }

  val context = LocalContext.current
  var pendingVoicePickGender by remember { mutableStateOf<VoiceGender?>(null) }
  var pendingVoiceRecordGender by remember { mutableStateOf<VoiceGender?>(null) }

  val voiceDocumentPickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      val gender = pendingVoicePickGender
      pendingVoicePickGender = null
      if (uri != null && gender != null) {
        viewModel.importVoiceSampleFromUri(gender, uri)
      }
    }

  val voiceRecordPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      val gender = pendingVoiceRecordGender
      pendingVoiceRecordGender = null
      viewModel.refreshAllPermissionsAndSms()
      if (granted && gender != null) {
        viewModel.startRecordingVoiceSample(gender)
      }
    }

  val vmPreviewGender by viewModel.vmPreviewGender.collectAsStateWithLifecycle()
  val vmRecordingGender by viewModel.vmRecordingGender.collectAsStateWithLifecycle()
  val vmRecordingElapsedSec by viewModel.vmRecordingElapsedSec.collectAsStateWithLifecycle()
  val vmRecordingAmplitude by viewModel.vmRecordingAmplitude.collectAsStateWithLifecycle()
  val vmStatusBanner by viewModel.vmStatusBanner.collectAsStateWithLifecycle()
  val vmBusy by viewModel.vmBusy.collectAsStateWithLifecycle()

  val requestMicToggle =
    remember(viewModel, micPermissionLauncher) {
      {
        viewModel.toggleMicListening {
          micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
      }
    }

  val callbacks =
    remember(viewModel, requestMicToggle) {
      object : PreviewInteractionCallbacks {
        override val onRefreshTelemetry = { viewModel.refreshAllPermissionsAndSms() }
        override val onToggleSmsRead = { viewModel.toggleSmsPreviewRead() }
        override val onToggleMic = requestMicToggle
        override val onSetYouTubeAction: (String) -> Unit = { viewModel.setYouTubeAction(it) }
        override val onToggleTelegramSent = { viewModel.toggleTelegramSent() }
      }
    }

  val operatorCallbacks =
    remember(viewModel) {
      object : DeviceOperatorCallbacks {
        override val onSelectSection: (DeviceOperatorSection) -> Unit = { viewModel.selectOperatorSection(it) }
        override val onLaunchApp: (String) -> Unit = { viewModel.launchRealInstalledApp(it) }
        override val onRefreshApps: () -> Unit = { viewModel.refreshInstalledApps() }
        override val onQuickSystemControl: (PlannedActionType, String) -> Unit = { type, target ->
          viewModel.executeQuickSystemControl(type, target)
        }
        override val onCaptureScreen: () -> Unit = { viewModel.captureAccessibilityScreen() }
        override val onClickTargetChange: (String) -> Unit = { viewModel.updateAccessibilityClickTarget(it) }
        override val onInputTextChange: (String) -> Unit = { viewModel.updateAccessibilityInputText(it) }
        override val onOpenAccessibilitySettings: () -> Unit = { viewModel.openAccessibilitySettings() }
        override val onSelectTermuxScript: (String) -> Unit = { viewModel.onTermuxSelectScript(it) }
        override val onTermuxCodeChange: (String) -> Unit = { viewModel.onTermuxCodeChange(it) }
        override val onTermuxRun: () -> Unit = { viewModel.onTermuxRunCode() }
        override val onTermuxRequestDelete: (String) -> Unit = { viewModel.onTermuxRequestDelete(it) }
        override val onDraftChannelChange: (String) -> Unit = { viewModel.onOperatorDraftChannelChange(it) }
        override val onDraftRecipientChange: (String) -> Unit = { viewModel.onOperatorDraftRecipientChange(it) }
        override val onDraftMessageChange: (String) -> Unit = { viewModel.onOperatorDraftMessageChange(it) }
        override val onRequestDraftDispatch: () -> Unit = { viewModel.requestOperatorDraftDispatch() }
      }
    }

  JarvisTheme {
    Box(modifier = Modifier.fillMaxSize()) {
      AnimatedContent(
        targetState = uiState.viewMode,
        transitionSpec = {
          (fadeIn(tween(300)) + scaleIn(initialScale = 0.95f, animationSpec = tween(300))) togetherWith
            (fadeOut(tween(200)) + scaleOut(targetScale = 1.03f, animationSpec = tween(200)))
        },
        label = "showroomModeTransition",
      ) { mode ->
        when (mode) {
          ShowroomViewMode.PERSONAL_SETUP ->
            PersonalSetupWizardScreen(
              state = uiState,
              onRefreshPermissions = { viewModel.refreshAllPermissionsAndSms() },
              onRequestRuntimePermissions = { perms -> multiPermissionLauncher.launch(perms) },
              onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings() },
              onOpenNotificationListenerSettings = { viewModel.openNotificationListenerSettings() },
              onOpenManageAllFilesSettings = { viewModel.openManageAllFilesSettings() },
              onOpenBatteryOptimizationSettings = { viewModel.openBatteryOptimizationSettings() },
              onToggleBackgroundService = { viewModel.setBackgroundServiceEnabled(it) },
              onUpdateProfile = { viewModel.updateProfileSettings(it) },
              onCompleteSetup = { viewModel.completePersonalSetup() },
              onSkipSetup = { viewModel.skipPersonalSetupForNow() },
            )

          ShowroomViewMode.SHOWROOM_3D ->
            ShowroomOverviewScreen(
              state = uiState,
              onStartOrbitDrag = { viewModel.startOrbitDrag() },
              onDragOrbit = { dx, dy -> viewModel.dragShowroomOrbit(dx, dy) },
              onEndOrbitDrag = { viewModel.endOrbitDrag() },
              onToggleAutoOrbit = { viewModel.toggleAutoOrbit() },
              onAdjustOrbitSpeed = { viewModel.adjustOrbitSpeed(it) },
              onZoomChange = { viewModel.adjustZoom(it) },
              onResetCamera = { viewModel.resetCamera() },
              onToggleCenterSphere = { viewModel.toggleCenterSphereFocus() },
              onClickScreen = { viewModel.selectAndInspectTab(it) },
              onToggleEyeHud = { viewModel.toggleEyeHud() },
              onOpenCompare = { viewModel.openCompareMode() },
              onSelectGlobalVariant = { viewModel.setGlobalVariant(it) },
              onReplayStartup = { viewModel.replayStartupSequence() },
              onStartupFinished = { viewModel.onStartupSequenceFinished() },
              onClickMicButton = requestMicToggle,
              onClickHelmetHome = { viewModel.triggerHelmetHome() },
              onDismissMicMessage = { viewModel.dismissMicStatusMessage() },
              onNavigateMode = { viewModel.navigateMode(it) },
            )

          ShowroomViewMode.IRON_MAN_PROFILE -> {
            val voiceAliasCallbacks =
              remember(viewModel) {
                object : VoiceAliasDiagnosticsCallbacks {
                  override val onSelectResponseMode: (AssistantResponseMode) -> Unit = { viewModel.setResponseMode(it) }
                  override val onAddAlias: (String, VoiceGender?) -> Unit = { name, g -> viewModel.addAlias(name, g) }
                  override val onRemoveAlias: (String) -> Unit = { viewModel.removeAlias(it) }
                  override val onToggleAliasEnabled: (String, Boolean) -> Unit = { id, en -> viewModel.toggleAliasEnabled(id, en) }
                  override val onSetAliasVoiceGender: (String, VoiceGender?) -> Unit = { id, g -> viewModel.setAliasVoiceGender(id, g) }
                  override val onUpdateVoiceProfile: (VoiceProfile) -> Unit = { viewModel.updateVoiceProfile(it) }
                  override val onSetVoiceProvider: (VoiceProviderKind, String) -> Unit = { k, u -> viewModel.setVoiceProvider(k, u) }
                  override val onTestVoiceIdentity: (VoiceGender) -> Unit = { viewModel.testVoiceIdentity(it) }
                  override val onDeleteMemory: (String) -> Unit = { viewModel.deleteMemory(it) }
                  override val onClearAllMemories: () -> Unit = { viewModel.clearAllMemories() }
                  override val onRunDiagnostics: () -> Unit = { viewModel.runSelfDiagnostics() }
                }
              }
            IronManProfileScreen(
              state = uiState,
              onReturnToShowroom = { viewModel.returnToShowroom() },
              onNavigateMode = { viewModel.navigateMode(it) },
              onUpdateProfile = { viewModel.updateProfileSettings(it) },
              onSelectVoiceGender = { viewModel.setVoiceGender(it) },
              onSelectLanguageMode = { viewModel.setSpeechLanguageMode(it) },
              onToggleTts = { viewModel.setTtsEnabled(it) },
              onSelectGlobalVariant = { viewModel.setGlobalVariant(it) },
              onClearHistory = { viewModel.clearConversationHistory() },
              onResetDefaults = { viewModel.resetProfileDefaults() },
              onRequestMicPermission = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
              onRequestContactsPermission = { contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS) },
              onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings() },
              onOpenNotificationListenerSettings = { viewModel.openNotificationListenerSettings() },
              onToggleBackgroundService = { viewModel.setBackgroundServiceEnabled(it) },
              onToggleContinuousCommandMode = { viewModel.setContinuousCommandMode(it) },
              onSelectListeningMode = { viewModel.setListeningOperatingMode(it) },
              onWakeWordThresholdChange = { viewModel.setWakeWordConfidenceThreshold(it) },
              onOpenSetupWizard = { viewModel.reopenPersonalSetupWizard() },
              onOpenVoiceManager = { viewModel.openVoiceManager() },
              voiceAliasCallbacks = voiceAliasCallbacks,
            )
          }

          ShowroomViewMode.VOICE_MANAGER -> {
            val vmCallbacks =
              remember(viewModel, context, voiceDocumentPickerLauncher, voiceRecordPermissionLauncher) {
                object : VoiceManagerCallbacks {
                  override val onBack: () -> Unit = {
                    viewModel.stopVoiceSamplePreview()
                    viewModel.navigateMode(ShowroomViewMode.IRON_MAN_PROFILE)
                  }
                  override val onDismissBanner: () -> Unit = { viewModel.clearVoiceManagerBanner() }
                  override val onSaveAndVerifyProvider: (VoiceProviderKind, String, String) -> Unit = { kind, url, token ->
                    viewModel.saveAndVerifyVoiceProvider(kind, url, token)
                  }
                  override val onSelectGeminiVoice: (VoiceGender, String) -> Unit = { gender, voiceName ->
                    viewModel.setGeminiVoiceName(gender, voiceName)
                  }
                  override val onPickAudioFile: (VoiceGender) -> Unit = { gender ->
                    pendingVoicePickGender = gender
                    voiceDocumentPickerLauncher.launch(arrayOf("audio/*"))
                  }
                  override val onRecordOrStopVoice: (VoiceGender) -> Unit = { gender ->
                    if (viewModel.vmRecordingGender.value == gender) {
                      viewModel.stopAndSaveVoiceRecording()
                    } else {
                      val hasMic =
                        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                          PackageManager.PERMISSION_GRANTED
                      if (hasMic) {
                        viewModel.startRecordingVoiceSample(gender)
                      } else {
                        pendingVoiceRecordGender = gender
                        voiceRecordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                      }
                    }
                  }
                  override val onTogglePreviewSample: (VoiceGender) -> Unit = { gender ->
                    viewModel.previewVoiceSample(gender)
                  }
                  override val onActivateVoice: (VoiceGender) -> Unit = { gender ->
                    viewModel.activateVoiceProfile(gender)
                  }
                  override val onRemoveVoice: (VoiceGender) -> Unit = { gender ->
                    viewModel.removeVoiceSample(gender)
                  }
                  override val onSetLanguagePreference: (VoiceGender, VoiceLanguagePreference) -> Unit = { gender, pref ->
                    viewModel.setVoiceLanguagePreference(gender, pref)
                  }
                  override val onLockVoiceModelId: (VoiceProfile) -> Unit = { profile ->
                    viewModel.updateVoiceProfile(profile)
                  }
                  override val onEnrollSampleToProxy: (VoiceGender, Boolean, String) -> Unit = { gender, consent, note ->
                    viewModel.enrollVoiceSampleToProxy(gender, consent, note)
                  }
                  override val onTestVoice: (VoiceGender) -> Unit = { gender ->
                    viewModel.testVoiceIdentity(gender)
                  }
                }
              }
            VoiceManagerScreen(
              state = uiState,
              previewGender = vmPreviewGender,
              recordingGender = vmRecordingGender,
              recordingElapsedSec = vmRecordingElapsedSec,
              recordingAmplitude = vmRecordingAmplitude,
              statusBanner = vmStatusBanner,
              isBusy = vmBusy,
              callbacks = vmCallbacks,
            )
          }

          ShowroomViewMode.DEVICE_OPERATOR ->
            PhoneOperatorScreen(
              state = uiState,
              callbacks = operatorCallbacks,
              onNavigateMode = { viewModel.navigateMode(it) },
              onClickMic = requestMicToggle,
            )

          ShowroomViewMode.AI_CHAT ->
            JarvisChatScreen(
              state = uiState,
              onNavigateMode = { viewModel.navigateMode(it) },
              onSubmitCommand = { viewModel.submitUserCommand(it) },
              onClickMic = requestMicToggle,
              onToggleTts = { viewModel.setTtsEnabled(it) },
              onSelectVoiceGender = { viewModel.setVoiceGender(it) },
              onSelectLanguageMode = { viewModel.setSpeechLanguageMode(it) },
            )

          ShowroomViewMode.HEALTH_DASHBOARD ->
            PhoneHealthDashboardScreen(
              state = uiState,
              onNavigateMode = { viewModel.navigateMode(it) },
              onRefreshTelemetry = { viewModel.refreshAllPermissionsAndSms() },
            )

          ShowroomViewMode.ENLARGED_INSPECTOR ->
            EnlargedInspectorScreen(
              state = uiState,
              callbacks = callbacks,
              onReturnToShowroom = { viewModel.returnToShowroom() },
              onStepScreen = { viewModel.stepEnlargedScreen(it) },
              onDragTilt = { dx, dy -> viewModel.dragInspectorTilt(dx, dy) },
              onResetTilt = { viewModel.resetInspectorTilt() },
              onSelectScreenVariant = { s, v -> viewModel.setScreenVariant(s, v) },
              onToggleShortlist = { viewModel.toggleShortlist(it) },
              onOpenCompare = { viewModel.openCompareMode(uiState.focusedScreen) },
            )

          ShowroomViewMode.COMPARE_DESIGNS ->
            CompareDesignsScreen(
              state = uiState,
              callbacks = callbacks,
              onReturnToShowroom = { viewModel.returnToShowroom() },
              onSelectLeftScreen = { viewModel.setCompareLeft(it) },
              onSelectRightScreen = { viewModel.setCompareRight(it) },
              onSelectLeftVariant = { viewModel.setCompareLeftVariant(it) },
              onSelectRightVariant = { viewModel.setCompareRightVariant(it) },
              onOpenEnlarged = { viewModel.selectAndInspectTab(it) },
              onToggleShortlist = { viewModel.toggleShortlist(it) },
            )
        }
      }

      val pendingAction = uiState.pendingConfirmation
      if (pendingAction != null) {
        SensitiveActionConfirmationOverlay(
          pending = pendingAction,
          onConfirm = { viewModel.confirmPendingSensitiveAction() },
          onCancel = { viewModel.cancelPendingSensitiveAction() },
        )
      }
    }
  }
}
