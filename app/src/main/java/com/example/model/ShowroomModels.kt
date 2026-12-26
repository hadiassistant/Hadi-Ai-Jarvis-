package com.example.model

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.service.CapturedDeviceNotification
import com.example.telemetry.LiveDeviceTelemetry

enum class ShowroomViewMode {
  PERSONAL_SETUP,
  SHOWROOM_3D,
  IRON_MAN_PROFILE,
  VOICE_MANAGER,
  DEVICE_OPERATOR,
  AI_CHAT,
  HEALTH_DASHBOARD,
  ENLARGED_INSPECTOR,
  COMPARE_DESIGNS,
}

data class LiveSmsItem(
  val sender: String,
  val body: String,
  val dateLabel: String,
)

enum class VoiceGender(val label: String) {
  MALE("Male"),
  FEMALE("Female"),
}

enum class SpeechLanguageMode(val label: String, val bcp47: String) {
  BENGALI("বাংলা (bn-BD)", "bn-BD"),
  AUTO("বাংলা / EN", "bn-BD"),
  ENGLISH("English", "en-US"),
}

enum class AssistantPersonalityMode(val label: String, val promptDirective: String) {
  PROFESSIONAL("Professional", "Respond concisely with refined, formal JARVIS professionalism."),
  FRIENDLY("Friendly", "Respond warmly, conversationally, and encouragingly while staying helpful."),
  SHORT_ANSWER("Short Answer", "Keep answers ultra-brief (1 concise sentence whenever possible)."),
  DETAILED_ANSWER("Detailed", "Provide clear, thorough explanations with structured details."),
}

enum class LabThemePreset(
  val label: String,
  val topBg: Color,
  val midBg: Color,
  val accentGlow: Color,
) {
  OBSIDIAN_GOLD("Obsidian Gold", Color(0xFF080603), Color(0xFF261A0A), Color(0xFFFFC107)),
  BRONZE_REACTOR("Bronze Reactor", Color(0xFF100804), Color(0xFF331D0B), Color(0xFFFF9800)),
  MIDNIGHT_TITANIUM("Midnight Steel", Color(0xFF05080E), Color(0xFF121A26), Color(0xFFFFD54F)),
  CRIMSON_EMBER("Crimson Stark", Color(0xFF110404), Color(0xFF290D09), Color(0xFFFFAB40)),
}

data class CoreProfileSettings(
  // A. Core Appearance
  val coreBrightness: Float = 1.0f,
  val coreGlowIntensity: Float = 1.0f,
  val coreRotationSpeed: Float = 1.0f,
  val coreEnergyEffects: Float = 1.0f,
  // B. Background Customization
  val bgBrightness: Float = 1.0f,
  val bgIntensity: Float = 1.0f,
  val bgDarkness: Float = 0.15f,
  val labTheme: LabThemePreset = LabThemePreset.OBSIDIAN_GOLD,
  // C. Voice Settings
  val voiceSpeed: Float = 1.0f,
  val voiceVolume: Float = 1.0f,
  // D. Assistant Personality
  val personalityMode: AssistantPersonalityMode = AssistantPersonalityMode.PROFESSIONAL,
  // E. Security & Confirmation Controls
  val confirmBeforeSend: Boolean = true,
  val confirmBeforeDelete: Boolean = true,
  val confirmBeforeSecurityOrPay: Boolean = true,
  val saveConversationHistory: Boolean = true,
  // F. General & Connectivity
  val forceOfflineMode: Boolean = false,
  val onlineSearchEnabled: Boolean = true,
  val highPerformanceAnimations: Boolean = true,
  // G. Private Personal Edition & Background Privacy Controls
  val personalSetupCompleted: Boolean = false,
  val allowExternalGeminiAi: Boolean = true,
  val shareTelemetryWithAi: Boolean = false,
  val backgroundServiceEnabled: Boolean = false,
  val alwaysListeningEnabled: Boolean = false,
  val continuousCommandMode: Boolean = true,
  val listeningMode: com.example.service.ListeningOperatingMode =
    com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
  val wakeWordConfidenceThreshold: Float = 0.55f,
  val startOnBootEnabled: Boolean = false,
  val handsFreeLoopEnabled: Boolean = false,
)

data class SearchSourceResult(
  val title: String,
  val snippet: String,
  val url: String,
  val domain: String,
  val publishedDate: String = "",
  val credibilityLabel: String = "Public Source",
)

enum class DesignStyleVariant(
  val label: String,
  val subtitle: String,
) {
  STARK_GOLD("Stark Gold", "Luminous amber glass & radiant gold rims"),
  OBSIDIAN_GLASS("Obsidian Glass", "Smoked dark titanium & champagne bezel"),
  AMBER_WIREFRAME("Amber Wireframe", "Crisp holographic CAD blueprint lines"),
}

enum class ShowroomScreenId(
  val number: Int,
  val title: String,
  val shortLabel: String,
  val category: String,
  val description: String,
  val icon: ImageVector,
) {
  BATTERY_STATUS(
    number = 1,
    title = "Battery Health",
    shortLabel = "Battery",
    category = "Power",
    description = "Live Android battery percentage, charging status, temperature, and health.",
    icon = Icons.Rounded.BatteryChargingFull,
  ),
  NETWORK_STATUS(
    number = 2,
    title = "Network Monitor",
    shortLabel = "Network",
    category = "Telemetry",
    description = "Live Android Wi-Fi/Mobile status, signal strength, connectivity, and link speed.",
    icon = Icons.Rounded.Wifi,
  ),
  SMS_MONITOR(
    number = 3,
    title = "SMS Monitor",
    shortLabel = "SMS",
    category = "Messaging",
    description = "Incoming SMS alerts captured when authorized, plus safe confirmation-gated drafts.",
    icon = Icons.Rounded.Sms,
  ),
  NOTIFICATION_CENTER(
    number = 4,
    title = "Notification Monitor",
    shortLabel = "Alerts",
    category = "System",
    description = "Live Android notifications captured via Notification Listener integration.",
    icon = Icons.Rounded.NotificationsActive,
  ),
  DEVICE_STATUS(
    number = 5,
    title = "Device Health",
    shortLabel = "Device",
    category = "Hardware",
    description = "Live RAM, storage, CPU cores, device model, Android version, and display Hz.",
    icon = Icons.Rounded.Memory,
  ),
  VOICE_ASSISTANT(
    number = 6,
    title = "Voice Activity",
    shortLabel = "Voice",
    category = "Audio HUD",
    description = "Listening state, real-time speech recognition, mic activity, and EN/BN language.",
    icon = Icons.Rounded.Mic,
  ),
  YOUTUBE_ACTIVITY(
    number = 7,
    title = "YouTube Activity",
    shortLabel = "YouTube",
    category = "App Control",
    description = "Tracks real Android YouTube searches, playback actions, and active context.",
    icon = Icons.Rounded.SmartDisplay,
  ),
  TELEGRAM_ACTIVITY(
    number = 8,
    title = "Telegram Activity",
    shortLabel = "Telegram",
    category = "App Control",
    description = "Tracks native Telegram launches and confirmation-protected message preparations.",
    icon = Icons.AutoMirrored.Rounded.Send,
  ),
  ACTIVE_TASK_MONITOR(
    number = 9,
    title = "Active Task Monitor",
    shortLabel = "Tasks",
    category = "Execution",
    description = "Current command, current action, real step progress, completed operations, and errors.",
    icon = Icons.Rounded.Sync,
  ),
  AI_PROCESSING(
    number = 10,
    title = "AI Brain",
    shortLabel = "AI Brain",
    category = "Neural",
    description = "Live AI stages: Listening, Understanding, Thinking, Processing, and Responding.",
    icon = Icons.Rounded.Psychology,
  ),
}

enum class AiProcessingStage(val label: String, val detail: String) {
  IDLE("STANDBY", "Tap microphone or ask JARVIS to begin"),
  LISTENING("LISTENING", "Listening for Bengali or English voice"),
  THINKING("UNDERSTANDING", "Understanding intent & evaluating permissions"),
  PROCESSING("PROCESSING", "Thinking & executing planned operations"),
  RESPONDING("RESPONDING", "Delivering spoken response & verification"),
}

enum class ExecutionStepStatus {
  PENDING,
  RUNNING,
  DONE,
  FAILED,
}

data class ExecutionStepUi(
  val id: String,
  val label: String,
  val detail: String,
  val status: ExecutionStepStatus = ExecutionStepStatus.PENDING,
)

data class PendingSensitiveAction(
  val id: String,
  val title: String,
  val description: String,
  val actionKind: String,
  val target: String,
  val payload: String,
)

data class TaskExecutionState(
  val isRunning: Boolean = false,
  val currentCommand: String = "",
  val currentPhaseLabel: String = "Standby",
  val steps: List<ExecutionStepUi> = emptyList(),
  val completedActions: List<String> = emptyList(),
  val failedActions: List<String> = emptyList(),
) {
  val completedStepCount: Int
    get() = steps.count { it.status == ExecutionStepStatus.DONE }

  val progressFraction: Float
    get() =
      if (steps.isEmpty()) 0f
      else (completedStepCount.toFloat() / steps.size.toFloat()).coerceIn(0f, 1f)
}

enum class ChatMessageRole {
  USER,
  JARVIS,
  SYSTEM,
}

data class ChatMessageUi(
  val id: String,
  val role: ChatMessageRole,
  val text: String,
  val timestampLabel: String,
  val planSteps: List<String> = emptyList(),
  val sources: List<SearchSourceResult> = emptyList(),
  val isStreaming: Boolean = false,
  val isError: Boolean = false,
)

data class ShowroomUiState(
  val viewMode: ShowroomViewMode = ShowroomViewMode.SHOWROOM_3D,
  val orbitYawDeg: Float = 0f,
  val orbitPitchDeg: Float = 4f,
  val orbitSpeedMultiplier: Float = 1.2f,
  val isDraggingOrbit: Boolean = false,
  val zoomScale: Float = 1f,
  val autoOrbit: Boolean = true,
  val centerSphereFocused: Boolean = false,
  val eyeHudExpanded: Boolean = false,
  val startupPlayId: Int = 1,
  val startupCompleted: Boolean = false,
  val corePulseBurstId: Int = 0,
  val activeHoloTab: ShowroomScreenId = ShowroomScreenId.AI_PROCESSING,
  val focusedScreen: ShowroomScreenId = ShowroomScreenId.VOICE_ASSISTANT,
  val inspectorTiltX: Float = 0f,
  val inspectorTiltY: Float = -5f,
  val activeVariant: DesignStyleVariant = DesignStyleVariant.STARK_GOLD,
  val screenVariants: Map<ShowroomScreenId, DesignStyleVariant> = emptyMap(),
  val shortlistedScreens: Set<ShowroomScreenId> =
    setOf(ShowroomScreenId.VOICE_ASSISTANT, ShowroomScreenId.AI_PROCESSING),
  val compareLeft: ShowroomScreenId = ShowroomScreenId.BATTERY_STATUS,
  val compareRight: ShowroomScreenId = ShowroomScreenId.VOICE_ASSISTANT,
  val compareLeftVariant: DesignStyleVariant = DesignStyleVariant.STARK_GOLD,
  val compareRightVariant: DesignStyleVariant = DesignStyleVariant.OBSIDIAN_GLASS,
  // Personal Iron Man Profile & Settings
  val profileSettings: CoreProfileSettings = CoreProfileSettings(),
  // Real-time Microphone, Speech Recognition & TTS State
  val micPermissionGranted: Boolean = false,
  val micListeningActive: Boolean = false,
  val isMicHardwareLive: Boolean = false,
  val userVisibleMicOn: Boolean = false,
  val micUiState: com.example.service.MicrophoneUiState = com.example.service.MicrophoneUiState.MICROPHONE_OFF,
  val micStatusReason: String? = null,
  val speechRecognitionAvailable: Boolean = true,
  val micStatusMessage: String? = null,
  val partialTranscript: String = "",
  val lastTranscript: String = "",
  val voiceAmplitude: Float = 0f,
  val voiceDecibels: Float = -60f,
  val voiceWaveformBands: List<Float> = List(8) { 0f },
  val voicePulseRingTriggerId: Int = 0,
  val speechLanguageMode: SpeechLanguageMode = SpeechLanguageMode.BENGALI,
  val voiceGender: VoiceGender = VoiceGender.FEMALE,
  val ttsEnabled: Boolean = true,
  val isSpeaking: Boolean = false,
  val ttsStatusNote: String = "স্বয়ংক্রিয় নারী AI ভয়েস কনফিগার্ড (Gemini 3.1 Flash TTS • Aoede — অডিও প্লেব্যাকে যাচাই হবে)",
  // Real Android Hardware & System Telemetry + Live Notifications + Live SMS
  val deviceTelemetry: LiveDeviceTelemetry = LiveDeviceTelemetry(),
  val capturedNotifications: List<CapturedDeviceNotification> = emptyList(),
  val liveSmsInbox: List<LiveSmsItem> = emptyList(),
  // Live AI Brain & Command Execution State
  val aiStage: AiProcessingStage = AiProcessingStage.IDLE,
  val aiLoading: Boolean = false,
  val aiLastError: String? = null,
  val taskExecution: TaskExecutionState = TaskExecutionState(),
  val pendingConfirmation: PendingSensitiveAction? = null,
  val chatMessages: List<ChatMessageUi> = emptyList(),
  // Real Android Device Operator State (App Launcher, Accessibility Screen Snapshot, Real Termux)
  val deviceOperator: DeviceOperatorState = DeviceOperatorState(),
  // Dynamic Aliases, Response Modes, Locked Voice Identities, Memory & Self-Diagnostics
  val responseMode: AssistantResponseMode = AssistantResponseMode.SMART,
  val aliases: List<AssistantAlias> = emptyList(),
  val voiceSystem: VoiceSystemState = defaultAutomaticVoiceSystemState(),
  val approvedMemories: List<UserApprovedMemory> = emptyList(),
  val diagnosticReport: DiagnosticReport = DiagnosticReport(),
  // Derived live tab mirror strings
  val activeTaskName: String = "Standby — Waiting for Command",
  val activeTaskProgress: Float = 0f,
  val liveSmsCount: Int = 0,
  val previewYouTubeAction: String = "Standby",
  val previewTelegramSent: Boolean = false,
) {
  val isEffectivelyOnline: Boolean
    get() = !profileSettings.forceOfflineMode && deviceTelemetry.networkConnected

  fun variantFor(screen: ShowroomScreenId): DesignStyleVariant =
    screenVariants[screen] ?: activeVariant
}
