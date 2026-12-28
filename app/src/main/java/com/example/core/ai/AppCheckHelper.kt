package com.example.core.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

/**
 * Ensures the default [FirebaseApp] is initialized using google-services generated resources.
 * Falls back to explicit [FirebaseOptions] lookup from resources if `FirebaseApp.initializeApp(ctx)`
 * returns null (e.g. after process restoration or aggressive resource shrinking quirks).
 */
fun ensureFirebaseInitialized(context: Context): Boolean {
    val appContext = context.applicationContext ?: context
    if (FirebaseApp.getApps(appContext).isNotEmpty()) return true

    val initialized = runCatching { FirebaseApp.initializeApp(appContext) }.getOrNull()
    if (initialized != null || FirebaseApp.getApps(appContext).isNotEmpty()) {
        return true
    }

    // Explicit resource lookup fallback (never hardcodes keys in source).
    val appId = readStringResource(appContext, "google_app_id")
    val apiKey = readStringResource(appContext, "google_api_key")
    val projectId = readStringResource(appContext, "project_id")
    if (appId.isBlank() || apiKey.isBlank()) {
        Log.e(
            TAG,
            "Firebase resources missing (google_app_id present=${appId.isNotBlank()}, google_api_key present=${apiKey.isNotBlank()}). " +
                "Verify app/google-services.json is included in the build."
        )
        return false
    }

    val builder = FirebaseOptions.Builder()
        .setApplicationId(appId)
        .setApiKey(apiKey)
    if (projectId.isNotBlank()) builder.setProjectId(projectId)
    readStringResource(appContext, "gcm_defaultSenderId").takeIf { it.isNotBlank() }?.let {
        builder.setGcmSenderId(it)
    }
    readStringResource(appContext, "google_storage_bucket").takeIf { it.isNotBlank() }?.let {
        builder.setStorageBucket(it)
    }

    val explicitApp = runCatching {
        FirebaseApp.initializeApp(appContext, builder.build())
    }.onFailure {
        Log.e(TAG, "Explicit FirebaseApp.initializeApp(context, options) failed", it)
    }.getOrNull()

    return explicitApp != null || FirebaseApp.getApps(appContext).isNotEmpty()
}

private fun readStringResource(context: Context, name: String): String = runCatching {
    val resId = context.resources.getIdentifier(name, "string", context.packageName)
    if (resId != 0) context.getString(resId).trim() else ""
}.getOrDefault("")

/**
 * Configures Firebase App Check before Compose UI, ViewModels, or Firebase AI calls execute.
 * Passes the launch Intent so debug/test harnesses can supply FIREBASE_APPCHECK_DEBUG_TOKEN.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (!ensureFirebaseInitialized(context)) {
            Log.e(TAG, "Skipping App Check install because FirebaseApp failed to initialize.")
            return
        }

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val prefs = context.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // Synchronous commit guarantees DebugAppCheckProviderFactory reads the secret immediately.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                Log.d(TAG, "App Check debug secret configured.")
            } else {
                Log.w(TAG, "No debug token found in launch Intent extra.")
            }

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            Log.d(TAG, "DebugAppCheckProviderFactory installed.")
        } else {
            val siteKey = readStringResource(context, RECAPTCHA_SITE_KEY_RES)
            if (siteKey.isNotBlank()) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
            } else {
                Log.e(TAG, "recaptcha_site_key string resource not found or blank in package.")
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}
