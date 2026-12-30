package com.example.core.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

private const val DEBUG_PROVIDER_TAG = "AppCheckInit"
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"

/**
 * Debug-only App Check provider installer.
 * Never compiled into release builds (lives strictly under src/debug with debugImplementation).
 * Does NOT hardcode any debug token; accepts an optional runtime launch Intent extra or lets
 * the official DebugAppCheckProviderFactory generate one and print it to Logcat.
 */
internal object AppCheckProviderInstaller {
    const val providerName: String = "Debug"

    @Volatile
    private var lastAppliedDebugToken: String? = null

    fun install(
        appContext: Context,
        firebaseApp: FirebaseApp,
        intent: Intent?,
        alreadyInstalled: Boolean
    ): Boolean {
        val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim()
        val hasNewDebugToken = !debugToken.isNullOrEmpty() && debugToken != lastAppliedDebugToken
        if (!debugToken.isNullOrEmpty()) {
            val prefs = appContext.getSharedPreferences(
                "$DEBUG_STORE_PREFIX${firebaseApp.persistenceKey}",
                Context.MODE_PRIVATE
            )
            // Synchronous commit guarantees DebugAppCheckProviderFactory reads the secret immediately.
            val saved = prefs.edit()
                .putString(DEBUG_SECRET_KEY, debugToken)
                .commit()
            if (saved) {
                lastAppliedDebugToken = debugToken
                Log.d(DEBUG_PROVIDER_TAG, "App Check debug secret applied from launch Intent extra.")
            } else {
                Log.w(DEBUG_PROVIDER_TAG, "Failed to persist App Check debug secret from launch Intent.")
            }
        } else if (!alreadyInstalled) {
            Log.i(
                DEBUG_PROVIDER_TAG,
                "No FIREBASE_APPCHECK_DEBUG_TOKEN extra supplied; DebugAppCheckProvider will print a debug token in Logcat (register it in Firebase Console -> App Check -> Manage debug tokens)."
            )
        }

        if (!alreadyInstalled || hasNewDebugToken) {
            FirebaseAppCheck.getInstance(firebaseApp).installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            Log.d(DEBUG_PROVIDER_TAG, "DebugAppCheckProviderFactory installed on default FirebaseApp.")
        }
        return true
    }

    internal fun resetForTests() {
        lastAppliedDebugToken = null
    }
}
