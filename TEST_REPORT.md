# JARVIS Private Personal Edition — Test Report

## Summary (JVM & Robolectric Verification)
| Suite | Tests | Passed | Failures | Errors | Skipped | Time |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `ExampleUnitTest` | 63 | 63 | 0 | 0 | 0 | 0.528s |
| `ExampleRobolectricTest` | 19 | 19 | 0 | 0 | 0 | 2.877s |
| `JarvisFunctionCallingTest` | 8 | 8 | 0 | 0 | 0 | 0.154s |
| `JarvisFunctionExecutorRobolectricTest` | 4 | 4 | 0 | 0 | 0 | 10.693s |
| **Total** | **94** | **94** | **0** | **0** | **0** | **14.252s** |

- **Lint Summary:** `0` errors, `82` warnings, `4` hints (`app/build/reports/lint-results-debug.xml`)
- **Debug APK Compilation & Packaging:** PASS (`24,982,108` bytes, SHA-256 `69826fb9ab9ea5fa4d11e3221bc3b4772e337024db7539c9064e26d3ab1b3401`)
- **Release Kotlin Compilation:** PASS (`:app:compileReleaseKotlin`)

## New Coverage Added
- **Function Calling Registry & Safety (`JarvisFunctionCallingTest`):**
  - 14 unique declared functions + sensitive action classification.
  - Dangerous URL scheme blocking (`javascript:`, `file:`, `intent:`, `content:`, `data:`).
  - Scripted Gemini Function Calling loop verifying pure Bengali/mixed Q&A, real `open_app` success round-trip (`FunctionResponsePart`), honest failure when an app is missing, unknown tool rejection, and confirmation gating on `prepare_message`.
  - Direct Bengali/English commands without wake word (`YouTube খোলো`, `ChatGPT খোলো`) and escalation of questions (`বাংলাদেশের ইতিহাস বলো`, `Explain quantum computing in বাংলা`).
  - Error classification (network, timeout, HTTP 429 quota) and secret redaction in `DiagnosticTraceRecord`.
- **Android Function Executor (`JarvisFunctionExecutorRobolectricTest`, Robolectric SDK 36):**
  - Real `PackageManager` dynamic discovery & launch success vs. honest failure for missing apps (no substitute app launched).
  - Confirmation gates on `prepare_message`, `prepare_phone_call`, and `request_sensitive_action` with zero auto-launched activities.
  - Blocking of unsafe URLs and irreversible Accessibility click labels (`Delete Account`), plus `control_listening(OFF)`.
  - Real battery & network telemetry responses.

## Physical-Device / Live Cloud Acceptance Tests (NOT Executed in Cloud Container)
No physical Android device, emulator, or ADB exists in this cloud container; live cloud quota/App Check verification must be run after installing the APK on a real phone:
- **Test A (`"তুমি কেমন আছো?"`):** **NOT RUN ON DEVICE** (online greeting routing verified in code; live Gemini + Aoede playback requires real device).
- **Test B (`"বাংলাদেশের ইতিহাস বলো"`):** **NOT RUN ON DEVICE** (local router escalation verified by unit test; live Gemini answer + Aoede playback requires real device).
- **Test C (`"YouTube খোলো"`):** **NOT RUN ON DEVICE** (direct command & Robolectric launch verified; real device launch requires physical phone).
- **Test D (`"ChatGPT খোলো"`):** **NOT RUN ON DEVICE** (honest missing-app failure verified by Robolectric & unit test; real device outcome depends on ChatGPT installation).
- **Test E (Follow-up context):** **NOT RUN ON DEVICE** (16-turn chat history forwarded to Gemini; live conversational context requires real device).
- **Test F (Mic OFF stops all listening):** **NOT RUN ON DEVICE** (`control_listening(OFF)` & foreground service stop verified in JVM/Robolectric; real hardware mic release requires physical phone).
