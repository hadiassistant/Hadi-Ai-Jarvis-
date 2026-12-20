package com.example.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp

private const val TAG = "AppCheckInit"

/**
 * Configures Firebase App Check before any UI or Firebase AI Logic operations.
 * Build-variant provider wiring lives in `src/debug` and `src/release` so
 * DebugAppCheckProviderFactory is strictly excluded from release APKs.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
  try {
    if (FirebaseApp.getApps(context).isEmpty()) {
      FirebaseApp.initializeApp(context)
    }
    installBuildVariantAppCheckProvider(context, intent)
  } catch (e: Exception) {
    Log.e(TAG, "Failed to initialize Firebase App Check", e)
  }
}
