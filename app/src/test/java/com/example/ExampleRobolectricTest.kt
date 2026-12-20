package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.JarvisStateStore
import com.example.data.StoreEncryptionStatus
import com.example.model.ShowroomUiState
import com.example.model.VoiceConnectionStatus
import com.example.model.VoiceGender
import com.example.model.VoiceLanguagePreference
import com.example.model.VoiceModelStatus
import com.example.model.VoiceProviderKind
import com.example.model.VoiceSampleStatus
import com.example.model.defaultFemaleVoiceProfile
import com.example.model.defaultMaleVoiceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `aes256 gcm envelope encrypts decrypts and rejects tampered payload`() {
    val kg = KeyGenerator.getInstance("AES").apply { init(256) }
    val key = kg.generateKey()
    val wrongKey = kg.generateKey()
    val sampleJson = """{"secret":"token_abc_123","voice":"bn-BD"}"""

    val encrypted =
      JarvisStateStore.encryptWithKey(
        plainJson = sampleJson,
        secretKey = key,
        base64Encode = { bytes -> android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP) },
      )
    assertFalse("Plaintext secret must not appear on disk", sampleJson in encrypted)
    assertFalse("Token must not appear in encrypted envelope", "token_abc_123" in encrypted)
    assertTrue(JarvisStateStore.isEncryptedPayload(encrypted))

    val decrypted =
      JarvisStateStore.decryptWithKey(
        rawOnDisk = encrypted,
        secretKey = key,
        base64Decode = { b64 -> android.util.Base64.decode(b64, android.util.Base64.NO_WRAP) },
      )
    assertEquals(sampleJson, decrypted)

    // Wrong key must fail GCM tag verification
    var wrongKeyFailed = false
    try {
      JarvisStateStore.decryptWithKey(
        rawOnDisk = encrypted,
        secretKey = wrongKey,
        base64Decode = { b64 -> android.util.Base64.decode(b64, android.util.Base64.NO_WRAP) },
      )
    } catch (_: Throwable) {
      wrongKeyFailed = true
    }
    assertTrue("Wrong AES key must fail GCM decryption", wrongKeyFailed)

    // Truncated / invalid IV length header must be rejected safely
    var truncatedFailed = false
    try {
      JarvisStateStore.decryptWithKey(
        rawOnDisk = """{"enc":"AQID"}""",
        secretKey = key,
        base64Decode = { b64 -> android.util.Base64.decode(b64, android.util.Base64.NO_WRAP) },
      )
    } catch (_: Throwable) {
      truncatedFailed = true
    }
    assertTrue("Truncated GCM envelope must be rejected", truncatedFailed)
  }

  @Test
  fun `state store backs up corrupt file and reports encryption status honestly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val stateFile = File(context.filesDir, JarvisStateStore.STATE_FILENAME)
    val backupFile = File(context.filesDir, JarvisStateStore.CORRUPT_BACKUP_FILENAME)
    stateFile.delete()
    backupFile.delete()

    val (initialStatus, _) = JarvisStateStore.inspectEncryptionStatus(context)
    assertEquals(StoreEncryptionStatus.NOT_CREATED, initialStatus)

    stateFile.writeText("{corrupted-json!!!")
    val store = JarvisStateStore(context)
    val loaded = store.loadInto(ShowroomUiState())
    assertEquals(StoreEncryptionStatus.CORRUPTED_RECOVERED, store.lastStoreStatus)
    assertTrue("Corrupt file should be moved to backup", backupFile.exists())
    assertFalse("Corrupt active file should be removed", stateFile.exists())
    assertEquals(VoiceGender.MALE, loaded.voiceGender)

    val (afterRecovery, _) = JarvisStateStore.inspectEncryptionStatus(context)
    assertEquals(StoreEncryptionStatus.CORRUPTED_RECOVERED, afterRecovery)

    // Clean up test files
    backupFile.delete()
    stateFile.delete()
  }

  @Test
  fun `state store json round trip preserves voice manager profiles and blocks missing sample status`() {
    val male =
      defaultMaleVoiceProfile().copy(
        voiceId = "owner_male_local_01",
        languagePreference = VoiceLanguagePreference.BILINGUAL_BN_EN,
        modelStatus = VoiceModelStatus.VERIFIED_READY,
        sampleStatus = VoiceSampleStatus.IMPORTED_VALID,
      )
    val femaleMissing =
      defaultFemaleVoiceProfile().copy(
        originalSamplePath = "/nonexistent/female.wav",
        sampleStatus = VoiceSampleStatus.MISSING_FILE,
        voiceId = "pinned-female-bn-bd", // placeholder must be stripped!
      )
    val original =
      ShowroomUiState(
        voiceGender = VoiceGender.FEMALE,
        voiceSystem =
          ShowroomUiState().voiceSystem.copy(
            providerKind = VoiceProviderKind.LOCAL_OPEN_SOURCE_PROXY,
            proxyBaseUrl = "http://insecure.example.com", // non-HTTPS must mark UNCONFIGURED!
            maleProfile = male,
            femaleProfile = femaleMissing,
          ),
      )

    val json = JarvisStateStore.serializeToJsonString(original)
    val restored = JarvisStateStore.deserializeFromJsonString(json)

    assertEquals(VoiceGender.FEMALE, restored.voiceGender)
    assertEquals("owner_male_local_01", restored.voiceSystem.maleProfile.voiceId)
    assertEquals(VoiceModelStatus.VERIFIED_READY, restored.voiceSystem.maleProfile.modelStatus)
    assertEquals(VoiceLanguagePreference.BILINGUAL_BN_EN, restored.voiceSystem.maleProfile.languagePreference)
    // Placeholder female ID stripped & MISSING_FILE must NOT promote to SAMPLE_ONLY_NO_MODEL
    assertEquals("", restored.voiceSystem.femaleProfile.voiceId)
    assertEquals(VoiceModelStatus.NOT_CONFIGURED, restored.voiceSystem.femaleProfile.modelStatus)
    // Non-HTTPS URL stays UNCONFIGURED and fallback permanently disabled
    assertEquals(VoiceConnectionStatus.UNCONFIGURED, restored.voiceSystem.connectionStatus)
    assertFalse(restored.voiceSystem.allowSilentFallback)
  }

  @Test
  fun `boot receiver persists and clears permanent microphone state and app registry unregisters cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    com.example.service.JarvisBootReceiver.setBackgroundServicePersisted(context, true)
    val prefs = context.getSharedPreferences(com.example.service.JarvisBootReceiver.PREFS_NAME, Context.MODE_PRIVATE)
    assertTrue(prefs.getBoolean(com.example.service.JarvisBootReceiver.KEY_BG_SERVICE_ENABLED, false))

    com.example.service.JarvisBootReceiver.setBackgroundServicePersisted(context, false)
    assertFalse(prefs.getBoolean(com.example.service.JarvisBootReceiver.KEY_BG_SERVICE_ENABLED, true))

    val registry = com.example.nativecontrol.InstalledAppRegistry(context)
    registry.registerPackageChangeReceiver()
    val apps = registry.refresh()
    assertEquals(apps, registry.apps.value)
    registry.unregister()
  }
}
