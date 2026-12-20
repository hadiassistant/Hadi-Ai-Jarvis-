package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.model.CoreProfileSettings
import com.example.model.ShowroomUiState
import com.example.nativecontrol.NativeAndroidController
import com.example.telemetry.DevicePermissionStatus
import com.example.ui.components.CenterJarvisReferenceOrb
import com.example.ui.components.StarkLabBackdrop
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily

private data class SetupPermissionSpec(
  val id: String,
  val stepNumber: Int,
  val titleBn: String,
  val purposeBn: String,
  val icon: ImageVector,
  val status: DevicePermissionStatus,
  val actionLabelBn: String,
  val onAction: () -> Unit,
)

/**
 * Interactive 12-Step Bengali Permission Setup Wizard for JARVIS Private Personal Edition.
 * Shows honest 4-state badges (`GRANTED`, `NOT_GRANTED`, `REQUIRES_MANUAL_ACTIVATION`,
 * `NOT_APPLICABLE`), explains why Android keeps system/accessibility permissions separate,
 * and auto-refreshes when returning from Android System Settings.
 */
@Composable
fun PersonalSetupWizardScreen(
  state: ShowroomUiState,
  onRefreshPermissions: () -> Unit,
  onRequestRuntimePermissions: (Array<String>) -> Unit,
  onOpenAccessibilitySettings: () -> Unit,
  onOpenNotificationListenerSettings: () -> Unit,
  onOpenManageAllFilesSettings: () -> Unit,
  onOpenBatteryOptimizationSettings: () -> Unit,
  onToggleBackgroundService: (Boolean) -> Unit,
  onUpdateProfile: (CoreProfileSettings) -> Unit,
  onCompleteSetup: () -> Unit,
  onSkipSetup: () -> Unit,
) {
  BackHandler(enabled = state.profileSettings.personalSetupCompleted) {
    onSkipSetup()
  }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        onRefreshPermissions()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val dev = state.deviceTelemetry
  val profile = state.profileSettings

  val steps =
    listOf(
      SetupPermissionSpec(
        id = "mic",
        stepNumber = 1,
        titleBn = "মাইক্রোফোন (Microphone)",
        purposeBn = "বাংলা (bn-BD) ও ইংরেজি ভয়েস কমান্ড শোনা এবং গোল্ডেন কোরের ভয়েস প্রতিক্রিয়ার জন্য।",
        icon = Icons.Rounded.Mic,
        status = if (state.micPermissionGranted) DevicePermissionStatus.GRANTED else DevicePermissionStatus.NOT_GRANTED,
        actionLabelBn = "অনুমতি দিন",
        onAction = { onRequestRuntimePermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) },
      ),
      SetupPermissionSpec(
        id = "camera",
        stepNumber = 2,
        titleBn = "ক্যামেরা ও ফ্ল্যাশলাইট (Camera)",
        purposeBn = "ভয়েস কমান্ডে ক্যামেরা খোলা ও ফ্ল্যাশলাইট নিয়ন্ত্রণের জন্য।",
        icon = Icons.Rounded.CameraAlt,
        status =
          when {
            !dev.hasCameraHardware -> DevicePermissionStatus.NOT_APPLICABLE
            dev.cameraGranted -> DevicePermissionStatus.GRANTED
            else -> DevicePermissionStatus.NOT_GRANTED
          },
        actionLabelBn = "অনুমতি দিন",
        onAction = { onRequestRuntimePermissions(arrayOf(Manifest.permission.CAMERA)) },
      ),
      SetupPermissionSpec(
        id = "location",
        stepNumber = 3,
        titleBn = "লোকেশন (Location)",
        purposeBn = "আপনি স্থান-ভিত্তিক প্রশ্ন করলে নিকটবর্তী শহর বা আবহাওয়ার সঠিক প্রসঙ্গ বোঝার জন্য।",
        icon = Icons.Rounded.MyLocation,
        status = if (dev.locationGranted) DevicePermissionStatus.GRANTED else DevicePermissionStatus.NOT_GRANTED,
        actionLabelBn = "অনুমতি দিন",
        onAction = {
          onRequestRuntimePermissions(
            arrayOf(
              Manifest.permission.ACCESS_FINE_LOCATION,
              Manifest.permission.ACCESS_COARSE_LOCATION,
            )
          )
        },
      ),
      SetupPermissionSpec(
        id = "contacts",
        stepNumber = 4,
        titleBn = "কন্টাক্টস (Contacts)",
        purposeBn = "নাম বলে এসএমএস বা মেসেজ প্রস্তুত করতে স্থানীয়ভাবে কন্টাক্ট নম্বর খুঁজে বের করার জন্য।",
        icon = Icons.Rounded.Contacts,
        status = if (dev.contactsPermissionGranted) DevicePermissionStatus.GRANTED else DevicePermissionStatus.NOT_GRANTED,
        actionLabelBn = "অনুমতি দিন",
        onAction = { onRequestRuntimePermissions(arrayOf(Manifest.permission.READ_CONTACTS)) },
      ),
      SetupPermissionSpec(
        id = "sms",
        stepNumber = 5,
        titleBn = "এসএমএস পড়া ও পাঠানো (SMS)",
        purposeBn = "অনুমোদিত ইনবক্স এসএমএস পড়া এবং আপনার স্পষ্ট নিশ্চিতকরণের পর এসএমএস পাঠানোর জন্য।",
        icon = Icons.Rounded.Sms,
        status =
          when {
            !dev.hasTelephonyHardware -> DevicePermissionStatus.NOT_APPLICABLE
            dev.smsGranted -> DevicePermissionStatus.GRANTED
            else -> DevicePermissionStatus.NOT_GRANTED
          },
        actionLabelBn = "অনুমতি দিন",
        onAction = {
          onRequestRuntimePermissions(
            arrayOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS)
          )
        },
      ),
      SetupPermissionSpec(
        id = "post_notif",
        stepNumber = 6,
        titleBn = "নোটিফিকেশন সতর্কতা (Notification Alerts)",
        purposeBn = "অ্যান্ড্রয়েড ১৩+ ডিভাইসে জার্ভিসের ব্যাকগ্রাউন্ড স্ট্যাটাস ও সতর্কতা দেখানোর জন্য।",
        icon = Icons.Rounded.NotificationsNone,
        status =
          if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || dev.postNotificationsGranted) {
            DevicePermissionStatus.GRANTED
          } else {
            DevicePermissionStatus.NOT_GRANTED
          },
        actionLabelBn = "অনুমতি দিন",
        onAction = {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onRequestRuntimePermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
          }
        },
      ),
      SetupPermissionSpec(
        id = "notif_listener",
        stepNumber = 7,
        titleBn = "নোটিফিকেশন অ্যাক্সেস (Notification Listener)",
        purposeBn = "অন্যান্য অ্যাপের আসা নোটিফিকেশন জার্ভিসকে পড়ে শোনানোর জন্য (সিস্টেম সেটিংসে চালু করতে হয়)।",
        icon = Icons.Rounded.NotificationsActive,
        status =
          if (dev.notificationListenerEnabled) DevicePermissionStatus.GRANTED
          else DevicePermissionStatus.REQUIRES_MANUAL_ACTIVATION,
        actionLabelBn = "সেটিংস খুলুন",
        onAction = onOpenNotificationListenerSettings,
      ),
      SetupPermissionSpec(
        id = "accessibility",
        stepNumber = 8,
        titleBn = "অ্যাক্সেসিবিলিটি সার্ভিস (Accessibility Service)",
        purposeBn = "হোম/ব্যাক/রিসেন্টস, স্ক্রল, সোয়াইপ, স্ক্রিন রিড এবং বাটনে ক্লিক করার জন্য অপরিহার্য।",
        icon = Icons.Rounded.AccessibilityNew,
        status =
          if (dev.accessibilityEnabled) DevicePermissionStatus.GRANTED
          else DevicePermissionStatus.REQUIRES_MANUAL_ACTIVATION,
        actionLabelBn = "চালু করুন",
        onAction = onOpenAccessibilitySettings,
      ),
      SetupPermissionSpec(
        id = "files",
        stepNumber = 9,
        titleBn = "ফাইল অ্যাক্সেস (File Access)",
        purposeBn = "ফোনের ফাইল ও প্রাইভেট স্ক্রিপ্ট ওয়ার্কস্পেস পরিচালনা করার জন্য।",
        icon = Icons.Rounded.FolderOpen,
        status =
          when {
            dev.fileAccessGranted -> DevicePermissionStatus.GRANTED
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> DevicePermissionStatus.REQUIRES_MANUAL_ACTIVATION
            else -> DevicePermissionStatus.NOT_GRANTED
          },
        actionLabelBn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "সেটিংস খুলুন" else "অনুমতি দিন",
        onAction = {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            onOpenManageAllFilesSettings()
          } else {
            onRequestRuntimePermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
          }
        },
      ),
      SetupPermissionSpec(
        id = "background_service",
        stepNumber = 10,
        titleBn = "এক-ট্যাপ মাইক্রোফোন ও ব্যাকগ্রাউন্ড লিসেনিং",
        purposeBn = "একবার মাইক্রোফোন ON করলেই স্থায়ী নোটিফিকেশন সহ ফোরগ্রাউন্ড সার্ভিস (FOREGROUND_SERVICE_MICROPHONE) চালু হয় এবং MICROPHONE OFF বা STOP না দেওয়া পর্যন্ত লোকাল VAD-এর মাধ্যমে লিসেনিং চালু থাকে।",
        icon = Icons.Rounded.Shield,
        status =
          if (dev.foregroundServiceActive || profile.backgroundServiceEnabled) {
            DevicePermissionStatus.GRANTED
          } else {
            DevicePermissionStatus.NOT_GRANTED
          },
        actionLabelBn = "মাইক্রোফোন চালু করুন",
        onAction = { onToggleBackgroundService(true) },
      ),
      SetupPermissionSpec(
        id = "battery_opt",
        stepNumber = 11,
        titleBn = "ব্যাটারি অপটিমাইজেশন ছাড় (Battery Exemption)",
        purposeBn = "অ্যান্ড্রয়েড যেন ব্যাকগ্রাউন্ডে জার্ভিসকে ঘুম পাড়িয়ে না দেয় সেজন্য সিস্টেম ছাড় দিন।",
        icon = Icons.Rounded.BatterySaver,
        status =
          if (dev.batteryOptimizationIgnored) DevicePermissionStatus.GRANTED
          else DevicePermissionStatus.REQUIRES_MANUAL_ACTIVATION,
        actionLabelBn = "ছাড় দিন",
        onAction = onOpenBatteryOptimizationSettings,
      ),
      SetupPermissionSpec(
        id = "termux_run",
        stepNumber = 12,
        titleBn = "টার্মাক্স অটোমেশন (Termux RUN_COMMAND)",
        purposeBn = "টার্মাক্স অ্যাপ ইনস্টল থাকলে সরাসরি রিয়েল পাইথন কোড চালিয়ে আউটপুট আনার জন্য।",
        icon = Icons.Rounded.Terminal,
        status =
          when {
            !dev.termuxInstalled -> DevicePermissionStatus.NOT_APPLICABLE
            dev.termuxRunCommandGranted -> DevicePermissionStatus.GRANTED
            else -> DevicePermissionStatus.NOT_GRANTED
          },
        actionLabelBn = "অনুমতি দিন",
        onAction = {
          onRequestRuntimePermissions(arrayOf(NativeAndroidController.TERMUX_RUN_COMMAND_PERMISSION))
        },
      ),
    )

  val applicableSteps = steps.filter { it.status != DevicePermissionStatus.NOT_APPLICABLE }
  val grantedCount = applicableSteps.count { it.status == DevicePermissionStatus.GRANTED }
  val totalCount = applicableSteps.size.coerceAtLeast(1)

  val missingRuntimePermissions =
    buildList {
      if (!state.micPermissionGranted) add(Manifest.permission.RECORD_AUDIO)
      if (dev.hasCameraHardware && !dev.cameraGranted) add(Manifest.permission.CAMERA)
      if (!dev.locationGranted) {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
      }
      if (!dev.contactsPermissionGranted) add(Manifest.permission.READ_CONTACTS)
      if (dev.hasTelephonyHardware && !dev.smsGranted) {
        add(Manifest.permission.READ_SMS)
        add(Manifest.permission.SEND_SMS)
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !dev.postNotificationsGranted) {
        add(Manifest.permission.POST_NOTIFICATIONS)
      }
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && !dev.fileAccessGranted) {
        add(Manifest.permission.READ_EXTERNAL_STORAGE)
      }
      if (dev.termuxInstalled && !dev.termuxRunCommandGranted) {
        add(NativeAndroidController.TERMUX_RUN_COMMAND_PERMISSION)
      }
    }

  Box(modifier = Modifier.fillMaxSize()) {
    StarkLabBackdrop(
      orbitYawDeg = 0f,
      orbitPitchDeg = 4f,
      voiceLevel = state.voiceAmplitude,
      ambientAlpha = 1f,
      profile = profile,
    )

    Column(
      modifier =
        Modifier.fillMaxSize()
          .statusBarsPadding()
          .navigationBarsPadding()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(
        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        // Hero Header
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = Color(0xFF151008).copy(alpha = 0.92f),
          border = BorderStroke(1.2.dp, JarvisColors.GoldPrimary.copy(alpha = 0.75f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              CenterJarvisReferenceOrb(
                orbSize = 68.dp,
                orbitYawDeg = 0f,
                isHighlighted = false,
                isMicActive = false,
                voiceLevel = 0f,
                revealProgress = 1f,
                profile = profile,
                onClick = { },
              )
              Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                  text = "JARVIS PRIVATE PERSONAL EDITION",
                  fontFamily = JetBrainsMonoFontFamily,
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Bold,
                  letterSpacing = 1.sp,
                  color = JarvisColors.SolarFilament,
                )
                Text(
                  text = "১২-ধাপের ব্যক্তিগত পারমিশন ও সেটআপ",
                  fontSize = 17.sp,
                  fontWeight = FontWeight.Bold,
                  color = JarvisColors.TextPrimary,
                )
                Text(
                  text = "অ্যান্ড্রয়েড নিরাপত্তা নীতির কারণে এক ক্লিকে সব সিস্টেম পারমিশন দেওয়া যায় না। রানটাইম পারমিশনগুলো একত্রে অনুমোদন করা যায়, আর অ্যাক্সেসিবিলিটি/নোটিফিকেশন/ব্যাটারি সেটিংস আলাদাভাবে চালু করতে হয়।",
                  fontSize = 12.sp,
                  color = JarvisColors.TextSecondary,
                )
              }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                  text = "DEVICE READINESS",
                  fontFamily = JetBrainsMonoFontFamily,
                  fontSize = 10.5.sp,
                  fontWeight = FontWeight.Bold,
                  color = JarvisColors.GoldBright,
                )
                Text(
                  text = "$grantedCount / $totalCount অনুমোদিত",
                  fontFamily = JetBrainsMonoFontFamily,
                  fontSize = 10.5.sp,
                  fontWeight = FontWeight.Bold,
                  color = if (grantedCount == totalCount) Color(0xFF86EFAC) else JarvisColors.SolarFilament,
                )
              }
              LinearProgressIndicator(
                progress = { grantedCount.toFloat() / totalCount.toFloat() },
                color = if (grantedCount == totalCount) Color(0xFF4ADE80) else JarvisColors.GoldPrimary,
                trackColor = Color.White.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
              )
            }

            if (missingRuntimePermissions.isNotEmpty()) {
              Surface(
                shape = RoundedCornerShape(14.dp),
                color = JarvisColors.GoldPrimary,
                modifier =
                  Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { onRequestRuntimePermissions(missingRuntimePermissions.toTypedArray()) }
                    .testTag("grant_all_runtime_permissions_button"),
              ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp)) {
                  Text(
                    text = "বাকি রানটাইম পারমিশন একসাথে দিন (${missingRuntimePermissions.size}টি)",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = JarvisColors.ObsidianBg,
                  )
                }
              }
            }
          }
        }

        // 12 Permission Cards
        steps.forEach { spec ->
          val isGranted = spec.status == DevicePermissionStatus.GRANTED
          val isManual = spec.status == DevicePermissionStatus.REQUIRES_MANUAL_ACTIVATION
          val isNa = spec.status == DevicePermissionStatus.NOT_APPLICABLE

          val borderColor =
            when (spec.status) {
              DevicePermissionStatus.GRANTED -> Color(0xFF22C55E).copy(alpha = 0.55f)
              DevicePermissionStatus.REQUIRES_MANUAL_ACTIVATION -> JarvisColors.AmberWarm.copy(alpha = 0.65f)
              DevicePermissionStatus.NOT_APPLICABLE -> Color.White.copy(alpha = 0.22f)
              DevicePermissionStatus.NOT_GRANTED -> JarvisColors.BorderGold
            }

          Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF151008).copy(alpha = 0.88f),
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.fillMaxWidth().testTag("setup_step_${spec.id}"),
          ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Box(
                  modifier =
                    Modifier.size(38.dp)
                      .clip(CircleShape)
                      .background(
                        if (isGranted) Color(0xFF14532D).copy(alpha = 0.65f)
                        else JarvisColors.GoldPrimary.copy(alpha = 0.16f)
                      ),
                  contentAlignment = Alignment.Center,
                ) {
                  Icon(
                    imageVector = spec.icon,
                    contentDescription = spec.titleBn,
                    tint = if (isGranted) Color(0xFF86EFAC) else JarvisColors.GoldBright,
                    modifier = Modifier.size(20.dp),
                  )
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Text(
                    text = "${spec.stepNumber.toString().padStart(2, '0')} • ${spec.titleBn}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = JarvisColors.TextPrimary,
                  )
                  Text(
                    text = spec.purposeBn,
                    fontSize = 11.5.sp,
                    color = JarvisColors.TextSecondary,
                  )
                }
              }

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                // Honest 4-state status pill
                Surface(
                  shape = CircleShape,
                  color =
                    when (spec.status) {
                      DevicePermissionStatus.GRANTED -> Color(0xFF14532D)
                      DevicePermissionStatus.REQUIRES_MANUAL_ACTIVATION -> Color(0xFF422006)
                      DevicePermissionStatus.NOT_APPLICABLE -> Color(0xFF1E293B)
                      DevicePermissionStatus.NOT_GRANTED -> Color(0xFF450A0A)
                    },
                ) {
                  Text(
                    text = spec.status.bnLabel,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    color =
                      when (spec.status) {
                        DevicePermissionStatus.GRANTED -> Color(0xFF86EFAC)
                        DevicePermissionStatus.REQUIRES_MANUAL_ACTIVATION -> JarvisColors.SolarFilament
                        DevicePermissionStatus.NOT_APPLICABLE -> Color(0xFFCBD5E1)
                        DevicePermissionStatus.NOT_GRANTED -> Color(0xFFFCA5A5)
                      },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                  )
                }

                if (isGranted) {
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = "Granted", tint = Color(0xFF86EFAC), modifier = Modifier.size(16.dp))
                    Text("সম্পন্ন", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF86EFAC))
                  }
                } else if (!isNa) {
                  Surface(
                    shape = CircleShape,
                    color = if (isManual) JarvisColors.AmberWarm else JarvisColors.GoldPrimary,
                    modifier =
                      Modifier.heightIn(min = 48.dp)
                        .clickable(onClick = spec.onAction)
                        .testTag("setup_action_${spec.id}"),
                  ) {
                    Box(modifier = Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                      Text(
                        text = spec.actionLabelBn,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = JarvisColors.ObsidianBg,
                      )
                    }
                  }
                }
              }
            }
          }
        }

        // Privacy & Cloud AI Quick Controls
        Surface(
          shape = RoundedCornerShape(18.dp),
          color = Color(0xFF151008).copy(alpha = 0.92f),
          border = BorderStroke(1.dp, JarvisColors.BorderGold),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Icon(Icons.Rounded.Lock, contentDescription = null, tint = JarvisColors.SolarFilament, modifier = Modifier.size(18.dp))
              Text(
                text = "প্রাইভেট ডেটা ও এআই সম্মতি",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = JarvisColors.SolarFilament,
              )
            }
            Text(
              text = "আপনার সব সেটিংস ও চ্যাট ইতিহাস ফোনের ভেতরেই Android Keystore AES-256-GCM এনক্রিপশনে সংরক্ষিত থাকে।",
              fontSize = 11.5.sp,
              color = JarvisColors.TextSecondary,
            )

            WizardSwitchRow(
              label = "Gemini ক্লাউড এআই ও সাধারণ প্রশ্নোত্তর সক্রিয় রাখুন",
              checked = profile.allowExternalGeminiAi,
              onCheckedChange = { onUpdateProfile(profile.copy(allowExternalGeminiAi = it)) },
            )
            WizardSwitchRow(
              label = "এআই-কে ব্যাটারি/নেটওয়ার্ক প্রাসঙ্গিক তথ্য দিন",
              checked = profile.shareTelemetryWithAi,
              onCheckedChange = { onUpdateProfile(profile.copy(shareTelemetryWithAi = it)) },
            )
            WizardSwitchRow(
              label = "ব্যাকগ্রাউন্ড সার্ভিস নোটিফিকেশন সক্রিয় রাখুন",
              checked = profile.backgroundServiceEnabled,
              onCheckedChange = onToggleBackgroundService,
            )

            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .clip(RoundedCornerShape(12.dp))
                  .background(Color.White.copy(alpha = 0.05f))
                  .padding(10.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.Top,
            ) {
              Icon(Icons.Rounded.Info, contentDescription = null, tint = JarvisColors.AmberWarm, modifier = Modifier.size(16.dp))
              Text(
                text = "অ্যান্ড্রয়েড গোপনীয়তা তথ্য: Always Listening চালু করলে স্থায়ী নোটিফিকেশন দেখিয়ে লোকাল VAD চলে (স্ট্যান্ডবাই অডিও ক্লাউডে যায় না)। Force Stop, OEM ব্যাটারি কিল, কল বা Android 14+ রিবুটের পর পুনরায় ট্যাপ করে চালু করতে হয়।",
                fontSize = 11.sp,
                color = JarvisColors.TextSecondary,
              )
            }
          }
        }

        // Complete Setup / Skip Actions
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = JarvisColors.SurfaceElevated,
            border = BorderStroke(1.dp, JarvisColors.BorderGold),
            modifier =
              Modifier.weight(1f)
                .heightIn(min = 52.dp)
                .clickable(onClick = onSkipSetup)
                .testTag("skip_personal_setup_button"),
          ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
              Text(
                text = "পরে করবো",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = JarvisColors.TextPrimary,
              )
            }
          }

          Surface(
            shape = RoundedCornerShape(14.dp),
            color = JarvisColors.GoldPrimary,
            modifier =
              Modifier.weight(1.5f)
                .heightIn(min = 52.dp)
                .clickable(onClick = onCompleteSetup)
                .testTag("finish_personal_setup_button"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
              modifier = Modifier.padding(horizontal = 12.dp),
            ) {
              Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = JarvisColors.ObsidianBg, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "সেটআপ সম্পন্ন ও জার্ভিস চালু",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = JarvisColors.ObsidianBg,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun WizardSwitchRow(
  label: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      fontSize = 12.sp,
      color = JarvisColors.TextPrimary,
      modifier = Modifier.weight(1f).padding(end = 8.dp),
    )
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      colors =
        SwitchDefaults.colors(
          checkedThumbColor = JarvisColors.ObsidianBg,
          checkedTrackColor = JarvisColors.GoldPrimary,
          uncheckedThumbColor = JarvisColors.TextSecondary,
          uncheckedTrackColor = JarvisColors.SurfaceElevated,
        ),
    )
  }
}
