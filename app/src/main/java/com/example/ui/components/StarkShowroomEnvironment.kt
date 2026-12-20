package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.CoreProfileSettings
import com.example.ui.theme.JarvisColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private data class OrbitParticle(
  val baseAngle: Float,
  val radialFactor: Float,
  val yOffsetFactor: Float,
  val speedMul: Float,
  val sizeDp: Float,
  val alpha: Float,
  val bright: Boolean,
)

/**
 * Futuristic JARVIS AI Laboratory Background:
 * Deep layered metallic chamber reacting live to Profile customization
 * (Theme, Brightness, Intensity, Darkness) and real voice amplitude.
 */
@Composable
fun StarkLabBackdrop(
  orbitYawDeg: Float,
  orbitPitchDeg: Float,
  voiceLevel: Float = 0f,
  ambientAlpha: Float = 1f,
  profile: CoreProfileSettings = CoreProfileSettings(),
  modifier: Modifier = Modifier,
) {
  val smoothVoice by
    animateFloatAsState(
      targetValue = voiceLevel.coerceIn(0f, 1f),
      animationSpec = tween(120, easing = FastOutSlowInEasing),
      label = "backdropVoiceGlow",
    )

  val bgBright = profile.bgBrightness.coerceIn(0.35f, 1.6f)
  val bgIntense = profile.bgIntensity.coerceIn(0.2f, 1.6f)
  val bgDark = profile.bgDarkness.coerceIn(0f, 0.88f)
  val theme = profile.labTheme

  Canvas(modifier = modifier.fillMaxSize()) {
    val w = size.width
    val h = size.height
    val cx = w / 2f
    val coreY = h * 0.41f
    val horizonY = h * (0.55f + (orbitPitchDeg * 0.004f))

    drawRect(
      brush =
        Brush.verticalGradient(
          colors =
            listOf(
              theme.topBg,
              theme.midBg.copy(alpha = (0.85f * bgBright).coerceIn(0.2f, 1f)),
              theme.midBg.copy(alpha = (1.0f * bgBright).coerceIn(0.3f, 1f)),
              theme.topBg,
            )
        )
    )

    if (ambientAlpha > 0.01f) {
      val envGlowAlpha = ((0.30f + smoothVoice * 0.34f) * bgIntense * bgBright * ambientAlpha).coerceIn(0f, 0.92f)
      drawCircle(
        brush =
          Brush.radialGradient(
            colors =
              listOf(
                JarvisColors.SolarFilament.copy(alpha = (envGlowAlpha * 0.72f).coerceIn(0f, 0.9f)),
                theme.accentGlow.copy(alpha = (envGlowAlpha * 0.56f).coerceIn(0f, 0.85f)),
                JarvisColors.GoldPrimary.copy(alpha = (envGlowAlpha * 0.34f).coerceIn(0f, 0.6f)),
                JarvisColors.AmberWarm.copy(alpha = (envGlowAlpha * 0.14f).coerceIn(0f, 0.3f)),
                Color.Transparent,
              ),
            center = Offset(cx, coreY),
            radius = size.maxDimension * (0.56f + smoothVoice * 0.16f),
          ),
        radius = size.maxDimension * (0.56f + smoothVoice * 0.16f),
        center = Offset(cx, coreY),
      )

      // Overhead volumetric golden spotlight beam
      val spotlightPath =
        Path().apply {
          moveTo(cx - w * 0.10f, 0f)
          lineTo(cx + w * 0.10f, 0f)
          lineTo(cx + w * 0.50f, horizonY + h * 0.18f)
          lineTo(cx - w * 0.50f, horizonY + h * 0.18f)
          close()
        }
      drawPath(
        path = spotlightPath,
        brush =
          Brush.verticalGradient(
            colors =
              listOf(
                theme.accentGlow.copy(alpha = ((0.18f + smoothVoice * 0.14f) * bgIntense * ambientAlpha).coerceIn(0f, 0.6f)),
                JarvisColors.GoldPrimary.copy(alpha = ((0.10f + smoothVoice * 0.08f) * bgIntense * ambientAlpha).coerceIn(0f, 0.4f)),
                Color.Transparent,
              )
          ),
      )

      // Holographic azimuth reticle rings behind the core
      listOf(0.30f, 0.44f, 0.58f).forEachIndexed { idx, f ->
        drawCircle(
          color = theme.accentGlow.copy(alpha = ((0.16f - idx * 0.03f + smoothVoice * 0.10f) * bgIntense * ambientAlpha).coerceIn(0f, 0.65f)),
          radius = w * f,
          center = Offset(cx, coreY),
          style = Stroke(width = (1.1f - idx * 0.25f).dp.toPx()),
        )
      }

      // Etched golden digital circuit traces on upper metallic panels
      val circuitAlpha = ((0.26f + smoothVoice * 0.20f) * bgIntense * ambientAlpha).coerceIn(0f, 0.85f)
      val yawParallax = sin(orbitYawDeg * PI / 180.0).toFloat() * w * 0.065f
      listOf(-1f, 1f).forEach { dir ->
        val startX = cx + dir * w * 0.49f + yawParallax * 0.4f
        val midX = cx + dir * w * 0.33f + yawParallax * 0.4f
        val topY = h * 0.12f
        val kneeY = h * 0.21f
        val circuitPath =
          Path().apply {
            moveTo(startX, topY)
            lineTo(midX, topY)
            lineTo(midX - dir * w * 0.055f, kneeY)
            lineTo(midX - dir * w * 0.055f, kneeY + h * 0.09f)
          }
        drawPath(
          path = circuitPath,
          color = theme.accentGlow.copy(alpha = circuitAlpha),
          style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round),
        )
        val branchPath =
          Path().apply {
            moveTo(startX, topY + h * 0.035f)
            lineTo(midX + dir * w * 0.02f, topY + h * 0.035f)
            lineTo(midX - dir * w * 0.02f, kneeY + h * 0.04f)
          }
        drawPath(
          path = branchPath,
          color = JarvisColors.AmberWarm.copy(alpha = circuitAlpha * 0.78f),
          style = Stroke(width = 0.9.dp.toPx(), cap = StrokeCap.Round),
        )
        drawCircle(
          color = JarvisColors.SolarFilament.copy(alpha = (circuitAlpha * 1.45f).coerceAtMost(1f)),
          radius = 2.6.dp.toPx(),
          center = Offset(midX - dir * w * 0.055f, kneeY + h * 0.09f),
        )
      }

      // Metallic architectural pillars with glowing strips
      val pillarOffsets = listOf(-0.45f, -0.27f, 0.27f, 0.45f)
      pillarOffsets.forEach { normX ->
        val px = cx + w * normX + yawParallax * (if (normX < 0) 0.7f else 1.1f)
        val pw = w * 0.045f
        drawRect(
          brush =
            Brush.horizontalGradient(
              listOf(
                Color.Transparent,
                JarvisColors.MetalDark.copy(alpha = 0.80f * ambientAlpha),
                JarvisColors.SurfaceCardTop.copy(alpha = 0.56f * ambientAlpha),
                Color.Transparent,
              ),
              startX = px - pw,
              endX = px + pw,
            ),
          topLeft = Offset(px - pw, 0f),
          size = Size(pw * 2f, horizonY),
        )
        drawLine(
          brush =
            Brush.verticalGradient(
              listOf(
                Color.Transparent,
                theme.accentGlow.copy(alpha = ((0.38f + smoothVoice * 0.22f) * bgIntense * ambientAlpha).coerceIn(0f, 0.85f)),
                JarvisColors.AmberWarm.copy(alpha = (0.16f * bgIntense * ambientAlpha).coerceIn(0f, 0.5f)),
                Color.Transparent,
              )
            ),
          start = Offset(px, h * 0.05f),
          end = Offset(px, horizonY),
          strokeWidth = 1.4.dp.toPx(),
        )
      }

      // Glossy metallic laboratory floor below horizon
      drawRect(
        brush =
          Brush.verticalGradient(
            colors =
              listOf(
                theme.midBg.copy(alpha = (0.72f * bgBright * ambientAlpha).coerceIn(0f, 1f)),
                theme.topBg,
                JarvisColors.ObsidianBg,
              ),
            startY = horizonY,
            endY = h,
          ),
        topLeft = Offset(0f, horizonY),
        size = Size(w, h - horizonY),
      )

      val rowCount = 9
      for (r in 0..rowCount) {
        val t = r / rowCount.toFloat()
        val y = horizonY + (h - horizonY) * (t * t)
        drawLine(
          color = JarvisColors.GoldPrimary.copy(alpha = ((0.11f + t * 0.16f + smoothVoice * 0.08f) * bgIntense * ambientAlpha).coerceIn(0f, 0.65f)),
          start = Offset(0f, y),
          end = Offset(w, y),
          strokeWidth = 1.dp.toPx(),
        )
      }

      val radCount = 12
      val yawRad = (orbitYawDeg * PI / 180.0).toFloat()
      for (i in 0 until radCount) {
        val angle = (i * (2f * PI / radCount)).toFloat() + yawRad * 0.35f
        val endX = cx + cos(angle) * w * 1.4f
        val endY = horizonY + sin(angle).coerceAtLeast(0.08f) * (h - horizonY) * 1.5f
        if (sin(angle) > -0.15f) {
          drawLine(
            color = JarvisColors.GoldPrimary.copy(alpha = ((0.20f + smoothVoice * 0.14f) * bgIntense * ambientAlpha).coerceIn(0f, 0.7f)),
            start = Offset(cx, horizonY),
            end = Offset(endX, endY),
            strokeWidth = 1.dp.toPx(),
          )
        }
      }

      // Bright golden core reflection pool on the glossy floor
      val pedestalY = horizonY + (h - horizonY) * 0.24f
      val poolAlpha = ((0.46f + smoothVoice * 0.34f) * bgIntense * bgBright * ambientAlpha).coerceIn(0f, 0.9f)
      drawOval(
        brush =
          Brush.radialGradient(
            colors =
              listOf(
                JarvisColors.SolarFilament.copy(alpha = (poolAlpha * 0.80f).coerceIn(0f, 0.9f)),
                theme.accentGlow.copy(alpha = (poolAlpha * 0.65f).coerceIn(0f, 0.8f)),
                JarvisColors.AmberWarm.copy(alpha = (poolAlpha * 0.32f).coerceIn(0f, 0.5f)),
                Color.Transparent,
              ),
            center = Offset(cx, pedestalY),
            radius = w * (0.46f + smoothVoice * 0.10f),
          ),
        topLeft = Offset(cx - w * 0.46f, pedestalY - 48.dp.toPx()),
        size = Size(w * 0.92f, 96.dp.toPx()),
      )

      val ringRadii = listOf(0.28f, 0.19f)
      ringRadii.forEachIndexed { idx, factor ->
        val rx = w * factor
        val ry = rx * 0.22f
        drawOval(
          color = theme.accentGlow.copy(alpha = ((0.44f - idx * 0.08f + smoothVoice * 0.22f) * bgIntense * ambientAlpha).coerceIn(0f, 0.85f)),
          topLeft = Offset(cx - rx, pedestalY - ry),
          size = Size(rx * 2f, ry * 2f),
          style = Stroke(width = (1.7f - idx * 0.3f).dp.toPx()),
        )
      }
    }

    // Adjustable Darkness / Contrast Vignette controlled from Iron Man Profile
    if (bgDark > 0.01f) {
      drawRect(color = Color.Black.copy(alpha = bgDark * 0.72f))
    }
  }
}

/**
 * Voice-reactive Golden Electrical Energy Beam connecting directly from the Microphone
 * button center up into the exact center of the Golden JARVIS Core.
 * Reacts smoothly & proportionally across whisper, normal conversation, and loud speech,
 * with ambient noise gating and upward-traveling ionized plasma particles.
 */
@Composable
fun MicToCoreEnergyBeam(
  coreCenter: Offset,
  micCenter: Offset,
  isListening: Boolean,
  isSpeaking: Boolean,
  voiceLevel: Float,
  energyEffects: Float = 1.0f,
  highPerformance: Boolean = true,
  modifier: Modifier = Modifier,
) {
  if (coreCenter == Offset.Zero || micCenter == Offset.Zero) return

  // Noise-gate small background hiss below ~3.5% amplitude
  val filteredVoice = ((voiceLevel - 0.035f) / 0.965f).coerceIn(0f, 1f)
  val targetEnergy =
    when {
      isListening -> (0.20f + filteredVoice * 0.80f).coerceIn(0.20f, 1f)
      isSpeaking -> 0.45f
      else -> 0.08f
    }

  val smoothEnergy by
    animateFloatAsState(
      targetValue = targetEnergy,
      animationSpec = tween(durationMillis = 85, easing = FastOutSlowInEasing),
      label = "micBeamEnergy",
    )

  val infinite = rememberInfiniteTransition(label = "beamStream")
  val streamPhase by
    infinite.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(tween(if (isListening) 650 else 1600, easing = LinearEasing)),
      label = "beamPhase",
    )

  Canvas(modifier = modifier.fillMaxSize()) {
    val start = micCenter
    val end = coreCenter
    val dx = end.x - start.x
    val dy = end.y - start.y
    val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
    // Unit normal vector perpendicular to the Mic -> Core vector
    val nx = -dy / dist
    val ny = dx / dist

    val fx = energyEffects.coerceIn(0.1f, 1.6f)
    val phaseRad = streamPhase * 2f * PI.toFloat()

    // 1. Soft atmospheric beam glow
    val glowStroke = (4.dp.toPx() + smoothEnergy * 18.dp.toPx()) * fx
    drawLine(
      brush =
        Brush.verticalGradient(
          colors =
            listOf(
              JarvisColors.SolarFilament.copy(alpha = (0.12f + smoothEnergy * 0.36f) * fx.coerceAtMost(1.2f)),
              JarvisColors.GoldPrimary.copy(alpha = (0.10f + smoothEnergy * 0.28f) * fx.coerceAtMost(1.2f)),
              JarvisColors.GoldBright.copy(alpha = (0.12f + smoothEnergy * 0.34f) * fx.coerceAtMost(1.2f)),
            ),
          startY = end.y,
          endY = start.y,
        ),
      start = start,
      end = end,
      strokeWidth = glowStroke.coerceAtLeast(2.dp.toPx()),
      cap = StrokeCap.Round,
    )

    // 2. Primary golden plasma beam core
    val coreStroke = (1.1.dp.toPx() + smoothEnergy * 4.2.dp.toPx()) * fx.coerceIn(0.5f, 1.4f)
    drawLine(
      brush =
        Brush.verticalGradient(
          colors =
            listOf(
              Color.White.copy(alpha = (0.30f + smoothEnergy * 0.65f).coerceIn(0f, 0.95f)),
              JarvisColors.SolarFilament.copy(alpha = (0.38f + smoothEnergy * 0.62f).coerceIn(0f, 1f)),
              JarvisColors.GoldBright.copy(alpha = (0.28f + smoothEnergy * 0.62f).coerceIn(0f, 0.95f)),
            ),
          startY = end.y,
          endY = start.y,
        ),
      start = start,
      end = end,
      strokeWidth = coreStroke,
      cap = StrokeCap.Round,
    )

    // 3. Multi-strand crackling golden electrical lightning arcs (scale dynamically with voice loudness)
    val arcCount =
      when {
        !highPerformance -> 1
        smoothEnergy >= 0.58f -> 3 // Loud speech -> intense multi-bolt discharge
        smoothEnergy >= 0.22f -> 2 // Normal speech -> dual energy arcs
        else -> 1 // Gentle idle / whisper filament
      }

    val segments = if (highPerformance) 18 else 10
    val maxJitterDp = (1.5f + smoothEnergy * 18f) * fx
    for (bolt in 0 until arcCount) {
      val boltPath = Path()
      val boltFreq = 3.2f + bolt * 1.7f
      val boltPhase = phaseRad * (1f + bolt * 0.45f) + bolt * 2.1f
      for (i in 0..segments) {
        val t = i / segments.toFloat()
        // Taper displacement to 0 at endpoints so the arc plugs cleanly into Mic & Core centers
        val envelope = sin(t * PI).toFloat()
        val harmonic =
          sin(t * PI.toFloat() * boltFreq + boltPhase) * 0.65f +
            cos(t * PI.toFloat() * (boltFreq * 2.3f) - boltPhase * 1.4f) * 0.35f
        val offsetMag = harmonic * envelope * maxJitterDp.dp.toPx() * (1f - bolt * 0.16f)
        val px = start.x + dx * t + nx * offsetMag
        val py = start.y + dy * t + ny * offsetMag
        if (i == 0) boltPath.moveTo(px, py) else boltPath.lineTo(px, py)
      }
      val boltAlpha = ((0.22f + smoothEnergy * 0.78f) * (1f - bolt * 0.18f)).coerceIn(0f, 1f)
      drawPath(
        path = boltPath,
        color = if (bolt == 0) JarvisColors.SolarFilament.copy(alpha = boltAlpha) else JarvisColors.GoldBright.copy(alpha = boltAlpha * 0.85f),
        style =
          Stroke(
            width = ((0.9f + smoothEnergy * 2.2f) * (1f - bolt * 0.2f)).dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
          ),
      )
    }

    // 4. Upward traveling ionized golden energy particles from Mic -> Core center
    val particleCount = if (isListening) (6 + (smoothEnergy * 8).toInt()) else 4
    for (p in 0 until particleCount) {
      val t = ((streamPhase + p / particleCount.toFloat()) % 1f)
      val wave = sin(t * PI.toFloat() * 4f + phaseRad + p) * (3f + smoothEnergy * 8f).dp.toPx() * sin(t * PI).toFloat()
      val px = start.x + dx * t + nx * wave
      val py = start.y + dy * t + ny * wave
      val pRadius = (1.3f + smoothEnergy * 2.6f * sin(t * PI).toFloat()).dp.toPx()
      drawCircle(
        color = JarvisColors.SolarFilament.copy(alpha = (0.35f + smoothEnergy * 0.65f).coerceIn(0f, 1f)),
        radius = pRadius,
        center = Offset(px, py),
      )
    }

    // 5. Core absorption flare where the beam enters the Golden Core center
    if (smoothEnergy > 0.18f) {
      val flareR = (14.dp.toPx() + smoothEnergy * 26.dp.toPx()) * fx
      drawCircle(
        brush =
          Brush.radialGradient(
            colors =
              listOf(
                Color.White.copy(alpha = smoothEnergy * 0.55f),
                JarvisColors.SolarFilament.copy(alpha = smoothEnergy * 0.45f),
                Color.Transparent,
              ),
            center = end,
            radius = flareR,
          ),
        radius = flareR,
        center = end,
      )
    }
  }
}

/**
 * Voice-reactive 3D golden energy particle field + expanding energy shockwave rings.
 */
@Composable
fun GoldenEnergyParticleField(
  orbitYawDeg: Float,
  particleProgress: Float,
  startupPulseProgress: Float,
  voiceLevel: Float = 0f,
  voicePulseRingTriggerId: Int = 0,
  centerYFraction: Float = 0.42f,
  energyEffects: Float = 1.0f,
  modifier: Modifier = Modifier,
) {
  val particles = remember {
    List(72) { i ->
      val seed = i * 1.6180339f
      OrbitParticle(
        baseAngle = (i * (360f / 72f)) * (PI.toFloat() / 180f),
        radialFactor = 0.16f + ((seed * 37f) % 1f) * 0.40f,
        yOffsetFactor = (((seed * 19f) % 1f) - 0.5f) * 0.44f,
        speedMul = 0.65f + ((seed * 13f) % 1f) * 1.05f,
        sizeDp = 1.7f + ((seed * 29f) % 1f) * 2.6f,
        alpha = 0.42f + ((seed * 11f) % 1f) * 0.55f,
        bright = i % 2 == 0,
      )
    }
  }

  val infinite = rememberInfiniteTransition(label = "particleDrift")
  val driftPhase by
    infinite.animateFloat(
      initialValue = 0f,
      targetValue = (2f * PI).toFloat(),
      animationSpec = infiniteRepeatable(tween(12000, easing = LinearEasing)),
      label = "driftPhase",
    )

  val smoothVoice by
    animateFloatAsState(
      targetValue = voiceLevel.coerceIn(0f, 1f),
      animationSpec = tween(110),
      label = "particleVoice",
    )

  val voiceWaveAnim = remember { Animatable(0f) }
  LaunchedEffect(voicePulseRingTriggerId) {
    if (voicePulseRingTriggerId > 0) {
      voiceWaveAnim.snapTo(0.03f)
      voiceWaveAnim.animateTo(1f, tween(920, easing = FastOutSlowInEasing))
      voiceWaveAnim.snapTo(0f)
    }
  }

  val activeWave =
    if (startupPulseProgress in 0.01f..0.99f) startupPulseProgress else voiceWaveAnim.value
  val fx = energyEffects.coerceIn(0.1f, 1.6f)

  Canvas(modifier = modifier.fillMaxSize()) {
    if (particleProgress <= 0.01f) return@Canvas
    val w = size.width
    val h = size.height
    val cx = w / 2f
    val cy = h * centerYFraction
    val yawRad = orbitYawDeg * (PI.toFloat() / 180f)
    val convergeSpread = (1.45f - 0.45f * particleProgress) * (1f + smoothVoice * 0.12f)

    particles.forEach { p ->
      val angle = p.baseAngle + driftPhase * (p.speedMul + smoothVoice * 0.65f) + yawRad * 0.7f
      val depth = cos(angle)
      val xNorm = sin(angle)
      val rx = w * p.radialFactor * convergeSpread
      val px = cx + xNorm * rx
      val py =
        cy +
          p.yOffsetFactor * h * convergeSpread +
          depth * (w * 0.075f) +
          sin(driftPhase * 2f + p.baseAngle) * (8f + smoothVoice * 12f).dp.toPx()

      val depthFactor = ((depth + 1f) * 0.5f).coerceIn(0.22f, 1f)
      val particleAlpha =
        (p.alpha * depthFactor * particleProgress * (0.90f + smoothVoice * 0.60f) * fx).coerceIn(0f, 1f)
      val radiusPx = p.sizeDp.dp.toPx() * (0.76f + 0.55f * depthFactor + smoothVoice * 0.45f)

      drawCircle(
        color =
          (if (p.bright) JarvisColors.SolarFilament else JarvisColors.GoldBright)
            .copy(alpha = particleAlpha),
        radius = radiusPx,
        center = Offset(px, py),
      )
    }

    if (activeWave in 0.02f..0.98f) {
      val maxR = size.maxDimension * (0.60f + smoothVoice * 0.16f)
      val waveR = maxR * activeWave
      val waveAlpha = ((1f - activeWave) * (0.68f + smoothVoice * 0.32f) * fx).coerceIn(0f, 1f)
      drawCircle(
        brush =
          Brush.radialGradient(
            colors =
              listOf(
                Color.Transparent,
                JarvisColors.GoldBright.copy(alpha = waveAlpha * 0.58f),
                JarvisColors.SolarFilament.copy(alpha = waveAlpha),
                Color.Transparent,
              ),
            center = Offset(cx, cy),
            radius = waveR.coerceAtLeast(10f),
          ),
        radius = waveR,
        center = Offset(cx, cy),
        style = Stroke(width = (4f * (1f - activeWave) + 1.4f).dp.toPx()),
      )
    }
  }
}

/**
 * PERMANENTLY ACTIVE ULTRA-BRIGHT GOLDEN JARVIS CORE:
 * Preserves the exact uploaded reference sphere (`R.drawable.jarvis_reference_sphere`)
 * continuously illuminated & rotating smoothly even when Mic is idle, while scaling
 * live with Iron Man Profile settings (Brightness, Glow, Rotation Speed, Energy Effects)
 * and voice amplitude.
 */
@Composable
fun CenterJarvisReferenceOrb(
  orbSize: Dp,
  orbitYawDeg: Float,
  isHighlighted: Boolean,
  isMicActive: Boolean,
  voiceLevel: Float = 0f,
  revealProgress: Float = 1f,
  corePulseBurstId: Int = 0,
  profile: CoreProfileSettings = CoreProfileSettings(),
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val speedMul = profile.coreRotationSpeed.coerceIn(0.2f, 2.5f)
  val glowMul = profile.coreGlowIntensity.coerceIn(0.2f, 1.8f)
  val brightMul = profile.coreBrightness.coerceIn(0.4f, 1.8f)
  val fxMul = profile.coreEnergyEffects.coerceIn(0f, 1.6f)

  val infinite = rememberInfiniteTransition(label = "ultraBrightJarvisCore")
  val continuousPhase by
    infinite.animateFloat(
      initialValue = 0f,
      targetValue = 360f,
      animationSpec = infiniteRepeatable(tween(18000, easing = LinearEasing)),
      label = "coreSpin",
    )

  val continuousSpin = (continuousPhase * speedMul) % 360f
  val counterSpin = (360f - (continuousPhase * speedMul * 1.35f) % 360f)

  val floatOffset by
    infinite.animateFloat(
      initialValue = -6f,
      targetValue = 6f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(2500, easing = FastOutSlowInEasing),
          repeatMode = RepeatMode.Reverse,
        ),
      label = "floatY",
    )

  val breathPulse by
    infinite.animateFloat(
      initialValue = 0.975f,
      targetValue = 1.035f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(1800, easing = FastOutSlowInEasing),
          repeatMode = RepeatMode.Reverse,
        ),
      label = "breathPulse",
    )

  val smoothVoice by
    animateFloatAsState(
      targetValue = voiceLevel.coerceIn(0f, 1f),
      animationSpec = tween(90, easing = FastOutSlowInEasing),
      label = "coreVoiceAmp",
    )

  val surgeAnim = remember { Animatable(0f) }
  LaunchedEffect(corePulseBurstId) {
    if (corePulseBurstId > 0) {
      surgeAnim.snapTo(1f)
      surgeAnim.animateTo(0f, tween(700, easing = FastOutSlowInEasing))
    }
  }

  val interactionSource = remember { MutableInteractionSource() }
  val surgeScale = 1f + surgeAnim.value * 0.07f
  val voiceScaleBoost = 1f + smoothVoice * 0.12f
  val revealScale = 0.28f + 0.72f * revealProgress
  val effectiveScale =
    revealScale * breathPulse * surgeScale * voiceScaleBoost * (if (isHighlighted) 1.08f else 1f)

  // Always luminous & responsive even in idle state; customizable via Profile sliders
  val brightnessBoost = (1.38f + (if (isMicActive) 0.12f else 0f) + smoothVoice * 0.46f) * brightMul
  val goldenOffset = (10f + smoothVoice * 24f) * brightMul
  val colorMatrix =
    remember(brightnessBoost, goldenOffset) {
      ColorMatrix(
        floatArrayOf(
          brightnessBoost * 1.08f, 0f, 0f, 0f, goldenOffset,
          0f, brightnessBoost * 0.98f, 0f, 0f, goldenOffset * 0.76f,
          0f, 0f, brightnessBoost * 0.68f, 0f, goldenOffset * 0.14f,
          0f, 0f, 0f, 1f, 0f,
        )
      )
    }

  Box(
    modifier =
      modifier
        .size(orbSize * 1.32f)
        .graphicsLayer {
          translationY = floatOffset.dp.toPx()
          alpha = revealProgress.coerceIn(0f, 1f)
          scaleX = effectiveScale
          scaleY = effectiveScale
          rotationY = (sin(orbitYawDeg * PI / 180.0).toFloat()) * 16f
          cameraDistance = 16f * density
        },
    contentAlignment = Alignment.Center,
  ) {
    // 1. Intense Permanent Golden Outer Illumination Corona
    Box(
      modifier =
        Modifier.fillMaxSize()
          .background(
            Brush.radialGradient(
              colors =
                listOf(
                  JarvisColors.SolarFilament.copy(alpha = ((0.48f + smoothVoice * 0.42f) * glowMul).coerceIn(0f, 0.96f)),
                  JarvisColors.GoldBright.copy(alpha = ((0.38f + smoothVoice * 0.36f) * glowMul).coerceIn(0f, 0.85f)),
                  JarvisColors.GoldPrimary.copy(alpha = ((0.24f + smoothVoice * 0.28f) * glowMul).coerceIn(0f, 0.65f)),
                  JarvisColors.AmberWarm.copy(alpha = ((0.10f + smoothVoice * 0.16f) * glowMul).coerceIn(0f, 0.38f)),
                  Color.Transparent,
                )
            )
          )
    )

    // 2. Rotating Holographic Energy Circuits & Outer Energy Waves
    if (fxMul > 0.03f) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.39f
        val spinRad = continuousSpin * (PI.toFloat() / 180f)

        val outerWaveR = r * (1.08f + smoothVoice * 0.19f)
        drawCircle(
          color = JarvisColors.SolarFilament.copy(alpha = ((0.34f + smoothVoice * 0.56f) * fxMul).coerceIn(0f, 0.94f)),
          radius = outerWaveR,
          center = Offset(cx, cy),
          style = Stroke(width = (1.5f + smoothVoice * 2.4f).dp.toPx()),
        )

        rotate(degrees = continuousSpin * (1f + smoothVoice * 0.65f), pivot = Offset(cx, cy)) {
          val circuitR = r * 1.03f
          val segments = listOf(0f to 44f, 64f to 30f, 118f to 54f, 196f to 38f, 258f to 50f, 326f to 22f)
          segments.forEach { (start, sweep) ->
            drawArc(
              color = JarvisColors.SolarFilament.copy(alpha = ((0.55f + smoothVoice * 0.42f) * fxMul).coerceIn(0f, 0.98f)),
              startAngle = start,
              sweepAngle = sweep,
              useCenter = false,
              topLeft = Offset(cx - circuitR, cy - circuitR),
              size = Size(circuitR * 2f, circuitR * 2f),
              style = Stroke(width = (1.9f + smoothVoice * 1.3f).dp.toPx(), cap = StrokeCap.Round),
            )
          }
        }

        rotate(degrees = counterSpin, pivot = Offset(cx, cy)) {
          val tickCount = 24
          val innerTickR = r * 1.07f
          val outerTickR = r * (1.12f + smoothVoice * 0.05f)
          for (i in 0 until tickCount) {
            val a = (i * (2f * PI / tickCount)).toFloat()
            val major = i % 3 == 0
            drawLine(
              color =
                (if (major) JarvisColors.SolarFilament else JarvisColors.GoldBright)
                  .copy(alpha = ((if (major) 0.62f + smoothVoice * 0.35f else 0.32f + smoothVoice * 0.25f) * fxMul).coerceIn(0f, 1f)),
              start = Offset(cx + cos(a) * innerTickR, cy + sin(a) * innerTickR),
              end = Offset(cx + cos(a) * outerTickR, cy + sin(a) * outerTickR),
              strokeWidth = (if (major) 1.8f else 1.0f).dp.toPx(),
              cap = StrokeCap.Round,
            )
          }
        }

        for (ringIdx in 0 until 2) {
          val tilt = if (ringIdx == 0) 0.42f else -0.58f
          val spin = if (ringIdx == 0) spinRad * 1.45f else -spinRad * 1.15f
          val arcPath = Path()
          val steps = 48
          val startStep = (ringIdx * 13) % steps
          val sweepSteps = 30

          for (s in 0..sweepSteps) {
            val t = ((startStep + s) / steps.toFloat()) * (2f * PI).toFloat()
            val rx = cos(t) * r * (1.05f + ringIdx * 0.05f + smoothVoice * 0.05f)
            val rz = sin(t) * r * (1.05f + ringIdx * 0.05f + smoothVoice * 0.05f)
            val yTilt = -rz * sin(tilt)
            val zTilt = rz * cos(tilt)
            val xRot = rx * cos(spin) + zTilt * sin(spin)
            val zRot = -rx * sin(spin) + zTilt * cos(spin)
            val persp = 1f + (zRot / (r * 4.5f))
            val px = cx + xRot * persp
            val py = cy + yTilt * persp
            if (s == 0) arcPath.moveTo(px, py) else arcPath.lineTo(px, py)
          }
          drawPath(
            path = arcPath,
            color =
              (if (ringIdx == 0) JarvisColors.SolarFilament else JarvisColors.GoldBright)
                .copy(alpha = ((0.48f + smoothVoice * 0.48f) * fxMul).coerceIn(0f, 0.96f)),
            style = Stroke(width = (1.8f + smoothVoice * 1.2f).dp.toPx(), cap = StrokeCap.Round),
          )
        }
      }
    }

    // 3. EXACT Original Golden JARVIS Reference Sphere
    Image(
      painter = painterResource(id = R.drawable.jarvis_reference_sphere),
      contentDescription = "Original Golden 3D JARVIS Energy Sphere",
      contentScale = ContentScale.Crop,
      colorFilter = ColorFilter.colorMatrix(colorMatrix),
      modifier =
        Modifier.size(orbSize)
          .graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
            rotationZ = continuousSpin * 0.30f
          }
          .drawWithContent {
            drawContent()
            drawCircle(
              brush =
                Brush.radialGradient(
                  listOf(
                    JarvisColors.SolarFilament.copy(alpha = ((0.16f + smoothVoice * 0.32f) * glowMul).coerceIn(0f, 0.85f)),
                    JarvisColors.GoldBright.copy(alpha = ((0.08f + smoothVoice * 0.20f) * glowMul).coerceIn(0f, 0.65f)),
                    Color.Transparent,
                  )
                ),
              blendMode = BlendMode.Plus,
            )
            drawRect(
              brush =
                Brush.radialGradient(
                  0.0f to Color.White,
                  0.66f to Color.White,
                  0.85f to Color.White.copy(alpha = 0.78f),
                  0.97f to Color.White.copy(alpha = 0.18f),
                  1.0f to Color.Transparent,
                ),
              blendMode = BlendMode.DstIn,
            )
          },
    )

    // Compact center tap hitbox ONLY (never steals clicks from surrounding holographic tabs)
    Box(
      modifier =
        Modifier.size(104.dp)
          .clip(CircleShape)
          .clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
          )
          .testTag("center_jarvis_reference_orb"),
    )
  }
}
