package com.example

import com.example.ai.FunctionExecutionResult
import com.example.ai.JarvisAiBrain
import com.example.ai.JarvisFunctionCallingRegistry
import com.example.ai.JarvisFunctionExecutor
import com.example.ai.OfflineCommandProcessor
import com.example.ai.PlannedActionType
import com.example.service.VoicePipelineDiagnostics
import com.example.telemetry.LiveDeviceTelemetry
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * JVM Unit Tests for Gemini Function Calling registry, execution feedback loop,
 * natural-language routing, error classification, and diagnostic trace redaction.
 *
 * NOTE: These unit tests verify local Kotlin logic and scripted model responses.
 * They do NOT prove live Firebase/Gemini cloud execution or physical-device audio behavior.
 */
class JarvisFunctionCallingTest {

  private data class FakeModelTurn(
    val calls: List<FunctionCallPart> = emptyList(),
    val text: String? = null,
  )

  private val sampleTelemetry =
    LiveDeviceTelemetry(
      batteryAvailable = true,
      batteryPercent = 82,
      batteryChargeSource = "Battery",
      batteryHealth = "Good",
      networkConnected = true,
      networkType = "Wi-Fi",
      networkDownMbps = 45,
      storageUsedGb = 40f,
      storageTotalGb = 128f,
      ramUsedGb = 3.2f,
      ramTotalGb = 8.0f,
      deviceModel = "TestDevice",
      osVersion = "Android 15",
    )

  @Test
  fun registryDeclaresUniqueFunctionsAndMarksSensitiveOnes() {
    val names = JarvisFunctionCallingRegistry.declaredFunctionNames
    assertEquals(14, names.size)
    assertEquals(names.size, JarvisFunctionCallingRegistry.declarations.size)
    assertEquals(names.size, names.toSet().size)
    assertNotNull(JarvisFunctionCallingRegistry.tool)

    assertTrue(JarvisFunctionCallingRegistry.isSensitiveFunction(JarvisFunctionCallingRegistry.FN_PREPARE_MESSAGE))
    assertTrue(JarvisFunctionCallingRegistry.isSensitiveFunction(JarvisFunctionCallingRegistry.FN_PREPARE_PHONE_CALL))
    assertTrue(JarvisFunctionCallingRegistry.isSensitiveFunction(JarvisFunctionCallingRegistry.FN_REQUEST_SENSITIVE_ACTION))
    assertFalse(JarvisFunctionCallingRegistry.isSensitiveFunction(JarvisFunctionCallingRegistry.FN_OPEN_APP))
    assertFalse(JarvisFunctionCallingRegistry.isSensitiveFunction(JarvisFunctionCallingRegistry.FN_CONTROL_FLASHLIGHT))
  }

  @Test
  fun urlSafetyFilterBlocksDangerousSchemesAndNormalizesHttp() {
    assertFalse(JarvisFunctionCallingRegistry.isSafeHttpUrl("javascript:alert(1)"))
    assertFalse(JarvisFunctionCallingRegistry.isSafeHttpUrl("file:///etc/passwd"))
    assertFalse(JarvisFunctionCallingRegistry.isSafeHttpUrl("intent://scan/#Intent;end"))
    assertFalse(JarvisFunctionCallingRegistry.isSafeHttpUrl("content://sms/inbox"))
    assertFalse(JarvisFunctionCallingRegistry.isSafeHttpUrl("data:text/html,hi"))
    assertFalse(JarvisFunctionCallingRegistry.isSafeHttpUrl("   "))

    assertTrue(JarvisFunctionCallingRegistry.isSafeHttpUrl("https://example.com"))
    assertTrue(JarvisFunctionCallingRegistry.isSafeHttpUrl("http://example.org/docs"))
    assertTrue(JarvisFunctionCallingRegistry.isSafeHttpUrl("example.com"))
    assertEquals("https://example.com", JarvisFunctionCallingRegistry.normalizeUrl("example.com"))
  }

  @Test
  fun functionCallingLoopReturnsDirectAnswerForBengaliAndMixedQuestions() = runTest {
    var executorCalled = false
    val result =
      JarvisAiBrain.runFunctionCallingLoop(
        modelName = JarvisAiBrain.PRIMARY_MODEL_NAME,
        initialSend = {
          FakeModelTurn(
            text = "স্যার, বাংলাদেশের ইতিহাস বহু প্রাচীন এবং ১৯৭১ সালে মহান মুক্তিযুদ্ধের মাধ্যমে স্বাধীন বাংলাদেশ প্রতিষ্ঠিত হয়।"
          )
        },
        sendFunctionResponses = { error("Should not send function responses for pure Q&A") },
        extractFunctionCalls = { it.calls },
        extractText = { it.text },
        functionExecutor =
          JarvisFunctionExecutor { name, args ->
            executorCalled = true
            FunctionExecutionResult(name, args, succeeded = true, summary = "unexpected")
          },
      )

    assertFalse(executorCalled)
    assertEquals("CONVERSATION", result.classification)
    assertEquals(10, result.relevantTabNumber)
    assertTrue(result.executedCalls.isEmpty())
    assertTrue(result.spokenReply.contains("১৯৭১"))
  }

  @Test
  fun functionCallingLoopSendsRealAppLaunchSuccessBackToModel() = runTest {
    var capturedResponses: List<FunctionResponsePart> = emptyList()
    val result =
      JarvisAiBrain.runFunctionCallingLoop(
        modelName = JarvisAiBrain.PRIMARY_MODEL_NAME,
        initialSend = {
          FakeModelTurn(
            calls =
              listOf(
                FunctionCallPart(
                  name = JarvisFunctionCallingRegistry.FN_OPEN_APP,
                  args = mapOf("appName" to JsonPrimitive("YouTube")),
                  id = "call_1",
                )
              )
          )
        },
        sendFunctionResponses = { responses ->
          capturedResponses = responses
          FakeModelTurn(text = "জি স্যার, ইউটিউব অ্যাপটি চালু করা হয়েছে।")
        },
        extractFunctionCalls = { it.calls },
        extractText = { it.text },
        functionExecutor =
          JarvisFunctionExecutor { name, args ->
            assertEquals("open_app", name)
            assertEquals("YouTube", args["appName"])
            FunctionExecutionResult(
              functionName = name,
              args = args,
              succeeded = true,
              summary = "Launched YouTube on your Android phone",
              responseFields = mapOf("installed" to true, "packageName" to "com.google.android.youtube"),
            )
          },
      )

    assertEquals("COMMAND", result.classification)
    assertEquals(7, result.relevantTabNumber)
    assertEquals(1, capturedResponses.size)
    assertEquals("call_1", capturedResponses.first().id)
    assertEquals(true, capturedResponses.first().response["succeeded"]?.jsonPrimitive?.booleanOrNull)
    assertEquals(
      "com.google.android.youtube",
      capturedResponses.first().response["packageName"]?.jsonPrimitive?.contentOrNull,
    )
    assertTrue(result.spokenReply.contains("ইউটিউব"))
  }

  @Test
  fun functionCallingLoopNeverFakesSuccessWhenAppLaunchFails() = runTest {
    var capturedResponses: List<FunctionResponsePart> = emptyList()
    val result =
      JarvisAiBrain.runFunctionCallingLoop(
        modelName = JarvisAiBrain.PRIMARY_MODEL_NAME,
        initialSend = {
          FakeModelTurn(
            calls =
              listOf(
                FunctionCallPart(
                  name = JarvisFunctionCallingRegistry.FN_OPEN_APP,
                  args = mapOf("appName" to JsonPrimitive("ChatGPT")),
                  id = "call_missing",
                )
              )
          )
        },
        sendFunctionResponses = { responses ->
          capturedResponses = responses
          FakeModelTurn(text = "স্যার, ChatGPT অ্যাপটি আপনার ফোনে ইনস্টল করা নেই।")
        },
        extractFunctionCalls = { it.calls },
        extractText = { it.text },
        functionExecutor =
          JarvisFunctionExecutor { name, args ->
            FunctionExecutionResult(
              functionName = name,
              args = args,
              succeeded = false,
              summary = "ChatGPT is not installed on this Android device.",
              responseFields = mapOf("installed" to false, "error" to "APP_NOT_INSTALLED_OR_UNLAUNCHABLE"),
            )
          },
      )

    assertEquals(false, capturedResponses.first().response["succeeded"]?.jsonPrimitive?.booleanOrNull)
    assertEquals(false, capturedResponses.first().response["installed"]?.jsonPrimitive?.booleanOrNull)
    assertFalse(result.executedCalls.first().succeeded)
    assertTrue(result.spokenReply.contains("ইনস্টল করা নেই"))
  }

  @Test
  fun functionCallingLoopMarksSensitiveActionsForConfirmationAndRejectsUnknownFunctions() = runTest {
    var round = 0
    val seenResponses = mutableListOf<FunctionResponsePart>()
    val result =
      JarvisAiBrain.runFunctionCallingLoop(
        modelName = JarvisAiBrain.PRIMARY_MODEL_NAME,
        initialSend = {
          FakeModelTurn(
            calls =
              listOf(
                FunctionCallPart(
                  name = "nonexistent_hack_tool",
                  args = emptyMap(),
                ),
                FunctionCallPart(
                  name = JarvisFunctionCallingRegistry.FN_PREPARE_MESSAGE,
                  args =
                    mapOf(
                      "app" to JsonPrimitive("SMS"),
                      "recipient" to JsonPrimitive("Rahim"),
                      "message" to JsonPrimitive("Assalamu Alaikum"),
                    ),
                ),
              )
          )
        },
        sendFunctionResponses = { responses ->
          round++
          seenResponses.addAll(responses)
          FakeModelTurn(text = "স্যার, পাঠানোর আগে আপনার নিশ্চিতকরণ প্রয়োজন।")
        },
        extractFunctionCalls = { it.calls },
        extractText = { it.text },
        functionExecutor =
          JarvisFunctionExecutor { name, args ->
            FunctionExecutionResult(
              functionName = name,
              args = args,
              succeeded = true,
              requiresConfirmation = true,
              summary = "Message NOT sent yet. Confirmation required.",
              responseFields = mapOf("sent" to false),
            )
          },
      )

    assertEquals(1, round)
    assertEquals("SENSITIVE_CONFIRM", result.classification)
    assertEquals("UNSUPPORTED_FUNCTION", seenResponses[0].response["error"]?.jsonPrimitive?.contentOrNull)
    assertEquals(true, seenResponses[1].response["requiresConfirmation"]?.jsonPrimitive?.booleanOrNull)
    assertEquals(false, seenResponses[1].response["sent"]?.jsonPrimitive?.booleanOrNull)
  }

  @Test
  fun directCommandsWorkWithoutWakeWordAndQuestionsEscalateToGemini() {
    val yt = OfflineCommandProcessor.tryHandle("YouTube খোলো", sampleTelemetry)
    assertTrue(yt.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, yt.actions.first().type)
    assertEquals("youtube", yt.actions.first().target)

    val gpt = OfflineCommandProcessor.tryHandle("ChatGPT খোলো", sampleTelemetry)
    assertTrue(gpt.handledLocally)
    assertEquals(PlannedActionType.NATIVE_OPEN_APP, gpt.actions.first().type)
    assertEquals("ChatGPT", gpt.actions.first().target)

    val historyQ = OfflineCommandProcessor.tryHandle("বাংলাদেশের ইতিহাস বলো", sampleTelemetry)
    assertFalse(historyQ.handledLocally)

    val mixedQ = OfflineCommandProcessor.tryHandle("Explain quantum computing in বাংলা", sampleTelemetry)
    assertFalse(mixedQ.handledLocally)
  }

  @Test
  fun errorClassificationAndDiagnosticTraceRedactionAreTruthful() {
    val netErr = JarvisAiBrain.classifyUserFacingError(UnknownHostException("no dns"), preferBengali = true)
    assertTrue(netErr.contains("ইন্টারনেট"))

    val timeoutErr = JarvisAiBrain.classifyUserFacingError(SocketTimeoutException("timeout"), preferBengali = false)
    assertTrue(timeoutErr.contains("timed out", ignoreCase = true))

    val quotaErr = JarvisAiBrain.classifyUserFacingError(IllegalStateException("HTTP 429 quota exceeded"), preferBengali = true)
    assertTrue(quotaErr.contains("429"))

    assertTrue(JarvisAiBrain.LIVE_API_EVALUATION_NOTE.contains("LiveGenerativeModel"))

    VoicePipelineDiagnostics.resetForTesting()
    VoicePipelineDiagnostics.startTrace(traceId = "t1", transcript = "YouTube খোলো")
    VoicePipelineDiagnostics.updateTrace(
      traceId = "t1",
      selectedModel = JarvisAiBrain.PRIMARY_MODEL_NAME,
      apiRequestStatus = "OK",
      responseStatus = "OK",
      commandClassification = "COMMAND",
      selectedFunction = "open_app",
      functionArgs = "appName=YouTube",
      executionResult = "OK: Launched YouTube",
      errorDetail = "Bearer super_secret_token AIzaSyABCDEF1234567890123456",
    )
    VoicePipelineDiagnostics.updateAoedeStatus("COMPLETED")

    val trace = VoicePipelineDiagnostics.snapshot.value.recentTraces.last()
    assertEquals("COMMAND", trace.commandClassification)
    assertEquals("open_app", trace.selectedFunction)
    assertEquals("COMPLETED", trace.ttsPlaybackResult)
    assertFalse(trace.errorDetail.contains("super_secret_token"))
    assertFalse(trace.errorDetail.contains("AIzaSyABCDEF"))
    assertTrue(trace.errorDetail.contains("[REDACTED]"))
  }
}
