package com.example.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.model.DesignStyleVariant
import com.example.model.ShowroomScreenId
import com.example.model.ShowroomUiState
import com.example.model.ShowroomViewMode
import com.example.ui.components.CenterJarvisReferenceOrb
import com.example.ui.components.EyeVisionControlPanel
import com.example.ui.components.FuturisticEyeHudButton
import com.example.ui.components.GoldenCoreMicButton
import com.example.ui.components.GoldenEnergyParticleField
import com.example.ui.components.HolographicScreenCard
import com.example.ui.components.MicToCoreEnergyBeam
import com.example.ui.components.StarkLabBackdrop
import com.example.ui.components.TiltedHelmetHomeButton
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private data class PositionedTab3D(
  val screen: ShowroomScreenId,
  val depthZ: Float,
  val normX: Float,
)

private fun stepRange(t: Float, start: Float, end: Float): Float =
  ((t - start) / (end - start)).coerceIn(0f, 1f)

/**
 * Clean Final JARVIS Main Home Screen containing ONLY:
 * 1. Central Golden JARVIS Core (permanently active & illuminated)
 * 2. 10 Floating Holographic Live Info Tabs
 * 3. 1 Microphone Button (connected directly to the Core center via voice-reactive Golden Beam)
 * 4. 1 Iron Man Helmet Profile & Settings Button
 * 5. 1 Small Eye Button (expands Optical HUD & Quick Launchers)
 */
@Composable
fun ShowroomOverviewScreen(
  state: ShowroomUiState,
  onStartOrbitDrag: () -> Unit,
  onDragOrbit: (Float, Float) -> Unit,
  onEndOrbitDrag: () -> Unit,
  onToggleAutoOrbit: () -> Unit,
  onAdjustOrbitSpeed: (Float) -> Unit,
  onZoomChange: (Float) -> Unit,
  onResetCamera: () -> Unit,
  onToggleCenterSphere: () -> Unit,
  onClickScreen: (ShowroomScreenId) -> Unit,
  onToggleEyeHud: () -> Unit,
  onOpenCompare: () -> Unit,
  onSelectGlobalVariant: (DesignStyleVariant) -> Unit,
  onReplayStartup: () -> Unit,
  onStartupFinished: () -> Unit,
  onClickMicButton: () -> Unit,
  onClickHelmetHome: () -> Unit,
  onDismissMicMessage: () -> Unit,
  onNavigateMode: (ShowroomViewMode) -> Unit,
) {
  val tabs = ShowroomScreenId.entries // Exactly 10 holographic tabs
  val density = LocalDensity.current
  val profile = state.profileSettings

  // Live coordinates (relative to root Box) for direct Microphone-to-Core beam alignment
  var rootOriginInRoot by remember { mutableStateOf(Offset.Zero) }
  var coreCenterInRoot by remember { mutableStateOf(Offset.Zero) }
  var micCenterInRoot by remember { mutableStateOf(Offset.Zero) }

  // 10-Stage Sequential Cinematic Startup Timeline (0f -> 1f)
  val startupAnim = remember(state.startupPlayId) {
    Animatable(if (state.startupCompleted) 1f else 0f)
  }
  LaunchedEffect(state.startupPlayId) {
    if (!state.startupCompleted) {
      startupAnim.snapTo(0f)
      startupAnim.animateTo(
        targetValue = 1f,
        animationSpec = tween(durationMillis = 2600, easing = LinearEasing),
      )
      onStartupFinished()
    }
  }

  val t = if (state.startupCompleted) 1f else startupAnim.value
  val ambientAlpha = stepRange(t, 0.00f, 0.14f)
  val particleReveal = stepRange(t, 0.08f, 0.25f)
  val sphereReveal = FastOutSlowInEasing.transform(stepRange(t, 0.18f, 0.36f))
  val helmetReveal = FastOutSlowInEasing.transform(stepRange(t, 0.68f, 0.80f))
  val micReveal = FastOutSlowInEasing.transform(stepRange(t, 0.76f, 0.88f))
  val eyeReveal = FastOutSlowInEasing.transform(stepRange(t, 0.84f, 0.94f))
  val startupPulseProgress = stepRange(t, 0.90f, 1.00f)

  val burstPulseAnim = remember { Animatable(0f) }
  LaunchedEffect(state.corePulseBurstId) {
    if (state.corePulseBurstId > 0) {
      burstPulseAnim.snapTo(0.02f)
      burstPulseAnim.animateTo(1f, tween(850, easing = FastOutSlowInEasing))
      burstPulseAnim.snapTo(0f)
    }
  }
  val activePulseWave =
    if (startupPulseProgress in 0.01f..0.99f) startupPulseProgress else burstPulseAnim.value

  Box(
    modifier =
      Modifier.fillMaxSize()
        .onGloballyPositioned { coords ->
          rootOriginInRoot = coords.positionInRoot()
        }
        .pointerInput(Unit) {
          detectDragGestures(
            onDragStart = { onStartOrbitDrag() },
            onDragEnd = { onEndOrbitDrag() },
            onDragCancel = { onEndOrbitDrag() },
            onDrag = { change, dragAmount ->
              change.consume()
              onDragOrbit(dragAmount.x, dragAmount.y)
            },
          )
        },
  ) {
    // 1. Futuristic Stark Lab Environment & Voice-Reactive Particles
    Box(modifier = Modifier.fillMaxSize().zIndex(0f)) {
      StarkLabBackdrop(
        orbitYawDeg = state.orbitYawDeg,
        orbitPitchDeg = state.orbitPitchDeg,
        voiceLevel = state.voiceAmplitude,
        ambientAlpha = ambientAlpha,
        profile = profile,
      )

      GoldenEnergyParticleField(
        orbitYawDeg = state.orbitYawDeg,
        particleProgress = particleReveal,
        startupPulseProgress = activePulseWave,
        voiceLevel = state.voiceAmplitude,
        voicePulseRingTriggerId = state.voicePulseRingTriggerId,
        centerYFraction = 0.42f,
        energyEffects = profile.coreEnergyEffects,
      )
    }

    // 1B. Direct Voice-Reactive Golden Electrical Energy Beam connecting Microphone Center -> Core Center
    if (micReveal > 0.5f && coreCenterInRoot != Offset.Zero && micCenterInRoot != Offset.Zero) {
      MicToCoreEnergyBeam(
        coreCenter = coreCenterInRoot - rootOriginInRoot,
        micCenter = micCenterInRoot - rootOriginInRoot,
        isListening = state.micListeningActive,
        isSpeaking = state.isSpeaking,
        voiceLevel = state.voiceAmplitude,
        energyEffects = profile.coreEnergyEffects,
        highPerformance = profile.highPerformanceAnimations,
        modifier = Modifier.zIndex(0.6f),
      )
    }

    // 2. Center Golden JARVIS Sphere + 10 Floating Holographic Tabs in Unobstructed 3D Orbit
    BoxWithConstraints(
      modifier =
        Modifier.fillMaxSize()
          .zIndex(1f)
          .padding(top = 56.dp, bottom = 108.dp),
      contentAlignment = Alignment.Center,
    ) {
      val stageWidthPx = constraints.maxWidth.toFloat()
      val stageHeightPx = constraints.maxHeight.toFloat()

      val coreElevationOffsetDp = (-stageHeightPx * 0.085f / density.density).dp
      val orbSizeDp =
        ((minOf(constraints.maxWidth, constraints.maxHeight) * 0.56f) / density.density * state.zoomScale)
          .coerceIn(196f, 272f)
          .dp

      val radiusX = (stageWidthPx * 0.415f) * state.zoomScale
      val frontDropY = (stageHeightPx * 0.28f) * state.zoomScale
      val rearLiftY = (stageHeightPx * 0.23f) * state.zoomScale
      val sideLiftY = (stageHeightPx * 0.08f) * state.zoomScale

      // Central Golden Holographic JARVIS Energy Sphere (permanently active & illuminated)
      CenterJarvisReferenceOrb(
        orbSize = orbSizeDp,
        orbitYawDeg = state.orbitYawDeg,
        isHighlighted = state.centerSphereFocused,
        isMicActive = state.micListeningActive,
        voiceLevel = state.voiceAmplitude,
        revealProgress = sphereReveal,
        corePulseBurstId = state.corePulseBurstId,
        profile = profile,
        onClick = onToggleCenterSphere,
        modifier =
          Modifier.offset(y = coreElevationOffsetDp)
            .zIndex(0f)
            .onGloballyPositioned { coords ->
              val pos = coords.positionInRoot()
              coreCenterInRoot =
                Offset(
                  pos.x + coords.size.width / 2f,
                  pos.y + coords.size.height / 2f,
                )
            },
      )

      val positioned =
        tabs.mapIndexed { idx, tab ->
          val baseDeg = idx * (360f / tabs.size)
          val rad = ((baseDeg + state.orbitYawDeg) * PI) / 180.0
          val depthZ = cos(rad).toFloat()
          val normX = sin(rad).toFloat()
          PositionedTab3D(tab, depthZ, normX)
        }

      positioned
        .sortedBy { it.depthZ }
        .forEach { item ->
          key(item.screen) {
            val tabIndex = item.screen.number - 1
            val tabStart = 0.34f + tabIndex * 0.030f
            val tabFlyProgress =
              FastOutSlowInEasing.transform(stepRange(t, tabStart, tabStart + 0.09f))
            if (tabFlyProgress > 0.01f) {
              val isFront = item.depthZ >= 0f
              val depthNorm = ((item.depthZ + 1f) / 2f).coerceIn(0f, 1f)
              val cardScale =
                (0.65f + depthNorm * 0.35f) * state.zoomScale * (0.45f + 0.55f * tabFlyProgress)
              val baseAlpha = if (state.centerSphereFocused) 0.50f else (0.64f + depthNorm * 0.36f)

              val flySpread = 1f + (1f - tabFlyProgress) * 0.65f
              val flyDrop =
                (1f - tabFlyProgress) *
                  ((if (tabIndex % 2 == 0) -1f else 1f) * 60.dp.value * density.density)

              val targetTx = item.normX * radiusX * flySpread
              val coreOffsetPx = with(density) { coreElevationOffsetDp.toPx() }
              val verticalArc =
                if (isFront) item.depthZ * frontDropY else item.depthZ * rearLiftY
              val sideRaise = -(abs(item.normX) * abs(item.normX)) * sideLiftY
              val pitchOffset =
                state.orbitPitchDeg * 2.2f * density.density * (0.5f + (1f - depthNorm) * 0.6f)
              val targetTy = coreOffsetPx + verticalArc + sideRaise + pitchOffset + flyDrop

              val rotY = (-item.normX * 36f).coerceIn(-40f, 40f)
              val shortlisted = item.screen in state.shortlistedScreens
              val isActiveTab = item.screen == state.activeHoloTab
              val activeScaleBoost = if (isActiveTab) 1.07f else 1f

              Box(
                modifier =
                  Modifier.zIndex(if (isActiveTab) item.depthZ + 0.15f else item.depthZ)
                    .size(width = 112.dp, height = 132.dp)
                    .graphicsLayer {
                      translationX = targetTx
                      translationY = targetTy
                      scaleX = cardScale * activeScaleBoost
                      scaleY = cardScale * activeScaleBoost
                      rotationY = rotY
                      rotationX = -state.orbitPitchDeg * 0.35f
                      alpha = if (isActiveTab) 1f else baseAlpha * tabFlyProgress
                      cameraDistance = 16f * density.density
                    }
                    .clip(RoundedCornerShape(14.dp))
                    .then(
                      if (isActiveTab) {
                        Modifier.border(
                          width = 1.6.dp,
                          color = JarvisColors.SolarFilament,
                          shape = RoundedCornerShape(14.dp),
                        )
                      } else Modifier
                    )
                    .clickable(enabled = tabFlyProgress > 0.35f) {
                      onClickScreen(item.screen)
                    }
                    .testTag("showroom_screen_${item.screen.number}"),
              ) {
                HolographicScreenCard(
                  screen = item.screen,
                  variant = state.variantFor(item.screen),
                  state = state,
                  interactive = false,
                  callbacks = null,
                  modifier = Modifier.fillMaxSize(),
                )
                if (shortlisted) {
                  Box(
                    modifier =
                      Modifier.align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(JarvisColors.GoldPrimary),
                    contentAlignment = Alignment.Center,
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.Star,
                      contentDescription = "Shortlisted",
                      tint = JarvisColors.ObsidianBg,
                      modifier = Modifier.size(9.dp),
                    )
                  }
                }
              }
            }
          }
        }
    }

    // 3. ONLY the Small Futuristic Eye Button in Upper-Right (+ its collapsible HUD when tapped)
    Column(
      modifier =
        Modifier.align(Alignment.TopEnd)
          .zIndex(10f)
          .fillMaxWidth()
          .statusBarsPadding()
          .padding(horizontal = 14.dp, vertical = 10.dp),
      horizontalAlignment = Alignment.End,
    ) {
      FuturisticEyeHudButton(
        expanded = state.eyeHudExpanded,
        revealProgress = eyeReveal,
        onClick = onToggleEyeHud,
      )

      if (state.eyeHudExpanded) {
        Box(modifier = Modifier.padding(top = 8.dp)) {
          EyeVisionControlPanel(
            visible = true,
            state = state,
            onNavigateMode = onNavigateMode,
            onToggleAutoOrbit = onToggleAutoOrbit,
            onAdjustSpeed = onAdjustOrbitSpeed,
            onZoomChange = onZoomChange,
            onResetCamera = onResetCamera,
            onOpenCompare = onOpenCompare,
            onSelectGlobalVariant = onSelectGlobalVariant,
            onReplayStartup = onReplayStartup,
          )
        }
      }
    }

    // 4. ONLY the Golden 3D Microphone Button (center) + Iron Man Helmet Profile Button (right)
    Box(
      modifier =
        Modifier.align(Alignment.BottomCenter)
          .zIndex(10f)
          .fillMaxWidth()
          .navigationBarsPadding()
          .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
      val micUiState = state.micUiState
      val isOfflineWaiting =
        micUiState == com.example.service.MicrophoneUiState.MICROPHONE_OFF &&
          state.micStatusReason?.contains("internet", ignoreCase = true) == true
      val micBadgeColor =
        when {
          micUiState == com.example.service.MicrophoneUiState.LISTENING -> Color(0xFF86EFAC)
          micUiState == com.example.service.MicrophoneUiState.PROCESSING ||
            micUiState == com.example.service.MicrophoneUiState.SPEAKING ||
            micUiState == com.example.service.MicrophoneUiState.STARTING -> JarvisColors.SolarFilament
          micUiState == com.example.service.MicrophoneUiState.RECONNECTING || isOfflineWaiting -> Color(0xFFFBBF24)
          else -> JarvisColors.TextSecondary
        }
      val micBadgeText =
        when {
          micUiState == com.example.service.MicrophoneUiState.LISTENING -> "ON • LISTENING"
          isOfflineWaiting -> "OFF • NO INTERNET"
          micUiState == com.example.service.MicrophoneUiState.MICROPHONE_OFF -> "OFF"
          else -> micUiState.label
        }

      Column(
        modifier = Modifier.align(Alignment.BottomCenter),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        GoldenCoreMicButton(
          isListening = micUiState == com.example.service.MicrophoneUiState.LISTENING,
          voiceLevel = state.voiceAmplitude,
          waveformBands = state.voiceWaveformBands,
          revealProgress = micReveal,
          onClick = onClickMicButton,
          onMicCenterPositioned = { center -> micCenterInRoot = center },
        )
        if (micReveal > 0.5f) {
          Spacer(modifier = Modifier.height(4.dp))
          Box(
            modifier =
              Modifier.clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.62f))
                .padding(horizontal = 10.dp, vertical = 3.dp)
                .testTag("mic_state_pill"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
              Box(
                modifier =
                  Modifier.size(6.dp)
                    .clip(CircleShape)
                    .background(micBadgeColor)
              )
              Text(
                text = micBadgeText,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 8.5.sp,
                letterSpacing = 0.7.sp,
                color = micBadgeColor,
              )
            }
          }
        }
      }

      TiltedHelmetHomeButton(
        revealProgress = helmetReveal,
        onClick = onClickHelmetHome,
        modifier =
          Modifier.align(Alignment.BottomEnd)
            .padding(bottom = 14.dp, end = 4.dp),
      )
    }

    // Clear permission / audio notice ONLY when user taps Mic and permission/error needs reporting
    val micNotice = state.micStatusMessage
    if (micNotice != null) {
      Box(
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .zIndex(12f)
            .navigationBarsPadding()
            .padding(start = 24.dp, end = 24.dp, bottom = 138.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF1E1508).copy(alpha = 0.94f))
            .clickable(onClick = onDismissMicMessage)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("mic_permission_notice"),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "$micNotice  (Tap to dismiss)",
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 10.sp,
          color = JarvisColors.GoldBright,
        )
      }
    }

    // Brief skip pill visible ONLY during initial startup sequence
    if (!state.startupCompleted && t < 0.94f) {
      Box(
        modifier =
          Modifier.align(Alignment.BottomStart)
            .zIndex(12f)
            .navigationBarsPadding()
            .padding(start = 18.dp, bottom = 22.dp)
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable { onStartupFinished() }
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("skip_intro_button"),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "Skip",
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 10.sp,
          color = JarvisColors.GoldBright,
        )
      }
    }
  }
}
