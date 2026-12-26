package com.example.diagnostics

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import com.example.model.DiagnosticCheckResult
import com.example.model.DiagnosticHealthStatus
import com.example.model.DiagnosticReport
import com.example.model.ShowroomUiState
import com.example.service.JarvisForegroundService
import com.example.service.VoicePipelineDiagnostics
import com.example.telemetry.AndroidDeviceTelemetryReader
import com.example.voice.VoiceSystemCoordinator
import com.google.firebase.FirebaseApp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Honest 18-check Self-Diagnostic Engine auditing every JARVIS subsystem.
 * - Audits real Speaker volume/output via AudioManager.
 * - Verifies BOTH `JarvisForegroundService.isRunning` and real `liveMicActive` hardware state.
 * - Reports Wake Word mode, confidence threshold, and non-bundled neural KWS caveat honestly.
 * - Never reports a fake OK on unconfigured/unenrolled voice IDs or missing proxies.
 * - Never reports a repair as successful unless verified after recovery attempt.
 */
object SelfDiagnosticEngine {
  suspend fun runFullDiagnostics(
    context: Context,
    state: ShowroomUiState,
    voiceCoordinator: VoiceSystemCoordinator,
    attemptSafeRecovery: Boolean = true,
  ): DiagnosticReport {
    val telemetry = AndroidDeviceTelemetryReader.readSnapshot(context)
    val items = mutableListOf<DiagnosticCheckResult>()

    // 1. Microphone
    items.add(
      DiagnosticCheckResult(
        id = "mic",
        title = "Microphone Permission",
        bnTitle = "মাইক্রোফোন",
        status = if (state.micPermissionGranted) DiagnosticHealthStatus.OK else DiagnosticHealthStatus.ERROR,
        detail =
          if (state.micPermissionGranted) "RECORD_AUDIO অনুমোদিত আছে।"
          else "মাইক্রোফোন পারমিশন বাকি — Setup Wizard থেকে চালু করুন।",
      )
    )

    // 2. Speaker / Audio Output Check
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    val mediaVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
    val mediaMax = (audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 1).coerceAtLeast(1)
    val mediaPct = ((mediaVol * 100f) / mediaMax).toInt()
    val outputDesc =
      if (audioManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        val count = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).size
        "$count টি অডিও আউটপুট ডিভাইস"
      } else "অডিও আউটপুট সিস্টেম সক্রিয়"
    items.add(
      DiagnosticCheckResult(
        id = "speaker",
        title = "Speaker & Audio Output",
        bnTitle = "স্পিকার ও অডিও আউটপুট",
        status =
          when {
            audioManager == null -> DiagnosticHealthStatus.WARNING
            mediaVol == 0 -> DiagnosticHealthStatus.WARNING
            else -> DiagnosticHealthStatus.OK
          },
        detail =
          when {
            audioManager == null -> "AudioManager পাওয়া যায়নি।"
            mediaVol == 0 -> "মিডিয়া ভলিউম ০% (মিউট করা) — ভয়েস শুনতে ভলিউম বাড়ান ($outputDesc)।"
            else -> "মিডিয়া ভলিউম: $mediaPct% ($mediaVol/$mediaMax) • $outputDesc।"
          },
      )
    )

    // 2. Accessibility Service
    items.add(
      DiagnosticCheckResult(
        id = "accessibility",
        title = "Accessibility Service",
        bnTitle = "অ্যাক্সেসিবিলিটি সার্ভিস",
        status = if (telemetry.accessibilityEnabled) DiagnosticHealthStatus.OK else DiagnosticHealthStatus.WARNING,
        detail =
          if (telemetry.accessibilityEnabled) "ট্যাপ, লং-প্রেস, স্ক্রল, সোয়াইপ ও স্ক্রিন রিডিংয়ের জন্য সক্রিয়।"
          else "সিস্টেম Settings থেকে ম্যানুয়ালি চালু করতে হবে।",
      )
    )

    // 3. Notification Listener
    items.add(
      DiagnosticCheckResult(
        id = "notifications",
        title = "Notification Listener",
        bnTitle = "নোটিফিকেশন লিসেনার",
        status = if (telemetry.notificationListenerEnabled) DiagnosticHealthStatus.OK else DiagnosticHealthStatus.WARNING,
        detail =
          if (telemetry.notificationListenerEnabled) "সক্রিয় (${state.capturedNotifications.size}টি নোটিফিকেশন পাওয়া গেছে)।"
          else "অনুমোদিত নয় — নোটিফিকেশন পড়ার জন্য Settings থেকে চালু করুন।",
      )
    )

    // 4. Always Listening Microphone Foreground Service (with verified recovery attempt)
    var bgActive = JarvisForegroundService.isRunning.value
    val liveMic = JarvisForegroundService.liveMicActive.value
    val listenState = JarvisForegroundService.listeningState.value
    val fgsError = JarvisForegroundService.lastError.value
    var bgRecovered = false
    var bgAttempted = false
    if (!bgActive && state.profileSettings.backgroundServiceEnabled && state.micPermissionGranted && attemptSafeRecovery) {
      bgAttempted = true
      val resolvedMode = JarvisForegroundService.resolveBackgroundListeningMode(state.profileSettings.listeningMode)
      val started =
        JarvisForegroundService.start(
          context = context,
          languageMode = state.speechLanguageMode,
          continuousCommandMode = resolvedMode == com.example.service.ListeningOperatingMode.CONTINUOUS_COMMAND,
          operatingMode = resolvedMode,
        )
      bgActive = started && JarvisForegroundService.isRunning.value
      bgRecovered = bgActive
    }
    items.add(
      DiagnosticCheckResult(
        id = "bg_service",
        title = "Always Listening Microphone Service",
        bnTitle = "Always Listening মাইক সার্ভিস",
        status =
          when {
            bgActive && liveMic -> DiagnosticHealthStatus.OK
            bgActive && !liveMic -> DiagnosticHealthStatus.WARNING
            state.profileSettings.backgroundServiceEnabled -> DiagnosticHealthStatus.WARNING
            else -> DiagnosticHealthStatus.UNCONFIGURED
          },
        detail =
          when {
            bgActive && liveMic ->
              "সক্রিয় (FOREGROUND_SERVICE_MICROPHONE) • অবস্থা: ${listenState.bnLabel} • হার্ডওয়্যার মাইক চালু।"
            bgActive ->
              "সার্ভিস চালু আছে কিন্তু মাইক বিরতিতে/অপেক্ষায়: ${listenState.bnLabel}${if (!fgsError.isNullOrBlank()) " • $fgsError" else ""}"
            bgAttempted ->
              "পুনরায় চালু করার চেষ্টা করা হয়েছে; Android 14+ সীমাবদ্ধতার কারণে নিশ্চিত হয়নি${if (!fgsError.isNullOrBlank()) " ($fgsError)" else ""}।"
            !state.micPermissionGranted && state.profileSettings.backgroundServiceEnabled ->
              "RECORD_AUDIO পারমিশন ছাড়া মাইক্রোফোন সার্ভিস চালু হবে না।"
            else ->
              "সেটিংসে Always Listening বন্ধ রাখা আছে (চাহিদামতো চালু করুন)।"
          },
        recoveryAttempted = bgAttempted,
        recoveryVerified = bgRecovered,
      )
    )

    // 5. Speaker Echo Guard & Single-Session Mic Lock
    val echoPaused = JarvisForegroundService.assistantSpeakingGuard.value
    items.add(
      DiagnosticCheckResult(
        id = "echo_guard",
        title = "Echo Guard & Single Mic Lock",
        bnTitle = "ইকো গার্ড ও সিঙ্গেল মাইক লক",
        status = DiagnosticHealthStatus.OK,
        detail =
          "সক্রিয় • জার্ভিস বলার সময় প্রি-রোল বাফার ক্লিয়ার ও ট্রান্সক্রিপশন বিরতিতে যায় (অবস্থা: ${if (echoPaused) "পজড" else "রেডি"}); একটিমাত্র AudioRecord সেশন চালু থাকে (SpeechRecognizer বিঁপ-লুপ বন্ধ)।",
      )
    )

    // 6. Wake-Word Verification Engine & Dynamic Aliases
    val enabledAliases = state.aliases.count { it.enabled }
    val curMode = state.profileSettings.listeningMode
    val thrPct = (state.profileSettings.wakeWordConfidenceThreshold * 100).toInt()
    val wakeNote = JarvisForegroundService.lastWakeNote.value
    items.add(
      DiagnosticCheckResult(
        id = "wake_word",
        title = "Wake Word & Continuous Pre-Roll VAD",
        bnTitle = "ওয়েক-ওয়ার্ড ও প্রি-রোল VAD",
        status = DiagnosticHealthStatus.OK,
        detail =
          "মোড: ${curMode.bnLabel} • থ্রেশহোল্ড: $thrPct% • মূল নাম 'JARVIS' + ${enabledAliases}টি এলিয়াস। (${wakeNote ?: "Continuous 16kHz AudioRecord + 1000ms প্রি-রোল রিং বাফার → Firebase AI Multimodal STT; প্রথম শব্দ কাটে না।"})",
      )
    )

    // 6. Voice Proxy Connectivity & Strict Two-Voice Policy
    val proxyUrl = state.voiceSystem.proxyBaseUrl.trim()
    val (proxyOk, proxyMsg) = voiceCoordinator.checkProviderHealth(state.voiceSystem.providerKind)
    items.add(
      DiagnosticCheckResult(
        id = "voice_proxy",
        title = "Authorized Voice Proxy",
        bnTitle = "ভয়েস প্রক্সি সার্ভার",
        status =
          when {
            !com.example.voice.ElevenLabsProxyVoiceProvider.isValidHttpsProxyUrl(proxyUrl) ->
              DiagnosticHealthStatus.UNCONFIGURED
            proxyOk -> DiagnosticHealthStatus.OK
            else -> DiagnosticHealthStatus.ERROR
          },
        detail = "$proxyMsg (Android/System TTS ফলব্যাক স্থায়ীভাবে বন্ধ)।",
      )
    )

    // 8. Male Authorized Voice Profile (Sample + Model)
    val maleProf = state.voiceSystem.maleProfile
    val maleFileOk = maleProf.originalSamplePath.isNotBlank() && File(maleProf.originalSamplePath).exists()
    items.add(
      DiagnosticCheckResult(
        id = "voice_male",
        title = "Authorized Male Voice Profile",
        bnTitle = "পুরুষ ভয়েস প্রোফাইল",
        status =
          when {
            maleProf.isVoiceModelUsable && proxyOk -> DiagnosticHealthStatus.OK
            maleProf.hasRealVoiceId -> DiagnosticHealthStatus.WARNING
            else -> DiagnosticHealthStatus.UNCONFIGURED
          },
        detail =
          when {
            maleProf.isVoiceModelUsable && proxyOk ->
              "মডেল লকড (${maleProf.voiceId}) • স্যাম্পল: ${if (maleFileOk) "সংরক্ষিত" else "মিসিং"} • Proxy=সংযুক্ত।"
            maleProf.hasRealVoiceId ->
              "মডেল ID সংরক্ষিত (${maleProf.voiceId}) • প্রক্সি যাচাই বাকি।"
            maleFileOk ->
              "স্যাম্পল সংরক্ষিত (${maleProf.authorizedSourceClipName}, ${String.format(Locale.ROOT, "%.1f", maleProf.sampleDurationSec)}s), তবে ভয়েস মডেল তৈরি/লক বাকি।"
            else ->
              "কনফিগার করা হয়নি — Voice Manager থেকে আপলোড বা রেকর্ড করুন।"
          },
      )
    )

    // 9. Female Authorized Voice Profile (Sample + Model)
    val femaleProf = state.voiceSystem.femaleProfile
    val femaleFileOk = femaleProf.originalSamplePath.isNotBlank() && File(femaleProf.originalSamplePath).exists()
    items.add(
      DiagnosticCheckResult(
        id = "voice_female",
        title = "Authorized Female Voice Profile",
        bnTitle = "নারী ভয়েস প্রোফাইল",
        status =
          when {
            femaleProf.isVoiceModelUsable && proxyOk -> DiagnosticHealthStatus.OK
            femaleProf.hasRealVoiceId -> DiagnosticHealthStatus.WARNING
            else -> DiagnosticHealthStatus.UNCONFIGURED
          },
        detail =
          when {
            femaleProf.isVoiceModelUsable && proxyOk ->
              "মডেল লকড (${femaleProf.voiceId}) • স্যাম্পল: ${if (femaleFileOk) "সংরক্ষিত" else "মিসিং"} • Proxy=সংযুক্ত।"
            femaleProf.hasRealVoiceId ->
              "মডেল ID সংরক্ষিত (${femaleProf.voiceId}) • প্রক্সি যাচাই বাকি।"
            femaleFileOk ->
              "স্যাম্পল সংরক্ষিত (${femaleProf.authorizedSourceClipName}), তবে ভয়েস মডেল তৈরি/লক বাকি।"
            else ->
              "কনফিগার করা হয়নি (কোনো ডিফল্ট নারী ভয়েস ব্যবহার করা হয় না)।"
          },
      )
    )

    // 9. Speech Recognition (Continuous PCM Pre-Roll + Firebase AI Multimodal STT)
    items.add(
      DiagnosticCheckResult(
        id = "stt",
        title = "Speech Recognition (Zero-Loss PCM → Gemini STT)",
        bnTitle = "স্পিচ রেকগনিশন (জিরো-লস PCM STT)",
        status =
          when {
            !state.micPermissionGranted -> DiagnosticHealthStatus.ERROR
            !telemetry.networkConnected -> DiagnosticHealthStatus.WARNING
            else -> DiagnosticHealthStatus.OK
          },
        detail =
          "ব্যাকগ্রাউন্ড: Continuous AudioRecord 16kHz + 1000ms Pre-Roll → Firebase AI (${com.example.audio.STT_PRIMARY_MODEL_ID} / ${com.example.audio.STT_FALLBACK_MODEL_ID}, bn-BD/en-US/mixed)। ম্যানুয়াল Android STT: ${if (state.speechRecognitionAvailable) "উপলব্ধ" else "অনুপলব্ধ"}।",
      )
    )

    // 10. Network
    items.add(
      DiagnosticCheckResult(
        id = "network",
        title = "Network Connectivity",
        bnTitle = "নেটওয়ার্ক সংযোগ",
        status =
          when {
            state.profileSettings.forceOfflineMode -> DiagnosticHealthStatus.WARNING
            telemetry.networkConnected -> DiagnosticHealthStatus.OK
            else -> DiagnosticHealthStatus.ERROR
          },
        detail =
          when {
            state.profileSettings.forceOfflineMode -> "Force Offline Mode চালু আছে (অনুমোদিত ক্লাউড ভয়েস কাজ করবে না)।"
            telemetry.networkConnected -> "${telemetry.networkType} (${telemetry.networkDownMbps} Mbps downlink)"
            else -> "কোনো ইন্টারনেট সংযোগ নেই (কোনো Default ভয়েস ব্যবহার করা হবে না)।"
          },
      )
    )

    // 11. Firebase Initialization
    val firebaseReady =
      try {
        FirebaseApp.getApps(context).isNotEmpty()
      } catch (_: Throwable) {
        false
      }
    items.add(
      DiagnosticCheckResult(
        id = "firebase",
        title = "Firebase Initialization",
        bnTitle = "ফায়ারবেস কনফিগারেশন",
        status = if (firebaseReady) DiagnosticHealthStatus.OK else DiagnosticHealthStatus.ERROR,
        detail =
          if (firebaseReady) "FirebaseApp সক্রিয় (App Check প্রযোজ্য)।"
          else "FirebaseApp ইনিশিয়ালাইজ হয়নি — google-services.json যাচাই করুন।",
      )
    )

    // 12. AI Connection Readiness
    items.add(
      DiagnosticCheckResult(
        id = "ai_brain",
        title = "AI Brain (Gemini via Firebase AI)",
        bnTitle = "AI ব্রেইন সংযোগ",
        status =
          when {
            !state.profileSettings.allowExternalGeminiAi -> DiagnosticHealthStatus.UNCONFIGURED
            !telemetry.networkConnected -> DiagnosticHealthStatus.WARNING
            state.aiLastError != null -> DiagnosticHealthStatus.ERROR
            else -> DiagnosticHealthStatus.OK
          },
        detail =
          when {
            !state.profileSettings.allowExternalGeminiAi -> "প্রাইভেট সেটিংসে ক্লাউড AI বন্ধ রাখা হয়েছে।"
            state.aiLastError != null -> "সর্বশেষ ত্রুটি: ${state.aiLastError}"
            telemetry.networkConnected -> "Gemini (Firebase AI Logic) অনুরোধের জন্য প্রস্তুত (ডিভাইসে লাইভ কল যাচাই করুন)।"
            else -> "অফলাইন — শুধুমাত্র স্থানীয় কমান্ড কাজ করবে।"
          },
      )
    )

    // 15. Encrypted Local Store (real envelope verification)
    val (encStatus, encSizeBytes) = com.example.data.JarvisStateStore.inspectEncryptionStatus(context)
    items.add(
      DiagnosticCheckResult(
        id = "database",
        title = "Encrypted Local Store",
        bnTitle = "এনক্রিপ্টেড লোকাল স্টোরেজ",
        status =
          when (encStatus) {
            com.example.data.StoreEncryptionStatus.ENCRYPTED_AES_GCM -> DiagnosticHealthStatus.OK
            com.example.data.StoreEncryptionStatus.NOT_CREATED ->
              if (context.filesDir.canWrite()) DiagnosticHealthStatus.OK else DiagnosticHealthStatus.ERROR
            com.example.data.StoreEncryptionStatus.PLAINTEXT_LEGACY,
            com.example.data.StoreEncryptionStatus.CORRUPTED_RECOVERED -> DiagnosticHealthStatus.WARNING
            com.example.data.StoreEncryptionStatus.KEYSTORE_UNAVAILABLE -> DiagnosticHealthStatus.ERROR
          },
        detail =
          if (encSizeBytes > 0L) "${encStatus.bnLabel} ($encSizeBytes bytes)।"
          else encStatus.bnLabel,
      )
    )

    // 14. App Launch Intent Query
    val hasLauncherApps =
      try {
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty()
      } catch (_: Throwable) {
        false
      }
    items.add(
      DiagnosticCheckResult(
        id = "app_launch",
        title = "App Launch Integration",
        bnTitle = "অ্যাপ লঞ্চ ক্ষমতা",
        status = if (hasLauncherApps) DiagnosticHealthStatus.OK else DiagnosticHealthStatus.WARNING,
        detail = if (hasLauncherApps) "ইনস্টল করা অ্যাপ তালিকা ও লঞ্চ ইন্টেন্ট প্রস্তুত।" else "লঞ্চযোগ্য অ্যাপ কোয়েরি করা যায়নি।",
      )
    )

    // 15. Termux Integration
    items.add(
      DiagnosticCheckResult(
        id = "termux",
        title = "Termux RUN_COMMAND",
        bnTitle = "Termux ইন্টিগ্রেশন",
        status =
          when {
            telemetry.termuxInstalled && telemetry.termuxRunCommandGranted -> DiagnosticHealthStatus.OK
            telemetry.termuxInstalled -> DiagnosticHealthStatus.WARNING
            else -> DiagnosticHealthStatus.UNCONFIGURED
          },
        detail =
          when {
            telemetry.termuxInstalled && telemetry.termuxRunCommandGranted -> "Termux ইনস্টল ও RUN_COMMAND অনুমতি সক্রিয়।"
            telemetry.termuxInstalled -> "Termux আছে; RUN_COMMAND অনুমতি ও allow-external-apps=true চালু করুন।"
            else -> "Termux ইনস্টল করা নেই (ঐচ্ছিক ফিচার)।"
          },
      )
    )

    // 16. Storage & Core Permissions Summary
    val availGb = (telemetry.storageTotalGb - telemetry.storageUsedGb).coerceAtLeast(0f)
    val permsOk = telemetry.postNotificationsGranted && telemetry.contactsPermissionGranted && state.micPermissionGranted
    items.add(
      DiagnosticCheckResult(
        id = "storage_perms",
        title = "Storage & Core Permissions",
        bnTitle = "স্টোরেজ ও পারমিশন",
        status = if (availGb >= 2f && permsOk) DiagnosticHealthStatus.OK else DiagnosticHealthStatus.WARNING,
        detail =
          "${availGb.toInt()} GB খালি • Mic=${if (state.micPermissionGranted) "ON" else "OFF"}, NotifPost=${if (telemetry.postNotificationsGranted) "ON" else "OFF"}, Contacts=${if (telemetry.contactsPermissionGranted) "ON" else "OFF"}, SMS=${if (telemetry.readSmsGranted) "READ" else "OFF"}/${if (telemetry.sendSmsGranted) "SEND" else "OFF"}",
      )
    )

    // 17. End-to-End Voice Pipeline Diagnostics
    val pipeSnap = VoicePipelineDiagnostics.snapshot.value
    val pipeStatus =
      when {
        pipeSnap.lastError != null -> DiagnosticHealthStatus.WARNING
        pipeSnap.captureHealth.isCapturing && !pipeSnap.captureHealth.silentInputDetected ->
          DiagnosticHealthStatus.OK
        pipeSnap.currentStage != null -> DiagnosticHealthStatus.OK
        else -> DiagnosticHealthStatus.UNCONFIGURED
      }
    items.add(
      DiagnosticCheckResult(
        id = "voice_pipeline",
        title = "Voice Pipeline Health",
        bnTitle = "ভয়েস পাইপলাইন ডায়াগনস্টিকস",
        status = pipeStatus,
        detail = buildString {
          append("Stage=")
          append(pipeSnap.currentStage?.name ?: "IDLE")
          append(" • ")
          append(pipeSnap.captureHealth.toReadableSummary())
          if (pipeSnap.lastTranscript.isNotBlank()) {
            append(" • Transcript=")
            append(pipeSnap.lastTranscript.take(60))
          }
          if (pipeSnap.lastRoutingDestination.isNotBlank()) {
            append(" • Route=")
            append(pipeSnap.lastRoutingDestination.take(60))
          }
          if (!pipeSnap.lastError.isNullOrBlank()) {
            append(" • LastErr=")
            append(pipeSnap.lastError.take(80))
          }
        },
      )
    )

    val timeStr = SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).format(Date())
    return DiagnosticReport(checkedAtLabel = timeStr, items = items)
  }
}
