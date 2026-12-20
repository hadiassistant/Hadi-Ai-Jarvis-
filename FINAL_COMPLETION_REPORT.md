# JARVIS Private Personal Edition — চূড়ান্ত মাস্টার রিপেয়ার ও সততাভিত্তিক রিপোর্ট

> **গুরুত্বপূর্ণ নোট (`jarvis (9).zip` প্রসঙ্গে):** এই কনটেইনারে `"jarvis (9).zip"` ফাইলটি ডিস্কে পাওয়া যায়নি। ওয়ার্কস্পেসে থাকা সর্বশেষ লাইভ অ্যান্ড্রয়েড প্রজেক্টটিই বেস হিসেবে সম্পূর্ণ অডিট, মাস্টার রিপেয়ার, কম্পাইল, টেস্ট এবং ক্লিন ZIP আকারে প্যাকেজ করা হয়েছে।

---

## ১. মূল পরিচয় ও ডিজাইন সংরক্ষণ
- অ্যাপের নাম **`JARVIS`**, Application ID **`com.aistudio.auravoice.mzkqrx`**, `versionCode = 2`, `versionName = "1.1"`।
- মূল **Golden/Orange 3D Holographic Core**, ১০টি রোটেটিং ট্যাব, মাইক্রোফোন বিম ও HUD অ্যানিমেশন (`ShowroomOverviewScreen.kt`) সম্পূর্ণ অক্ষত রাখা হয়েছে।

## ২. মাস্টার রিপেয়ারে বাস্তবে ঠিক করা ১১টি মূল সমস্যা
1. **Release APK থেকে Debug App Check সম্পূর্ণ আলাদা করা হয়েছে:** `app/build.gradle.kts`-এ `debugImplementation(libs.firebase.appcheck.debug)` এবং আলাদা `src/debug/` ও `src/release/` `AppCheckProviderInstaller.kt` তৈরি করা হয়েছে। `:app:dependencies --configuration releaseRuntimeClasspath`-এ `firebase-appcheck-debug` নেই।
2. **`JarvisStateStore.kt` এনক্রিপশন হার্ডেনিং:** Keystore না থাকলে প্লেইনটেক্সটে সিক্রেট/টোকেন লেখার নীরব ফলব্যাক বন্ধ করা হয়েছে; GCM IV/ciphertext bounds চেক, দুর্নীতিগ্রস্ত ফাইল ব্যাকআপ ও রিকভারি (`jarvis_persisted_state.corrupt.bak`), এবং `inspectEncryptionStatus(context)` যোগ করা হয়েছে। `MISSING_FILE`/`INVALID_SAMPLE` এখন আর ভুয়াভাবে `hasSample = true` হিসেবে ধরা হয় না।
3. **`JarvisForegroundService.kt` প্রাইভেসি ডিফল্ট ও মোড সিঙ্ক:** ডিফল্ট মোড `WAKE_WORD` / `continuousCommandMode = false` করা হয়েছে, `EXTRA_OPERATING_MODE` যোগ করা হয়েছে এবং `ShowroomViewModel.kt` ও `SelfDiagnosticEngine.kt` থেকে সর্বত্র পাঠানো হচ্ছে।
4. **`LocalAudioWakeEngine.kt` অসীম লুপ ফিক্স:** `audioRecord` `@Volatile` করা হয়েছে এবং টানা ৫টি নেগেটিভ `AudioRecord.read()` এরর এলে পরিষ্কারভাবে রিলিজ ও রিপোর্ট করে।
5. **`VoiceSampleRecorder.kt` সেফটি ফিক্স:** নেগেটিভ `AudioRecord.read()` হ্যান্ডলিং, `finally`-এ `activeFile = null`, এবং `cancelRecording()` যোগ করা হয়েছে (যা `onCleared()`-এ কল হয়)।
6. **`ElevenLabsProxyVoiceProvider.kt` রেস কন্ডিশন ও URL নিরাপত্তা:** `playerLock` দিয়ে `MediaPlayer` স্টার্ট/স্টপ রেস ফিক্স, স্টপ/এরর/সমাপ্তিতে টেম্প অডিও ফাইল মুছে ফেলা, এবং `java.net.URL` দিয়ে কঠোর HTTPS URL ভ্যালিডেশন (userInfo/স্পেস/non-HTTPS ব্লক) যোগ করা হয়েছে।
7. **`VoiceSystemCoordinator.kt` এরর ফিডব্যাক:** অবৈধ/প্লেসহোল্ডার Voice ID দিলে নীরবে মুছে না ফেলে স্পষ্ট বাংলা এরর দেখায়।
8. **`NativeAndroidController.controlVolume()` সততা ফিক্স:** অচেনা কমান্ডে এখন `succeeded = false` রিটার্ন করে।
9. **`SelfDiagnosticEngine.kt` সৎ এনক্রিপশন চেক:** ফাইল থাকলেই এনক্রিপ্টেড বলার বদলে বাস্তব `JarvisStateStore.inspectEncryptionStatus(context)` যাচাই করে।
10. **`JarvisAccessibilityService.kt`:** `onUnbind`/`onDestroy`-এ রেফারেন্স ইকুয়ালিটি (`===`)।
11. **`voice-proxy/server.js` ও `local_tts_bridge_example.py`:** প্রক্সির ডিফল্ট মোড ফ্রি-ফার্স্ট `local_open_source` করা হয়েছে এবং `/tts/stream`-এ আপস্ট্রিম HTTP `404` সরাসরি পাস-থ্রু করা হয়েছে যাতে অ্যান্ড্রয়েড ক্লায়েন্ট `/tts`-এ রিট্রাই করতে পারে।

## ৩. প্রকৃত বিল্ড ও টেস্ট ফলাফল
- **ক্লিন রিপ্রোডিউসিবল বিল্ড #১ (`./gradlew :app:clean :app:processDebugGoogleServices :app:testDebugUnitTest :app:compileDebugKotlin :app:assembleDebug :app:compileReleaseKotlin --console=plain`):** **BUILD SUCCESSFUL** (`1m 18s`)
- **ক্লিন রিপ্রোডিউসিবল বিল্ড #২ (`./gradlew :app:clean :app:assembleDebug --console=plain`):** **BUILD SUCCESSFUL** (`8s`, **বাইট-টু-বাইট অভিন্ন APK!**)
  - **`ExampleUnitTest`:** **40 / 40 পাস** (`0.257 s`, `0` ব্যর্থ, `0` স্কিপড, `0` এরর)
  - **`ExampleRobolectricTest`:** **5 / 5 পাস** (`14.004 s`, `0` ব্যর্থ, `0` স্কিপড, `0` এরর)
  - **মোট স্বয়ংক্রিয় টেস্ট:** **45 / 45 পাস**
  - **Android Lint (`:app:lintDebug`):** **পাস** (`0` এরর, `74` ওয়ার্নিং, `4` হিন্ট)
  - **Debug APK:** `app/build/outputs/apk/debug/app-debug.apk` (**`24,785,476` bytes**, SHA-256 `3c5438bf7a20586add359b99c1e4844bb1efa4b27dcfa90b9069ff4aaeedeefd`)
  - **Firebase ও App Check যাচাই:** `app/google-services.json` (`gen-lang-client-0958108117` / `com.aistudio.auravoice.mzkqrx`) ও `debug.keystore` SHA-1 (`4caaa6fb1090a3774aee466cc5b661331059db86`) হুবহু মিলেছে; `processDebugGoogleServices` ও `processReleaseGoogleServices` উভয়ই আসল XML রিসোর্স তৈরি করেছে; `recaptcha_site_key` ইতিমধ্যেই `app/src/main/res/values/firebase_applet_config.xml`-এ আছে; `firebase-appcheck-debug` শুধুমাত্র ডিবাগ বিল্ডে সীমাবদ্ধ।
  - **সর্বশেষ প্রি-বিল্ড রিপেয়ার ফিক্স:** `JarvisAiBrain.summarizeSearchResults()`-এ `CancellationException` রি-থ্রো করা হয়েছে এবং `.github/workflows/android-build.yml`-এ `debug.keystore` অনুপস্থিত থাকলে স্বয়ংক্রিয়ভাবে জেনারেট করা ও সম্পূর্ণ ৪৫টি টেস্ট চালানোর ব্যবস্থা যুক্ত হয়েছে।

## ৪. সৎ ৫-বাকেট অবস্থা (A / B / C / D / E)
- **A. স্বয়ংক্রিয়ভাবে যাচাইকৃত:** ৪০টি JVM টেস্ট, ৫টি Robolectric টেস্ট (মোট ৪৫/৪৫ পাস), ২× ক্লিন রিপ্রোডিউসিবল Debug APK (`24,785,476` B), `aapt2`/`apksigner` যাচাই, Android Lint (`0` এরর), Release Kotlin কম্পাইল, Firebase জেনারেটেড XML চেক, রিলিজ App Check আইসোলেশন, `QUERY_ALL_PACKAGES` অনুপস্থিতি, এবং ZIP এক্সিকিউটেবল পারমিশন চেক।
- **B. রিয়েল অ্যান্ড্রয়েড ফোনে পরীক্ষা বাকি:** হার্ডওয়্যার মাইক্রোফোন ও Always Listening (স্ক্রিন-অফ, Echo Guard, OEM ব্যাটারি কিলার), স্পিকার আউটপুট, Accessibility, Notification Listener, Termux, বাংলা `SpeechRecognizer` (`bn-BD`), SAF পিকার, রিবুট পার্সিস্ট্যান্স, ও **লাইভ Firebase/Gemini নেটওয়ার্ক কল**।
- **C. ভয়েস মডেল / প্রক্সি হোস্ট অপেক্ষমাণ:** `101.mp3` (মালিকের কণ্ঠ, `SAMPLE_ONLY_NO_MODEL`) থেকে বাস্তব নিউরাল ভয়েস ক্লোন তৈরি, HTTPS প্রক্সি ডিপ্লয়মেন্ট ও লাইভ `Test Voice` ভেরিফিকেশন। (মহিলা ভয়েস কঠোরভাবে `Not configured` — কোনো ডিফল্ট/ফলব্যাক ভয়েস নেই।)
- **D. ব্যবহারকারীর কনফিগারেশন বাকি:** ৩০–১৮০ সেকেন্ডের পরিষ্কার বাংলা/ইংরেজি রেকর্ডিং, ভবিষ্যতের মহিলা ভয়েস আপলোড/রেকর্ড, HTTPS Proxy URL ও টোকেন, সাইডলোডেড ডিবাগ ফোনের জন্য Firebase Console-এ App Check Debug Token রেজিস্ট্রেশন (`recaptcha_site_key` ইতিমধ্যেই আছে), ও পার্সিস্ট্যান্ট রিলিজ কীস্টোর (`my-upload-key.jks`)।
- **E. পরিবেশ / OS সীমাবদ্ধতা:** বিল্ড কনটেইনারে এমুলেটর/ADB নেই; `my-upload-key.jks` ছাড়া Signed Release APK তৈরি হয়নি (`signingConfigs` অপরিবর্তিত রাখা হয়েছে); আলাদা প্রোপ্রাইটারি `.onnx`/Porcupine KWS মডেল বান্ডল করা হয়নি; Android 14+ সরাসরি `BOOT_COMPLETED` থেকে মাইক্রোফোন ফোরগ্রাউন্ড সার্ভিস চালু করতে দেয় না।

## ৫. ক্লিন Final Source ZIP
- ফাইল: **`JARVIS_PRIVATE_PERSONAL_EDITION_FINAL_SOURCE.zip`**
- `gradlew`, `voice-enrollment/demucs_clean.sh`, এবং `voice-enrollment/prepare_audio.sh`-এর এক্সিকিউটেবল বিট (`0755`) ZIP-এর ভেতরে ও আনজিপ করার পর উভয় ক্ষেত্রেই যাচাইকৃত।
- `app/src/main/assets/voice_samples/101.mp3` এবং `101_prepared_24k_mono.wav` অন্তর্ভুক্ত; নতুন নির্মিত ক্লিন Debug APK (`apk/app-debug.apk`, `24,785,476` bytes) অন্তর্ভুক্ত; কোনো `.env`, `debug.keystore*`, `*.jks`, `build/`, `.gradle/`, `.build-outputs/`, বা `__pycache__/` নেই।
