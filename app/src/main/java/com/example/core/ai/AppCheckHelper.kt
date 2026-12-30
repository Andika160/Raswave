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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
private const val ERROR_TOKEN_PREFIX = "eyJlcnJvciI6" // Base64 JSON {"error":...} emitted when attestation fails

@Volatile
private var appCheckInstalled: Boolean = false

@Volatile
private var lastAppliedDebugToken: String? = null

fun isAppCheckConfigured(): Boolean = appCheckInstalled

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
        val appContext = context.applicationContext ?: context
        if (!ensureFirebaseInitialized(appContext)) {
            Log.e(TAG, "Skipping App Check install because FirebaseApp failed to initialize.")
            return
        }

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim()
            val hasNewDebugToken = !debugToken.isNullOrEmpty() && debugToken != lastAppliedDebugToken
            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val prefs = appContext.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // Synchronous commit guarantees DebugAppCheckProviderFactory reads the secret immediately.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                lastAppliedDebugToken = debugToken
                Log.d(TAG, "App Check debug secret configured.")
            } else if (!appCheckInstalled) {
                Log.w(TAG, "No debug token found in launch Intent extra.")
            }

            if (!appCheckInstalled || hasNewDebugToken) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                appCheckInstalled = true
                Log.d(TAG, "DebugAppCheckProviderFactory installed.")
            }
        } else {
            if (appCheckInstalled) return
            val siteKey = readStringResource(appContext, RECAPTCHA_SITE_KEY_RES)
            if (siteKey.isNotBlank()) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                appCheckInstalled = true
                Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
            } else {
                Log.e(TAG, "recaptcha_site_key string resource not found or blank in package.")
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

/**
 * Forces a fresh App Check attestation token (bypassing any cached stale or dummy error token)
 * so transient Play Services / reCAPTCHA Enterprise hiccups can recover cleanly.
 */
suspend fun forceRefreshAppCheckToken(
    context: Context,
    timeoutMs: Long = 8_000L
): Boolean {
    val appContext = context.applicationContext ?: context
    if (!ensureFirebaseInitialized(appContext)) return false
    if (!appCheckInstalled) {
        configureAppCheck(appContext, null)
    }
    if (!appCheckInstalled) return false

    return runCatching {
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val task = FirebaseAppCheck.getInstance().getAppCheckToken(true)
                task.addOnSuccessListener { result ->
                    if (cont.isActive) {
                        val token = result?.token?.trim().orEmpty()
                        val valid = token.isNotEmpty() && !token.startsWith(ERROR_TOKEN_PREFIX)
                        if (!valid) {
                            Log.w(TAG, "Force-refreshed App Check token was blank or placeholder error token.")
                        }
                        cont.resume(valid)
                    }
                }
                task.addOnFailureListener { err ->
                    Log.w(TAG, "Force-refreshing App Check token failed: ${err.localizedMessage ?: err.javaClass.simpleName}")
                    if (cont.isActive) cont.resume(false)
                }
                task.addOnCanceledListener {
                    if (cont.isActive) cont.resume(false)
                }
            }
        } ?: false
    }.getOrDefault(false)
}
