package com.example.core.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

private const val RELEASE_PROVIDER_TAG = "AppCheckInit"

/**
 * Release-only App Check provider installer using Google Play Integrity.
 * Zero debug provider classes or debug token handling exist in release builds.
 */
internal object AppCheckProviderInstaller {
    const val providerName: String = "PlayIntegrity"

    fun install(
        @Suppress("UNUSED_PARAMETER") appContext: Context,
        firebaseApp: FirebaseApp,
        @Suppress("UNUSED_PARAMETER") intent: Intent?,
        alreadyInstalled: Boolean
    ): Boolean {
        if (alreadyInstalled) return true
        FirebaseAppCheck.getInstance(firebaseApp).installAppCheckProviderFactory(
            PlayIntegrityAppCheckProviderFactory.getInstance()
        )
        Log.i(RELEASE_PROVIDER_TAG, "PlayIntegrityAppCheckProviderFactory installed on default FirebaseApp.")
        return true
    }

    internal fun resetForTests() = Unit
}
