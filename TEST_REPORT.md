# JARVIS Private Personal Edition — Test Report

## 1. Pure JVM Unit Tests (`ExampleUnitTest`)
- **Command:** `./gradlew :app:clean :app:processDebugGoogleServices :app:testDebugUnitTest :app:compileDebugKotlin :app:assembleDebug :app:compileReleaseKotlin --console=plain`
- **Result:** **PASS — 40 / 40 tests passed** (`0` failed, `0` skipped, `0` errors)
- **Duration:** `0.257 s`
- **Coverage Highlights:**
  - All 10 holographic tabs & orbital sorting preserved
  - Bengali/Banglish primary voice command mapping, context awareness, clarification flow & word-boundary guards
  - Dynamic alias system (add/disable/remove arbitrary names, permanent `JARVIS`)
  - Response modes (`SMART` / `VOICE` / `SILENT`), user-approved memory, polite closure
  - **Strict two-voice-only policy:** placeholder ID rejection, zero Android/Google/System/Default providers, `allowSilentFallback = false`, emotional style lock
  - **Real Always Listening VAD Engine (`LocalAudioWakeEngine`) & `WakeWordVerificationEngine` (4 modes)**
  - **Voice Manager (`voiceManagerProfilesLanguageDetectionAndQualityRulesHold`):** `101.mp3` audit binding, Female `Not configured`, `VoiceLanguageDetector`, `VoiceSampleStorage` quality/sanitization/WAV header round-trip, `isActiveVoiceUsable`
  - **Master-Repair & Final Audit Unit Tests:**
    - `strictHttpsProxyUrlValidatorRejectsInsecureAndMalformedUrls` — verifies valid `https://` accepted; `""`, `http://`, `ftp://`, blank host, embedded `userInfo`, whitespace, malformed URLs rejected
    - `foregroundServiceDefaultsToPrivacySafeWakeWordMode` — verifies `continuousCommandMode == false`, `operatingMode == WAKE_WORD`, `requiresWakeWord == true`
    - `voiceProfileReplacementAndRemovalResetStaleModelStateHonestly` — verifies replacing/removing sample resets stale model ID & verification status cleanly
    - `installedAppRegistryMatchesSpacelessBengaliFuzzyAmbiguousAndNotFound` — verifies Bengali combining-mark-safe (`\p{M}`) matching, spaceless/fuzzy names, ambiguity detection, and never returning unrelated fallback apps
    - `microphoneUiStateNeverFakesListeningAndBackoffIsCapped` — verifies 6-state mapping never shows `LISTENING` without live capture and backoff caps at 5s
    - `dynamicAliasEngineRecognizesPermanentMicrophoneStopAndStartCommands` — verifies English/Bengali mic ON/OFF commands
    - `contextAwareAccessibilityCommandsAndDynamicAppsRouteCleanly` — verifies dynamic app launch, in-app settings/new-chat/search/tap/clear-text follow-ups, and ambiguous app clarification selection
    - `accessibilityServiceBlocksSensitiveBankingAndAuthPackages` — verifies banking/wallet/payment/authenticator/installer protection
    - `networkConnectivityErrorDetectionSupportsBengaliAndEnglish` — verifies transient internet loss routes cleanly back to offline local VAD listening

## 2. Robolectric Android Runtime Tests (`ExampleRobolectricTest`)
- **Command:** `./gradlew :app:clean :app:processDebugGoogleServices :app:testDebugUnitTest :app:compileDebugKotlin :app:assembleDebug :app:compileReleaseKotlin --console=plain`
- **Result:** **PASS — 5 / 5 tests passed** (`0` failed, `0` skipped, `0` errors)
- **Duration:** `14.004 s`
- **Verified Cases:**
  1. `read string from context` — confirms non-blank `app_name` resource
  2. `aes256 gcm envelope encrypts decrypts and rejects tampered payload` — verifies real AES-256-GCM encryption hides plaintext tokens, decrypts accurately with matching key, rejects wrong key via GCM tag verification, and rejects truncated/invalid IV headers
  3. `state store backs up corrupt file and reports encryption status honestly` — verifies `NOT_CREATED` → corrupted file backed up to `jarvis_persisted_state.corrupt.bak` → active corrupt file removed → `CORRUPTED_RECOVERED` reported accurately
  4. `state store json round trip preserves voice manager profiles and blocks missing sample status` — verifies valid Voice Manager state survives JSON serialization/deserialization, placeholder female ID stripped, `MISSING_FILE` does not promote to `SAMPLE_ONLY_NO_MODEL`, non-HTTPS proxy stays `UNCONFIGURED`, and `allowSilentFallback` stays `false`
  5. `boot receiver persists and clears permanent microphone state and app registry unregisters cleanly` — verifies persisted background service flag lifecycle and clean `InstalledAppRegistry` receiver registration/unregistration

## 3. Release Classpath & Voice Proxy Smoke Tests
- **Release App Check Isolation Check (`:app:dependencies --configuration releaseRuntimeClasspath`):**
  - Contains `com.google.firebase:firebase-appcheck-recaptcha:20.0.0` and `com.google.firebase:firebase-appcheck:20.0.0`
  - **Zero** occurrences of `firebase-appcheck-debug` in release runtime classpath (**PASS**)
- **Syntax Checks:**
  - `node --check voice-proxy/server.js` -> **PASS**
  - `python3 -m py_compile voice-proxy/local_tts_bridge_example.py` -> **PASS**
- **Live Local HTTP Smoke Test (`voice-proxy/server.js`, port `18923` with dummy local upstream):**
  - `GET /health` -> **HTTP 200** (`backendMode: "local_open_source"` default, `strictTwoVoiceOnly: true`, `fallbackVoicesAllowed: false`, `authRequired: true`)
  - `POST /tts` without Bearer token -> **HTTP 401**
  - `POST /tts` with unapproved `google-default-voice` -> **HTTP 403**
  - `POST /tts/stream` when upstream returns `404` -> **HTTP 404 pass-through** (enables Android automatic retry on `/tts`)
  - `POST /tts` with allowed `voiceId` -> **HTTP 200** (`300` bytes WAV, `X-Jarvis-Voice-Strict: true`)
  - Result: **`PROXY_SMOKE_TEST: PASS`**

## 4. Android Compilation, Lint & Reproducibility
- **Clean Build #1 (`:app:clean :app:processDebugGoogleServices :app:testDebugUnitTest :app:compileDebugKotlin :app:assembleDebug :app:compileReleaseKotlin`):** **BUILD SUCCESSFUL** (`1m 18s`)
- **Clean Build #2 (`:app:clean :app:assembleDebug`):** **BUILD SUCCESSFUL** (`8s`, cached) — **bit-for-bit identical APK!**
- **Debug APK:** `app/build/outputs/apk/debug/app-debug.apk` (**`24,785,476` bytes**, SHA-256 `3c5438bf7a20586add359b99c1e4844bb1efa4b27dcfa90b9069ff4aaeedeefd`)
- **APK Metadata (`aapt2` / `apksigner`):** package `com.aistudio.auravoice.mzkqrx`, `versionCode=2`, `versionName=1.1`, `minSdkVersion=24`, `targetSdkVersion=36`, V2 signer SHA-1 `4caaa6fb1090a3774aee466cc5b661331059db86` (matches `app/google-services.json`)
- **Android Lint (`:app:lintDebug`):** **PASS — 0 errors, 74 warnings, 4 hints**
- **`:app:compileReleaseKotlin`:** **BUILD SUCCESSFUL**

## 5. Honest 5-Bucket Coverage Summary (A / B / C / D / E)
| Bucket | Scope | Status |
| :--- | :--- | :--- |
| **A. Automated Verified** | 40/40 JVM tests + 5/5 Robolectric tests (45/45 total) + 2× Clean Reproducible Debug APK (`24,785,476` B) + `aapt2`/`apksigner` check + Android Lint (`0` errors) + Release Kotlin compile + Firebase generated XML check + App Check variant isolation + `QUERY_ALL_PACKAGES` absence check | **PASS** |
| **B. Physical Phone Required** | `AudioRecord` mic/VAD/recorder, screen-off FGS, Echo Guard, OEM battery killer behavior, Speaker output, Accessibility, Notification Listener, Termux, Bengali `SpeechRecognizer` (`bn-BD`), SAF picker, reboot persistence, **live Firebase AI Logic / Gemini network round-trip** | **Not run (no device/ADB in container)** |
| **C. External Model / Proxy Required** | Neural voice cloning from `101.mp3` (F5-TTS BN / XTTS-v2 / Chatterbox / ElevenLabs), deployed HTTPS proxy, live `Test Voice` synthesis | **Not run (no GPU server/keys in container)** |
| **D. Owner Config Required** | Longer clean solo recordings (30–180 s), Female sample, HTTPS proxy URL & token, Firebase Console AI Logic & App Check debug token allow-list registration for sideloaded debug phones (`recaptcha_site_key` is already present in `app/src/main/res/values/firebase_applet_config.xml`), `my-upload-key.jks` + passwords | **Pending owner action** |
| **E. Environment / OS Limits** | Signed `assembleRelease` blocked by missing `my-upload-key.jks`; no bundled `.onnx`/Porcupine KWS binary; Android 14+ blocks `microphone` FGS directly from `BOOT_COMPLETED` | **Documented honestly** |
