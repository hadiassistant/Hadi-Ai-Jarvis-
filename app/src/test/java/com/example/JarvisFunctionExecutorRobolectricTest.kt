package com.example

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import com.example.ai.JarvisAndroidFunctionExecutor
import com.example.ai.JarvisFunctionCallingRegistry
import com.example.model.PendingSensitiveAction
import com.example.nativecontrol.NativeAndroidController
import com.example.telemetry.LiveDeviceTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Robolectric Android integration tests verifying the REAL [JarvisAndroidFunctionExecutor]
 * against Android PackageManager, intents, confirmation gates, and safety guards.
 *
 * NOTE: Uses Robolectric Shadows on JVM — does NOT verify live Firebase/Gemini cloud calls
 * or physical device speaker/microphone hardware.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JarvisFunctionExecutorRobolectricTest {

  private fun registerLaunchableApp(
    app: Application,
    packageName: String,
    activityName: String,
    label: String,
  ) {
    val spm = shadowOf(app.packageManager)
    val component = ComponentName(packageName, activityName)
    val actInfo =
      ActivityInfo().apply {
        this.packageName = packageName
        name = activityName
        exported = true
        applicationInfo =
          ApplicationInfo().apply {
            this.packageName = packageName
            nonLocalizedLabel = label
          }
        nonLocalizedLabel = label
      }
    spm.addOrUpdateActivity(actInfo)
    spm.addIntentFilterForActivity(
      component,
      IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
    )
  }

  private fun baseTelemetry() =
    LiveDeviceTelemetry(
      batteryAvailable = true,
      batteryPercent = 76,
      batteryChargeSource = "Charging (AC)",
      batteryHealth = "Good",
      networkConnected = true,
      networkType = "Wi-Fi",
      networkDownMbps = 80,
      deviceModel = "RobolectricPhone",
      osVersion = "Android 14",
    )

  @Test
  fun openAppReturnsRealSuccessForInstalledAppAndHonestFailureForMissingApp() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    registerLaunchableApp(app, "com.google.android.youtube", "com.google.android.youtube.HomeActivity", "YouTube")

    var launchedPkg = ""
    val controller = NativeAndroidController(app)
    controller.appRegistry.refresh()
    val executor =
      JarvisAndroidFunctionExecutor(
        nativeController = controller,
        telemetryProvider = ::baseTelemetry,
        onAppLaunched = { _, pkg -> launchedPkg = pkg },
      )

    val okRes = executor.execute(JarvisFunctionCallingRegistry.FN_OPEN_APP, mapOf("appName" to "YouTube"))
    assertTrue(okRes.succeeded)
    assertEquals(true, okRes.responseFields["installed"])
    assertEquals("com.google.android.youtube", launchedPkg)

    val missRes = executor.execute(JarvisFunctionCallingRegistry.FN_OPEN_APP, mapOf("appName" to "ChatGPT"))
    assertFalse(missRes.succeeded)
    assertEquals(false, missRes.responseFields["installed"])
    assertEquals("APP_NOT_INSTALLED_OR_UNLAUNCHABLE", missRes.responseFields["error"])
    assertTrue(missRes.summary.contains("not installed", ignoreCase = true))
  }

  @Test
  fun sensitiveFunctionsNeverAutoExecuteAndAlwaysEmitConfirmationCard() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val confirmations = mutableListOf<PendingSensitiveAction>()
    val executor =
      JarvisAndroidFunctionExecutor(
        nativeController = NativeAndroidController(app),
        telemetryProvider = ::baseTelemetry,
        onRequestConfirmation = { confirmations.add(it) },
      )

    val msgRes =
      executor.execute(
        JarvisFunctionCallingRegistry.FN_PREPARE_MESSAGE,
        mapOf("app" to "SMS", "recipient" to "01700000000", "message" to "Hello"),
      )
    assertTrue(msgRes.requiresConfirmation)
    assertEquals(false, msgRes.responseFields["sent"])
    assertEquals("NATIVE_SMS_SEND", confirmations.last().actionKind)

    val callRes =
      executor.execute(
        JarvisFunctionCallingRegistry.FN_PREPARE_PHONE_CALL,
        mapOf("recipientOrNumber" to "01700000000"),
      )
    assertTrue(callRes.requiresConfirmation)
    assertEquals(false, callRes.responseFields["called"])
    assertEquals("NATIVE_PHONE_DIAL", confirmations.last().actionKind)

    val lockRes =
      executor.execute(
        JarvisFunctionCallingRegistry.FN_REQUEST_SENSITIVE_ACTION,
        mapOf("actionType" to "LOCK_SCREEN"),
      )
    assertTrue(lockRes.requiresConfirmation)
    assertEquals(false, lockRes.responseFields["executed"])
    assertEquals("NATIVE_LOCK_SCREEN", confirmations.last().actionKind)

    assertNull(shadowOf(app).nextStartedActivity)
  }

  @Test
  fun unsafeUrlsAndIrreversibleAccessibilityTapsAreBlockedAndStopListeningWorks() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    var stopCalled = false
    val executor =
      JarvisAndroidFunctionExecutor(
        nativeController = NativeAndroidController(app),
        telemetryProvider = ::baseTelemetry,
        onStopListening = { stopCalled = true },
      )

    val badUrl =
      executor.execute(
        JarvisFunctionCallingRegistry.FN_OPEN_URL,
        mapOf("url" to "javascript:alert(1)"),
      )
    assertFalse(badUrl.succeeded)
    assertEquals("UNSAFE_URL", badUrl.responseFields["error"])

    val badTap =
      executor.execute(
        JarvisFunctionCallingRegistry.FN_ACCESSIBILITY_ACTION,
        mapOf("action" to "CLICK", "target" to "Delete Account"),
      )
    assertFalse(badTap.succeeded)
    assertTrue(badTap.requiresConfirmation)

    val stopRes =
      executor.execute(
        JarvisFunctionCallingRegistry.FN_CONTROL_LISTENING,
        mapOf("state" to "OFF"),
      )
    assertTrue(stopRes.succeeded)
    assertTrue(stopCalled)
  }

  @Test
  fun readDeviceStatusReturnsRealBatteryAndNetworkTelemetry() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val executor =
      JarvisAndroidFunctionExecutor(
        nativeController = NativeAndroidController(app),
        telemetryProvider = ::baseTelemetry,
      )

    val bat = executor.execute(JarvisFunctionCallingRegistry.FN_READ_DEVICE_STATUS, mapOf("section" to "BATTERY"))
    assertTrue(bat.succeeded)
    assertEquals(76, bat.responseFields["batteryPercent"])
    assertTrue(bat.summary.contains("76%"))

    val net = executor.execute(JarvisFunctionCallingRegistry.FN_READ_DEVICE_STATUS, mapOf("section" to "NETWORK"))
    assertTrue(net.succeeded)
    assertEquals(true, net.responseFields["connected"])
    assertNotNull(net.responseFields["networkType"])
  }
}
