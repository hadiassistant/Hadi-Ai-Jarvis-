package com.example.ui.components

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ExecutionStepStatus
import com.example.model.PendingSensitiveAction
import com.example.model.TaskExecutionState
import com.example.ui.theme.JarvisColors
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun LiveExecutionStepBanner(
  execution: TaskExecutionState,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = Color(0xFF140F07).copy(alpha = 0.92f),
    border =
      BorderStroke(
        1.dp,
        if (execution.isRunning) JarvisColors.SolarFilament else JarvisColors.GoldPrimary.copy(alpha = 0.65f),
      ),
    modifier = modifier.testTag("live_execution_banner"),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
      verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = execution.currentPhaseLabel.uppercase(),
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 10.sp,
          fontWeight = FontWeight.Bold,
          color = JarvisColors.SolarFilament,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Text(
          text = "${execution.completedStepCount}/${execution.steps.size}",
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 10.sp,
          fontWeight = FontWeight.Bold,
          color = JarvisColors.GoldBright,
        )
      }

      if (execution.steps.isNotEmpty()) {
        LinearProgressIndicator(
          progress = { execution.progressFraction },
          color = JarvisColors.SolarFilament,
          trackColor = Color.White.copy(alpha = 0.14f),
          modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
        )

        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
          execution.steps.take(5).forEach { step ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              val icon =
                when (step.status) {
                  ExecutionStepStatus.DONE -> Icons.Rounded.CheckCircle
                  ExecutionStepStatus.RUNNING -> Icons.Rounded.Sync
                  ExecutionStepStatus.FAILED -> Icons.Rounded.ErrorOutline
                  ExecutionStepStatus.PENDING -> Icons.Rounded.RadioButtonUnchecked
                }
              val tint =
                when (step.status) {
                  ExecutionStepStatus.DONE -> Color(0xFF4ADE80)
                  ExecutionStepStatus.RUNNING -> JarvisColors.SolarFilament
                  ExecutionStepStatus.FAILED -> Color(0xFFF87171)
                  ExecutionStepStatus.PENDING -> JarvisColors.TextMuted
                }
              Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
              Text(
                text = step.label,
                fontSize = 11.sp,
                fontWeight = if (step.status == ExecutionStepStatus.RUNNING) FontWeight.Bold else FontWeight.Normal,
                color = if (step.status == ExecutionStepStatus.PENDING) JarvisColors.TextMuted else JarvisColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
fun SensitiveActionConfirmationOverlay(
  pending: PendingSensitiveAction,
  onConfirm: () -> Unit,
  onCancel: () -> Unit,
) {
  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(Color.Black.copy(alpha = 0.72f))
        .clickable(enabled = true, onClick = {})
        .padding(20.dp),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      shape = RoundedCornerShape(22.dp),
      color = Color(0xFF1A1308),
      border = BorderStroke(1.5.dp, JarvisColors.SolarFilament),
      modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().testTag("sensitive_confirm_dialog"),
    ) {
      Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Icon(Icons.Rounded.Shield, contentDescription = null, tint = JarvisColors.SolarFilament, modifier = Modifier.size(24.dp))
          Text(
            text = "SECURITY CONFIRMATION",
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = JarvisColors.SolarFilament,
          )
        }

        Text(
          text = pending.title,
          fontSize = 16.sp,
          fontWeight = FontWeight.Bold,
          color = JarvisColors.TextPrimary,
        )
        Text(
          text = pending.description,
          fontSize = 13.sp,
          color = JarvisColors.TextSecondary,
        )

        if (pending.payload.isNotBlank()) {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color.Black.copy(alpha = 0.45f),
            border = BorderStroke(0.8.dp, JarvisColors.BorderGold),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = "${pending.target}: \"${pending.payload}\"",
              fontFamily = JetBrainsMonoFontFamily,
              fontSize = 11.5.sp,
              color = JarvisColors.GoldBright,
              modifier = Modifier.padding(10.dp),
            )
          }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Surface(
            shape = CircleShape,
            color = Color(0xFF281F12),
            border = BorderStroke(1.dp, JarvisColors.BorderGold),
            modifier =
              Modifier.weight(1f)
                .heightIn(min = 48.dp)
                .clickable(onClick = onCancel)
                .testTag("confirm_cancel_button"),
          ) {
            Box(contentAlignment = Alignment.Center) {
              Text("Cancel", fontWeight = FontWeight.Bold, color = JarvisColors.TextPrimary)
            }
          }
          Surface(
            shape = CircleShape,
            color = JarvisColors.GoldPrimary,
            modifier =
              Modifier.weight(1f)
                .heightIn(min = 48.dp)
                .clickable(onClick = onConfirm)
                .testTag("confirm_execute_button"),
          ) {
            Box(contentAlignment = Alignment.Center) {
              Text("Confirm & Execute", fontWeight = FontWeight.Bold, color = JarvisColors.ObsidianBg)
            }
          }
        }
      }
    }
  }
}
