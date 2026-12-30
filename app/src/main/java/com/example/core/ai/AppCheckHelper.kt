package com.example.core.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.ai.FirebaseAI
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.appcheck.FirebaseAppCheck
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val TAG = "AppCheckInit"
private const val ERROR_TOKEN_PREFIX = "eyJlcnJvciI6" // Base64 JSON {"error":...} emitted when attestation fails

/**
 * Result of pre-flight Firebase App Check readiness validation.
 */
sealed interface AppCheckReadiness {
    data object Ready : AppCheckReadiness
    data object FirebaseNotInitialized : AppCheckReadiness
    data object ProviderNotInstalled : AppCheckReadiness
    data class TokenUnavailable(val reason: String) : AppCheckReadiness
}

/**
 * Dedicated exception thrown when Firebase App Check fails to supply a usable token before
 * sending a request to Firebase AI Logic.
 */
class AppCheckTokenUnavailableException(
    message: String,
    cause: Throwable? = null
) : IllegalStateException(message, cause)

@Volatile
private var appCheckInstalled: Boolean = false

private val initLock = Any()

@Volatile
private var cachedFirebaseAiKey: String? = null

@Volatile
private var cachedFirebaseAi: FirebaseAI? = null

fun isAppCheckConfigured(): Boolean = appCheckInstalled

internal fun isValidAppCheckToken(token: String?): Boolean {
    val trimmed = token?.trim().orEmpty()
    return trimmed.isNotEmpty() && !trimmed.startsWith(ERROR_TOKEN_PREFIX)
}

/**
 * Ensures the default [FirebaseApp] is initialized using google-services generated resources.
 * Falls back to explicit [FirebaseOptions] lookup from resources if `FirebaseApp.initializeApp(ctx)`
 * returns null (e.g. after process restoration or aggressive resource shrinking quirks).
 */
fun ensureFirebaseInitialized(context: Context): Boolean = ensureDefaultFirebaseApp(context) != null

internal fun ensureDefaultFirebaseApp(context: Context): FirebaseApp? {
    val appContext = context.applicationContext ?: context
    synchronized(initLock) {
        if (FirebaseApp.getApps(appContext).isNotEmpty()) {
            return runCatching { FirebaseApp.getInstance() }.getOrElse {
                FirebaseApp.getApps(appContext).firstOrNull()
            }
        }

        val initialized = runCatching { FirebaseApp.initializeApp(appContext) }.getOrNull()
        if (initialized != null || FirebaseApp.getApps(appContext).isNotEmpty()) {
            return initialized ?: runCatching { FirebaseApp.getInstance() }.getOrNull()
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
            return null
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

        return runCatching {
            FirebaseApp.initializeApp(appContext, builder.build())
        }.onFailure {
            Log.e(TAG, "Explicit FirebaseApp.initializeApp(context, options) failed", it)
        }.getOrNull() ?: FirebaseApp.getApps(appContext).firstOrNull()
    }
}

private fun readStringResource(context: Context, name: String): String = runCatching {
    val resId = context.resources.getIdentifier(name, "string", context.packageName)
    if (resId != 0) context.getString(resId).trim() else ""
}.getOrDefault("")

/**
 * Configures Firebase App Check before Compose UI, ViewModels, or Firebase AI calls execute.
 * Strictly follows initialization order:
 * 1. Initialize default FirebaseApp.
 * 2. Install build-type-specific App Check provider (Debug in src/debug, Play Integrity in src/release).
 * 3. Enable automatic token refresh on the same FirebaseAppCheck instance.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    synchronized(initLock) {
        try {
            val appContext = context.applicationContext ?: context
            val firebaseApp = ensureDefaultFirebaseApp(appContext)
            if (firebaseApp == null) {
                Log.e(TAG, "Skipping App Check install because FirebaseApp failed to initialize.")
                return
            }

            val installed = AppCheckProviderInstaller.install(
                appContext = appContext,
                firebaseApp = firebaseApp,
                intent = intent,
                alreadyInstalled = appCheckInstalled
            )
            if (installed) {
                FirebaseAppCheck.getInstance(firebaseApp).setTokenAutoRefreshEnabled(true)
                appCheckInstalled = true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Firebase App Check (${AppCheckProviderInstaller.providerName})", e)
        }
    }
}

/**
 * Returns a single shared [FirebaseAI] instance bound to the default [FirebaseApp],
 * Google AI backend, and limited-use App Check tokens (replay protection compatible).
 */
fun getSharedFirebaseAi(
    context: Context? = null,
    useLimitedUseTokens: Boolean = true
): FirebaseAI {
    val firebaseApp = if (context != null) {
        val appContext = context.applicationContext ?: context
        if (!appCheckInstalled) {
            configureAppCheck(appContext, null)
        }
        ensureDefaultFirebaseApp(appContext)
            ?: throw IllegalStateException("Default FirebaseApp is not initialized")
    } else {
        runCatching { FirebaseApp.getInstance() }
            .getOrElse { throw IllegalStateException("Default FirebaseApp is not initialized", it) }
    }

    val key = "${firebaseApp.persistenceKey}:$useLimitedUseTokens"
    cachedFirebaseAi?.takeIf { cachedFirebaseAiKey == key }?.let { return it }

    synchronized(initLock) {
        cachedFirebaseAi?.takeIf { cachedFirebaseAiKey == key }?.let { return it }
        val instance = Firebase.ai(
            app = firebaseApp,
            backend = GenerativeBackend.googleAI(),
            useLimitedUseAppCheckTokens = useLimitedUseTokens
        )
        cachedFirebaseAiKey = key
        cachedFirebaseAi = instance
        Log.d(
            TAG,
            "Initialized shared FirebaseAI instance (provider=${AppCheckProviderInstaller.providerName}, limitedUseTokens=$useLimitedUseTokens)."
        )
        return instance
    }
}

/**
 * Ensures Firebase is initialized, the App Check provider is installed, and a valid non-placeholder
 * App Check token can be obtained before making a Firebase AI Logic request.
 */
suspend fun ensureAppCheckTokenReady(
    context: Context,
    forceRefresh: Boolean = false,
    timeoutMs: Long = 8_000L
): AppCheckReadiness {
    val appContext = context.applicationContext ?: context
    val firebaseApp = ensureDefaultFirebaseApp(appContext)
        ?: return AppCheckReadiness.FirebaseNotInitialized

    if (!appCheckInstalled) {
        configureAppCheck(appContext, null)
    }
    if (!appCheckInstalled) {
        return AppCheckReadiness.ProviderNotInstalled
    }

    return runCatching {
        val result = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<AppCheckReadiness> { cont ->
                val task = FirebaseAppCheck.getInstance(firebaseApp).getAppCheckToken(forceRefresh)
                task.addOnSuccessListener { tokenResult ->
                    if (!cont.isActive) return@addOnSuccessListener
                    val token = tokenResult?.token
                    if (isValidAppCheckToken(token)) {
                        cont.resume(AppCheckReadiness.Ready)
                    } else {
                        val reason = "App Check returned an empty or placeholder attestation token (provider=${AppCheckProviderInstaller.providerName})."
                        Log.w(TAG, reason)
                        cont.resume(AppCheckReadiness.TokenUnavailable(reason))
                    }
                }
                task.addOnFailureListener { err ->
                    val reason = err.localizedMessage ?: err.javaClass.simpleName
                    Log.w(TAG, "Obtaining App Check token failed (forceRefresh=$forceRefresh, provider=${AppCheckProviderInstaller.providerName}): $reason")
                    if (cont.isActive) {
                        cont.resume(AppCheckReadiness.TokenUnavailable(reason))
                    }
                }
                task.addOnCanceledListener {
                    if (cont.isActive) {
                        cont.resume(AppCheckReadiness.TokenUnavailable("App Check token request was canceled."))
                    }
                }
            }
        }
        result ?: AppCheckReadiness.TokenUnavailable("App Check token request timed out after ${timeoutMs}ms.")
    }.getOrElse { err ->
        AppCheckReadiness.TokenUnavailable(err.localizedMessage ?: err.javaClass.simpleName)
    }
}

/**
 * Forces a fresh App Check attestation token (bypassing any cached stale or dummy error token)
 * so transient Play Integrity / attestation hiccups can recover cleanly.
 */
suspend fun forceRefreshAppCheckToken(
    context: Context,
    timeoutMs: Long = 8_000L
): Boolean = ensureAppCheckTokenReady(
    context = context,
    forceRefresh = true,
    timeoutMs = timeoutMs
) is AppCheckReadiness.Ready

internal fun resetAppCheckCacheForTests() {
    synchronized(initLock) {
        appCheckInstalled = false
        cachedFirebaseAiKey = null
        cachedFirebaseAi = null
        AppCheckProviderInstaller.resetForTests()
    }
}
